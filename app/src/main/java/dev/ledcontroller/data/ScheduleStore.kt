package dev.ledcontroller.data

import android.content.Context
import dev.ledcontroller.protocol.Timer
import java.time.DayOfWeek
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Turn these lights on (or off) at HH:MM on these days." Each target light
 * stores it as one of its own timers, so it fires with the phone away.
 */
data class Schedule(
    val id: String = UUID.randomUUID().toString(),
    val enabled: Boolean = true,
    val turnOn: Boolean = true,
    val hour: Int = 7,
    val minute: Int = 0,
    val days: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
    /** Light addresses. */
    val targets: List<String> = emptyList(),
) {
    fun toTimer() = Timer(turnOn, hour, minute, days)
}

/** Schedules, plus which timers each light was last confirmed to hold. */
class ScheduleStore(context: Context) {
    private val prefs = context.getSharedPreferences("schedules", Context.MODE_PRIVATE)

    fun load(): List<Schedule> {
        val json = prefs.getString(KEY_SCHEDULES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(json)
            (0 until array.length()).map { fromJson(array.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun save(schedules: List<Schedule>) {
        val array = JSONArray()
        schedules.forEach { array.put(toJson(it)) }
        prefs.edit().putString(KEY_SCHEDULES, array.toString()).apply()
    }

    /** Light address → [TimerPlan.key] of the timers written to it last. */
    fun loadSynced(): Map<String, String> {
        val json = prefs.getString(KEY_SYNCED, null) ?: return emptyMap()
        return runCatching {
            val o = JSONObject(json)
            o.keys().asSequence().associateWith { o.getString(it) }
        }.getOrDefault(emptyMap())
    }

    fun saveSynced(synced: Map<String, String>) {
        prefs.edit().putString(KEY_SYNCED, JSONObject(synced).toString()).apply()
    }

    /** Light address → when its timers were last written (epoch ms). */
    fun loadSyncedAt(): Map<String, Long> {
        val json = prefs.getString(KEY_SYNCED_AT, null) ?: return emptyMap()
        return runCatching {
            val o = JSONObject(json)
            o.keys().asSequence().associateWith { o.getLong(it) }
        }.getOrDefault(emptyMap())
    }

    fun saveSyncedAt(syncedAt: Map<String, Long>) {
        prefs.edit().putString(KEY_SYNCED_AT, JSONObject(syncedAt).toString()).apply()
    }

    private fun toJson(s: Schedule) = JSONObject().apply {
        put("id", s.id)
        put("enabled", s.enabled)
        put("on", s.turnOn)
        put("hour", s.hour)
        put("minute", s.minute)
        put("days", JSONArray(s.days.map { it.value }.sorted()))
        put("targets", JSONArray(s.targets))
    }

    private fun fromJson(o: JSONObject): Schedule {
        val days = o.getJSONArray("days")
        val targets = o.getJSONArray("targets")
        return Schedule(
            id = o.getString("id"),
            enabled = o.optBoolean("enabled", true),
            turnOn = o.optBoolean("on", true),
            hour = o.getInt("hour"),
            minute = o.getInt("minute"),
            days = (0 until days.length()).map { DayOfWeek.of(days.getInt(it)) }.toSet(),
            targets = (0 until targets.length()).map { targets.getString(it) },
        )
    }

    private companion object {
        const val KEY_SCHEDULES = "schedules"
        const val KEY_SYNCED = "synced"
        const val KEY_SYNCED_AT = "synced_at"
    }
}

/**
 * What one light should hold: [timers] in slot order, the schedules that
 * didn't fit, and a [key] that changes whenever the timers do.
 */
data class TimerPlan(val timers: List<Timer>, val overflow: Set<String>, val key: String) {
    companion object {
        /** Enabled schedules aimed at [address], fitted to the light's slots in list order. */
        fun build(address: String, light: SavedLight?, schedules: List<Schedule>): TimerPlan {
            val driver = light?.driver ?: return TimerPlan(emptyList(), emptySet(), "")
            val mine = schedules.filter { it.enabled && address in it.targets && it.days.isNotEmpty() }
            val (kept, dropped) = driver.timerCapacity.fit(mine.map { it.toTimer() })
            val key = kept.joinToString("|") { t ->
                "${if (t.turnOn) "on" else "off"}@%02d:%02d@".format(t.hour, t.minute) +
                    t.days.map { it.value }.sorted().joinToString(",")
            }
            return TimerPlan(kept, dropped.map { mine[it].id }.toSet(), key)
        }
    }
}
