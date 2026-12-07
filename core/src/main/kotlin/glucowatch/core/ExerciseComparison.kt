package glucowatch.core

import java.time.ZoneId
import java.time.Instant
import java.time.LocalDate
import kotlin.math.sqrt

object ExerciseComparison {
    data class Activity(val analysis: WorkoutAnalysis.Result, val day: Period, val during: Period, val before: Period, val after: Period)

    /** Calendar clips the activity to the selected local day. Baseline windows use native session bounds. */
    fun activity(workout: Workout, glucose: List<GlucoseReading>, rows: List<ExportRow>, zone: ZoneId,
                 date: LocalDate = Instant.ofEpochMilli(workout.startMillis).atZone(zone).toLocalDate(),
                 heartBoundaries: List<Int> = WorkoutAnalysis.defaultHeartBoundaries,
                 paceBoundaries: List<Int> = WorkoutAnalysis.defaultPaceBoundaries, asOf: Long = Long.MAX_VALUE): Activity {
        val a = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val b = minOf(date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), asOf)
        val from = maxOf(a, workout.startMillis); val end = minOf(b, maxOf(workout.startMillis + 1, workout.endMillis))
        require(end > from) { "Activity does not belong to this calendar day." }
        val knownRows = rows.filter { it.timeMillis < asOf }
        fun knownPeriod(start: Long, stop: Long, empty: Boolean = false): Period {
            val end = minOf(stop, asOf)
            return if (end <= start || empty) period(emptyList(), emptyList(), zone, start, maxOf(start + 1, end))
                else period(glucose, knownRows, zone, start, end)
        }
        return Activity(WorkoutAnalysis.analyse(workout, from, minOf(b - 1, workout.endMillis), heartBoundaries, paceBoundaries),
            knownPeriod(a, b), knownPeriod(from, end, workout.endMillis == workout.startMillis),
            knownPeriod(workout.startMillis - 3_600_000L, workout.startMillis),
            knownPeriod(workout.endMillis, workout.endMillis + 3_600_000L))
    }

    data class Period(val from: Long, val until: Long, val readings: List<GlucoseReading>, val mean: Double?, val sd: Double?,
        val ranges: RangeCounts, val bolus: Double?, val basal: ReportBasalEstimate, val carbs: Double?, val pumpEvents: Int,
        val recordedBasal: Double? = null) {
        val totalInsulin get() = (recordedBasal ?: basal.units)?.let { basal -> bolus?.let { basal + it } }
    }
    fun period(glucose: List<GlucoseReading>, rows: List<ExportRow>, zone: ZoneId, from: Long, until: Long): Period {
        require(until > from)
        val readings = glucose.filter { it.timeMillis in from until until }.distinctBy { it.timeMillis }.sortedBy { it.timeMillis }
        val mean = readings.takeIf { it.isNotEmpty() }?.map { it.mgdl }?.average()
        val sd = mean?.let { avg -> if (readings.size > 1) sqrt(readings.sumOf { (it.mgdl - avg) * (it.mgdl - avg) } / (readings.size - 1)) else null }
        val selected = rows.filter { it.timeMillis in from until until }.distinctBy { it.identity() }
        val pump = selected.count { it.source == ExportRow.SOURCE_CARELINK && it.kind !in setOf(ExportRow.KIND_GLUCOSE, ExportRow.KIND_CALIBRATION, ExportRow.KIND_METER) }
        val meals = ReportMeal.read(selected)
        val measured = selected.filter { it.kind == ExportRow.KIND_BASAL_DELIVERY && it.insulinU != null }
        val boluses = BolusLedger.allRecords(rows)
        val hasBolus = boluses.any { it.timeMillis in from until until ||
            (BolusLedger.extended(it) && it.durationMin?.let { duration -> it.timeMillis + duration * 60_000 > from && it.timeMillis < until } == true) }
        return Period(from, until, readings, mean, sd, readings.fold(RangeCounts()) { a, b -> a + RangeCounts.of(b.mgdl) },
            if (pump > 0 || hasBolus) BolusLedger.unitsBetween(boluses, from, until) else null,
            ReportBasalEstimate.build(rows, zone, from, until),
            if (meals.isNotEmpty() || pump > 0) meals.sumOf { it.grams } else null, pump,
            measured.takeIf { it.isNotEmpty() }?.sumOf { it.insulinU!! })
    }
}
