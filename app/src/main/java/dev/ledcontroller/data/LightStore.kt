package dev.ledcontroller.data

import android.content.Context
import dev.ledcontroller.protocol.ColorOrder
import dev.ledcontroller.protocol.Drivers
import dev.ledcontroller.protocol.LightDriver
import dev.ledcontroller.protocol.Rgb
import org.json.JSONArray
import org.json.JSONObject

/**
 * What we last told a light to do. The lights never report their state, so
 * this is our best knowledge of it.
 */
data class LightState(
    val power: Boolean = true,
    val color: Rgb = Rgb.WHITE,
    val brightness: Int = 100,
    val speed: Int = 50,
    /** Non-null while the light runs a built-in effect instead of a solid color. */
    val effectId: Int? = null,
    /** The effect is frozen. Always false without an effect. */
    val paused: Boolean = false,
    /** False until we first send a color or effect: what the light shows is unknown until then. */
    val modeKnown: Boolean = false,
    /** When the user last switched it on or off here (epoch ms), 0 if never. */
    val powerChangedAt: Long = 0L,
)

data class SavedLight(
    val address: String,
    val name: String,
    val driverId: String,
    val state: LightState = LightState(),
    /** The wire order we last told the light, or null if we never set it. */
    val colorOrder: ColorOrder? = null,
) {
    val driver: LightDriver? get() = Drivers.byId(driverId)
}

/** Saves the light list as JSON in SharedPreferences. Small and dependency-free. */
class LightStore(context: Context) {
    private val prefs = context.getSharedPreferences("lights", Context.MODE_PRIVATE)

    fun load(): List<SavedLight> {
        val json = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(json)
            (0 until array.length()).map { fromJson(array.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun save(lights: List<SavedLight>) {
        val array = JSONArray()
        lights.forEach { array.put(toJson(it)) }
        prefs.edit().putString(KEY, array.toString()).apply()
    }

    private fun toJson(light: SavedLight) = JSONObject().apply {
        put("address", light.address)
        put("name", light.name)
        put("driver", light.driverId)
        val s = light.state
        put("power", s.power)
        put("r", s.color.r)
        put("g", s.color.g)
        put("b", s.color.b)
        put("brightness", s.brightness)
        put("speed", s.speed)
        put("effect", s.effectId ?: -1)
        put("paused", s.paused)
        put("modeKnown", s.modeKnown)
        put("powerAt", s.powerChangedAt)
        light.colorOrder?.let { put("colorOrder", it.name) }
    }

    private fun fromJson(o: JSONObject): SavedLight {
        val color = Rgb(o.optInt("r", 255), o.optInt("g", 255), o.optInt("b", 255))
        val effectId = o.optInt("effect", -1).takeIf { it >= 0 }
        return SavedLight(
            address = o.getString("address"),
            name = o.getString("name"),
            driverId = o.getString("driver"),
            state = LightState(
                power = o.optBoolean("power", true),
                color = color,
                brightness = o.optInt("brightness", 100),
                speed = o.optInt("speed", 50),
                effectId = effectId,
                paused = effectId != null && o.optBoolean("paused", false),
                // Lights saved before we kept this: anything but the defaults was set by us.
                modeKnown = o.optBoolean("modeKnown", effectId != null || color != Rgb.WHITE),
                powerChangedAt = o.optLong("powerAt", 0L),
            ),
            colorOrder = ColorOrder.entries.firstOrNull { it.name == o.optString("colorOrder") },
        )
    }

    private companion object {
        const val KEY = "lights"
    }
}
