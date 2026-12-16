package glucowatch.core.hrv

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * An RMSSD value a health app worked out itself: when, and milliseconds. [from] and [until] are the stretch it was
 * measured over when known (a Samsung export's five-minute window); null for a point in time (Health Connect's record).
 */
data class RmssdAt(val timeMillis: Long, val ms: Double, val from: Long? = null, val until: Long? = null) {
    companion object {
        /** A Samsung export's value, kept at the middle of its five minutes ([glucowatch.core.samsung.SamsungHealthExport]). */
        fun samsung(middle: Long, ms: Double) = RmssdAt(middle, ms, middle - 150_000L, middle + 150_000L)
    }
}

/** A resting heart rate a health app worked out itself (Health Connect's resting heart rate records). */
data class RestingAt(val timeMillis: Long, val bpm: Double)

object ReadyNights {
    /**
     * A night from ready-made RMSSD values. A value with known bounds (a Samsung export's five minutes, kept at their
     * middle) is judged over the whole of them; a point in time (Health Connect's RMSSD record is an instant) as a window
     * of [HrvRules.windowMinutes] centred on it. It is skipped when a movement overlaps that, as a window of beats is. The beat filter does not apply (the app filtered its own beats). The night is the median
     * of its calm values; a health app often writes one value a night, so one calm value is enough unless
     * [minValues] says more.
     */
    fun night(samples: List<RmssdAt>, morning: LocalDate, zone: ZoneId, clock: NightClock = NightClock(),
              movements: List<Movement> = emptyList(), rules: HrvRules = HrvRules(), minValues: Int = 1): NightHrv {
        val from = clock.from(morning, zone); val until = clock.until(morning, zone)
        val half = rules.windowMinutes * 60_000L / 2
        val windows = samples.filter { it.timeMillis in from until until && it.ms > 0 && it.ms.isFinite() }.sortedBy { it.timeMillis }.map { s ->
            val start = s.from ?: (s.timeMillis - half); val end = s.until ?: (s.timeMillis + half)
            val moved = movements.any { it.from < end && it.until > start }
            HrvWindow(start, end, 1, 1, moved, if (moved) null else s.ms)
        }
        val values = windows.mapNotNull { it.rmssd }
        return NightHrv(morning, from, until, windows, if (values.size >= minValues && values.isNotEmpty()) NightHrvs.median(values) else null)
    }

    /** The [count] nights ending on [lastMorning], oldest first; nights with no values are left out. */
    fun nights(samples: List<RmssdAt>, lastMorning: LocalDate, count: Int, zone: ZoneId, clock: NightClock = NightClock(),
               movements: List<Movement> = emptyList(), rules: HrvRules = HrvRules()): List<NightHrv> =
        (count - 1 downTo 0).map { night(samples, lastMorning.minusDays(it.toLong()), zone, clock, movements, rules) }
            .filter { it.windows.isNotEmpty() }

    /**
     * Each of [mornings]' resting heart rate from a health app's records, in the order given, mornings without one
     * left out. A record inside a night's window belongs to that night alone; a record outside every night's window
     * (apps write a daily value at various hours) counts for the morning of its own date, and only when that night
     * has none inside. A night's value is the lowest of its records. One record is never two nights.
     */
    fun resting(samples: List<RestingAt>, mornings: List<LocalDate>, zone: ZoneId, clock: NightClock = NightClock()): List<Pair<LocalDate, Double>> {
        val inside = HashMap<LocalDate, Double>(); val dated = HashMap<LocalDate, Double>()
        for (s in samples) {
            if (!(s.bpm > 0 && s.bpm.isFinite())) continue
            val date = Instant.ofEpochMilli(s.timeMillis).atZone(zone).toLocalDate()
            val night = listOf(date, date.plusDays(1)).firstOrNull { m -> s.timeMillis in clock.from(m, zone) until clock.until(m, zone) }
            if (night != null) inside.merge(night, s.bpm) { a, b -> minOf(a, b) } else dated.merge(date, s.bpm) { a, b -> minOf(a, b) }
        }
        return mornings.mapNotNull { m -> (inside[m] ?: dated[m])?.let { m to it } }
    }
}

/** Where the morning card's number came from, in the order it is preferred. [ready]: the app worked it out itself. */
enum class NightSource(val hrv: Boolean, val label: String, val ready: Boolean) {
    HEALTH_CONNECT_HRV(true, "From Health Connect", true),
    WATCH_BEATS(true, "From your watch's beats", false),
    SAMSUNG_HRV(true, "From your Samsung Health export", true),
    SAMSUNG_BEATS(true, "From your Samsung Health export", false),
    HEALTH_CONNECT_RESTING(false, "From Health Connect", true),
    HEART_RATE(false, "From your heart rate overnight", false),
}

/** The store's sources of body rows, as the morning card and trials tell them apart. */
object BodySources {
    /** A paired watch's own recording (D43). */
    const val WATCH = "watch"
    /** The debug build's synthetic nights, standing in for Health Connect and the watch on an emulator. */
    const val DEBUG = "debug_synthetic"
    const val HEALTH_CONNECT = "health_connect:"
    const val SAMSUNG = "samsung_health"

    /** Measured now, by Health Connect or the paired watch: never an import or the debug build's nights. */
    fun live(source: String) = source.startsWith(HEALTH_CONNECT) || source == WATCH

    /** The card's source for a stored source's ready-made RMSSD values, or null when the card does not read it. */
    fun hrv(source: String): NightSource? = when {
        source.startsWith(HEALTH_CONNECT) || source == DEBUG -> NightSource.HEALTH_CONNECT_HRV
        source == SAMSUNG -> NightSource.SAMSUNG_HRV
        else -> null
    }

    /** The card's source for a stored source's beat intervals, or null when the card does not read it. */
    fun beats(source: String): NightSource? = when (source) {
        WATCH, DEBUG -> NightSource.WATCH_BEATS
        SAMSUNG -> NightSource.SAMSUNG_BEATS
        else -> null
    }
}

/** The metric the card shows: its source, its nights (oldest first, last night last) and last night's windows. */
data class NightMetric(val source: NightSource, val nights: List<Pair<LocalDate, Double>>, val night: NightHrv?) {
    val value get() = nights.last().second
}

object NightPick {
    /**
     * The first candidate with a value for [last]: the HRV candidates in their order, then the heart-rate ones.
     * Each candidate is one source, read only when those before it have no last night, and its nights stay its
     * own: nights and the usual band are never mixed from two sources. Null when none has last night.
     */
    fun pick(last: LocalDate, hrv: List<Pair<NightSource, () -> List<NightHrv>>>,
             bpm: List<Pair<NightSource, () -> List<Pair<LocalDate, Double>>>>): NightMetric? {
        for ((source, read) in hrv) {
            val nights = read()
            val night = nights.lastOrNull()?.takeIf { it.morning == last && it.rmssd != null } ?: continue
            return NightMetric(source, nights.mapNotNull { n -> n.rmssd?.let { n.morning to it } }, night)
        }
        for ((source, read) in bpm) {
            val nights = read()
            if (nights.lastOrNull()?.first == last) return NightMetric(source, nights, null)
        }
        return null
    }

    /** [candidates] in the order of [NightSource], the order the card prefers them; equal sources keep theirs. */
    fun <T> ordered(candidates: List<Pair<NightSource, T>>): List<Pair<NightSource, T>> = candidates.sortedBy { it.first.ordinal }
}

/** The hours a night chart is drawn over. */
object NightSpan {
    /**
     * From the hour at or before the first sample to the hour at or after the last, kept inside [from]..[until].
     * With no samples, the whole window.
     */
    fun of(times: List<Long>, from: Long, until: Long, zone: ZoneId): Pair<Long, Long> {
        val inside = times.filter { it in from until until }
        if (inside.isEmpty()) return from to until
        fun hour(t: Long) = Instant.ofEpochMilli(t).atZone(zone).truncatedTo(ChronoUnit.HOURS)
        val first = hour(inside.min()).toInstant().toEpochMilli()
        val lastHour = hour(inside.max())
        val last = (if (lastHour.toInstant().toEpochMilli() == inside.max()) lastHour else lastHour.plusHours(1)).toInstant().toEpochMilli()
        return maxOf(first, from) to minOf(maxOf(last, first + 3_600_000L), until)
    }
}
