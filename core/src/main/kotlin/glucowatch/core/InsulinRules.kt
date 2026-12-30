package glucowatch.core

import java.time.Instant
import java.time.ZoneId

/**
 * The manual starting estimates from a day's whole insulin, basal and boluses: ISF about 1800 / units, ICR about 500 / units (Livia,
 * 2026-12-30). Rules of thumb: sources use 1500 to 2200 and 400 to 500, by the insulin and the person. They stand beside what the data
 * shows and never go into it.
 */
data class InsulinRules(val dailyU: Double, val days: Int) {
    val isf get() = ISF_RULE / dailyU
    val icr get() = ICR_RULE / dailyU

    companion object {
        const val ISF_RULE = 1800
        const val ICR_RULE = 500

        /** The mean of the whole days between [from] and [until] whose insulin is all known; null when there is none. */
        fun of(rows: List<ExportRow>, zone: ZoneId, from: Long, until: Long): InsulinRules? {
            val spans = BasalDelivery.delivered(rows, until)
            val boluses = BolusLedger.records(rows)
            var day = Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
            if (day.atStartOfDay(zone).toInstant().toEpochMilli() < from) day = day.plusDays(1)
            val totals = mutableListOf<Double>()
            while (true) {
                val a = day.atStartOfDay(zone).toInstant().toEpochMilli()
                day = day.plusDays(1)
                val b = day.atStartOfDay(zone).toInstant().toEpochMilli()
                if (b > until) break
                val ran = spans.filter { it.start < b && it.end > a }
                if (ran.isEmpty() || ran.first().start > a || ran.last().end < b || ran.any { it.delivered == null }) continue
                if (boluses.any { it.timeMillis in a until b && it.insulinU == null }) continue
                totals += ran.sumOf { it.delivered!! * (minOf(it.end, b) - maxOf(it.start, a)) / 3_600_000.0 } + BolusLedger.unitsBetween(boluses, a, b)
            }
            return totals.takeIf { it.isNotEmpty() }?.average()?.takeIf { it > 0 }?.let { InsulinRules(it, totals.size) }
        }
    }
}
