package dev.ledcontroller.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectCatalogTest {
    private val drivers = listOf(MelkSymphonyDriver, LedDmxDriver, LedDmx03Driver)

    private fun LightDriver.id(motion: String, direction: Direction?, colors: String) =
        catalog.find(motion, direction, colors)?.effectId

    @Test
    fun `every effect is in the catalog once`() {
        for (d in drivers) {
            assertEquals(d.id, d.effects.map { it.id }, d.catalog.styles.map { it.effectId })
        }
    }

    @Test
    fun `every combination can be picked`() {
        for (d in drivers) {
            val c = d.catalog
            val reachable = c.motions.flatMap { m ->
                val dirs = c.directions(m).ifEmpty { listOf(null) }
                dirs.flatMap { dir -> c.palettes(m, dir).map { c.find(m, dir, it.label)!!.effectId } }
            }
            assertEquals(d.id, d.effects.map { it.id }.sorted(), reachable.sorted())
        }
    }

    @Test
    fun `the picker stays short`() {
        for (d in drivers) {
            val c = d.catalog
            assertTrue("${d.id}: ${c.motions}", c.motions.size <= 18)
            for (m in c.motions) assertTrue("${d.id} $m: ${c.directions(m)}", c.directions(m).size <= 2)
        }
    }

    @Test
    fun `Lotus names`() {
        val d = MelkSymphonyDriver
        assertEquals(0x00, d.id("Auto", null, "All effects"))
        assertEquals(0x02, d.id("Magic", Direction.BACKWARD, "7 colors"))
        assertEquals(0x0A, d.id("Transition", Direction.BACKWARD, "6 colors to red"))
        assertEquals(0x40, d.id("Curtain", Direction.OPEN, "Red"))
        assertEquals(0xBB, d.id("Flush curtain", Direction.CLOSE, "7 colors"))
        assertEquals(0x5A, d.id("Running", Direction.BACKWARD, "Red"))
        assertEquals(0x6D, d.id("Running", Direction.FORWARD, "Blue, purple, cyan, yellow"))
        assertEquals(0x74, d.id("Running", Direction.BACKWARD, "Green on red"))
        assertEquals(0xAA, d.id("Running", Direction.BACKWARD, "Green on red #2"))
        assertEquals(0x82, d.id("Running", Direction.BACKWARD, "7 colors on red"))
        assertEquals(0x90, d.id("Flow", Direction.BACKWARD, "Red on white"))
        assertEquals(0x9B, d.id("Flow", Direction.FORWARD, "White on red"))
        assertEquals(0xC8, d.id("Gradual", null, "Red, yellow"))
        assertEquals(0xD3, d.id("Marquee", null, "White"))
        assertEquals(emptyList<Direction>(), d.catalog.directions("Jump"))
        assertEquals(listOf(Direction.OPEN, Direction.CLOSE), d.catalog.directions("Curtain"))
    }

    @Test
    fun `Lotus name fixes pair up the last running block`() {
        val d = MelkSymphonyDriver
        assertEquals(0xB1, d.id("Running", Direction.FORWARD, "White on yellow"))
        assertEquals(0xB2, d.id("Running", Direction.BACKWARD, "White on yellow"))
        assertEquals(0xB3, d.id("Running", Direction.FORWARD, "Yellow on white"))
        assertEquals(0xB4, d.id("Running", Direction.BACKWARD, "Yellow on white"))
        assertEquals(0xB0, d.id("Running", Direction.BACKWARD, "Yellow on purple"))
    }

    @Test
    fun `LED LAMP names`() {
        val d = LedDmxDriver
        assertEquals(0xFF, d.id("Auto", null, "All effects"))
        assertEquals(0x02, d.id("Dreaming", Direction.BACKWARD, "7 colors"))
        assertEquals(0x06, d.id("Transition", Direction.BACKWARD, "Red, green, blue"))
        assertEquals(0x0A, d.id("Transition", Direction.BACKWARD, "6 colors to red"))
        assertEquals(0x38, d.id("Streaming", Direction.BACKWARD, "Black, white"))
        assertEquals(0x5E, d.id("Curtain", Direction.OPEN, "Red"))
        assertEquals(0x3A, d.id("Curtain", Direction.CLOSE, "7 colors"))
        assertEquals(0x4D, d.id("Hop", null, "Yellow, cyan, purple"))
        assertEquals(0x52, d.id("Gradual", null, "Red, yellow"))
        assertEquals(0x65, d.id("Horse race", null, "Red"))
        assertEquals(0x83, d.id("Running", Direction.FORWARD, "Red on white"))
        assertEquals(0x86, d.id("Running", Direction.BACKWARD, "Green on red"))
        assertEquals(0xBC, d.id("Running", Direction.BACKWARD, "Green on red #2"))
        assertEquals(0x94, d.id("Running", Direction.BACKWARD, "7 colors on red"))
        assertEquals(0xA2, d.id("Flow", Direction.BACKWARD, "Red on white"))
        assertEquals(0xD0, d.id("Curtain swab", Direction.CLOSE, "Red, green, blue"))
        assertEquals(0xC9, d.id("Swab", Direction.FORWARD, "Red, green, blue"))
    }

    @Test
    fun `changing one choice keeps the others when it can`() {
        val c = MelkSymphonyDriver.catalog
        // Water → Race keeps backward and R-G-B.
        assertEquals(0x50, c.closest("Race", Direction.BACKWARD, "Red, green, blue").effectId)
        // Race has no Red: first palette, same direction.
        assertEquals(0x4E, c.closest("Race", Direction.BACKWARD, "Red").effectId)
        // Curtain has no backward: falls to its first direction, Open.
        assertEquals(0x40, c.closest("Curtain", Direction.BACKWARD, "Red").effectId)
        // Jump has no direction at all.
        assertNull(c.closest("Jump", Direction.FORWARD, "7 colors").direction)
    }
}
