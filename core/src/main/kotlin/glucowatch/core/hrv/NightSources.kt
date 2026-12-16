package glucowatch.core.hrv

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** An RMSSD value a health app worked out itself (Health Connect's HRV records): when, and milliseconds. */
data class RmssdAt(val timeMillis: Long, val ms: Double)

/** A resting heart rate a health app worked out itself (Health Connect's resting heart rate records). */
data class RestingAt(val timeMillis: Long, val bpm: Double)

object ReadyNights {
    /**
     * A night from ready-made RMSSD values. Each value is one window, from its time for [HrvRules.windowMinutes]:
     * it is skipped when that overlaps a movement, as a window of beats is. The beat filter does not apply (the
     * app filtered its own beats). The night is the median of its calm values; a health app often writes one value
     * a night, so one calm value is enough unless [minValues] says more.
     */
    fun night(samples: List<RmssdAt>, morning: LocalDate, zone: ZoneId, clock: NightClock = NightClock(),
              movements: List<Movement> = emptyList(), rules: HrvRules = HrvRules(), minValues: Int = 1): NightHrv {
        val from = clock.from(morning, zone); val until = clock.until(morning, zone)
        val step = rules.windowMinutes * 60_000L
        val windows = samples.filter { it.timeMillis in from until until && it.ms > 0 && it.ms.isFinite() }.sortedBy { it.timeMillis }.map { s ->
            val start = s.timeMillis; val end = s.timeMillis + step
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
     * A night's resting heart rate from a health app's records: the lowest one inside the night, or else one dated
     * on the morning itself (apps write a daily value at various hours). Null with neither.
     */
    fun resting(samples: List<RestingAt>, morning: LocalDate, zone: ZoneId, clock: NightClock = NightClock()): Double? {
        val from = clock.from(morning, zone); val until = clock.until(morning, zone)
        val good = samples.filter { it.bpm > 0 && it.bpm.isFinite() }
        return good.filter { it.timeMillis in from until until }.minOfOrNull { it.bpm }
            ?: good.filter { Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDate() == morning }.minOfOrNull { it.bpm }
    }
}

/** Where the morning card's number came from, in the order it is preferred. */
enum class NightSource(val hrv: Boolean, val label: String) {
    HEALTH_CONNECT_HRV(true, "From Health Connect"),
    WATCH_BEATS(true, "From your watch's beats"),
    HEALTH_CONNECT_RESTING(false, "From Health Connect"),
    HEART_RATE(false, "From your heart rate overnight"),
}

/** The metric the card shows: its source, its nights (oldest first, last night last) and last night's windows. */
data class NightMetric(val source: NightSource, val nights: List<Pair<LocalDate, Double>>, val night: NightHrv?) {
    val value get() = nights.last().second
}

object NightPick {
    /**
     * The first source with a value for [last]: Health Connect HRV, then the watch's beats, then Health Connect's
     * resting heart rate, then resting heart rate worked out from heart rate. Each source's nights stay its own:
     * the usual band is never mixed from two of them. Null when none has last night.
     */
    fun pick(last: LocalDate, healthHrv: List<NightHrv>, beats: List<NightHrv>,
             healthResting: List<Pair<LocalDate, Double>>, fromHeart: () -> List<Pair<LocalDate, Double>>): NightMetric? {
        fun hrv(source: NightSource, nights: List<NightHrv>): NightMetric? {
            val night = nights.lastOrNull()?.takeIf { it.morning == last && it.rmssd != null } ?: return null
            return NightMetric(source, nights.mapNotNull { n -> n.rmssd?.let { n.morning to it } }, night)
        }
        fun bpm(source: NightSource, nights: List<Pair<LocalDate, Double>>) =
            nights.takeIf { it.lastOrNull()?.first == last }?.let { NightMetric(source, it, null) }
        return hrv(NightSource.HEALTH_CONNECT_HRV, healthHrv) ?: hrv(NightSource.WATCH_BEATS, beats)
            ?: bpm(NightSource.HEALTH_CONNECT_RESTING, healthResting) ?: bpm(NightSource.HEART_RATE, fromHeart())
    }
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
