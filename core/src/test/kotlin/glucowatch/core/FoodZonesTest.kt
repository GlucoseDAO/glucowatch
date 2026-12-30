package glucowatch.core

import java.time.ZoneOffset
import kotlin.test.*

/** Livia's food zones, 2026-12-30 (656752322, 656753482, 656753977). */
class FoodZonesTest {
    private val day = 1_767_225_600_000L
    private val hour = 3_600_000L
    private fun row(h: Double, kind: String) = ExportRow(day + (h * hour).toLong(), ExportRow.SOURCE_CARELINK, kind)
    private fun rate(h: Double, u: Double) = row(h, ExportRow.KIND_REPORTED_BASAL).copy(basalRateUPerH = u)
    private fun meal(h: Double, g: Double) = row(h, ExportRow.KIND_MEAL).copy(carbsG = g)
    private fun bolus(h: Double, u: Double?) = row(h, ExportRow.KIND_BOLUS).copy(insulinU = u, programmedFastU = u ?: 1.0)
    private fun zones(vararg rows: ExportRow, until: Double = 24.0) = rows.toList().let { all ->
        val end = day + (until * hour).toLong()
        FoodZones.of(ReportMeal.read(all), BolusLedger.records(all), BasalDelivery.delivered(all, end), end) }
    private fun at(t: Long) = (t - day) / hour.toDouble()

    @Test fun aMealsBolusAndTheBasalOfThreeHoursEachSide() {
        val z = zones(rate(0.0, 1.0), rate(13.0, 2.0), meal(12.0, 60.0), bolus(11.8, 4.0), bolus(14.0, 9.0)).single()
        assertEquals(9.0 to 15.0, at(z.start) to at(z.end))
        assertEquals(4.0, z.bolusU, "the correction two hours later is not the meal's"); assertEquals(4 * 1.0 + 2 * 2.0, z.basalU, 1e-9)
        assertEquals(60.0 / 12, z.icr!!, 1e-9)
    }

    @Test fun foodAt14AndASnackAt16MeetAt15() {
        // The rate changes inside the overlap: each side gets what ran on it, not half of the units (astra, 656754098).
        val (food, snack) = zones(rate(0.0, 1.0), rate(14.5, 3.0), rate(15.5, 0.5), meal(14.0, 60.0), bolus(14.0, 5.0), meal(16.0, 20.0), bolus(16.0, 1.0))
        assertEquals(11.0 to 15.0, at(food.start) to at(food.end)); assertEquals(15.0 to 19.0, at(snack.start) to at(snack.end))
        assertEquals(3.5 * 1.0 + .5 * 3.0, food.basalU, 1e-9); assertEquals(.5 * 3.0 + 3.5 * .5, snack.basalU, 1e-9)
        assertEquals(60.0 / 10, food.icr!!, 1e-9); assertEquals(20.0 / (1 + 3.25), snack.icr!!, 1e-9)
    }

    @Test fun temporaryBasalsAndStopsCountAsWhatRan() {
        val temp = row(12.0, ExportRow.KIND_TEMP_BASAL).copy(basalPercent = 200.0, percentOfProfile = true, durationMin = 60.0)
        val stop = row(14.0, ExportRow.KIND_SUSPEND).copy(durationMin = 30.0)
        val base = arrayOf(rate(0.0, 1.0), meal(12.0, 60.0), bolus(12.0, 4.0))
        assertEquals(6 + 1 - .5, zones(*base, temp, stop).single().basalU, 1e-9)
        val open = zones(*base, stop.copy(durationMin = null)).single()
        assertNull(open.icr); assertEquals(InsulinResponse.Reason.BASAL, open.reason)
    }

    @Test fun aZoneWithoutItsInsulinGivesNoNumber() {
        fun why(vararg rows: ExportRow, until: Double = 24.0) = zones(*rows, until = until).first().reason
        assertEquals(InsulinResponse.Reason.NO_BOLUS, why(rate(0.0, 1.0), meal(12.0, 60.0)))
        assertEquals(InsulinResponse.Reason.UNCONFIRMED, why(rate(0.0, 1.0), meal(12.0, 60.0), bolus(12.0, null)))
        assertEquals(InsulinResponse.Reason.BASAL, why(rate(10.0, 1.0), meal(12.0, 60.0), bolus(12.0, 4.0)))
        assertEquals(InsulinResponse.Reason.TOO_RECENT, why(rate(0.0, 1.0), meal(12.0, 60.0), bolus(12.0, 4.0), until = 14.0))
    }

    @Test fun foodLoggedInPiecesIsOneMeal() {
        val z = zones(rate(0.0, 0.0), meal(12.0, 40.0), meal(12.0, 15.0), meal(12.2, 5.0), bolus(12.0, 6.0)).single()
        assertEquals(60.0, z.grams); assertEquals(10.0, z.icr!!, 1e-9)
    }

    @Test fun aSpanIsTheMeanOfItsDaysAndADayTheMeanOfItsZones() {
        val rows = (0..3).map { rate(it * 24.0, 1.0) } + listOf(meal(8.0, 48.0), bolus(8.0, 6.0), meal(18.0, 24.0), bolus(18.0, 6.0), meal(36.0, 72.0), bolus(36.0, 6.0))
        val until = day + 50 * hour
        val glucose = (0 until 600).map { GlucoseReading(day + it * 300_000L, 120, Trend.None) }
        val estimates = InsulinResponse.analyse(rows, glucose, until).estimates
        val days = InsulinDays.of(rows, estimates, ZoneOffset.UTC, day, until)
        assertEquals(listOf(3.0, 6.0, null), days.map { it.icr }); assertEquals(listOf(2, 1, 0), days.map { it.meals })
        assertEquals(4.5, InsulinDays.mean(days) { it.icr }!!.value, 1e-9, "each day once, not each meal")
        assertEquals(listOf(36.0, 30.0, null), days.map { it.units }); assertEquals(listOf(50.0, 60.0, null), days.map { it.isf })
        assertEquals(InsulinDays.Mean(55.0, 2), InsulinDays.mean(days) { it.isf }); assertEquals(listOf(2.0, 2.4, null), days.map { it.carbsPerUnit })
        val stopped = InsulinDays.of(rows + row(30.0, ExportRow.KIND_SUSPEND), emptyList(), ZoneOffset.UTC, day, until)
        assertEquals(listOf(36.0, null, null), stopped.map { it.units })
        assertNull(InsulinDays.mean(InsulinDays.of(emptyList(), emptyList(), ZoneOffset.UTC, day, until)) { it.isf })
    }
}
