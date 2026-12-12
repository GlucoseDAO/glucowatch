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
        listOf(111, 111, 110, 109, 108, 107, 107, 108, 110, 113, 116, 118) to listOf(119.2245, 120.0085, 120.7956, 121.8535, 123.1683, 124.5063, 125.6816, 126.6688, 127.5421, 128.3819, 129.2388, 130.0909),
        listOf(126, 125, 124, 123, 121, 119, 117, 115, 114, 116, 121, 120) to listOf(117.2962, 113.5351, 110.3682, 109.0776, 109.6407, 110.7692, 111.5768, 111.897, 112.212, 112.7447, 113.7886, 115.1957),
        listOf(136, 137, 142, 146, 149, 148, 144, 139, 135, 134, 138, 143) to listOf(147.0546, 149.0866, 149.4212, 149.095, 149.1558, 149.7968, 150.587, 150.9906, 150.875, 150.3341, 149.6712, 149.1071),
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
    fun pointsStepFiveMinutesAndBandBracketsTheForecast() {
        val history = readings(golden.first().first)
        val prediction = assertNotNull(KoopmanPredictor().predict(history, 30))
        assertEquals(6, prediction.points.size)
        prediction.points.forEachIndexed { i, p ->
            assertEquals(history.last().timeMillis + (i + 1) * 5 * minute, p.timeMillis)
            assertTrue(p.lower!! <= p.mgdl && p.mgdl <= p.upper!!)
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
        assertEquals(126.92, low.points.last().mgdl, 0.05)
        val high = assertNotNull(KoopmanPredictor().predict(readings(List(12) { 220 }), 120))
        assertEquals(152.84, high.points.last().mgdl, 0.05)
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
