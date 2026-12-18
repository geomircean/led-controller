package dev.ledcontroller.protocol

import java.time.DayOfWeek
import java.time.LocalDateTime

/**
 * One on/off time stored on the light itself, so it fires with the phone away.
 * [days] must not be empty: one-shot timers aren't supported yet.
 */
data class Timer(val turnOn: Boolean, val hour: Int, val minute: Int, val days: Set<DayOfWeek>) {
    init {
        require(hour in 0..23 && minute in 0..59) { "bad time $hour:$minute" }
        require(days.isNotEmpty()) { "a timer needs at least one day" }
    }
}

/**
 * How many timers a light can hold. Lotus has one ON slot and one OFF slot;
 * LEDDMX has 16 slots that can be either.
 */
data class TimerCapacity(val maxOn: Int, val maxOff: Int, val maxTotal: Int) {
    /**
     * Keeps timers in order until a slot runs out. Returns the ones that fit
     * and the indexes (into [timers]) of the ones that don't.
     */
    fun fit(timers: List<Timer>): Pair<List<Timer>, Set<Int>> {
        val kept = mutableListOf<Timer>()
        val dropped = mutableSetOf<Int>()
        var on = 0
        var off = 0
        timers.forEachIndexed { i, t ->
            val fits = kept.size < maxTotal && if (t.turnOn) on < maxOn else off < maxOff
            if (fits) {
                kept += t
                if (t.turnOn) on++ else off++
            } else {
                dropped += i
            }
        }
        return kept to dropped
    }
}

/** A timer going off: when, and whether it turned the light on. */
data class Firing(val at: LocalDateTime, val turnOn: Boolean)

/**
 * The latest moment any of [timers] went off after [after] and at or before
 * [upTo], or null if none did. The app uses it to show the power a light's own
 * timers set while nobody was watching. Looks back at most a week.
 */
fun lastFiring(timers: List<Timer>, after: LocalDateTime, upTo: LocalDateTime): Firing? =
    timers.mapNotNull { t ->
        (0L..7L).asSequence()
            .map { upTo.toLocalDate().minusDays(it) }
            .filter { it.dayOfWeek in t.days }
            .map { it.atTime(t.hour, t.minute) }
            .firstOrNull { !it.isAfter(upTo) }
            ?.takeIf { it.isAfter(after) }
            ?.let { Firing(it, t.turnOn) }
    }.maxWithOrNull(compareBy<Firing> { it.at }.thenBy { !it.turnOn })
