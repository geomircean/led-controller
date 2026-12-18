package dev.ledcontroller.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import dev.ledcontroller.protocol.LightDriver
import java.time.LocalDateTime
import java.util.UUID
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One light's Bluetooth link. It keeps the link up while it's wanted and sends
 * commands one at a time, spaced as the light needs.
 *
 * Commands are queued under a key ("color", "brightness", …). A new command
 * with the same key replaces the one still waiting, so dragging a slider sends
 * only the latest value instead of a backlog. A batch (timer upload) goes out
 * as one unit and reports whether every frame was written.
 *
 * Callers must hold BLUETOOTH_CONNECT before calling [connect].
 */
@SuppressLint("MissingPermission")
class LightConnection(
    private val context: Context,
    val address: String,
    private val driver: LightDriver,
    private val scope: CoroutineScope,
    private val log: BleLog,
) {
    enum class State { DISCONNECTED, CONNECTING, READY }

    private val _state = MutableStateFlow(State.DISCONNECTED)
    val state: StateFlow<State> = _state

    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var writeChar: BluetoothGattCharacteristic? = null
    @Volatile private var pendingOp: CompletableDeferred<Int>? = null
    @Volatile private var wanted = false

    private val gattOps = Mutex()
    private var reconnectJob: Job? = null
    private var failedAttempts = 0

    /** One queue entry: a single command, or a batch with its own pacing. */
    private class Outgoing(val frames: List<ByteArray>, val gapMs: Long, val done: CompletableDeferred<Boolean>?)

    private val queue = LinkedHashMap<String, Outgoing>()
    private val queueSignal = Channel<Unit>(Channel.CONFLATED)
    private val writer: Job = scope.launch { writeLoop() }

    fun connect() {
        wanted = true
        if (_state.value == State.DISCONNECTED) open()
    }

    fun disconnect() {
        wanted = false
        reconnectJob?.cancel()
        gatt?.let {
            runCatching { it.disconnect() }
            runCatching { it.close() }
        }
        gatt = null
        writeChar = null
        pendingOp?.complete(STATUS_LINK_LOST)
        _state.value = State.DISCONNECTED
        dropBatches()
    }

    /**
     * Bluetooth is turning off. Android drops every link but may not call us
     * back in time, and any GATT call on the dead link throws. Mark the link
     * down now; [connect] runs again when Bluetooth comes back.
     */
    fun bluetoothOff() {
        reconnectJob?.cancel()
        gatt?.let { runCatching { it.close() } }
        gatt = null
        writeChar = null
        pendingOp?.complete(STATUS_LINK_LOST)
        if (_state.value != State.DISCONNECTED) log.info(address, "Bluetooth turned off")
        _state.value = State.DISCONNECTED
        dropBatches()
    }

    /** Stops for good; the connection can't be reused afterwards. */
    fun release() {
        disconnect()
        writer.cancel()
        val left = synchronized(queue) { queue.values.toList().also { queue.clear() } }
        left.forEach { it.done?.complete(false) }
    }

    fun send(key: String, bytes: ByteArray) = enqueue(key, Outgoing(listOf(bytes), driver.minWriteGapMs, null))

    /**
     * Sends [frames] in order, [gapMs] apart, once the link is ready. The result
     * is true only if every frame was written. Batches belong to one connection:
     * if the link drops first they're dropped too (result false), because they
     * often carry the current time.
     */
    fun sendBatch(key: String, frames: List<ByteArray>, gapMs: Long): Deferred<Boolean> {
        val done = CompletableDeferred<Boolean>()
        enqueue(key, Outgoing(frames, gapMs, done))
        return done
    }

    private fun enqueue(key: String, item: Outgoing) {
        val replaced = synchronized(queue) {
            queue.remove(key).also { queue[key] = item }
        }
        replaced?.done?.complete(false)
        queueSignal.trySend(Unit)
    }

    private fun dropBatches() {
        val dropped = synchronized(queue) {
            val batches = queue.filterValues { it.done != null }
            batches.keys.forEach { queue.remove(it) }
            batches.values
        }
        dropped.forEach { it.done?.complete(false) }
    }

    // --- connecting ---------------------------------------------------------

    private fun open() {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            log.info(address, "Bluetooth is off. Will connect when it's back on")
            return
        }
        _state.value = State.CONNECTING
        log.info(address, "Connecting")
        try {
            gatt = adapter.getRemoteDevice(address).connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        } catch (e: RuntimeException) {
            // Bluetooth went down between the check and the call.
            _state.value = State.DISCONNECTED
            log.error(address, "Couldn't start connecting: ${e.javaClass.simpleName}")
        }
    }

    private fun linkLost(g: BluetoothGatt, reason: String) {
        runCatching { g.close() }
        if (gatt === g) gatt = null
        writeChar = null
        pendingOp?.complete(STATUS_LINK_LOST)
        _state.value = State.DISCONNECTED
        dropBatches()
        if (wanted) scheduleReconnect(reason)
    }

    private fun scheduleReconnect(reason: String) {
        // 1 s, 2 s, 4 s … capped at 30 s.
        val wait = min(30_000L, 1_000L shl min(failedAttempts, 5))
        failedAttempts++
        log.info(address, "$reason. Retrying in ${wait / 1000} s")
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(wait)
            if (wanted && _state.value == State.DISCONNECTED) open()
        }
    }

    private suspend fun finishSetup(g: BluetoothGatt) {
        driver.notifyUuid?.let { enableNotifications(g, it) }
        // Handshake and clock sync go out before any queued command.
        driver.onConnect(LocalDateTime.now()).forEach {
            write(it)
            delay(driver.minWriteGapMs)
        }
        failedAttempts = 0
        _state.value = State.READY
        log.info(address, "Ready")
        queueSignal.trySend(Unit)
    }

    private suspend fun enableNotifications(g: BluetoothGatt, uuid: String) {
        val c = g.getService(UUID.fromString(driver.serviceUuid))?.getCharacteristic(UUID.fromString(uuid)) ?: return
        g.setCharacteristicNotification(c, true)
        val cccd = c.getDescriptor(CCCD) ?: return
        val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        gattOps.withLock {
            val done = CompletableDeferred<Int>().also { pendingOp = it }
            val started = try {
                if (Build.VERSION.SDK_INT >= 33) {
                    g.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
                } else {
                    legacyWriteDescriptor(g, cccd, value)
                }
            } catch (e: RuntimeException) {
                false
            }
            if (!started || withTimeoutOrNull(OP_TIMEOUT_MS) { done.await() } != BluetoothGatt.GATT_SUCCESS) {
                log.error(address, "Couldn't turn on notifications")
            }
        }
    }

    // --- writing ------------------------------------------------------------

    private suspend fun writeLoop() {
        while (true) {
            queueSignal.receive() // cancellable: release() ends the loop here
            while (_state.value == State.READY) {
                val next = synchronized(queue) {
                    queue.entries.firstOrNull()?.also { queue.remove(it.key) }
                }?.value ?: break
                var ok = true
                try {
                    for (bytes in next.frames) {
                        if (_state.value != State.READY || !write(bytes)) {
                            ok = false
                            break
                        }
                        delay(next.gapMs)
                    }
                } catch (e: CancellationException) {
                    next.done?.complete(false)
                    throw e
                } catch (e: Exception) {
                    ok = false
                    log.error(address, "Couldn't send: ${e.javaClass.simpleName}")
                }
                next.done?.complete(ok)
            }
        }
    }

    /** True once Android confirms the write. */
    private suspend fun write(bytes: ByteArray): Boolean = gattOps.withLock {
        val g = gatt ?: return@withLock false
        val c = writeChar ?: return@withLock false
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        val done = CompletableDeferred<Int>().also { pendingOp = it }
        val started = try {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, bytes, type) == BluetoothStatusCodes.SUCCESS
            } else {
                legacyWriteCharacteristic(g, c, bytes, type)
            }
        } catch (e: RuntimeException) {
            // Happens when Bluetooth is switched off under an open link.
            log.error(address, "Bluetooth stopped responding (${e.cause?.javaClass?.simpleName ?: e.javaClass.simpleName})")
            linkLost(g, "Link lost")
            return@withLock false
        }
        if (!started) {
            log.error(address, "Write refused by Android")
            return@withLock false
        }
        log.sent(address, bytes)
        when (withTimeoutOrNull(OP_TIMEOUT_MS) { done.await() }) {
            BluetoothGatt.GATT_SUCCESS -> true
            STATUS_LINK_LOST -> false
            null -> false.also { log.error(address, "Write timed out") }
            else -> false.also { log.error(address, "Write failed") }
        }
    }

    // --- callbacks (Bluetooth binder threads) -------------------------------

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            when {
                status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED -> {
                    log.info(address, "Connected, looking for services")
                    if (!g.discoverServices()) linkLost(g, "Couldn't look for services")
                }
                newState == BluetoothProfile.STATE_DISCONNECTED ->
                    linkLost(g, if (status == BluetoothGatt.GATT_SUCCESS) "Disconnected" else "Connection failed ($status)")
                status != BluetoothGatt.GATT_SUCCESS -> {
                    g.disconnect()
                    linkLost(g, "Connection error ($status)")
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val c = g.getService(UUID.fromString(driver.serviceUuid))
                ?.getCharacteristic(UUID.fromString(driver.writeUuid))
            if (status != BluetoothGatt.GATT_SUCCESS || c == null) {
                g.disconnect()
                linkLost(g, "This light doesn't have the expected Bluetooth service")
                return
            }
            writeChar = c
            scope.launch { finishSetup(g) }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            pendingOp?.complete(status)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            pendingOp?.complete(status)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            log.received(address, value)
        }

        @Deprecated("Called instead of the ByteArray overload before Android 13")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) log.received(address, c.value ?: return)
        }
    }

    // Pre-Android 13 write APIs.
    @Suppress("DEPRECATION")
    private fun legacyWriteDescriptor(g: BluetoothGatt, d: BluetoothGattDescriptor, value: ByteArray): Boolean {
        d.value = value
        return g.writeDescriptor(d)
    }

    @Suppress("DEPRECATION")
    private fun legacyWriteCharacteristic(
        g: BluetoothGatt,
        c: BluetoothGattCharacteristic,
        bytes: ByteArray,
        type: Int,
    ): Boolean {
        c.writeType = type
        c.value = bytes
        return g.writeCharacteristic(c)
    }

    private companion object {
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        const val OP_TIMEOUT_MS = 1_000L
        const val STATUS_LINK_LOST = -1
    }
}
