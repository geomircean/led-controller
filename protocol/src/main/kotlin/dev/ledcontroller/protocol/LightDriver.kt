package dev.ledcontroller.protocol

import java.time.LocalDateTime

/** A color with 0..255 channels. */
data class Rgb(val r: Int, val g: Int, val b: Int) {
    init {
        require(r in 0..255 && g in 0..255 && b in 0..255) { "RGB channels must be 0..255: $this" }
    }

    companion object {
        val WHITE = Rgb(255, 255, 255)
    }
}

/**
 * The order a strip's chips expect red, green and blue in. A strip wired RBG
 * shows blue when sent green until its controller is told so.
 */
enum class ColorOrder {
    RGB, RBG, GRB, GBR, BRG, BGR;

    /** Each letter as a channel number, R = 1, G = 2, B = 3, the way the Lotus app sends it. */
    val channels: List<Int> get() = name.map { "RGB".indexOf(it) + 1 }
}

/** An effect built into the light's firmware. [id] is the byte the light expects. */
data class Effect(val id: Int, val name: String, val family: String)

/**
 * Turns user intents into the exact bytes one family of lights understands.
 *
 * Implementations are pure: no Bluetooth, no clocks, no state. That keeps them
 * testable against bytes captured from, or verified on, the real lights.
 * See docs/protocols.md for where every frame comes from.
 */
interface LightDriver {
    /** Stable identifier, stored with each saved light. */
    val id: String

    /** Short human name for the light family. */
    val displayName: String

    val serviceUuid: String
    val writeUuid: String

    /** Characteristic to subscribe to, or null if the light never notifies. */
    val notifyUuid: String?

    /** The light drops writes that arrive faster than this. */
    val minWriteGapMs: Long

    /** Built-in effects, in the order the official app lists them. */
    val effects: List<Effect>

    /** [effects] grouped by motion, direction and colors for the picker. */
    val catalog: EffectCatalog

    /** Frames to send right after connecting (handshake, clock sync). */
    fun onConnect(now: LocalDateTime): List<ByteArray>

    fun power(on: Boolean): ByteArray

    fun color(rgb: Rgb): ByteArray

    /** [percent] is clamped to 1..100: 0 would look like "off" but isn't. */
    fun brightness(percent: Int): ByteArray

    /** [percent] is clamped to 0..100. */
    fun speed(percent: Int): ByteArray

    fun effect(effectId: Int): ByteArray

    /** Freezes the running effect, or lets it run on. Null when we know no command for it. */
    fun pause(paused: Boolean): ByteArray? = null

    /**
     * True once [pause] was seen working on a light of this family. Until then
     * only the debug console offers it.
     */
    val pauseConfirmed: Boolean get() = false

    /**
     * Tells the light how its strip is wired. The light remembers it, so this
     * only needs sending once. Null when we can't set it for this light.
     */
    fun colorOrder(order: ColorOrder): ByteArray? = null

    /** How many on/off timers the light can store. */
    val timerCapacity: TimerCapacity

    /** Gap the official app leaves between timer frames. */
    val timerGapMs: Long

    /**
     * Frames that replace every timer on the light with [timers], which must
     * already fit [timerCapacity]. An empty list clears them all. [now] is
     * included because the light needs today's date and time to place them.
     */
    fun timers(timers: List<Timer>, now: LocalDateTime): List<ByteArray>
}

internal fun uuid16(short: Int): String = "0000%04x-0000-1000-8000-00805f9b34fb".format(short)

internal fun frame(vararg bytes: Int): ByteArray {
    require(bytes.all { it in 0..255 }) { "frame bytes must be 0..255: ${bytes.toList()}" }
    return ByteArray(bytes.size) { bytes[it].toByte() }
}
