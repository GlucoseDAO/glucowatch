package glucowatch.core

import java.time.ZoneOffset
import kotlin.test.*

/** Livia's food zones, 2026-12-30 (656752322, 656753482, 656753977). */
class FoodZonesTest {
    /** The record of these cases is unbroken; [FoodZonesTest] has those where it is not. */
    private val whole=listOf(Long.MIN_VALUE..Long.MAX_VALUE)
    private fun analyse(rows: List<ExportRow>,glucose: List<GlucoseReading>,now: Long=Long.MAX_VALUE)=InsulinResponse.analyse(rows,glucose,now,whole)
    private val day = 1_767_225_600_000L
    private val hour = 3_600_000L
    private fun row(h: Double, kind: String) = ExportRow(day + (h * hour).toLong(), ExportRow.SOURCE_CARELINK, kind)
    private fun rate(h: Double, u: Double) = row(h, ExportRow.KIND_REPORTED_BASAL).copy(basalRateUPerH = u)
    private fun meal(h: Double, g: Double) = row(h, ExportRow.KIND_MEAL).copy(carbsG = g)
    private fun bolus(h: Double, u: Double?) = row(h, ExportRow.KIND_BOLUS).copy(insulinU = u, programmedFastU = u ?: 1.0)
    private fun zones(vararg rows: ExportRow, until: Double = 24.0) = rows.toList().let { all ->
        val end = day + (until * hour).toLong()
        FoodZones.of(ReportMeal.read(all), BolusLedger.records(all), BasalDelivery.delivered(all, end), end, whole) }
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

    /** Astra's review, 2026-12-30 (656769679), this and the next two. */
    @Test fun twoMealsWithABolusEachStayTwoHoweverClose() {
        val (one, two) = zones(rate(0.0, 0.0), meal(12.0, 40.0), bolus(12.0, 4.0), meal(12.2, 20.0), bolus(12.2, 1.0))
        assertEquals(listOf(10.0, 20.0), listOf(one.icr, two.icr)); assertEquals(one.end, two.start)
    }

    /** One meal logged twice with a split bolus, or two equal meals: the same rows (astra, 656773809). */
    @Test fun equalFoodFromTwoSourcesIsNeitherOneMealNorTwo() {
        val clarity = meal(12.2, 30.0).copy(source = ExportRow.SOURCE_DEXCOM_CLARITY)
        val rows = listOf(rate(0.0, 1.0), rate(24.0, 1.0), meal(12.0, 30.0), bolus(12.0, 3.0), clarity, bolus(12.2, 3.0), meal(19.0, 50.0), bolus(19.0, 4.0))
        val z = zones(*rows.toTypedArray())
        assertEquals(listOf(InsulinResponse.Reason.TWICE, InsulinResponse.Reason.TWICE, null), z.map { it.reason }); assertEquals(listOf(30.0, 30.0, 50.0), z.map { it.grams }, "both entries stay")
        assertEquals(5.0, z.last().icr!!, 1e-9, "another meal of the day keeps its number")
        val oneBolus = zones(*(rows - rows[5]).toTypedArray()); assertEquals(InsulinResponse.Reason.TWICE, oneBolus.first().reason); assertNull(oneBolus.first().icr)
        val day = InsulinDays.of(rows, emptyList(), ZoneOffset.UTC, day, day + 24 * hour, whole).single()
        assertEquals(34.0, day.units); assertNull(day.carbs); assertNull(day.carbsPerUnit)
        // The same pair at 23:54 and 00:06, on two days (astra, 656779357), also when only the second day is asked for.
        val pair = listOf(rate(0.0, 1.0), rate(24.0, 1.0), rate(48.0, 1.0), meal(12.0, 50.0), bolus(12.0, 4.0), meal(23.9, 30.0), bolus(23.9, 3.0), clarity.copy(timeMillis = this.day + 24 * hour + 360_000), bolus(24.1, 3.0))
        fun span(first: Int) = InsulinDays.of(pair, emptyList(), ZoneOffset.UTC, this.day + first * 24 * hour, this.day + 48 * hour, whole)
        assertEquals(listOf(31.0, 27.0), span(0).map { it.units }); assertEquals(listOf(null, null), span(0).map { it.carbsPerUnit }); assertNull(InsulinDays.mean(span(0)) { it.carbsPerUnit })
        assertNull(span(1).single().carbs); assertEquals(listOf(null, InsulinResponse.Reason.TWICE, InsulinResponse.Reason.TWICE), zones(*pair.toTypedArray(), until = 48.0).map { it.reason })
        // The same source twice, other grams, or half an hour between them: no doubt.
        assertTrue(FoodZones.twice(ReportMeal.read(listOf(meal(12.0, 30.0), meal(12.2, 30.0), clarity.copy(carbsG = 31.0), meal(13.0, 31.0)))).isEmpty())
    }

    @Test fun oneRateAndSilenceAreNoDay() {
        val glucose = (0 until 600).map { GlucoseReading(day + it * 300_000L, 120, Trend.None) }; val until = day + 50 * hour
        fun days(rows: List<ExportRow>, files: List<LongRange>) = InsulinDays.of(rows, emptyList(), ZoneOffset.UTC, day, until, DayCoverage.pumpRecord(rows, files)).map { it.units }
        val whole = listOf(day..day + 48 * hour)
        assertEquals(listOf(null, null, null), days(listOf(rate(0.0, 1.0)), whole)); assertEquals(listOf(null, null, null), days(listOf(rate(0.0, 1.0)), emptyList()))
        val told = listOf(rate(0.0, 1.0), rate(8.0, 1.0), rate(16.0, 1.0), rate(24.0, 1.0))
        assertEquals(listOf(24.0, null, null), days(told, whole), "one file from midnight to midnight"); assertEquals(listOf(null, null, null), days(told, emptyList()), "no file says that nothing is missing between them")
        val eaten = told + meal(12.0, 60.0) + bolus(12.0, 4.0)
        assertEquals(6.0, InsulinResponse.analyse(eaten, glucose, until, DayCoverage.pumpRecord(eaten, whole)).estimates.single().icr!!, 1e-9)
        val alone = InsulinResponse.analyse(eaten, glucose, until); assertTrue(alone.estimates.isEmpty()); assertEquals(InsulinResponse.Reason.RECORD, alone.windows.single().reason)
    }

    @Test fun afterAStopWithoutAnEndAMealsBasalIsNotAssumed() {
        val rows = arrayOf(rate(0.0, 1.0), row(1.0, ExportRow.KIND_SUSPEND), meal(12.0, 60.0), bolus(12.0, 4.0))
        assertEquals(InsulinResponse.Reason.BASAL, zones(*rows).single().reason)
        assertEquals(6.0, zones(*rows, rate(6.0, 1.0)).single().icr!!, 1e-9, "a rate of the file at six says it gives again")
    }

    @Test fun aSpanIsTheMeanOfItsDaysAndADayTheMeanOfItsZones() {
        val rows = (0..3).map { rate(it * 24.0, 1.0) } + listOf(meal(8.0, 48.0), bolus(8.0, 6.0), meal(18.0, 24.0), bolus(18.0, 6.0), meal(36.0, 72.0), bolus(36.0, 6.0))
        val until = day + 50 * hour
        val glucose = (0 until 600).map { GlucoseReading(day + it * 300_000L, 120, Trend.None) }
        val estimates = analyse(rows, glucose, until).estimates
        val days = InsulinDays.of(rows, estimates, ZoneOffset.UTC, day, until, whole)
        assertEquals(listOf(3.0, 6.0, null), days.map { it.icr }); assertEquals(listOf(2, 1, 0), days.map { it.meals })
        assertEquals(4.5, InsulinDays.mean(days) { it.icr }!!.value, 1e-9, "each day once, not each meal")
        assertEquals(listOf(36.0, 30.0, null), days.map { it.units }); assertEquals(listOf(50.0, 60.0, null), days.map { it.isf })
        assertEquals(InsulinDays.Mean(55.0, 2), InsulinDays.mean(days) { it.isf }); assertEquals(listOf(2.0, 2.4, null), days.map { it.carbsPerUnit })
        val stopped = InsulinDays.of(rows + row(30.0, ExportRow.KIND_SUSPEND), emptyList(), ZoneOffset.UTC, day, until, whole)
        assertEquals(listOf(36.0, null, null), stopped.map { it.units })
        assertNull(InsulinDays.mean(InsulinDays.of(emptyList(), emptyList(), ZoneOffset.UTC, day, until, whole)) { it.isf })
    }
}
