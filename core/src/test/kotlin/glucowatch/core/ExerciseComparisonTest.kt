package glucowatch.core

import java.time.ZoneId
import java.time.Instant
import java.time.LocalDate
import kotlin.test.*

class ExerciseComparisonTest {
    @Test fun nonCarelinkDosesAppearWithoutRelabellingOrDuplicatingNativeDoses() {
        val start = Instant.parse("2026-11-03T10:00:00Z").toEpochMilli()
        val native = ExportRow(start, ExportRow.SOURCE_CARELINK, ExportRow.KIND_BOLUS, insulinU = 2.0)
        val logged = native.copy(timeMillis = start + 300_000, source = "phone_log", insulinU = 1.5)
        val rows = listOf(native, native.copy(source = "nightscout"), logged, logged,
            ExportRow(start, "nightscout", ExportRow.KIND_REPORTED_BASAL, basalRateUPerH = 1.0))
        val all = BolusLedger.allRecords(rows)
        assertEquals(listOf(ExportRow.SOURCE_CARELINK, "phone_log"), all.map { it.source })
        assertEquals(3.5, ReportBolus.read(rows).sumOf { it.total })
        val period = ExerciseComparison.period(emptyList(), rows, ZoneId.of("UTC"), start, start + 3_600_000)
        assertEquals(3.5, period.bolus)
        assertEquals(4.5, period.totalInsulin)
        assertEquals(1, BolusLedger.records(rows).size)
        assertEquals(1.5, ExerciseComparison.period(emptyList(), listOf(logged), ZoneId.of("UTC"), start, start + 3_600_000).bolus)
    }

    @Test fun measuredBasalIsNeverAddedToTheRateEstimateAndSensorMealsRemainVisible() {
        val start = Instant.parse("2026-11-03T10:00:00Z").toEpochMilli()
        val rows = listOf(
            ExportRow(start, ExportRow.SOURCE_CARELINK, ExportRow.KIND_REPORTED_BASAL, basalRateUPerH = 1.0),
            ExportRow(start, ExportRow.SOURCE_CARELINK, ExportRow.KIND_BASAL_DELIVERY, insulinU = 2.0),
            ExportRow(start, ExportRow.SOURCE_CARELINK, ExportRow.KIND_BOLUS, insulinU = 3.0))
        val p = ExerciseComparison.period(emptyList(), rows + rows, ZoneId.of("UTC"), start, start + 3_600_000)
        assertEquals(2.0, p.recordedBasal)
        assertEquals(1.0, p.basal.units)
        assertEquals(5.0, p.totalInsulin)
        val meal = ExportRow(start, "clarity", ExportRow.KIND_MEAL, carbsG = 10.0)
        assertEquals(10.0, ExerciseComparison.period(emptyList(), listOf(meal), ZoneId.of("UTC"), start, start + 1).carbs)
    }

    @Test fun liveDayStopsAtTheRefreshTimeAndDoesNotEstimateFutureBasal() {
        val start = Instant.parse("2026-11-03T10:00:00Z").toEpochMilli()
        val w = Workout("a", "Ongoing", "Run", start, start + 3_600_000, null, null, null, null, null, emptyList())
        val midnight = start - 10 * 3_600_000L
        val rows = listOf(ExportRow(midnight, ExportRow.SOURCE_CARELINK, ExportRow.KIND_REPORTED_BASAL, basalRateUPerH = 1.0))
        val result = ExerciseComparison.activity(w, emptyList(), rows, ZoneId.of("UTC"), asOf = start + 1_800_000)
        assertEquals(start + 1_800_000, result.day.until)
        assertEquals(10.5, result.day.basal.units)
        assertEquals(.5, result.during.basal.units)
        assertNull(result.after.basal.units)
    }

    @Test fun zeroDurationSummaryDoesNotInventDuringActivityObservations() {
        val start = Instant.parse("2026-11-03T10:00:00Z").toEpochMilli()
        val w = Workout("a", "Summary", "Yoga", start, start, 0.0, null, null, null, null, emptyList())
        val result = ExerciseComparison.activity(w, listOf(GlucoseReading(start, 100, Trend.None)), emptyList(), ZoneId.of("UTC"))
        assertNull(result.during.mean)
        assertEquals(100.0, result.day.mean)
    }

    @Test fun selectedCalendarDayClipsActivityButKeepsBeforeAndAfterAtNativeSessionBounds() {
        val start = Instant.parse("2026-11-03T23:30:00Z").toEpochMilli()
        val w = Workout("a", "Night run", "Run", start, start + 3_600_000, null, null, null, null, null, emptyList())
        val glucose = listOf(GlucoseReading(start - 1, 90, Trend.None), GlucoseReading(start, 100, Trend.None),
            GlucoseReading(start + 1_800_000, 150, Trend.None), GlucoseReading(w.endMillis, 200, Trend.None))
        val result = ExerciseComparison.activity(w, glucose, emptyList(), ZoneId.of("UTC"), LocalDate.of(2026, 11, 4))
        assertEquals(150.0, result.during.mean)
        assertEquals(90.0, result.before.mean)
        assertEquals(200.0, result.after.mean)
        assertEquals(175.0, result.day.mean)
        assertEquals(start + 1_800_000, result.during.from)
        assertEquals(w.endMillis, result.during.until)
        assertTrue(result.analysis.heart.isEmpty())
        assertNull(result.during.bolus)
    }

    @Test fun absentSensorAndPumpDataStayUnavailable() {
        val p = ExerciseComparison.period(emptyList(), emptyList(), ZoneId.of("UTC"), 1000, 2000)
        assertNull(p.mean); assertNull(p.bolus); assertNull(p.basal.units); assertNull(p.carbs)
    }
    @Test fun glucoseUsesObservedSamplesAndHalfOpenBoundaries() {
        val p = ExerciseComparison.period(listOf(GlucoseReading(1000, 70, Trend.None), GlucoseReading(1500, 180, Trend.None), GlucoseReading(2000, 300, Trend.None)), emptyList(), ZoneId.of("UTC"), 1000, 2000)
        assertEquals(125.0, p.mean); assertEquals(2, p.ranges.inRange); assertEquals(2, p.readings.size)
    }
}
