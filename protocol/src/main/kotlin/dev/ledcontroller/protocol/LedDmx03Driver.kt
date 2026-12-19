package dev.ledcontroller.protocol

/**
 * LED LAMP's `LEDDMX-03-…` controllers. Same frames as [LedDmxDriver] except:
 *
 * - Power is `7B 04 04 01/00 FF FF FF FF BF`, the frame LED LAMP sends to every
 *   LEDDMX model. Our `7B FF 04 01 …` made `LEDDMX-03-BFA8` blink red instead of
 *   turning on (off still worked). Verified 2026-12-17.
 * - Effects use LED LAMP's `dmx03_model` list, which names IDs from `49` on
 *   differently.
 *
 * Timers are -01's. LED LAMP's -03 timer screen sends the same `8B …` frame
 * per timer but never the `7B 04 10 …` commit we send after them. With our
 * frames an ON timer fired on `LEDDMX-03-BFA8` on 2026-12-17.
 */
object LedDmx03Driver : LightDriver by LedDmxDriver {
    override val id = "leddmx-03"

    override fun power(on: Boolean) =
        frame(0x7B, 0x04, 0x04, if (on) 0x01 else 0x00, 0xFF, 0xFF, 0xFF, 0xFF, 0xBF)

    /** LED LAMP hides its play/stop button for -03, but the light obeys it. */
    override val pauseConfirmed get() = true

    override val effects: List<Effect> get() = LedDmx03Effects.all
    override val catalog: EffectCatalog by lazy { EffectCatalog.parse(effects, LedDmxNames.fixes03, LedDmxNames::parse) }

    override fun effect(effectId: Int): ByteArray {
        require(effects.any { it.id == effectId }) { "unknown effect 0x%02X".format(effectId) }
        return LedDmxDriver.effect(effectId)
    }
}
