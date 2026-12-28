package glucowatch.core.link

import glucowatch.core.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class EarlierForecastTest {
    private val t0 = 1_800_000_000_000L
    private val min = 60_000L
    private fun r(minute: Double, mgdl: Int) = GlucoseReading(t0 + (minute * min).toLong(), mgdl, Trend.Flat)
    private fun madeFrom(at: GlucoseReading) = Prediction("m", (1..12).map { PredictedPoint(at.timeMillis + it * 5 * min, 100.0 + it) })
    private fun snap(forecast: Prediction?, vararg readings: GlucoseReading) = LinkSnapshot("a", "Nightscout", readings.toList(), forecast = forecast)
    private val a = r(0.0, 120); private val b = r(5.0, 126); private val c = r(10.0, 130)

    /** What a watch before 0.1.50 asks of the phone's forecast (GlucoseRepository.predict and GlucoseAlerts). */
    private fun oldWatchTakes(p: Prediction, last: Long) = p.points.first().timeMillis.let { it > last && it - last <= 10 * min }

    @Test fun aCurrentForecastServesAlarmsAndIsNotAnEarlierOne() {
        val held = HeldForecast.of(snap(madeFrom(b), a, b))!!
        assertEquals(madeFrom(b), held.current(listOf(a, b))); assertNull(held.earlier(listOf(a, b)))
    }

    @Test fun oneFromTheReadingBeforeIsDrawnWithItsOwnTimesAndServesNoAlarm() {
        val held = HeldForecast.of(snap(EarlierForecast.carry(madeFrom(a), a), a, b))!!
        assertNull(held.current(listOf(a, b))); assertEquals(madeFrom(a).points, held.earlier(listOf(a, b))!!.points); assertEquals(a.timeMillis, held.origin)
    }

    @Test fun aWatchNotUpdatedNeverTakesAnEarlierOneForCurrentHoweverTheReadingsCome() {
        for (minute in listOf(3.5, 4.9, 5.0, 5.1, 9.0)) {
            val next = r(minute, 126); val sent = EarlierForecast.carry(madeFrom(a), a)
            assertFalse(oldWatchTakes(sent, next.timeMillis), "$minute"); assertNull(HeldForecast.of(snap(sent, a, next))!!.current(listOf(a, next)), "$minute")
        }
        // Without the mark a reading that came a little early would let it through.
        assertTrue(oldWatchTakes(madeFrom(a), r(4.9, 126).timeMillis))
        // It survives the way over the link.
        val text = CacheFormat.encodePrediction(EarlierForecast.carry(madeFrom(a), a))
        assertEquals(a.timeMillis, HeldForecast.of(snap(CacheFormat.decodePrediction(text), a, b))!!.origin)
    }

    @Test fun aMissingForecastLeavesTheLastOneForOneMoreReading() {
        val first = HeldForecast.of(snap(madeFrom(a), a))
        val kept = HeldForecast.keep(first, HeldForecast.of(snap(null, a, b)))!!
        assertNull(kept.current(listOf(a, b))); assertNotNull(kept.earlier(listOf(a, b)))
        assertNull(kept.earlier(listOf(a, b, c)), "the second reading without a new one")
        assertNull(kept.earlier(listOf(a, r(12.0, 130))), "a long gap"); assertNull(kept.earlier(listOf(a.copy(mgdl = 119), b)), "the reading was corrected"); assertNull(kept.earlier(emptyList()))
    }

    /** As the watch's cache gives it back. */
    private fun stored(h: HeldForecast?) = h?.let { HeldForecast.read(CacheFormat.decodePrediction(CacheFormat.encodePrediction(it.prediction)), it.label) }

    @Test fun aDoseOnTheSameReadingEndsTheAlarmsUseOfTheForecastBeforeItUntilANewOneComes() {
        val before = stored(HeldForecast.of(snap(madeFrom(b), a, b))); assertNotNull(before!!.current(listOf(a, b)))
        // The next answers know of the dose; its forecast is not done: the older one is sent marked, or none is.
        for (answer in listOf(snap(EarlierForecast.carry(madeFrom(b), b), a, b), snap(EarlierForecast.carry(madeFrom(a), a), a, b), snap(null, a, b))) {
            val kept = stored(HeldForecast.keep(before, HeldForecast.of(answer)))!!
            assertNull(kept.current(listOf(a, b))); assertEquals(madeFrom(b).points, kept.earlier(listOf(a, b))!!.points, "still drawn, and the newer of the two")
            val withDose = madeFrom(b).let { p -> p.copy(points = p.points.map { it.copy(mgdl = it.mgdl - 40) }) }
            val fresh = stored(HeldForecast.keep(kept, HeldForecast.of(snap(withDose, a, b))))!!
            assertEquals(withDose, fresh.current(listOf(a, b))); assertNull(fresh.earlier(listOf(a, b)))
        }
    }

    @Test fun aCorrectedValueAtTheSameTimeReplacesTheForecastOfTheOldValue() {
        val fixed = b.copy(mgdl = 140); val before = HeldForecast.of(snap(madeFrom(b), a, b))
        val none = stored(HeldForecast.keep(before, HeldForecast.of(snap(null, a, fixed)))); assertNull(none?.current(listOf(a, fixed))); assertNull(none?.earlier(listOf(a, fixed)))
        val same = stored(HeldForecast.keep(before, HeldForecast.of(snap(EarlierForecast.carry(madeFrom(fixed), fixed), a, fixed))))!!
        assertNull(same.current(listOf(a, fixed))); assertNotNull(same.earlier(listOf(a, fixed)))
        assertNotNull(stored(HeldForecast.keep(before, HeldForecast.of(snap(madeFrom(fixed), a, fixed))))!!.current(listOf(a, fixed)))
    }

    @Test fun whatTheWatchStoresReadsBackAndRubbishIsNothing() {
        val held = HeldForecast.of(snap(EarlierForecast.carry(madeFrom(a), a), a, b))!!
        assertEquals(held, HeldForecast.read(held.prediction, held.label))
        assertNull(HeldForecast.read(held.prediction, "")); assertNull(HeldForecast.read(null, held.label)); assertNull(HeldForecast.of(snap(madeFrom(a))))
        assertNull(HeldForecast.of(snap(EarlierForecast.carry(madeFrom(a), a), b)), "the reading it was made from is not among those sent")
    }

    @Test fun theLogSaysWhichForecastWent() {
        assertTrue(WatchAnswer.steps(0, 0, 3_000, true, false, false, true, 5).endsWith("; with the forecast from 5 min before"))
        assertTrue(WatchAnswer.steps(0, 0, 0, true, false, true, asked = false).endsWith("; no forecast asked"))
    }
}

class SlowForecastWorkTest {
    private val held = AtomicInteger()
    private val work = WatchWork { held.incrementAndGet(); object : WatchWork.Hold { override fun renew() {}; override fun release() { held.decrementAndGet() } } }

    @Test fun aForecastGoesOnAfterItsAnswerAndAQueuedOneNoLongerWantedNeverStarts() {
        val begun = CountDownLatch(1); val release = CountDownLatch(1); val starts = AtomicInteger(); val latest = AtomicInteger(1)
        val first = work.forecast({ latest.get() == 1 }) { starts.incrementAndGet(); begun.countDown(); release.await(); "one" }
        assertTrue(begun.await(5, TimeUnit.SECONDS))
        assertFailsWith<java.util.concurrent.TimeoutException> { first.get(50, TimeUnit.MILLISECONDS) }
        val again = work.forecast({ latest.get() == 1 }) { starts.incrementAndGet(); "one again" }
        latest.set(2)
        val next = work.forecast({ latest.get() == 2 }) { starts.incrementAndGet(); "two" }
        assertEquals(3, held.get(), "the phone stays awake for what runs and what waits")
        release.countDown()
        assertEquals("one", first.get(5, TimeUnit.SECONDS)); assertNull(again.get(5, TimeUnit.SECONDS)); assertEquals("two", next.get(5, TimeUnit.SECONDS))
        assertEquals(2, starts.get())
    }

    @Test fun theLogCountsRealRuns() {
        val runs = ModelRuns(); assertEquals("", runs.take())
        runs.add(ModelRuns.Run(0, 21_300, 9_000, 4, false)); runs.add(ModelRuns.Run(3_000, 1_240, 900, 8, true))
        val text = runs.take()
        assertEquals("; 2 model runs: 21 s (waited 0.0 s; CPU 9.0 s; 4 cores; screen off) + 1.2 s (waited 3.0 s; CPU 0.9 s; 8 cores; screen on)", text)
        assertFalse(',' in text); assertEquals("", runs.take())
    }
}
