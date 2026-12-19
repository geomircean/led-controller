package dev.ledcontroller.protocol

import java.time.DayOfWeek
import java.time.LocalDateTime

/**
 * Lotus Lamp X "symphony" (addressable) strips, advertised as `MELK-O…`.
 * Our light: `MELK-OA0000C`.
 *
 * Frame: `7E LL CC p3 p4 p5 p6 p7 EF` on FFF3, write without response.
 * No handshake or encryption. Source: decompiled Lotus Lamp X 5.22.07
 * (BlePackagingDevice), plus power frames verified on our light.
 */
object MelkSymphonyDriver : LightDriver {
    override val id = "melk-symphony"
    override val displayName = "Lotus Lamp"
    override val serviceUuid = uuid16(0xFFF0)
    override val writeUuid = uuid16(0xFFF3)
    override val notifyUuid = uuid16(0xFFF4)
    override val minWriteGapMs = 100L
    override val effects: List<Effect> get() = MelkEffects.all
    override val catalog: EffectCatalog by lazy { EffectCatalog.parse(effects, MelkNames.fixes, MelkNames::parse) }

    override fun onConnect(now: LocalDateTime) = listOf(clockSync(now))

    /** `7E 06 83 HH MM SS DW 00 EF`, with DW counting Sunday as 0. */
    fun clockSync(now: LocalDateTime): ByteArray =
        frame(0x7E, 0x06, 0x83, now.hour, now.minute, now.second, now.dayOfWeek.value % 7, 0x00, 0xEF)

    // These two are the frames we verified by hand on MELK-OA0000C. The app itself
    // sends `7E 07 04 FF 00 01 02 01 EF` / `7E 07 04 00 00 00 02 01 EF`.
    override fun power(on: Boolean) =
        if (on) frame(0x7E, 0x00, 0x04, 0xF0, 0x00, 0x01, 0xFF, 0x00, 0xEF)
        else frame(0x7E, 0x00, 0x04, 0x00, 0x00, 0x00, 0xFF, 0x00, 0xEF)

    /** `03` selects the RGB palette; the app always sends `10` in the last slot. */
    override fun color(rgb: Rgb) = frame(0x7E, 0x07, 0x05, 0x03, rgb.r, rgb.g, rgb.b, 0x10, 0xEF)

    override fun brightness(percent: Int) =
        frame(0x7E, 0x04, 0x01, percent.coerceIn(1, 100), 0x00, 0xFF, 0x02, 0x01, 0xEF)

    override fun speed(percent: Int) =
        frame(0x7E, 0x07, 0x02, percent.coerceIn(0, 100), 0xFF, 0xFF, 0xFF, 0x00, 0xEF)

    /** `06` marks a symphony (addressable) effect. */
    override fun effect(effectId: Int): ByteArray {
        require(effects.any { it.id == effectId }) { "unknown effect 0x%02X".format(effectId) }
        return frame(0x7E, 0x07, 0x03, effectId, 0x06, 0xFF, 0xFF, 0x00, 0xEF)
    }

    /**
     * The app names command `80` STOP_PLAY but never sends it, so this layout is
     * its mic on/off frame's. `01` froze the effect and `00` ran it on, on
     * MELK-OA10 and MELK-OA0000C, 2026-12-19.
     */
    override fun pause(paused: Boolean) =
        frame(0x7E, 0x07, 0x80, if (paused) 0x01 else 0x00, 0xFF, 0xFF, 0xFF, 0x00, 0xEF)

    override val pauseConfirmed get() = true

    /**
     * `7E 07 81 a b c FF 00 EF`, the app's "line sequence" (BPD `lineOrder`, command
     * SEQ = 0x81). Byte k names the color that wire k gets, and each frame sets
     * the order outright. Verified on MELK-OA10 with all six orders; that light
     * needs BGR. See docs/protocols.md.
     */
    override fun colorOrder(order: ColorOrder): ByteArray {
        val (a, b, c) = order.channels
        return frame(0x7E, 0x07, 0x81, a, b, c, 0xFF, 0x00, 0xEF)
    }

    override val timerCapacity = TimerCapacity(maxOn = 1, maxOff = 1, maxTotal = 2)
    override val timerGapMs = 600L

    /**
     * Clock sync, then both slots: `7E 07 82 HH MM 00 TT WK EF`, TT `00` = ON
     * slot, `01` = OFF slot. WK bit 0 = Monday … bit 6 = Sunday, bit 7 =
     * enabled. An unused slot is written disabled so an old time can't fire.
     */
    override fun timers(timers: List<Timer>, now: LocalDateTime): List<ByteArray> {
        require(timerCapacity.fit(timers).second.isEmpty()) { "too many timers for this light: $timers" }
        fun slot(turnOn: Boolean): ByteArray {
            val type = if (turnOn) 0x00 else 0x01
            val t = timers.firstOrNull { it.turnOn == turnOn }
                ?: return frame(0x7E, 0x07, 0x82, 0x00, 0x00, 0x00, type, 0x00, 0xEF)
            return frame(0x7E, 0x07, 0x82, t.hour, t.minute, 0x00, type, 0x80 or mondayFirstMask(t.days), 0xEF)
        }
        return listOf(clockSync(now), slot(turnOn = true), slot(turnOn = false))
    }

    private fun mondayFirstMask(days: Set<DayOfWeek>) = days.fold(0) { m, d -> m or (1 shl (d.value - 1)) }
}
