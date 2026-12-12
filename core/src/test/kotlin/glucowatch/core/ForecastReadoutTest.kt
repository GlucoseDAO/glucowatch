package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ForecastReadoutTest {
    private val origin = 1_000_000_000L

    /** Five-minute points from +5 to [minutes]; the value is the minute count, so the pick is easy to read. */
    private fun forecast(minutes: Int) = Prediction("test",
        (5..minutes step 5).map { PredictedPoint(origin + it * 60_000L, 100.0 + it) })

    @Test fun `the default is thirty minutes ahead, not the end of a ten-hour forecast`() {
        val readout = ForecastReadout.pick(forecast(600), origin, ForecastReadout.DEFAULT)!!
        assertEquals(130.0, readout.point.mgdl)
        assertEquals("in 30 min", readout.label)
    }

    @Test fun `the end is the last point and says so`() {
        val readout = ForecastReadout.pick(forecast(600), origin, ForecastReadout.END)!!
        assertEquals(700.0, readout.point.mgdl)
        assertEquals("in 10 h · end", readout.label)
    }

    @Test fun `a step past a short forecast shows its last point with its own minutes`() {
        val readout = ForecastReadout.pick(forecast(20), origin, 30)!!
        assertEquals(120.0, readout.point.mgdl)
        assertEquals("in 20 min", readout.label)
    }

    @Test fun `a tap cycles thirty, sixty, two hours, the end, then back`() {
        val p = forecast(600)
        val seen = generateSequence(30) { ForecastReadout.next(p, origin, it) }.take(5).toList()
        assertEquals(listOf(30, 60, 120, ForecastReadout.END, 30), seen)
        assertEquals("in 2 h", ForecastReadout.pick(p, origin, 120)!!.label)
    }

    @Test fun `steps a forecast cannot reach are skipped`() {
        val p = forecast(60)
        assertEquals(listOf(30, ForecastReadout.END), ForecastReadout.available(p, origin))
        assertEquals(ForecastReadout.END, ForecastReadout.next(p, origin, 30))
        assertEquals(30, ForecastReadout.next(p, origin, ForecastReadout.END))
        // A remembered 120 from a longer model moves on to the start.
        assertEquals(30, ForecastReadout.next(p, origin, 120))
    }

    @Test fun `no forecast, no number`() {
        assertNull(ForecastReadout.pick(null, origin, 30))
        assertNull(ForecastReadout.pick(Prediction("test", emptyList()), origin, 30))
    }
}
