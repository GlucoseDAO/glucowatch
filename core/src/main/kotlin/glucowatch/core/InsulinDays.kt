package glucowatch.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The numbers of each day (Livia, 2026-12-30, decisions D60 and D61). Over several days each is the mean of the days, so that a day
 * with many meals weighs no more than another.
 */
object InsulinDays {
    /** ISF = 1800 / the day's insulin, in mg/dL per unit. A rule of thumb for rapid-acting insulin; the constant is no one's own. */
    const val ISF_RULE = 1800

    /** [units]: all insulin of a whole day, boluses and basal; null where not all of it is known, or the pump's record has a break. [carbs]: null where the same food may be there twice. [icr]: the mean of [meals] food zones. */
    data class Day(val date: LocalDate, val units: Double?, val carbs: Double?, val icr: Double?, val meals: Int) {
        val isf get() = units?.takeIf { it > 0 }?.let { ISF_RULE / it }
        val carbsPerUnit get() = if (carbs != null && carbs > 0) units?.takeIf { it > 0 }?.let { carbs / it } else null
    }
    data class Mean(val value: Double, val days: Int)
    fun mean(days: List<Day>, value: (Day) -> Double?): Mean? = days.mapNotNull(value).takeIf { it.isNotEmpty() }?.let { Mean(it.average(), it.size) }

    fun of(rows: List<ExportRow>, estimates: List<InsulinResponse.Estimate>, zone: ZoneId, from: Long, until: Long, record: List<LongRange>): List<Day> {
        fun date(t: Long) = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
        val ran = BasalDelivery.delivered(rows, until)
        val boluses = BolusLedger.records(rows)
        val disconnects = rows.filter { it.kind == "pump_disconnected" }
        // Looked for before the days are parted: the two entries may lie on both sides of midnight.
        val food = ReportMeal.read(rows); val unsure = FoodZones.twice(food)
        val meals = food.filter { it.timeMillis in from until until }.groupBy { date(it.timeMillis) }
        val zones = estimates.filter { it.icr != null && it.time in from until until }.groupBy { date(it.time) }
        return generateSequence(date(from)) { it.plusDays(1) }.takeWhile { it <= date(until - 1) }.map { day ->
            val a = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val b = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val basal = ran.filter { it.start < b && it.end > a }
            val known = a >= from && b <= until && record.any { a >= it.first && b <= it.last } && basal.isNotEmpty() && basal.first().start <= a && basal.last().end >= b &&
                basal.none { it.delivered == null } && boluses.none { it.timeMillis in a until b && it.insulinU == null } &&
                !WorkoutAnnotations.disconnected(disconnects, a, b)
            val units = if (!known) null else BolusLedger.unitsBetween(boluses, a, b) +
                basal.sumOf { it.delivered!! * (minOf(it.end, b) - maxOf(it.start, a)) / 3_600_000.0 }
            val icrs = zones[day].orEmpty().mapNotNull { it.icr }
            Day(day, units, meals[day].orEmpty().let { eaten -> if (eaten.none(unsure::contains)) eaten.sumOf { it.grams } else null }, icrs.takeIf { it.isNotEmpty() }?.average(), icrs.size)
        }.toList()
    }
}
