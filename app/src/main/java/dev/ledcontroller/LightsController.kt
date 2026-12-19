package dev.ledcontroller

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import dev.ledcontroller.ble.BleLog
import dev.ledcontroller.ble.LightConnection
import dev.ledcontroller.ble.LightScanner
import dev.ledcontroller.data.LightState
import dev.ledcontroller.data.LightStore
import dev.ledcontroller.data.SavedLight
import dev.ledcontroller.data.Schedule
import dev.ledcontroller.data.ScheduleStore
import dev.ledcontroller.data.TimerPlan
import dev.ledcontroller.protocol.ColorOrder
import dev.ledcontroller.protocol.LightDriver
import dev.ledcontroller.protocol.Rgb
import dev.ledcontroller.protocol.lastFiring
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The app's single source of truth: saved lights, their connections, and every
 * command the UI sends. Lives as long as the app process.
 */
class LightsController(private val context: Context) {
    /**
     * Last-resort net: an unexpected error in Bluetooth work is logged instead
     * of crashing the app. Known failures are handled where they happen.
     */
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e ->
            Log.e("LightsController", "Unexpected error", e)
            log.error("", "Unexpected error: ${e.javaClass.simpleName}: ${e.message}")
        },
    )
    private val store = LightStore(context)
    private val connections = mutableMapOf<String, LightConnection>()
    private val rawCounter = AtomicLong()
    private var saveJob: Job? = null

    @Volatile private var active = false

    val log = BleLog()
    val scanner = LightScanner(context)

    private val _lights = MutableStateFlow(store.load())
    val lights: StateFlow<List<SavedLight>> = _lights

    private val _connectionStates = MutableStateFlow<Map<String, LightConnection.State>>(emptyMap())
    val connectionStates: StateFlow<Map<String, LightConnection.State>> = _connectionStates

    private val _bluetoothOn = MutableStateFlow(isBluetoothOn())
    val bluetoothOn: StateFlow<Boolean> = _bluetoothOn

    private val scheduleStore = ScheduleStore(context)

    private val _schedules = MutableStateFlow(scheduleStore.load())
    val schedules: StateFlow<List<Schedule>> = _schedules

    /** Light address → [TimerPlan.key] of the timers the light confirmed. */
    private val _syncedTimers = MutableStateFlow(scheduleStore.loadSynced())
    private val syncedAt = MutableStateFlow(scheduleStore.loadSyncedAt())
    private var timerWatch: Job? = null
    val syncedTimers: StateFlow<Map<String, String>> = _syncedTimers

    /** Timer uploads under way: address → (plan key, result). */
    private val timerUploads = mutableMapOf<String, Pair<String, Deferred<Boolean>>>()

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                    BluetoothAdapter.STATE_ON -> {
                        _bluetoothOn.value = true
                        if (active) connectAll()
                    }
                    // Links die as soon as Bluetooth starts turning off, often
                    // before Android reports it. Mark them down right away.
                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                        _bluetoothOn.value = false
                        synchronized(connections) { connections.values.toList() }.forEach { it.bluetoothOff() }
                    }
                }
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    // --- lifecycle: connect while the app is on screen ------------------------

    /** Connects to every saved light. Needs the Bluetooth permissions. */
    fun start() {
        active = true
        _bluetoothOn.value = isBluetoothOn()
        connectAll()
        timerWatch?.cancel()
        timerWatch = scope.launch {
            while (true) {
                reflectTimers()
                delay(TIMER_WATCH_MS)
            }
        }
    }

    /** Drops every link, so the lights are free for other apps. */
    fun stop() {
        active = false
        timerWatch?.cancel()
        synchronized(connections) { connections.values.toList() }.forEach { it.disconnect() }
    }

    private fun connectAll() = _lights.value.forEach { connectionFor(it)?.connect() }

    // --- the light list ---------------------------------------------------------

    fun add(address: String, name: String, driver: LightDriver) {
        if (_lights.value.any { it.address == address }) return
        val light = SavedLight(address, name.trim().ifEmpty { driver.displayName }, driver.id)
        _lights.update { it + light }
        persistSoon()
        if (active) connectionFor(light)?.connect()
    }

    fun rename(address: String, name: String) {
        if (name.isBlank()) return
        _lights.update { list -> list.map { if (it.address == address) it.copy(name = name.trim()) else it } }
        persistSoon()
    }

    /**
     * Forgets a light. If we wrote timers to it, they're cleared on the light
     * first (connecting if needed), so a deleted light doesn't keep switching
     * itself. If it can't be reached, its synced record stays: should the light
     * ever be added again, its first sync clears them. Schedules left with no
     * lights are deleted too.
     */
    fun remove(address: String) {
        val light = _lights.value.firstOrNull { it.address == address }
        _lights.update { list -> list.filterNot { it.address == address } }
        persistSoon()
        _schedules.update { list ->
            list.map { it.copy(targets = it.targets - address) }.filter { it.targets.isNotEmpty() }
        }
        scheduleStore.save(_schedules.value)

        val holdsOurTimers = !_syncedTimers.value[address].isNullOrEmpty()
        val driver = light?.driver
        if (light == null || driver == null || !holdsOurTimers) {
            forgetConnection(address)
            forgetSynced(address)
            return
        }
        val connection = connectionFor(light)
        if (connection == null) {
            forgetConnection(address)
            return
        }
        if (active) connection.connect()
        log.info(address, "Clearing this light's timers before forgetting it")
        val done = connection.sendBatch("timers", driver.timers(emptyList(), LocalDateTime.now()), driver.timerGapMs)
        scope.launch {
            val cleared = withTimeoutOrNull(CLEAR_ON_REMOVE_TIMEOUT_MS) { done.await() } == true
            if (cleared) {
                forgetSynced(address)
                log.info(address, "Timers cleared")
            } else {
                log.info(address, "Couldn't reach it to clear its timers. They'll be cleared if you add it again")
            }
            // Re-added meanwhile? Then the light is in use again; keep its link.
            if (_lights.value.none { it.address == address }) forgetConnection(address)
        }
    }

    private fun forgetConnection(address: String) {
        synchronized(connections) { connections.remove(address) }?.release()
        _connectionStates.update { it - address }
    }

    private fun forgetSynced(address: String) {
        _syncedTimers.update { it - address }
        scheduleStore.saveSynced(_syncedTimers.value)
        syncedAt.update { it - address }
        scheduleStore.saveSyncedAt(syncedAt.value)
    }

    // --- schedules ----------------------------------------------------------------

    /** Adds [schedule], or replaces the one with the same id. */
    fun saveSchedule(schedule: Schedule) {
        _schedules.update { list ->
            if (list.any { it.id == schedule.id }) list.map { if (it.id == schedule.id) schedule else it }
            else list + schedule
        }
        schedulesChanged()
    }

    fun deleteSchedule(id: String) {
        _schedules.update { list -> list.filterNot { it.id == id } }
        schedulesChanged()
    }

    /** Undoes a delete. The position matters: earlier schedules get a light's slots first. */
    fun restoreSchedule(schedule: Schedule, index: Int) {
        _schedules.update { list ->
            if (list.any { it.id == schedule.id }) list
            else list.toMutableList().apply { add(index.coerceIn(0, size), schedule) }
        }
        schedulesChanged()
    }

    fun setScheduleEnabled(id: String, enabled: Boolean) {
        _schedules.update { list -> list.map { if (it.id == id) it.copy(enabled = enabled) else it } }
        schedulesChanged()
    }

    /** The timers [address] should hold for [schedules]. */
    fun timerPlan(address: String, schedules: List<Schedule> = _schedules.value): TimerPlan =
        TimerPlan.build(address, _lights.value.firstOrNull { it.address == address }, schedules)

    private fun schedulesChanged() {
        scheduleStore.save(_schedules.value)
        _lights.value.forEach { syncTimers(it) }
    }

    /**
     * Writes the light's timers if they differ from what it last confirmed.
     * Runs again every time the light connects, so offline lights catch up, and
     * after every upload, so a failed one is retried while the link stays up and
     * an edit made meanwhile isn't missed.
     * Lights no schedule ever targeted are left alone, so timers set in the
     * official app survive until the user makes a schedule here. A light that
     * was deleted while still holding our timers keeps its synced record, so
     * if it's added again this clears them.
     */
    private fun syncTimers(light: SavedLight) {
        val driver = light.driver ?: return
        val plan = timerPlan(light.address)
        val confirmed = _syncedTimers.value[light.address]
        if (confirmed == plan.key) return
        if (confirmed == null && plan.timers.isEmpty()) return
        val connection = connectionFor(light) ?: return
        if (connection.state.value != LightConnection.State.READY) return
        val result = synchronized(timerUploads) {
            val running = timerUploads[light.address]
            if (running != null && running.first == plan.key && running.second.isActive) return
            // Until this upload is confirmed the light may hold any mix of old and
            // new timers, so the old record no longer counts.
            _syncedTimers.update { it + (light.address to TIMERS_UNCONFIRMED) }
            scheduleStore.saveSynced(_syncedTimers.value)
            connection.sendBatch("timers", driver.timers(plan.timers, LocalDateTime.now()), driver.timerGapMs)
                .also { timerUploads[light.address] = plan.key to it }
        }
        log.info(light.address, "Saving ${plan.timers.size} timer(s) on the light")
        scope.launch {
            if (result.await()) {
                _syncedTimers.update { it + (light.address to plan.key) }
                scheduleStore.saveSynced(_syncedTimers.value)
                syncedAt.update { it + (light.address to System.currentTimeMillis()) }
                scheduleStore.saveSyncedAt(syncedAt.value)
                log.info(light.address, "Timers saved")
            } else {
                log.info(light.address, "Timer upload interrupted. Retrying soon, or when the light reconnects")
                delay(TIMER_RETRY_MS)
            }
            _lights.value.firstOrNull { it.address == light.address }?.let { syncTimers(it) }
        }
    }

    // --- commands ---------------------------------------------------------------

    fun setPower(addresses: Collection<String>, on: Boolean) =
        command(addresses, "power", { it.copy(power = on, powerChangedAt = System.currentTimeMillis()) }) { it.power(on) }

    /**
     * Shows the power a light's own timers set while the app wasn't looking:
     * if one of its timers went off after the user last switched it here (and
     * after the timers were written), the toggle follows that timer. Nothing
     * is sent to the light.
     */
    private fun reflectTimers() {
        val now = LocalDateTime.now()
        val zone = ZoneId.systemDefault()
        val fromTimers = _lights.value.mapNotNull { light ->
            val plan = timerPlan(light.address)
            if (plan.timers.isEmpty() || _syncedTimers.value[light.address] != plan.key) return@mapNotNull null
            // Timers written before we kept this have no time: count them from the start.
            val sinceMs = maxOf(light.state.powerChangedAt, syncedAt.value[light.address] ?: 0L)
            val since = LocalDateTime.ofInstant(Instant.ofEpochMilli(sinceMs), zone)
            val firing = lastFiring(plan.timers, since, now) ?: return@mapNotNull null
            (light.address to firing.turnOn).takeIf { light.state.power != firing.turnOn }
        }.toMap()
        if (fromTimers.isEmpty()) return
        _lights.update { list ->
            list.map { l -> fromTimers[l.address]?.let { on -> l.copy(state = l.state.copy(power = on)) } ?: l }
        }
        persistSoon()
    }

    fun setColor(addresses: Collection<String>, rgb: Rgb) {
        resumeIfPaused(addresses)
        command(addresses, "mode", { it.copy(color = rgb, effectId = null, modeKnown = true) }) { it.color(rgb) }
    }

    fun setBrightness(addresses: Collection<String>, percent: Int) =
        command(addresses, "brightness", { it.copy(brightness = percent) }) { it.brightness(percent) }

    fun setSpeed(addresses: Collection<String>, percent: Int) =
        command(addresses, "speed", { it.copy(speed = percent) }) { it.speed(percent) }

    /** Effects are per light family, so this targets one light. */
    fun setEffect(address: String, effectId: Int) {
        resumeIfPaused(listOf(address))
        command(listOf(address), "mode", { it.copy(effectId = effectId, modeKnown = true) }) { it.effect(effectId) }
    }

    /** Freezes the running effect, or lets it run on. Does nothing for lights that can't. */
    fun setPaused(address: String, paused: Boolean) {
        val light = _lights.value.firstOrNull { it.address == address } ?: return
        val frame = light.driver?.pause(paused) ?: return
        connectionFor(light)?.send("pause", frame)
        _lights.update { list ->
            list.map { if (it.address == address) it.copy(state = it.state.copy(paused = paused)) else it }
        }
        persistSoon()
    }

    /** Goes out before a new color or effect, so that one isn't frozen too. */
    private fun resumeIfPaused(addresses: Collection<String>) =
        _lights.value.filter { it.address in addresses && it.state.paused }.forEach { setPaused(it.address, false) }

    /**
     * Tells the light how its strip is wired, then goes dark and shows red, green
     * and blue in turn, staying on blue, so the user can see whether this order is
     * right. Exactly three colors on purpose: going back to the old color
     * afterwards looked like a fourth test color. Does nothing for lights we
     * can't set.
     */
    fun setColorOrder(address: String, order: ColorOrder) {
        val light = _lights.value.firstOrNull { it.address == address } ?: return
        val driver = light.driver ?: return
        val orderFrame = driver.colorOrder(order) ?: return
        // Dark first: the light re-colors whatever it shows the moment the order
        // changes, which looked like an extra test color.
        resumeIfPaused(listOf(address))
        val frames = listOf(driver.color(Rgb(0, 0, 0)), orderFrame) + TEST_COLORS.map(driver::color)
        // "mode" key: a color or effect picked meanwhile replaces this test if it
        // hasn't started yet.
        connectionFor(light)?.sendBatch("mode", frames, COLOR_TEST_GAP_MS)
        _lights.update { list ->
            list.map {
                if (it.address != address) it
                else it.copy(
                    colorOrder = order,
                    state = it.state.copy(color = TEST_COLORS.last(), effectId = null, modeKnown = true),
                )
            }
        }
        persistSoon()
    }

    /** Debug console: sends bytes exactly as typed. Never coalesced. */
    fun sendRaw(address: String, bytes: ByteArray) {
        val light = _lights.value.firstOrNull { it.address == address } ?: return
        connectionFor(light)?.send("raw-${rawCounter.incrementAndGet()}", bytes)
    }

    /**
     * Sends a command to each target light. Commands that share a [key]
     * replace each other while queued, so only the latest value goes out.
     * Color and effect share "mode" because the last one picked wins anyway.
     */
    private fun command(
        addresses: Collection<String>,
        key: String,
        updateState: (LightState) -> LightState,
        bytes: (LightDriver) -> ByteArray,
    ) {
        val targets = _lights.value.filter { it.address in addresses }
        targets.forEach { light ->
            val driver = light.driver ?: return@forEach
            connectionFor(light)?.send(key, bytes(driver))
        }
        _lights.update { list -> list.map { if (it.address in addresses) it.copy(state = updateState(it.state)) else it } }
        persistSoon()
    }

    // --- helpers ----------------------------------------------------------------

    private fun connectionFor(light: SavedLight): LightConnection? {
        val driver = light.driver ?: return null
        return synchronized(connections) {
            connections.getOrPut(light.address) {
                LightConnection(context, light.address, driver, scope, log).also { connection ->
                    scope.launch {
                        connection.state.collect { s ->
                            _connectionStates.update { it + (light.address to s) }
                            if (s == LightConnection.State.READY) {
                                _lights.value.firstOrNull { it.address == light.address }?.let { syncTimers(it) }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Saves at most every 400 ms, so slider drags don't hammer storage. */
    private fun persistSoon() {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(400)
            store.save(_lights.value)
        }
    }

    private fun isBluetoothOn(): Boolean =
        context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
}

/** What the wire-order test flashes, in this order. */
private val TEST_COLORS = listOf(Rgb(255, 0, 0), Rgb(0, 255, 0), Rgb(0, 0, 255))
private const val COLOR_TEST_GAP_MS = 1500L

/** How long deleting a light keeps trying to reach it to clear its timers. */
private const val CLEAR_ON_REMOVE_TIMEOUT_MS = 30_000L

/** Stands in for a [TimerPlan.key] while an upload is unconfirmed. Never equals a real key. */
private const val TIMERS_UNCONFIRMED = "?"

/** Wait before retrying a timer upload that failed while the light stayed connected. */
private const val TIMER_RETRY_MS = 3_000L

/** How often the app checks whether a light's own timers changed its power. */
private const val TIMER_WATCH_MS = 20_000L
