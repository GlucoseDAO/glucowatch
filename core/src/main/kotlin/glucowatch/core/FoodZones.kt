package glucowatch.core

/**
 * The ICR of each meal from its food zone (Livia, 2026-12-30, decision D60): the meal's carbs over its bolus and all the basal delivered from 3 h
 * before it to 3 h after it, changes included. Where two zones meet, the time between the meals is split in half, so no basal is
 * counted twice and each meal keeps its own result.
 */
object FoodZones {
    const val REACH = 3 * 3_600_000L
    /**
     * A bolus this close to a meal is taken for that meal's; with two meals near, for the nearer one's. The record does not say what a bolus was
     * for, so this is a guess, and the screen says so. A later correction is none.
     */
    const val BOLUS = 30 * 60_000L
    /** Food logged in pieces this close together is one meal, unless each piece has a bolus of its own. */
    const val ONE_MEAL = 15 * 60_000L

    data class Zone(val meal: Long, val grams: Double, val start: Long, val end: Long, val bolusU: Double, val basalU: Double,
        val reason: InsulinResponse.Reason?) {
        val units get() = bolusU + basalU
        val icr get() = if (reason == null) grams / units else null
    }

    /**
     * Entries of the same grams from two sources a few minutes apart: one meal logged twice, or two meals. Nothing in the record says which, so
     * both stay as they are and what rests on them is no number (astra's review, 2026-12-30, 656773809).
     */
    fun twice(meals: List<ReportMeal>): Set<ReportMeal> = meals.filterTo(HashSet()) { m ->
        meals.any { it !== m && it.grams == m.grams && kotlin.math.abs(it.timeMillis - m.timeMillis) <= ONE_MEAL && it.sources.none(m.sources::contains) } }

    /**
     * [boluses] and [ran] are what was delivered up to [until] ([BolusLedger.records], [BasalDelivery.delivered]), [record] where the pump's
     * record is unbroken ([DayCoverage.pumpRecord]).
     */
    fun of(meals: List<ReportMeal>, boluses: List<ExportRow>, ran: List<BasalSpan>, until: Long, record: List<LongRange>,
        disconnected: (Long, Long) -> Boolean = { _, _ -> false }): List<Zone> {
        fun <T> near(items: List<T>, t: Long, reach: Long, time: (T) -> Long) = items.minByOrNull { kotlin.math.abs(time(it) - t) }?.takeIf { kotlin.math.abs(time(it) - t) <= reach }
        val entries = meals.sortedBy { it.timeMillis }
        val ofEntry = boluses.groupBy { b -> near(entries.indices.toList(), b.timeMillis, BOLUS) { entries[it].timeMillis } }
        // Pieces of one meal share its bolus. Two boluses a few minutes apart are two meals (astra's review, 2026-12-30).
        val clusters = mutableListOf<MutableList<Int>>()
        entries.indices.forEach { i ->
            if (clusters.lastOrNull()?.let { entries[i].timeMillis - entries[it.first()].timeMillis <= ONE_MEAL } == true) clusters.last() += i else clusters += mutableListOf(i)
        }
        val parts = clusters.flatMap { all ->
            val dosed = all.filter { it in ofEntry }
            if (dosed.size < 2) listOf(all) else all.groupBy { i -> dosed.minByOrNull { kotlin.math.abs(entries[it].timeMillis - entries[i].timeMillis) } }.values.toList()
        }.sortedBy { it.first() }
        val groups = parts.map { part -> part.map(entries::get) }
        val unsure = twice(entries)
        val times = groups.map { it.first().timeMillis }
        val own = parts.mapIndexed { i, part -> i to part.flatMap { ofEntry[it].orEmpty() } }.toMap()
        return groups.mapIndexed { i, group ->
            val at = times[i]
            val start = maxOf(at - REACH, times.getOrNull(i - 1)?.let { it + (at - it) / 2 } ?: Long.MIN_VALUE)
            val end = minOf(at + REACH, times.getOrNull(i + 1)?.let { at + (it - at) / 2 } ?: Long.MAX_VALUE)
            val basal = ran.filter { it.start < end && it.end > start }
            val doses = own[i].orEmpty()
            val reason = when {
                end > until -> InsulinResponse.Reason.TOO_RECENT
                group.any(unsure::contains) -> InsulinResponse.Reason.TWICE
                doses.any { it.insulinU == null } -> InsulinResponse.Reason.UNCONFIRMED
                doses.none { it.insulinU!! > 0 } -> InsulinResponse.Reason.NO_BOLUS
                disconnected(start, end) -> InsulinResponse.Reason.DISCONNECTED
                record.none { start >= it.first && end <= it.last } -> InsulinResponse.Reason.RECORD
                basal.isEmpty() || basal.first().start > start || basal.last().end < end || basal.any { it.delivered == null } -> InsulinResponse.Reason.BASAL
                else -> null
            }
            Zone(at, group.sumOf { it.grams }, start, end, doses.sumOf { it.insulinU ?: 0.0 },
                basal.sumOf { (it.delivered ?: 0.0) * (minOf(it.end, end) - maxOf(it.start, start)) / 3_600_000.0 }, reason)
        }
    }
}
