package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MyViewTest {
    @Test fun `the order survives a round trip and fills in tracks it does not name`() {
        val order = listOf(MyViewTrack.STEPS, MyViewTrack.GLUCOSE, MyViewTrack.HEART_RATE)
        val decoded = MyViewChoice.decodeOrder(MyViewChoice.encodeOrder(order))
        assertEquals(order, decoded.take(3))
        assertEquals(MyViewTrack.entries.toSet(), decoded.toSet())
        assertEquals(MyViewTrack.entries.size, decoded.size)
        assertEquals(MyViewTrack.entries, MyViewChoice.decodeOrder(null))
        assertEquals(MyViewTrack.entries, MyViewChoice.decodeOrder("nonsense,glucose,glucose"))
    }

    @Test fun `ticks round trip, and an empty selection stays empty`() {
        assertEquals(MyViewChoice.DEFAULT_SHOWN, MyViewChoice.decodeShown(null))
        assertEquals(emptySet(), MyViewChoice.decodeShown(MyViewChoice.encodeShown(emptySet())))
        val some = setOf(MyViewTrack.INSULIN, MyViewTrack.STEPS)
        assertEquals(some, MyViewChoice.decodeShown(MyViewChoice.encodeShown(some)))
    }

    @Test fun `only ticked tracks become lanes, meals and insulin share one, forecast is none`() {
        val choice = MyViewChoice(
            order = listOf(MyViewTrack.INSULIN, MyViewTrack.HEART_RATE, MyViewTrack.FORECAST, MyViewTrack.GLUCOSE, MyViewTrack.MEALS, MyViewTrack.STEPS),
            shown = setOf(MyViewTrack.INSULIN, MyViewTrack.MEALS, MyViewTrack.GLUCOSE, MyViewTrack.FORECAST),
        )
        assertEquals(listOf(MyViewLane.EVENTS, MyViewLane.GLUCOSE), choice.lanes())
        assertEquals("Meals and insulin", choice.eventsTitle())
        assertEquals("Meals", choice.copy(shown = setOf(MyViewTrack.MEALS)).eventsTitle())
        assertEquals("Insulin", choice.copy(shown = setOf(MyViewTrack.INSULIN)).eventsTitle())
        assertEquals(emptyList(), choice.copy(shown = setOf(MyViewTrack.FORECAST)).lanes())
    }

    @Test fun `moving a track reorders, and bad indices change nothing`() {
        val choice = MyViewChoice()
        val moved = choice.moved(0, 2)
        assertEquals(listOf(MyViewTrack.HEART_RATE, MyViewTrack.STEPS, MyViewTrack.GLUCOSE), moved.order.take(3))
        assertEquals(choice, choice.moved(0, 99))
        assertEquals(choice, choice.moved(-1, 0))
    }

    @Test fun `a cursor in a gap shows no glucose`() {
        val readings = listOf(GlucoseReading(0, 100, Trend.Flat), GlucoseReading(5 * 60_000L, 110, Trend.Flat), GlucoseReading(60 * 60_000L, 150, Trend.Flat))
        assertEquals(110, MyViewSeries.glucoseAt(readings, 6 * 60_000L)?.mgdl)
        assertNull(MyViewSeries.glucoseAt(readings, 30 * 60_000L))
        assertNull(MyViewSeries.heartAt(emptyList(), 0))
    }

    @Test fun `the forecast is read between its points and not outside them`() {
        val p = Prediction("t", listOf(PredictedPoint(0, 100.0), PredictedPoint(10 * 60_000L, 120.0)))
        assertEquals(110.0, MyViewSeries.forecastAt(p, 5 * 60_000L)!!, 1e-9)
        assertEquals(100.0, MyViewSeries.forecastAt(p, 0)!!, 1e-9)
        assertNull(MyViewSeries.forecastAt(p, 11 * 60_000L))
        assertNull(MyViewSeries.forecastAt(p, -1))
        assertNull(MyViewSeries.forecastAt(null, 0))
    }

    @Test fun `an interval across two bins is shared by its time in each`() {
        val bin = MyViewSeries.BIN_MS
        val bins = MyViewSeries.stepBins(listOf(StepInterval(bin - bin / 4, bin + bin / 4, 400.0), StepInterval(3 * bin, 3 * bin, 50.0)), 0, 4 * bin)
        assertEquals(listOf(StepBin(0, 200), StepBin(bin, 200), StepBin(3 * bin, 50)), bins)
        assertEquals(bins[1], MyViewSeries.stepsAt(bins, bin + 1))
        assertNull(MyViewSeries.stepsAt(bins, 2 * bin))
        assertEquals(emptyList(), MyViewSeries.stepBins(emptyList(), 0, bin))
    }

    @Test fun `demo steps are deterministic, binned, and walk after meals`() {
        val now = 1_700_000_000_000L
        val a = DemoData.steps(now, 6)
        assertEquals(a, DemoData.steps(now, 6))
        assertEquals(24, a.size)
        assertTrue(a.all { it.startMillis % MyViewSeries.BIN_MS == 0L && it.count >= 0 })
        assertTrue(DemoData.steps(now, 24).any { it.count > 900 }, "a walk somewhere in a day")
    }
}
