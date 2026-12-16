package glucowatch.core.hrv

import glucowatch.core.GlucoseReading
import glucowatch.core.GlucoseUnit
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The last meal of the day before: when, and its carbs and name where the log has them. */
data class MealSeen(val timeMillis: Long, val carbs: Double? = null, val label: String? = null)

/** A workout or other exercise session: its sport as the app names it, end exclusive. */
data class Session(val sport: String, val from: Long, val until: Long)

/** A stretch with glucose above the high line, end exclusive. */
data class HighStretch(val from: Long, val until: Long) {
    val minutes get() = ((until - from) / 60_000L).toInt()
}

/**
 * The morning card's "Yesterday" lines and its one factual sentence. Each line is there only when its data
 * is; nothing here says why anything happened.
 */
object MorningDebrief {
    /** 10 mmol/L, which is 180 mg/dL: the top of the range the app shades. */
    const val HIGH_MGDL = 180
    private const val GAP_MS = 15 * 60_000L
    private const val READING_MS = 5 * 60_000L

    /** Stretches above [HIGH_MGDL] between [from] and [until]; a gap over 15 minutes ends a stretch. */
    fun highStretches(readings: List<GlucoseReading>, from: Long, until: Long): List<HighStretch> {
        val r = readings.filter { it.timeMillis in from until until }.sortedBy { it.timeMillis }
        val out = ArrayList<HighStretch>()
        var start: Long? = null; var last = 0L
        for ((i, x) in r.withIndex()) {
            val next = r.getOrNull(i + 1)
            if (x.mgdl > HIGH_MGDL) {
                if (start != null && x.timeMillis - last > GAP_MS) { out += HighStretch(start, last + READING_MS); start = null }
                if (start == null) start = x.timeMillis
                last = x.timeMillis
                // The stretch lasts until the next reading, when that one comes soon enough to say so.
                if (next == null || next.timeMillis - x.timeMillis > GAP_MS) { out += HighStretch(start, x.timeMillis + READING_MS); start = null }
                else if (next.mgdl <= HIGH_MGDL) { out += HighStretch(start, next.timeMillis); start = null }
            }
        }
        return out
    }

    fun highLabel(unit: GlucoseUnit) = if (unit == GlucoseUnit.MMOL) "10 mmol/L" else "$HIGH_MGDL mg/dL"

    fun duration(minutes: Int): String = when {
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0 -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }

    fun clock(millis: Long, zone: ZoneId): String = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).format(Instant.ofEpochMilli(millis).atZone(zone))

    /**
     * "Walk 42 min, Run 20 min": the minutes of [sessions] inside [from]..[until], summed per sport, the two longest.
     * Null when there are none (a session under a minute counts for nothing).
     */
    fun activity(sessions: List<Session>, from: Long, until: Long): String? {
        val minutes = sessions.distinct().groupBy { sport(it.sport) }.mapValues { (_, s) ->
            (s.sumOf { (minOf(it.until, until) - maxOf(it.from, from)).coerceAtLeast(0L) } / 60_000L).toInt()
        }.filterValues { it > 0 }
        if (minutes.isEmpty()) return null
        return minutes.entries.sortedByDescending { it.value }.take(2).joinToString(", ") { "${it.key} ${duration(it.value)}" }
    }

    /** "WALK", "walk" and "Walk" all read "Walk"; an empty sport is "Exercise". */
    fun sport(name: String): String = name.trim().replace('_', ' ').lowercase(Locale.ROOT)
        .replaceFirstChar { it.titlecase(Locale.ROOT) }.ifEmpty { "Exercise" }

    /** "Yesterday": steps, walks and workouts, the last meal, time above 10 mmol/L; a line only where there is data for it. */
    fun lines(steps: Long?, meal: MealSeen?, highs: List<HighStretch>, unit: GlucoseUnit, zone: ZoneId, activity: String? = null): List<String> = buildList {
        if (steps != null && steps > 0) add("%,d steps".format(Locale.ROOT, steps))
        if (activity != null) add(activity)
        if (meal != null) {
            val detail = listOfNotNull(meal.label?.takeIf { it.isNotBlank() }, meal.carbs?.takeIf { it > 0 }?.let { "%.0f g carbs".format(Locale.ROOT, it) })
            add("Last meal ${clock(meal.timeMillis, zone)}" + if (detail.isEmpty()) "" else " (${detail.joinToString(", ")})")
        }
        val total = highs.sumOf { it.minutes }
        if (total >= 5) add("${duration(total)} above ${highLabel(unit)}, from ${clock(highs.first().from, zone)}")
    }

    /**
     * "Last night HRV was lowest while glucose was above 10 mmol/L (01:00–03:00)": only when the night has a value
     * and its lowest calm window falls inside a high stretch. A coincidence in time, said as one.
     */
    fun lowestWhileHigh(night: NightHrv, highs: List<HighStretch>, unit: GlucoseUnit, zone: ZoneId): String? {
        if (night.rmssd == null) return null
        val lowest = night.windows.filter { it.accepted }.minByOrNull { it.rmssd!! } ?: return null
        val middle = (lowest.start + lowest.end) / 2
        val high = highs.firstOrNull { middle >= it.from && middle < it.until } ?: return null
        return "Last night HRV was lowest while glucose was above ${highLabel(unit)} (${clock(high.from, zone)}–${clock(high.until, zone)})."
    }

    /** "usual for you 36–44 ms · last 14 nights" */
    fun usualLine(usual: Usual, unit: String, from: String? = null): String =
        "usual for you ${usual.low}–${usual.high} $unit · " + (from ?: "last ${usual.nights} nights")

    fun positionWords(position: Position) = when (position) {
        Position.BELOW -> "below your usual"
        Position.WITHIN -> "within your usual"
        Position.ABOVE -> "above your usual"
    }
}
