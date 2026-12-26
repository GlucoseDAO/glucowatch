package glucowatch.core

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Where Home's list of meals and insulin stands for the hours the chart shows (D46, Livia: "at default it shows the
 * latest- when i scroll the graph to earlier hours it just scrolls to match the content").
 */
object LogFollow {
    /**
     * The row to put at the top of a list whose [times] run newest first. Following now ([live]) that is the latest
     * entry, whenever it was; with the chart moved back it is the newest entry inside [window]. Null when there is
     * nothing to show: an empty list, or hours in which nothing was logged.
     */
    fun top(times: List<Long>, window: LongRange, live: Boolean): Int? =
        if (live) times.indices.firstOrNull() else times.indexOfFirst { it in window }.takeIf { it >= 0 }

    /**
     * Where the chart goes when the person scrolls the list by hand, the other way round from [top] (Livia, 2026-12-25:
     * "if i scroll the list the graph moves as well"). [times] run newest first; [row] is the row at the top of the list
     * and [part] how much of it is scrolled out of sight, 0 to 1. The answer is that row's time, sliding towards the next
     * older row's as the row leaves, so the chart moves smoothly. Null at the very top of the list: back to now.
     */
    fun scrolledTo(times: List<Long>, row: Int, part: Float): Long? {
        if (times.isEmpty() || (row <= 0 && part <= 0f)) return null
        val i = row.coerceIn(0, times.size - 1)
        val time = times[i]
        val older = times.getOrNull(i + 1) ?: return time
        return time - ((time - older) * part.coerceIn(0f, 1f).toDouble()).roundToLong()
    }

    /**
     * After a refresh turned the rows of the times [before] into [after], both newest first, the row that keeps the entry
     * of row [at] in its place; its next older one when it is gone. The top stays the top, so a new entry shows at once.
     */
    fun kept(before: List<Long>, after: List<Long>, at: Int): Int {
        val time = before.getOrNull(at)
        if (at == 0 || time == null) return 0
        // Two entries may share a time (a meal and its dose): count from the first of them.
        val within = at - before.indexOf(time)
        val first = after.indexOfFirst { it <= time }
        if (first < 0) return maxOf(0, after.size - 1)
        return if (after[first] == time) minOf(first + within, after.indexOfLast { it == time }) else first
    }

    /**
     * Of what the source [reported], the meals and the person's own boluses that are not in the phone's log ([logged])
     * already: one of about the same amount within [LoggedTreatments.SAME_MS] is the same entry, written in both places.
     * Each logged amount stands for one reported amount, the nearest in time: a second equal dose is a dose of its own.
     * A dual bolus is logged as the one amount the person set, so its parts are looked for together.
     */
    fun reported(reported: List<Treatment>, logged: List<Treatment>): List<Treatment> {
        val own = reported.map { if (it.isBolus && !it.automatic) it.insulin else 0.0 }
        val parts = ExtendedBolus.wholes(reported).filter { !reported[it.parts.first()].automatic }
        val whole = own.toMutableList()
        parts.forEach { bolus -> bolus.parts.forEach { whole[it] = 0.0 }; whole[bolus.parts.first()] = bolus.planned }
        val meals = twins(reported, reported.map { it.carbs }, logged, logged.map { it.carbs }, 1.0)
        val found = twins(reported, whole, logged, logged.map { if (it.isBolus) it.insulin else 0.0 }, 0.05)
        val doses = found + parts.filter { it.parts.first() in found }.flatMap { it.parts }
        return reported.mapIndexedNotNull { i, r ->
            val carbs = if (i in meals) 0.0 else r.carbs
            val bolus = if (i in doses) 0.0 else own[i]
            // An extended part that has begun and of which nothing was reported yet has its row too.
            val begun = r.plan != null && !r.automatic && i !in doses
            if (carbs <= 0.0 && bolus <= 0.0 && !begun) null else r.copy(carbs = carbs, insulin = bolus)
        }
    }

    /** The places in [a] whose amount also stands in [b], each of [b] used once, the closest pairs first. */
    private fun twins(a: List<Treatment>, inA: List<Double>, b: List<Treatment>, inB: List<Double>, least: Double): Set<Int> {
        val pairs = a.indices.filter { inA[it] > 0 }.flatMap { i ->
            b.indices.filter { inB[it] > 0 && apart(a[i], b[it]) <= LoggedTreatments.SAME_MS && alike(inA[i], inB[it], least) }.map { i to it }
        }.sortedBy { (i, j) -> apart(a[i], b[j]) }
        val used = mutableSetOf<Int>()
        val found = mutableSetOf<Int>()
        for ((i, j) in pairs) if (i !in found && j !in used) { found += i; used += j }
        return found
    }

    private fun apart(a: Treatment, b: Treatment) = abs(a.timeMillis - b.timeMillis)

    private fun alike(a: Double, b: Double, least: Double) = abs(a - b) <= maxOf(least, 0.1 * maxOf(a, b)) + 1e-9
}
