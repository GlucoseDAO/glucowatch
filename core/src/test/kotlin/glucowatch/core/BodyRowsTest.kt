package glucowatch.core

import glucowatch.core.hrv.Beat
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BodyRowsTest {
    private val day = LocalDate.of(2026, 12, 20); private val t0 = day.atTime(2, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test fun aNightOfBeatsBecomesAFewRowsAndTheWatchIsNamed() {
        var at = t0; val beats = (0 until 1200).map { i -> val ms = if (i % 2 == 0) 1000.0 else 1040.0; at += ms.toLong(); Beat(at, ms) }
        val rows = BodyRows.beats("watch", beats, day, ZoneOffset.UTC)
        assertTrue(rows.size in 6..8, "${rows.size}"); assertTrue(rows.all { it.source == "watch" && it.kind == "hrv_rmssd" && it.valueUnit == "ms" && it.value == 40.0 && it.durationMin == 3.0 })
    }

    @Test fun theyAreInTheFileOnceAndNeverCountAsSensorOrPump() {
        val body = BodyRows.steps(listOf(StepBin(t0, 420), StepBin(t0 + MyViewSeries.BIN_MS, 0))) + BodyRows.ready(BodyRows.HRV, "health_connect:invented", listOf(t0 to 41.5, t0 + 1 to Double.NaN)) +
            BodyRows.ready(BodyRows.RESTING, "health_connect:invented", listOf(t0 to 52.0))
        assertEquals(listOf("steps", "hrv_rmssd", "resting_heart_rate"), body.map { it.kind })
        val glucose = ExportRow(t0, ExportRow.SOURCE_DEXCOM_CLARITY, ExportRow.KIND_GLUCOSE, glucoseMgdl = 120)
        val rows = ReportBody(body = body).mealRows(listOf(glucose)); val lines = ExportCsv.write(rows, ZoneOffset.UTC).lines()
        for (kind in listOf("steps", "hrv_rmssd", "resting_heart_rate")) assertEquals(1, lines.count { ",$kind," in it }, kind)
        assertTrue(lines.single { ",steps," in it }.contains(",420,steps,"))
        assertTrue(body.none(DayCoverage::counts))
        assertEquals(DayCoverage.of(listOf(glucose), day, day, ZoneOffset.UTC), DayCoverage.of(rows, day, day, ZoneOffset.UTC))
        assertTrue(ReportBody.of(ExportContent.SENSOR) { ReportBody(body = body) }.body.isEmpty())
    }

    @Test fun theResultSaysWhatItHolds() {
        assertEquals("", BodyRows.words(emptyList(), emptyList()))
        assertEquals("From the watch and health apps, in the CSV: heart rate, steps.", BodyRows.words(listOf(HeartSample(t0, 60)), BodyRows.steps(listOf(StepBin(t0, 1)))))
    }

    @Test fun aWorkoutsOwnTotalsAreAtItsEndAndOnlyThoseItHas() {
        val run = Workout("a".repeat(64), "Morning", "Run", t0, t0 + 3_600_000, 3600.0, 3400.0, 10_000.0, 120.0, null, emptyList(), summaryHeartRateMean = 148.0)
        val rows = run.exportRows(t0 - 1, t0 + 7_200_000)
        assertEquals(mapOf("workout_total_distance" to 10_000.0, "workout_total_ascent" to 120.0, "workout_moving_time" to 3400.0, "workout_mean_heart_rate" to 148.0),
            rows.filter { it.value != null }.associate { it.kind to it.value })
        assertTrue(rows.filter { it.value != null }.all { it.timeMillis == run.endMillis && it.source == "strava_fit" && it.markerType == run.id })
        assertTrue(run.exportRows(t0 - 1, t0 + 60_000).none { it.value != null }, "a report that ends inside the workout does not get its totals")
    }
}
