package glucowatch.core

/**
 * The ICR of each meal from its food zone (Livia, 2026-12-30, decision D60): the meal's carbs over its bolus and all the basal delivered from 3 h
 * before it to 3 h after it, changes included. Where two zones meet, the time between the meals is split in half, so no basal is
 * counted twice and each meal keeps its own result.
 */
object FoodZones {
    const val REACH = 3 * 3_600_000L
    /** A bolus this close to a meal is that meal's; with two meals near, the nearer one's. A later correction is none. */
    const val BOLUS = 30 * 60_000L
    /** Food logged in pieces this close together is one meal. */
    const val ONE_MEAL = 15 * 60_000L

    data class Zone(val meal: Long, val grams: Double, val start: Long, val end: Long, val bolusU: Double, val basalU: Double,
        val reason: InsulinResponse.Reason?) {
        val units get() = bolusU + basalU
        val icr get() = if (reason == null) grams / units else null
    }

    /** [boluses] and [ran] are what was delivered up to [until] ([BolusLedger.records], [BasalDelivery.delivered]). */
    fun of(meals: List<ReportMeal>, boluses: List<ExportRow>, ran: List<BasalSpan>, until: Long,
        disconnected: (Long, Long) -> Boolean = { _, _ -> false }): List<Zone> {
        val groups = mutableListOf<MutableList<ReportMeal>>()
        meals.sortedBy { it.timeMillis }.forEach { m ->
            if (groups.lastOrNull()?.let { m.timeMillis - it.first().timeMillis <= ONE_MEAL } == true) groups.last() += m else groups += mutableListOf(m)
        }
        val times = groups.map { it.first().timeMillis }
        val own = boluses.groupBy { b -> times.withIndex().minByOrNull { kotlin.math.abs(it.value - b.timeMillis) }?.takeIf { kotlin.math.abs(it.value - b.timeMillis) <= BOLUS }?.index }
        return groups.mapIndexed { i, group ->
            val at = times[i]
            val start = maxOf(at - REACH, times.getOrNull(i - 1)?.let { it + (at - it) / 2 } ?: Long.MIN_VALUE)
            val end = minOf(at + REACH, times.getOrNull(i + 1)?.let { at + (it - at) / 2 } ?: Long.MAX_VALUE)
            val basal = ran.filter { it.start < end && it.end > start }
            val doses = own[i].orEmpty()
            val reason = when {
                end > until -> InsulinResponse.Reason.TOO_RECENT
                doses.any { it.insulinU == null } -> InsulinResponse.Reason.UNCONFIRMED
                doses.none { it.insulinU!! > 0 } -> InsulinResponse.Reason.NO_BOLUS
                disconnected(start, end) -> InsulinResponse.Reason.DISCONNECTED
                basal.isEmpty() || basal.first().start > start || basal.last().end < end || basal.any { it.delivered == null } -> InsulinResponse.Reason.BASAL
                else -> null
            }
            Zone(at, group.sumOf { it.grams }, start, end, doses.sumOf { it.insulinU ?: 0.0 },
                basal.sumOf { (it.delivered ?: 0.0) * (minOf(it.end, end) - maxOf(it.start, start)) / 3_600_000.0 }, reason)
        }
    }
}
