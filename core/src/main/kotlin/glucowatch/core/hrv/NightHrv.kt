package glucowatch.core.hrv

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One beat-to-beat interval: the beat that ends it at [timeMillis], and its length in milliseconds. */
data class Beat(val timeMillis: Long, val intervalMs: Double)

/** A stretch in which the person moved (steps counted, for one), as epoch milliseconds, end exclusive. */
data class Movement(val from: Long, val until: Long)

/**
 * One window of a night. [rmssd] is null when the window was skipped: it [moved], or too few of its intervals
 * survived the artifact filter ([kept] of [total]).
 */
data class HrvWindow(val start: Long, val end: Long, val total: Int, val kept: Int, val moved: Boolean, val rmssd: Double?) {
    val accepted get() = rmssd != null
}

/** The rules of the night value. Each is a parameter so a test, or a later study, can name another. */
data class HrvRules(
    val windowMinutes: Int = 3,
    /** An interval more than this share away from the one before it is dropped as an artifact. */
    val maxChange: Double = 0.20,
    val minKeptShare: Double = 0.60,
    val minKept: Int = 30,
    /** Fewer accepted windows than this and the night has no value. */
    val minWindows: Int = 4,
    /** Intervals outside this range (ms) are not heartbeats: 300 ms is 200 bpm, 2000 ms is 30 bpm. */
    val shortest: Double = 300.0,
    val longest: Double = 2000.0,
    /**
     * Two beats are consecutive when the time between them differs from the later one's interval by less than
     * [maxGapShare] of that interval, and never by [maxGapMs] or more: one missed beat (a gap of two intervals) is a
     * break in the recording, across which no difference is taken.
     */
    val maxGapShare: Double = 0.25,
    val maxGapMs: Double = 300.0,
)

/**
 * The stretch searched for a night: [start] local time on the evening before [morning] to [end] on it. Wide on
 * purpose (20:00 to noon): a person who sleeps 01:00 to 10:00 keeps the whole night. The chart is drawn over
 * the hours that have data ([NightSpan]), not over this window. From [shown] on the morning, that night is
 * "last night", with what it has so far.
 */
data class NightClock(val start: LocalTime = LocalTime.of(20, 0), val end: LocalTime = LocalTime.of(12, 0),
                      val shown: LocalTime = LocalTime.of(5, 0)) {
    fun from(morning: LocalDate, zone: ZoneId): Long =
        (if (start > end) morning.minusDays(1) else morning).atTime(start).atZone(zone).toInstant().toEpochMilli()
    fun until(morning: LocalDate, zone: ZoneId): Long = morning.atTime(end).atZone(zone).toInstant().toEpochMilli()

    /** The morning of last night: today from [shown] on, else yesterday. */
    fun lastMorning(now: Long, zone: ZoneId): LocalDate {
        val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return if (today.atTime(shown).atZone(zone).toInstant().toEpochMilli() <= now) today else today.minusDays(1)
    }
}

/** One night's HRV: every window with beats in it, and the night's value when enough windows were calm. */
data class NightHrv(val morning: LocalDate, val from: Long, val until: Long, val windows: List<HrvWindow>, val rmssd: Double?) {
    val accepted get() = windows.count { it.accepted }
    val skipped get() = windows.count { !it.accepted }
    /** True when every skipped window overlapped a movement, so "you moved" is what the data says. */
    val skippedForMovement get() = windows.filter { !it.accepted }.let { it.isNotEmpty() && it.all { w -> w.moved } }
}

object Rmssd {
    /**
     * The intervals that pass the artifact filter, as flags in input order. An interval that follows nothing (the
     * first, or the first after a break in [continuous]) is kept when it is in range; each later one is compared
     * with the interval just before it.
     */
    fun clean(intervals: List<Double>, rules: HrvRules = HrvRules(),
              continuous: BooleanArray = BooleanArray(intervals.size) { it > 0 }): BooleanArray = BooleanArray(intervals.size) { i ->
        val x = intervals[i]
        x in rules.shortest..rules.longest && (!continuous[i] || kotlin.math.abs(x - intervals[i - 1]) <= rules.maxChange * intervals[i - 1])
    }

    /**
     * Root mean square of successive differences, from neighbouring intervals that both passed the filter and
     * are consecutive beats ([continuous]). Null with fewer than two such pairs.
     */
    fun of(intervals: List<Double>, keep: BooleanArray = BooleanArray(intervals.size) { true },
           continuous: BooleanArray = BooleanArray(intervals.size) { it > 0 }): Double? {
        var sum = 0.0; var pairs = 0
        for (i in 1 until intervals.size) if (continuous[i] && keep[i] && keep[i - 1]) {
            val d = intervals[i] - intervals[i - 1]; sum += d * d; pairs++
        }
        return if (pairs < 2) null else sqrt(sum / pairs)
    }

    /**
     * For each beat, whether it follows the one before it with no beat missing: the time between the two is its
     * own interval, give or take [HrvRules.maxGapShare] of it and less than [HrvRules.maxGapMs]. A recording gap, or a
     * beat the recorder left out, breaks it, and no difference is taken across the break.
     */
    fun continuous(beats: List<Beat>, rules: HrvRules = HrvRules()): BooleanArray = BooleanArray(beats.size) { i ->
        i > 0 && kotlin.math.abs((beats[i].timeMillis - beats[i - 1].timeMillis) - beats[i].intervalMs) <
            minOf(rules.maxGapShare * beats[i].intervalMs, rules.maxGapMs)
    }

    fun window(beats: List<Beat>, start: Long, end: Long, moved: Boolean, rules: HrvRules = HrvRules()): HrvWindow {
        val intervals = beats.map { it.intervalMs }
        val continuous = continuous(beats, rules)
        val keep = clean(intervals, rules, continuous)
        val kept = keep.count { it }
        val good = !moved && kept >= rules.minKept && kept >= rules.minKeptShare * intervals.size
        return HrvWindow(start, end, intervals.size, kept, moved, if (good) of(intervals, keep, continuous) else null)
    }
}

object NightHrvs {
    /**
     * Last night, or any night, from the beats that fall in it. Windows run back to back from the night's start;
     * a window with no beats is not a window at all (the watch was not measuring), so it is neither calm nor skipped.
     */
    fun night(beats: List<Beat>, morning: LocalDate, zone: ZoneId, clock: NightClock = NightClock(),
              movements: List<Movement> = emptyList(), rules: HrvRules = HrvRules()): NightHrv {
        val from = clock.from(morning, zone); val until = clock.until(morning, zone)
        val step = rules.windowMinutes * 60_000L
        val inNight = beats.filter { it.timeMillis in from until until }.sortedBy { it.timeMillis }
        val windows = inNight.groupBy { (it.timeMillis - from) / step }.toSortedMap().map { (index, group) ->
            val start = from + index * step; val end = minOf(start + step, until)
            Rmssd.window(group, start, end, movements.any { it.from < end && it.until > start }, rules)
        }
        val values = windows.mapNotNull { it.rmssd }
        return NightHrv(morning, from, until, windows, if (values.size >= rules.minWindows) median(values) else null)
    }

    /** The [count] nights ending on [lastMorning], oldest first; nights with no beats are left out. */
    fun nights(beats: List<Beat>, lastMorning: LocalDate, count: Int, zone: ZoneId, clock: NightClock = NightClock(),
               movements: List<Movement> = emptyList(), rules: HrvRules = HrvRules()): List<NightHrv> =
        (count - 1 downTo 0).map { night(beats, lastMorning.minusDays(it.toLong()), zone, clock, movements, rules) }
            .filter { it.windows.isNotEmpty() }

    fun median(values: List<Double>): Double {
        val s = values.sorted(); val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
    }
}

enum class Position { BELOW, WITHIN, ABOVE }

/** What is usual for this person: the middle half of their recent nights, as whole numbers. */
data class Usual(val low: Int, val high: Int, val nights: Int) {
    fun position(value: Double): Position = when {
        value.roundToInt() < low -> Position.BELOW
        value.roundToInt() > high -> Position.ABOVE
        else -> Position.WITHIN
    }
}

object UsualBand {
    const val MIN_NIGHTS = 7
    const val MAX_NIGHTS = 14

    /** From the nights before the one being judged (oldest first); null until [MIN_NIGHTS] of them exist. */
    fun of(previous: List<Double>, minNights: Int = MIN_NIGHTS, maxNights: Int = MAX_NIGHTS): Usual? {
        val recent = previous.takeLast(maxNights)
        if (recent.size < minNights) return null
        return Usual(percentile(recent, 0.25).roundToInt(), percentile(recent, 0.75).roundToInt(), recent.size)
    }

    /** Linear interpolation between the closest ranks. */
    fun percentile(values: List<Double>, p: Double): Double {
        val s = values.sorted()
        val at = p * (s.size - 1); val lo = at.toInt(); val hi = minOf(lo + 1, s.size - 1)
        return s[lo] + (s[hi] - s[lo]) * (at - lo)
    }
}

/** A heart-rate sample: epoch milliseconds and beats per minute. */
data class HeartRateAt(val timeMillis: Long, val bpm: Double)

/** Resting heart rate for a night, for a watch that gives heart rate but no beat intervals. */
object RestingHeart {
    /**
     * The lowest mean heart rate over any [minutes]-minute stretch of the night that holds at least [minSamples]
     * samples. Null when no stretch does.
     */
    fun night(samples: List<HeartRateAt>, from: Long, until: Long, minutes: Int = 5, minSamples: Int = 3): Double? {
        val s = samples.filter { it.timeMillis in from until until && it.bpm > 0 }.sortedBy { it.timeMillis }
        val span = minutes * 60_000L
        var best: Double? = null
        var j = 0; var sum = 0.0
        for (i in s.indices) {
            while (j < s.size && s[j].timeMillis < s[i].timeMillis + span) { sum += s[j].bpm; j++ }
            val n = j - i
            if (n >= minSamples) { val mean = sum / n; if (best == null || mean < best) best = mean }
            sum -= s[i].bpm
        }
        return best
    }

    /**
     * Resting heart rate of a night of sleep: [night] over [from] to [until] (00:00 to 10:00 of the morning), and only
     * when the samples there cover at least [minCoverMinutes] in 10-minute slots. Heart rate that stops at midnight,
     * or a watch off at night, gives null: an evening awake is not a resting heart rate (the owner's phone, 2026-12-16).
     */
    fun asleep(samples: List<HeartRateAt>, from: Long, until: Long, minCoverMinutes: Int = 120): Double? {
        val slots = samples.asSequence().filter { it.timeMillis in from until until && it.bpm > 0 }
            .map { (it.timeMillis - from) / 600_000L }.toSet().size
        if (slots * 10 < minCoverMinutes) return null
        return night(samples, from, until)
    }
}
