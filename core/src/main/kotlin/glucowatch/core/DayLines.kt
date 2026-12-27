package glucowatch.core

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The lines of the Analysis screen over the day: what was measured, with its spread, to stand around what is set in the pump.
 * Every list splits the day into equal parts from midnight; a part nobody knows is null, never zero.
 */
object DayLines {
    /**
     * [mid] with [low] and [high] around it; [count] is the number of boluses, meals or days behind it. [beside] is what was
     * set over the very same minutes and days, where that is known for all of them.
     */
    data class Band(val low: Double, val mid: Double, val high: Double, val count: Int, val beside: Double? = null)
    data class Difference(val part: Int, val percent: Int) {
        /** "▲ 35 % above the set value at 04:00", for a day in [parts] parts. */
        fun text(parts: Int): String {
            val minutes = part * 1440 / parts
            val time = "${"${minutes / 60}".padStart(2, '0')}:${"${minutes % 60}".padStart(2, '0')}"
            return "${if (percent > 0) "▲" else "▼"} ${abs(percent)} % ${if (percent > 0) "above" else "below"} the set value at $time"
        }
    }

    /** Fewer boluses or meals than this say too little about an hour. */
    const val ENOUGH = 3
    const val BASAL_PARTS = 48
    private const val PART_MS = 86_400_000L / BASAL_PARTS
    private const val DAY = 86_400_000L

    /**
     * Estimates by hour: the median and the middle half, over the hour and the ones beside it. A bolus or meal gives a point
     * every five minutes; it counts once.
     */
    fun estimated(points: List<InsulinResponse.Estimate>, zone: ZoneId, value: (InsulinResponse.Estimate) -> Double?): List<Band?> {
        val known = points.mapNotNull { p -> value(p)?.takeIf { it.isFinite() && it > 0 }?.let { Triple(part(p.time, zone, 24), p.windowStart, it) } }
        return (0..23).map { hour ->
            val near = known.filter { (h) -> (h - hour + 24) % 24 in setOf(0, 1, 23) }
            val each = near.groupBy { it.second }.values.map { same -> quantile(same.map { it.third }, .5) }
            if (each.size < ENOUGH) null else Band(quantile(each, .25), quantile(each, .5), quantile(each, .75), each.size)
        }
    }

    /**
     * What the pump gave in each half hour of the day, in U/h: the mean of the days, with their middle half. Every rate counts
     * for the time it really ran. A half hour not fully known, or not over yet, is left out for that day.
     */
    fun delivered(rates: List<Pair<Long, Double>>, changes: List<BasalSpan>, zone: ZoneId, from: Long, until: Long): List<Band?> {
        val days = List(BASAL_PARTS) { mutableListOf<Pair<Double, Double?>>() }
        val edges = (edges(rates) + changes.flatMap { listOf(it.start, it.end) }).distinct().sorted()
        halfHours(from, until, zone) { part, start, end ->
            val ran = mean(start, end, edges) { t ->
                val change = changes.lastOrNull { t >= it.start && t < it.end }
                if (change != null) change.delivered else held(rates, t)
            }
            if (ran != null) days[part] += ran to mean(start, end, edges) { held(rates, it) }
        }
        return days.map { all ->
            if (all.isEmpty()) return@map null
            val ran = all.map { it.first }
            val set = all.map { it.second }
            Band(quantile(ran, .25), ran.average(), quantile(ran, .75), ran.size, if (set.any { it == null }) null else set.filterNotNull().average())
        }
    }

    /** The pump's pattern in each half hour, as it last was there: its mean where it steps within the half hour, as [delivered] has it. */
    fun scheduled(rates: List<Pair<Long, Double>>, zone: ZoneId, until: Long): List<Double?> {
        val last = arrayOfNulls<Double>(BASAL_PARTS)
        val from = maxOf(until - 14 * DAY, rates.firstOrNull()?.first ?: return last.toList())
        val edges = edges(rates)
        halfHours(from, until, zone) { part, start, end -> mean(start, end, edges) { held(rates, it) }?.let { last[part] = it } }
        return last.toList()
    }

    /** Where [measured] is furthest from [set], in percent of it; null under 5 %, or where nothing can be compared. */
    fun biggest(measured: List<Band?>, set: List<Double?>): Difference? {
        require(measured.size == set.size)
        return measured.indices.mapNotNull { i ->
            val s = set[i]?.takeIf { it > 0 } ?: return@mapNotNull null
            measured[i]?.let { Difference(i, ((it.mid / s - 1) * 100).roundToInt()) }
        }.maxByOrNull { abs(it.percent) }?.takeIf { abs(it.percent) >= 5 }
    }

    /** A reported rate holds until the next one, a day at the longest. */
    private fun held(rates: List<Pair<Long, Double>>, t: Long): Double? {
        val i = rates.binarySearchBy(t) { it.first }.let { if (it >= 0) it else -it - 2 }
        return rates.getOrNull(i)?.takeIf { t - it.first <= DAY }?.second
    }

    /** [biggest] for what the pump gave: only beside the pattern of the very same days. Where that is not known for all of them, nothing is said. */
    fun biggestDelivered(measured: List<Band?>): Difference? = biggest(measured, measured.map { it?.beside })

    /** Where the pattern can change: at a report, and where one is too old to hold. */
    private fun edges(rates: List<Pair<Long, Double>>) = rates.flatMap { listOf(it.first, it.first + DAY + 1) }.sorted()

    /** The mean of [rate] over the span, each value for as long as it lasts between the sorted [edges]; null where a piece is not known. */
    private fun mean(start: Long, end: Long, edges: List<Long>, rate: (Long) -> Double?): Double? {
        val first = edges.binarySearch(start).let { if (it >= 0) it else -it - 1 }
        val cuts = listOf(start) + edges.subList(first, edges.size).takeWhile { it < end } + end
        return cuts.zipWithNext().filter { (a, b) -> b > a }.sumOf { (a, b) -> (rate(a) ?: return null) * (b - a) } / (end - start)
    }

    /** Every whole half hour of the clock up to [until], beginning with the one that holds [from]. */
    private fun halfHours(from: Long, until: Long, zone: ZoneId, block: (Int, Long, Long) -> Unit) {
        fun into(t: Long) = Instant.ofEpochMilli(t).atZone(zone).toLocalTime().toNanoOfDay() / 1_000_000 % PART_MS
        var start = from - into(from)
        while (start + PART_MS <= until) { block(part(start, zone, BASAL_PARTS), start, start + PART_MS); start += PART_MS }
    }

    private fun part(t: Long, zone: ZoneId, parts: Int) = Instant.ofEpochMilli(t).atZone(zone).toLocalTime().toSecondOfDay() / (86_400 / parts)

    private fun quantile(values: List<Double>, q: Double): Double {
        val sorted = values.sorted()
        val at = q * (sorted.size - 1)
        val i = at.toInt()
        return sorted[i] + (sorted[minOf(i + 1, sorted.lastIndex)] - sorted[i]) * (at - i)
    }
}
