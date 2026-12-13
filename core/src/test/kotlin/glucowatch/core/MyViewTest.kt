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

    private val min = 60_000L
    private val t0 = 1_700_000_000_000L - 1_700_000_000_000L % (5 * 60_000L)
    private val readings = listOf(GlucoseReading(t0 - 5 * min, 95, Trend.Flat), GlucoseReading(t0, 100, Trend.Flat))
    private val forecast = Prediction("t", listOf(PredictedPoint(t0 + 5 * min, 130.0), PredictedPoint(t0 + 30 * min, 150.0)))

    @Test fun `the latest reading's time is measured, after it the forecast or the latest reading dated`() {
        // The review's example: 100 measured, 130 forecast at +5 min.
        assertEquals(GlucoseAtCursor(100.0, false), MyViewCursor.glucose(readings, forecast, true, t0))
        assertEquals(GlucoseAtCursor(130.0, true), MyViewCursor.glucose(readings, forecast, true, t0 + 5 * min))
        MyViewCursor.glucose(readings, forecast, true, t0 + 5 * min + 1)!!.let { assertTrue(it.forecast); assertEquals(130.0, it.mgdl, 0.01) }
        // No forecast covers the time (before its first point, after its last, or not ticked): the latest reading,
        // dated, never as if measured at the cursor.
        assertEquals(GlucoseAtCursor(100.0, false, heldFrom = t0), MyViewCursor.glucose(readings, forecast, true, t0 + 1))
        assertEquals(GlucoseAtCursor(100.0, false, heldFrom = t0), MyViewCursor.glucose(readings, forecast, false, t0 + 5 * min))
        assertEquals(GlucoseAtCursor(100.0, false, heldFrom = t0), MyViewCursor.glucose(readings, forecast, true, t0 + 31 * min))
        assertNull(MyViewCursor.glucose(emptyList(), forecast, true, t0))
    }

    @Test fun `just outside either forecast end, glucose is held only up to now`() {
        val now = t0 + 2 * min   // the latest reading is two minutes old
        // Before the forecast's first point and before now: the latest reading, dated.
        assertEquals(GlucoseAtCursor(100.0, false, heldFrom = t0), MyViewCursor.glucose(readings, forecast, true, now - 1, now = now))
        assertEquals(GlucoseAtCursor(100.0, false, heldFrom = t0), MyViewCursor.glucose(readings, forecast, true, now, now = now))
        // After now and before the forecast's first point: nothing, as every other lane after now (#44 review).
        assertNull(MyViewCursor.glucose(readings, forecast, true, t0 + 5 * min - 1, now = now))
        // On both ends the forecast itself.
        assertEquals(true, MyViewCursor.glucose(readings, forecast, true, t0 + 5 * min, now = now)?.forecast)
        assertEquals(true, MyViewCursor.glucose(readings, forecast, true, t0 + 30 * min, now = now)?.forecast)
        // Just beyond its last point: nothing, never the old reading.
        assertNull(MyViewCursor.glucose(readings, forecast, true, t0 + 30 * min + 1, now = now))
        assertNull(MyViewCursor.read(MyViewChoice(), MyViewSeriesData(readings, forecast), t0 + 31 * min, now).glucose)
    }

    @Test fun `glucose older than the drawn range is not held over`() {
        val now = t0 + 7 * 60 * min
        val since = now - 6 * 60 * min
        assertNull(MyViewCursor.glucose(readings, null, true, now, since))
        val read = MyViewCursor.read(MyViewChoice(), MyViewSeriesData(readings, heart = listOf(HeartSample(now - min, 80))), now, now, since)
        assertNull(read.glucose); assertEquals(80, read.heart?.bpm)
        assertEquals(now, MyViewCursor.resting(now, since, now), "the cursor still sits at now")
    }

    @Test fun `other lanes end at the clock, not at the latest glucose`() {
        val now = t0 + 5 * min   // glucose is five minutes old
        val data = MyViewSeriesData(readings, forecast, heart = listOf(HeartSample(now - min, 74)),
            steps = listOf(StepBin(now - now % MyViewSeries.BIN_MS, 300)))
        val choice = MyViewChoice()
        val atNow = MyViewCursor.read(choice, data, now, now)
        assertEquals(74, atNow.heart?.bpm, "a current heart sample stays current")
        assertEquals(300, atNow.steps?.count)
        assertEquals(true, atNow.glucose?.forecast, "glucose after its latest reading is the forecast")
        val later = MyViewCursor.read(choice, data, now + 1, now)
        assertNull(later.heart); assertNull(later.steps)
    }

    @Test fun `the leading value is the first ticked lane`() {
        val heartOnly = MyViewChoice(shown = setOf(MyViewTrack.HEART_RATE))
        assertEquals(MyViewLane.HEART_RATE, MyViewCursor.primary(heartOnly))
        assertNull(MyViewCursor.read(heartOnly, MyViewSeriesData(readings, forecast), t0, t0).glucose, "no glucose when it is not ticked")
        assertEquals(MyViewLane.GLUCOSE, MyViewCursor.primary(MyViewChoice()))
        assertEquals(MyViewLane.STEPS, MyViewCursor.primary(MyViewChoice(order = listOf(MyViewTrack.STEPS) + MyViewTrack.entries)))
        assertNull(MyViewCursor.primary(MyViewChoice(shown = emptySet())))
    }

    @Test fun `unticked meals and doses are never read, and automatic doses are not named`() {
        val data = MyViewSeriesData(meals = listOf(t0 to 45.0), doses = listOf(Treatment(t0, insulin = 4.5), Treatment(t0 + min, insulin = 0.3, automatic = true)))
        val mealsOnly = MyViewCursor.read(MyViewChoice(), data, t0 + min, t0 + min)
        assertEquals(45.0, mealsOnly.meal?.second); assertNull(mealsOnly.dose)
        val both = MyViewCursor.read(MyViewChoice(shown = MyViewTrack.entries.toSet()), data, t0 + min, t0 + min)
        assertEquals(4.5, both.dose?.insulin)
    }

    @Test fun `the cursor rests at the clock's now whatever is ticked and in whatever order`() {
        // The review's repro: glucose 45 min old, heart 55 then and 80 now.
        val now = t0 + 45 * min
        val data = MyViewSeriesData(readings, heart = listOf(HeartSample(t0, 55), HeartSample(now - min, 80)))
        val heartFirst = MyViewChoice(order = listOf(MyViewTrack.HEART_RATE) + MyViewTrack.entries)
        val glucoseFirst = MyViewChoice()
        for (choice in listOf(heartFirst, glucoseFirst, heartFirst.copy(shown = heartFirst.shown - MyViewTrack.GLUCOSE))) {
            val rest = MyViewCursor.resting(now, now - 6 * 60 * min, now)
            assertEquals(now, rest)
            assertEquals(80, MyViewCursor.read(choice, data, rest, now).heart?.bpm, "heart at now in ${choice.order.first()} order")
        }
        // Glucose at now, 45 min after its latest reading with no forecast: the latest reading, dated.
        assertEquals(t0, MyViewCursor.read(glucoseFirst, data, now, now).glucose?.heldFrom)
    }

    @Test fun `with glucose four minutes old, now shows heart's latest sample`() {
        val now = t0 + 4 * min
        val data = MyViewSeriesData(readings, heart = listOf(HeartSample(t0, 55), HeartSample(now, 57)))
        val read = MyViewCursor.read(MyViewChoice(), data, MyViewCursor.resting(now, now - 6 * 60 * min, now), now)
        assertEquals(57, read.heart?.bpm)
        assertEquals(t0, read.glucose?.heldFrom)
    }

    @Test fun `heart after its latest sample shows that sample, not a blank`() {
        val now = t0 + 10 * min
        val data = MyViewSeriesData(heart = listOf(HeartSample(t0, 57)))
        assertEquals(HeartSample(t0, 57), MyViewCursor.read(MyViewChoice(shown = setOf(MyViewTrack.HEART_RATE)), data, now, now).heart)
        assertNull(MyViewCursor.read(MyViewChoice(shown = setOf(MyViewTrack.HEART_RATE)), data, now, now, since = t0 + 1).heart)
        assertNull(MyViewCursor.read(MyViewChoice(shown = setOf(MyViewTrack.HEART_RATE)), data, now + 1, now).heart, "nothing after now")
    }

    @Test fun `back to now is the clock's now, clamped to the drawn range`() {
        val start = t0 - 6 * 60 * min
        assertEquals(t0, MyViewCursor.resting(t0, start, t0 + 30 * min))
        // A later "Now" tap follows the clock, not the earlier resting point.
        assertEquals(t0 + 3 * min, MyViewCursor.resting(t0 + 3 * min, start + 3 * min, t0 + 3 * min))
        assertEquals(t0, MyViewCursor.resting(t0 + 10 * min, start, t0), "clamped to the right edge")
        assertEquals(start, MyViewCursor.resting(start - 1, start, t0))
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
