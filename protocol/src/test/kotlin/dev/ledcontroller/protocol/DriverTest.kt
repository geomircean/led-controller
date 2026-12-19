package dev.ledcontroller.protocol

import java.time.DayOfWeek
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private fun hex(bytes: ByteArray) = Hex.format(bytes)

// 2026-12-06 is a Sunday, 2026-12-07 a Monday.
private val SUNDAY_EVENING = LocalDateTime.of(2026, 12, 6, 21, 5, 9)
private val MONDAY_MORNING = LocalDateTime.of(2026, 12, 7, 7, 30, 0)

class MelkSymphonyDriverTest {
    private val d = MelkSymphonyDriver

    @Test fun `power frames match the ones verified on MELK-OA0000C`() {
        assertEquals("7E 00 04 F0 00 01 FF 00 EF", hex(d.power(true)))
        assertEquals("7E 00 04 00 00 00 FF 00 EF", hex(d.power(false)))
    }

    @Test fun `color uses the RGB palette and the app's trailing 10`() {
        assertEquals("7E 07 05 03 FF 00 00 10 EF", hex(d.color(Rgb(255, 0, 0))))
        assertEquals("7E 07 05 03 12 34 56 10 EF", hex(d.color(Rgb(0x12, 0x34, 0x56))))
    }

    @Test fun `brightness is 1 to 100 with the app's length byte 04`() {
        assertEquals("7E 04 01 14 00 FF 02 01 EF", hex(d.brightness(20)))
        assertEquals("7E 04 01 01 00 FF 02 01 EF", hex(d.brightness(0)))
        assertEquals("7E 04 01 64 00 FF 02 01 EF", hex(d.brightness(250)))
    }

    @Test fun `speed is 0 to 100`() {
        assertEquals("7E 07 02 32 FF FF FF 00 EF", hex(d.speed(50)))
        assertEquals("7E 07 02 00 FF FF FF 00 EF", hex(d.speed(-5)))
    }

    @Test fun `effects use the symphony marker 06`() {
        assertEquals("7E 07 03 39 06 FF FF 00 EF", hex(d.effect(0x39)))
        assertThrows(IllegalArgumentException::class.java) { d.effect(0xE0) }
    }

    @Test fun `color order sends each channel as R=1 G=2 B=3`() {
        assertEquals("7E 07 81 01 02 03 FF 00 EF", hex(d.colorOrder(ColorOrder.RGB)))
        assertEquals("7E 07 81 01 03 02 FF 00 EF", hex(d.colorOrder(ColorOrder.RBG)))
        assertEquals("7E 07 81 02 01 03 FF 00 EF", hex(d.colorOrder(ColorOrder.GRB)))
        assertEquals("7E 07 81 03 02 01 FF 00 EF", hex(d.colorOrder(ColorOrder.BGR)))
    }

    @Test fun `pause is 01 and resume 00, as seen on MELK-OA10`() {
        assertEquals("7E 07 80 01 FF FF FF 00 EF", Hex.format(MelkSymphonyDriver.pause(true)))
        assertEquals("7E 07 80 00 FF FF FF 00 EF", Hex.format(MelkSymphonyDriver.pause(false)))
    }

    @Test fun `clock sync counts Sunday as 0`() {
        assertEquals("7E 06 83 15 05 09 00 00 EF", hex(d.clockSync(SUNDAY_EVENING)))
        assertEquals("7E 06 83 07 1E 00 01 00 EF", hex(d.clockSync(MONDAY_MORNING)))
        assertEquals(listOf(hex(d.clockSync(SUNDAY_EVENING))), d.onConnect(SUNDAY_EVENING).map(::hex))
    }

    @Test fun `effect list covers 00 to D4 exactly once`() {
        val ids = d.effects.map { it.id }
        assertEquals((0x00..0xD4).toList(), ids.sorted())
        assertEquals("Auto Play", d.effects.first { it.id == 0x00 }.name)
    }
}

class LedDmxDriverTest {
    private val d = LedDmxDriver

    @Test fun `color order is not offered yet`() {
        assertNull(d.colorOrder(ColorOrder.GRB))
    }

    @Test fun `power frames match the ones verified on LEDDMX-010166`() {
        assertEquals("7B FF 04 01 FF FF FF FF BF", hex(d.power(true)))
        assertEquals("7B FF 04 00 FF FF FF FF BF", hex(d.power(false)))
    }

    @Test fun `curtain effect matches the frame verified on LEDDMX-010166`() {
        assertEquals("7B FF 03 39 FF FF FF FF BF", hex(d.effect(0x39)))
        assertEquals("7B FF 03 FF FF FF FF FF BF", hex(d.effect(0xFF)))
        assertThrows(IllegalArgumentException::class.java) { d.effect(0xD3) }
    }

    @Test fun `color is R G B`() {
        assertEquals("7B FF 07 FF 00 00 00 FF BF", hex(d.color(Rgb(255, 0, 0))))
        assertEquals("7B FF 07 00 00 FF 00 FF BF", hex(d.color(Rgb(0, 0, 255))))
    }

    @Test fun `brightness sends the 0-32 level and the 1-100 percent`() {
        assertEquals("7B FF 01 10 32 00 FF FF BF", hex(d.brightness(50)))
        assertEquals("7B FF 01 20 64 00 FF FF BF", hex(d.brightness(100)))
        assertEquals("7B FF 01 00 01 00 FF FF BF", hex(d.brightness(0)))
    }

    @Test fun `speed is 0 to 100`() {
        assertEquals("7B FF 02 4B FF 00 FF FF BF", hex(d.speed(75)))
    }

    @Test fun `pause sends 01 and resume 00, as seen on -03`() {
        listOf(LedDmxDriver, LedDmx03Driver).forEach { driver ->
            assertEquals("7B FF 06 01 FF FF FF FF BF", Hex.format(driver.pause(true)!!))
            assertEquals("7B FF 06 00 FF FF FF FF BF", Hex.format(driver.pause(false)!!))
        }
    }

    @Test fun `handshake packs weekday and hour into one byte with Monday as 1`() {
        // Sunday = 7: (7 << 5) | 21 = 0xF5
        assertEquals("2A 02 A1 23 45 67 F5 05 AF", hex(d.handshake(SUNDAY_EVENING)))
        // Monday = 1: (1 << 5) | 7 = 0x27
        assertEquals("2A 02 A1 23 45 67 27 1E AF", hex(d.handshake(MONDAY_MORNING)))
    }

    @Test fun `effect list has auto plus 01 to D2`() {
        val ids = d.effects.map { it.id }
        assertEquals(listOf(0xFF) + (0x01..0xD2).toList(), listOf(ids.first()) + ids.drop(1).sorted())
        assertEquals(211, ids.toSet().size)
    }
}

class LedDmx03DriverTest {
    private val d = LedDmx03Driver

    @Test fun `power uses LED LAMP's 7B 04 04 frame`() {
        assertEquals("7B 04 04 01 FF FF FF FF BF", hex(d.power(true)))
        assertEquals("7B 04 04 00 FF FF FF FF BF", hex(d.power(false)))
    }

    @Test fun `everything else matches LEDDMX-01`() {
        val now = LocalDateTime.of(2026, 12, 17, 13, 30)
        assertEquals(hex(LedDmxDriver.color(Rgb(1, 2, 3))), hex(d.color(Rgb(1, 2, 3))))
        assertEquals(hex(LedDmxDriver.brightness(40)), hex(d.brightness(40)))
        assertEquals(hex(LedDmxDriver.speed(40)), hex(d.speed(40)))
        assertEquals(hex(LedDmxDriver.effect(0x49)), hex(d.effect(0x49)))
        assertEquals(LedDmxDriver.onConnect(now).map(::hex), d.onConnect(now).map(::hex))
        assertEquals("leddmx-03", d.id)
    }

    @Test fun `effects come from the -03 list`() {
        assertEquals(211, d.effects.size)
        assertEquals("Forward Flutter BU/YE/CN", d.effects.first { it.id == 0x49 }.name)
        assertEquals("Forward Flutter YE/CN/VT", LedDmxDriver.effects.first { it.id == 0x49 }.name)
        assertThrows(IllegalArgumentException::class.java) { d.effect(0xE0) }
        d.effects.forEach { d.effect(it.id) } // every -03 effect can be sent
    }

    @Test fun `timers are -01's`() {
        val now = LocalDateTime.of(2026, 12, 17, 13, 30)
        val t = listOf(Timer(turnOn = false, hour = 13, minute = 55, days = DayOfWeek.values().toSet()))
        assertEquals(LedDmxDriver.timerCapacity, d.timerCapacity)
        assertEquals(LedDmxDriver.timers(t, now).map(::hex), d.timers(t, now).map(::hex))
    }
}

class DriversTest {
    @Test fun `picks drivers by advertised name`() {
        assertSame(MelkSymphonyDriver, Drivers.forAdvertisedName("MELK-OA0000C"))
        assertSame(LedDmxDriver, Drivers.forAdvertisedName("LEDDMX-010166"))
        assertSame(LedDmx03Driver, Drivers.forAdvertisedName("leddmx-03-1234"))
        assertSame(LedDmxDriver, Drivers.forAdvertisedName("LEDDMX-01-1234"))
        assertNull(Drivers.forAdvertisedName("LEDDMX-02-1234"))
        assertNull(Drivers.forAdvertisedName("ELK-BLEDOM"))
        assertNull(Drivers.forAdvertisedName(null))
    }

    @Test fun `pause is confirmed on Lotus and LEDDMX-03, not -01`() {
        assertEquals(listOf(MelkSymphonyDriver, LedDmx03Driver), Drivers.all.filter { it.pauseConfirmed })
    }

    @Test fun `ids round-trip`() {
        Drivers.all.forEach { assertSame(it, Drivers.byId(it.id)) }
    }

    @Test fun `every driver has full 128-bit UUIDs`() {
        Drivers.all.forEach {
            assertTrue(it.serviceUuid, it.serviceUuid.matches(Regex("0000[0-9a-f]{4}-0000-1000-8000-00805f9b34fb")))
        }
    }
}

class HexTest {
    @Test fun `parses common spellings`() {
        val expected = "7B FF 04 01"
        listOf("7BFF0401", "7b ff 04 01", "7B-FF-04-01", "0x7B 0xFF 0x04 0x01", "7B:FF:04:01")
            .forEach { assertEquals(it, expected, Hex.format(Hex.parse(it))) }
    }

    @Test fun `rejects bad input with a readable message`() {
        assertEquals("Hex needs an even number of digits",
            assertThrows(IllegalArgumentException::class.java) { Hex.parse("7BF") }.message)
        assertEquals("Only 0-9 and A-F are allowed",
            assertThrows(IllegalArgumentException::class.java) { Hex.parse("7G") }.message)
        assertEquals("Enter some hex bytes",
            assertThrows(IllegalArgumentException::class.java) { Hex.parse("  ") }.message)
    }

    @Test fun `splits frames on semicolons and new lines`() {
        val frames = Hex.parseFrames("7E 32 06 00; 7E33FF\n\n7E 34 ;")
        assertEquals(listOf("7E 32 06 00", "7E 33 FF", "7E 34"), frames.map(Hex::format))
    }

    @Test fun `names the bad frame`() {
        assertEquals("Frame 2: Hex needs an even number of digits",
            assertThrows(IllegalArgumentException::class.java) { Hex.parseFrames("7E 32; 7E3") }.message)
        assertEquals("Hex needs an even number of digits",
            assertThrows(IllegalArgumentException::class.java) { Hex.parseFrames("7E3") }.message)
        assertEquals("Enter some hex bytes",
            assertThrows(IllegalArgumentException::class.java) { Hex.parseFrames(" ; ") }.message)
    }
}

private val WEEKDAYS = setOf(
    java.time.DayOfWeek.MONDAY, java.time.DayOfWeek.TUESDAY, java.time.DayOfWeek.WEDNESDAY,
    java.time.DayOfWeek.THURSDAY, java.time.DayOfWeek.FRIDAY,
)
private val EVERY_DAY = java.time.DayOfWeek.entries.toSet()
private val ON_0730_WEEKDAYS = Timer(turnOn = true, hour = 7, minute = 30, days = WEEKDAYS)
private val OFF_2300_DAILY = Timer(turnOn = false, hour = 23, minute = 0, days = EVERY_DAY)

class TimerTest {
    private val everyDay = DayOfWeek.values().toSet()
    private val on1410 = Timer(turnOn = true, hour = 14, minute = 10, days = everyDay)
    private val off1415 = Timer(turnOn = false, hour = 14, minute = 15, days = everyDay)
    private fun at(day: Int, h: Int, m: Int) = LocalDateTime.of(2026, 12, day, h, m) // Dec 17 2026 is a Thursday

    @Test fun `last firing picks the latest timer in the window`() {
        val timers = listOf(on1410, off1415)
        assertEquals(Firing(at(17, 14, 10), true), lastFiring(timers, at(17, 14, 0), at(17, 14, 12)))
        assertEquals(Firing(at(17, 14, 15), false), lastFiring(timers, at(17, 14, 0), at(17, 14, 15)))
        // Yesterday's off counts if nothing happened since.
        assertEquals(Firing(at(16, 14, 15), false), lastFiring(timers, at(16, 9, 0), at(17, 9, 0)))
    }

    @Test fun `nothing fired after a manual change`() {
        assertNull(lastFiring(listOf(on1410, off1415), at(17, 14, 16), at(17, 18, 0)))
        assertNull(lastFiring(emptyList(), at(10, 0, 0), at(17, 18, 0)))
    }

    @Test fun `last firing respects weekdays`() {
        val mondays = Timer(turnOn = true, hour = 7, minute = 0, days = setOf(DayOfWeek.MONDAY))
        // Thursday Dec 17: the last Monday was Dec 14.
        assertEquals(Firing(at(14, 7, 0), true), lastFiring(listOf(mondays), at(1, 0, 0), at(17, 12, 0)))
    }

    @Test fun `off wins when on and off share a minute`() {
        val sameOn = on1410
        val sameOff = Timer(turnOn = false, hour = 14, minute = 10, days = everyDay)
        assertEquals(false, lastFiring(listOf(sameOn, sameOff), at(17, 14, 0), at(17, 14, 30))?.turnOn)
    }

    @Test fun `Lotus syncs the clock, then writes both slots with a Monday-first mask`() {
        val frames = MelkSymphonyDriver.timers(listOf(ON_0730_WEEKDAYS, OFF_2300_DAILY), SUNDAY_EVENING)
        assertEquals(
            listOf(
                "7E 06 83 15 05 09 00 00 EF", // clock, Sunday = 0
                "7E 07 82 07 1E 00 00 9F EF", // ON 07:30, enabled + Mon..Fri
                "7E 07 82 17 00 00 01 FF EF", // OFF 23:00, enabled + every day
            ),
            frames.map(::hex),
        )
    }

    @Test fun `Lotus disables slots it doesn't use`() {
        val frames = MelkSymphonyDriver.timers(listOf(OFF_2300_DAILY), SUNDAY_EVENING)
        assertEquals("7E 07 82 00 00 00 00 00 EF", hex(frames[1]))
        assertEquals("7E 07 82 17 00 00 01 FF EF", hex(frames[2]))
        val none = MelkSymphonyDriver.timers(emptyList(), SUNDAY_EVENING)
        assertEquals(listOf("7E 07 82 00 00 00 00 00 EF", "7E 07 82 00 00 00 01 00 EF"), none.drop(1).map(::hex))
    }

    @Test fun `Lotus refuses a second ON timer`() {
        assertThrows(IllegalArgumentException::class.java) {
            MelkSymphonyDriver.timers(listOf(ON_0730_WEEKDAYS, ON_0730_WEEKDAYS), SUNDAY_EVENING)
        }
    }

    @Test fun `LEDDMX writes one slot per timer, Sunday-first mask, then commits`() {
        val frames = LedDmxDriver.timers(listOf(ON_0730_WEEKDAYS, OFF_2300_DAILY), SUNDAY_EVENING)
        assertEquals(
            listOf(
                "8B 70 FE 3E 07 1E 15 05 BF", // today=7 (Sunday) slot 0, on, Mon..Fri, 07:30, now 21:05
                "8B 71 00 7F 17 00 15 05 BF", // slot 1, off, every day, 23:00
                "7B 04 10 07 02 FF 15 05 BF", // commit: today, 2 timers, now
            ),
            frames.map(::hex),
        )
    }

    @Test fun `LEDDMX clears everything when there are no timers`() {
        assertEquals(listOf("8B FF FF FF FF FF FF FF BF"), LedDmxDriver.timers(emptyList(), MONDAY_MORNING).map(::hex))
    }

    @Test fun `capacity keeps timers in order and reports the ones that don't fit`() {
        val second = ON_0730_WEEKDAYS.copy(hour = 8)
        val (kept, dropped) = MelkSymphonyDriver.timerCapacity.fit(listOf(ON_0730_WEEKDAYS, second, OFF_2300_DAILY))
        assertEquals(listOf(ON_0730_WEEKDAYS, OFF_2300_DAILY), kept)
        assertEquals(setOf(1), dropped)
        val many = List(17) { ON_0730_WEEKDAYS.copy(minute = it) }
        assertEquals(setOf(16), LedDmxDriver.timerCapacity.fit(many).second)
    }

    @Test fun `a timer needs a day`() {
        assertThrows(IllegalArgumentException::class.java) { Timer(true, 7, 0, emptySet()) }
    }
}
