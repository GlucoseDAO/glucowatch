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

    private fun at(vararg seconds: Long) = Prediction("test", seconds.map { PredictedPoint(origin + it * 1000L, it.toDouble()) })

    @Test fun `the exact point wins over a later one that rounds to the same minute`() {
        // Points at +30:00 and +30:20: the second rounds to 30 min too, but +30 asks for 1,800 s.
        val readout = ForecastReadout.pick(at(1_500, 1_800, 1_820), origin, 30)!!
        assertEquals(1_800.0, readout.point.mgdl)
        assertEquals("in 30 min", readout.label)
    }

    @Test fun `irregular timestamps pick the nearest point and label it with its own minutes`() {
        val p = at(290, 1_710, 3_670, 7_250, 36_000)
        assertEquals(1_710.0, ForecastReadout.pick(p, origin, 30)!!.point.mgdl)
        assertEquals("in 29 min", ForecastReadout.pick(p, origin, 30)!!.label)
        assertEquals(3_670.0, ForecastReadout.pick(p, origin, 60)!!.point.mgdl)
        assertEquals(7_250.0, ForecastReadout.pick(p, origin, 120)!!.point.mgdl)
    }

    @Test fun `steps that land on the same point across a gap are offered once`() {
        // Nothing between +10 and +3 h: +30, +60 and +120 would all pick the +10 or the +3 h point.
        val p = at(300, 600, 10_800, 36_000)
        val options = ForecastReadout.available(p, origin)
        assertEquals(options.size, options.map { ForecastReadout.pick(p, origin, it)!!.point.timeMillis }.toSet().size)
        assertEquals(ForecastReadout.END, options.last())
    }

    @Test fun `a forecast with one distinct point cannot cycle and keeps the remembered choice`() {
        val short = forecast(30)
        assertEquals(listOf(ForecastReadout.END), ForecastReadout.available(short, origin))
        assertEquals(false, ForecastReadout.cyclable(short, origin))
        // A remembered +120 survives a tap during a short forecast and applies again to a long one.
        assertEquals(120, ForecastReadout.next(short, origin, 120))
        val long = forecast(600)
        assertEquals(true, ForecastReadout.cyclable(long, origin))
        assertEquals("in 2 h", ForecastReadout.pick(long, origin, 120)!!.label)
    }

    @Test fun `a stored choice is restored on a long forecast`() {
        val long = forecast(600)
        for (stored in ForecastReadout.choices) {
            val readout = ForecastReadout.pick(long, origin, stored)!!
            assertEquals(stored == ForecastReadout.END, readout.end)
        }
    }
}
