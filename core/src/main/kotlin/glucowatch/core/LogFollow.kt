package glucowatch.core

import kotlin.math.abs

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
     */
    fun reported(reported: List<Treatment>, logged: List<Treatment>): List<Treatment> = reported.mapNotNull { r ->
        val near = logged.filter { abs(it.timeMillis - r.timeMillis) <= LoggedTreatments.SAME_MS }
        val carbs = r.carbs.takeIf { it > 0 && near.none { l -> l.carbs > 0 && alike(l.carbs, it, 1.0) } } ?: 0.0
        val bolus = r.insulin.takeIf { r.isBolus && !r.automatic && near.none { l -> l.isBolus && alike(l.insulin, it, 0.1) } } ?: 0.0
        if (carbs == 0.0 && bolus == 0.0) null else r.copy(carbs = carbs, insulin = bolus)
    }

    private fun alike(a: Double, b: Double, least: Double) = abs(a - b) <= maxOf(least, 0.1 * maxOf(a, b)) + 1e-9
}
