package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KoopmanPredictorTest {
    private val minute = 60_000L

    private fun readings(values: List<Int>, gapAfter: Int = -1): List<GlucoseReading> =
        values.mapIndexed { i, v ->
            val shift = if (gapAfter in 0 until i) 10 * minute else 0L
            GlucoseReading(1_000_000_000L + i * 5 * minute + shift, v, Trend.Flat)
        }

    private val golden = listOf(
        listOf(111, 111, 110, 109, 108, 107, 107, 108, 110, 113, 116, 118) to listOf(119.6591, 121.0380, 122.2457, 123.3460, 124.3391, 125.2287, 126.0262, 126.7397, 127.3807, 127.9691, 128.5202, 129.0432),
        listOf(126, 125, 124, 123, 121, 119, 117, 115, 114, 116, 121, 120) to listOf(119.5708, 119.1939, 119.0778, 119.3542, 119.8010, 120.3262, 120.9192, 121.5462, 122.1603, 122.7855, 123.4351, 124.0962),
        listOf(136, 137, 142, 146, 149, 148, 144, 139, 135, 134, 138, 143) to listOf(146.5614, 148.9589, 150.3914, 151.2405, 151.7696, 152.0706, 152.1892, 152.1550, 151.9709, 151.6543, 151.2501, 150.8007),
    )

    @Test
    fun matchesTheOfflineReferenceForecast() {
        for ((window, expected) in golden) {
            val prediction = assertNotNull(KoopmanPredictor().predict(readings(window), 60))
            assertEquals(KoopmanPredictor.ID, prediction.modelId)
            assertEquals(expected.size, prediction.points.size)
            expected.forEachIndexed { i, y -> assertEquals(y, prediction.points[i].mgdl, 1e-3) }
        }
    }

    @Test
    fun pointsStepFiveMinutesWithoutABand() {
        val history = readings(golden.first().first)
        val prediction = assertNotNull(KoopmanPredictor().predict(history, 30))
        assertEquals(6, prediction.points.size)
        prediction.points.forEachIndexed { i, p ->
            assertEquals(history.last().timeMillis + (i + 1) * 5 * minute, p.timeMillis)
            assertNull(p.lower)
            assertNull(p.upper)
        }
    }

    @Test
    fun declinesWhenTheLastHourHasAGapOrTooFewReadings() {
        val window = golden.first().first
        assertNull(KoopmanPredictor().predict(readings(window.take(8)), 30))
        assertNull(KoopmanPredictor().predict(readings(window, gapAfter = 5), 30))
        assertNull(KoopmanPredictor().predict(emptyList(), 30))
    }

    @Test
    fun aFlatHistoryStaysNearItsLevelForAnHour() {
        val prediction = assertNotNull(KoopmanPredictor().predict(readings(List(12) { 120 }), 60))
        prediction.points.forEach { assertTrue(it.mgdl in 115.0..135.0) }
    }

    @Test
    fun aReadingBetweenTwoSlotsFillsNeither() {
        val start = 1_000_000_000L
        val times = (0..40 step 5).map { it * minute } + listOf(47 * minute + 30_000L, 55 * minute)
        val history = times.map { GlucoseReading(start + it, 120, Trend.Flat) }
        assertNull(KoopmanPredictor().predict(history, 30))
    }

    @Test
    fun aSteadyLowOrHighHourDriftsTowardsTheMiddle() {
        val low = assertNotNull(KoopmanPredictor().predict(readings(List(12) { 70 }), 120))
        assertEquals(120.72, low.points.last().mgdl, 0.05)
        val high = assertNotNull(KoopmanPredictor().predict(readings(List(12) { 220 }), 120))
        assertEquals(177.30, high.points.last().mgdl, 0.05)
    }

    @Test
    fun forecastsAtMostTwoHours() {
        val prediction = assertNotNull(KoopmanPredictor().predict(readings(golden.first().first), 240))
        assertEquals(24, prediction.points.size)
    }

    @Test
    fun isRegisteredWithoutReplacingTheDefaultModel() {
        assertEquals(LinearTrendPredictor.ID, Predictors.all.first().id)
        assertTrue(Predictors.byId(KoopmanPredictor.ID) is KoopmanPredictor)
    }
}
