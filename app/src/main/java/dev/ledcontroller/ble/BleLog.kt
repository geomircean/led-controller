package dev.ledcontroller.ble

import dev.ledcontroller.protocol.Hex
import java.time.LocalTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** In-memory log of Bluetooth traffic, shown in the debug console. */
class BleLog(private val capacity: Int = 300) {
    enum class Kind { SENT, RECEIVED, INFO, ERROR }

    data class Entry(val time: LocalTime, val address: String, val kind: Kind, val text: String)

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries

    fun info(address: String, text: String) = add(address, Kind.INFO, text)
    fun error(address: String, text: String) = add(address, Kind.ERROR, text)
    fun sent(address: String, bytes: ByteArray) = add(address, Kind.SENT, Hex.format(bytes))
    fun received(address: String, bytes: ByteArray) = add(address, Kind.RECEIVED, Hex.format(bytes))

    fun clear() = _entries.update { emptyList() }

    private fun add(address: String, kind: Kind, text: String) {
        val entry = Entry(LocalTime.now(), address, kind, text)
        _entries.update { (it + entry).takeLast(capacity) }
    }
}
