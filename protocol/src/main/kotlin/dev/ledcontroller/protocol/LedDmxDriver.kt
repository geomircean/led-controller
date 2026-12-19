package dev.ledcontroller.protocol

import java.time.DayOfWeek
import java.time.LocalDateTime

/**
 * LED LAMP's addressable "LEDDMX" controllers, model 01 (also 00 and 03 for
 * everything used here). Our light: `LEDDMX-010166`.
 *
 * Frame: `7B FF CC … BF` on FFE1, write without response.
 * Source: decompiled LED LAMP 4.3.7 (NetConnectBle), plus power and effect
 * frames verified on our light.
 */
object LedDmxDriver : LightDriver {
    override val id = "leddmx-01"
    override val displayName = "LED LAMP"
    override val serviceUuid = uuid16(0xFFE0)
    override val writeUuid = uuid16(0xFFE1)
    override val notifyUuid = uuid16(0xFFE1)
    override val minWriteGapMs = 100L
    override val effects: List<Effect> get() = LedDmxEffects.all
    override val catalog: EffectCatalog by lazy { EffectCatalog.parse(effects, LedDmxNames.fixes, LedDmxNames::parse) }

    /** The light worked without this, but it also sets the clock the timers use. */
    override fun onConnect(now: LocalDateTime) = listOf(handshake(now))

    /**
     * `2A 02 A1 23 45 67 WH MM AF`: the default password `A1 23 45 67`, then
     * `WH = (weekday << 5) | hour` with Monday = 1 … Sunday = 7, then minutes.
     */
    fun handshake(now: LocalDateTime): ByteArray =
        frame(0x2A, 0x02, 0xA1, 0x23, 0x45, 0x67, (now.dayOfWeek.value shl 5) or now.hour, now.minute, 0xAF)

    override fun power(on: Boolean) =
        frame(0x7B, 0xFF, 0x04, if (on) 0x01 else 0x00, 0xFF, 0xFF, 0xFF, 0xFF, 0xBF)

    override fun color(rgb: Rgb) = frame(0x7B, 0xFF, 0x07, rgb.r, rgb.g, rgb.b, 0x00, 0xFF, 0xBF)

    /** Sends the level twice: as 1..100 and scaled to 0..32. */
    override fun brightness(percent: Int): ByteArray {
        val level = percent.coerceIn(1, 100)
        return frame(0x7B, 0xFF, 0x01, level * 32 / 100, level, 0x00, 0xFF, 0xFF, 0xBF)
    }

    override fun speed(percent: Int) =
        frame(0x7B, 0xFF, 0x02, percent.coerceIn(0, 100), 0xFF, 0x00, 0xFF, 0xFF, 0xBF)

    override fun effect(effectId: Int): ByteArray {
        require(effects.any { it.id == effectId }) { "unknown effect 0x%02X".format(effectId) }
        return frame(0x7B, 0xFF, 0x03, effectId, 0xFF, 0xFF, 0xFF, 0xFF, 0xBF)
    }

    /**
     * LED LAMP's play/stop button (`pauseSPI`): `01` stops, `00` runs, as seen on
     * `LEDDMX-03-BFA8` on 2026-12-19. Untested on -01.
     */
    override fun pause(paused: Boolean) =
        frame(0x7B, 0xFF, 0x06, if (paused) 0x01 else 0x00, 0xFF, 0xFF, 0xFF, 0xFF, 0xBF)

    override val timerCapacity = TimerCapacity(maxOn = 16, maxOff = 16, maxTotal = 16)
    override val timerGapMs = 300L

    /**
     * One `8B PX MD WK TH TM CH CM BF` per timer, then the commit
     * `7B 04 10 DW NN FF HH MM BF`. PX = (today << 4) | slot, with Monday = 1
     * … Sunday = 7. MD `FE` = on, `00` = off. WK: Sunday `01` … Saturday `40`.
     * CH:CM and HH:MM are the current time. No timers: `8B FF … BF` clears all.
     * This is the order and content LED LAMP's TimeActivity sends.
     */
    override fun timers(timers: List<Timer>, now: LocalDateTime): List<ByteArray> {
        require(timerCapacity.fit(timers).second.isEmpty()) { "too many timers for this light: $timers" }
        if (timers.isEmpty()) return listOf(frame(0x8B, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xBF))
        val today = now.dayOfWeek.value
        val slots = timers.mapIndexed { i, t ->
            frame(
                0x8B, (today shl 4) or i, if (t.turnOn) 0xFE else 0x00, sundayFirstMask(t.days),
                t.hour, t.minute, now.hour, now.minute, 0xBF,
            )
        }
        val commit = frame(0x7B, 0x04, 0x10, today, timers.size, 0xFF, now.hour, now.minute, 0xBF)
        return slots + commit
    }

    private fun sundayFirstMask(days: Set<DayOfWeek>) = days.fold(0) { m, d -> m or (1 shl (d.value % 7)) }
}
