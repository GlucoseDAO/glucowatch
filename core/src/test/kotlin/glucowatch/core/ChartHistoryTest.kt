package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class ChartHistoryTest {
    private val M = 60_000L; private val t0 = 1_798_500_000_000L
    private fun live(vararg minutes: Int) = minutes.map { GlucoseReading(t0 + it * M, 110, Trend.Flat) }
    private fun row(minute: Double, source: String = ExportRow.SOURCE_DEXCOM_CLARITY, mgdl: Int = 150) = ExportRow(t0 + (minute * M).toLong(), source, ExportRow.KIND_GLUCOSE, glucoseMgdl = mgdl)

    @Test fun aDownloadedMorningFillsTheHoleAndNothingElse() {
        val now = live(0, 5, 10, 60, 65)
        val stored = ChartHistory.of((0..13).map { row(it * 5 + .3) })
        val filled = stored.fill(now)
        assertEquals(14, filled.size); assertEquals(filled.sortedBy { it.timeMillis }, filled)
        assertEquals(now, filled.filter { it.mgdl == 110 }, "every live reading is kept as it was"); assertEquals(9, filled.count { it.mgdl == 150 })
        assertEquals(filled, stored.fill(filled), "a second time adds nothing")
        assertSame(now, ChartHistory().fill(now))
    }

    @Test fun thePumpsCopyOfASensorReadingIsNotDrawnBesideIt() {
        val h = ChartHistory.of(listOf(row(0.0), row(5.0), row(0.4, ExportRow.SOURCE_CARELINK, 149), row(20.0, ExportRow.SOURCE_CARELINK, 149)))
        assertEquals(listOf(150, 150, 149), h.readings.map { it.mgdl })
    }

    @Test fun aDoseTheSourceToldOfIsNotDrawnTwiceAndTwoRealOnesStayTwo() {
        fun dose(minute: Double, u: Double) = ExportRow(t0 + (minute * M).toLong(), ExportRow.SOURCE_CARELINK, ExportRow.KIND_BOLUS, insulinU = u)
        val meal = ExportRow(t0 + 30 * M, ExportRow.SOURCE_CARELINK, ExportRow.KIND_MEAL, carbsG = 40.0)
        val stored = ChartHistory.of(listOf(dose(0.5, 2.0), dose(2.0, 2.0), dose(40.0, 3.0), meal))
        assertEquals(4, stored.treatments.size)
        val filled = stored.fillTreatments(listOf(Treatment(t0, insulin = 2.0), Treatment(t0 + 30 * M, carbs = 40.0)))
        assertEquals(listOf(2.0, 2.0, 3.0), filled.filter { it.insulin > 0 }.map { it.insulin }); assertEquals(1, filled.count { it.carbs > 0 })
    }

    @Test fun oneDoseFromTwoServicesIsOne() {
        val rows = listOf(ExportRow(t0, ExportRow.SOURCE_CARELINK, ExportRow.KIND_BOLUS, insulinU = 2.0), ExportRow(t0 + 20_000, "nightscout", ExportRow.KIND_BOLUS, insulinU = 2.0))
        assertEquals(1, ChartHistory.of(rows).treatments.size)
    }
}
