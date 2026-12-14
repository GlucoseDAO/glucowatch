package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IrisPlacesTest {
    private val min = 60_000L
    private val end = 1_000 * min
    private fun reading(minutesBack: Int, mgdl: Int) = GlucoseReading(end - minutesBack * min, mgdl, Trend.Flat)

    @Test
    fun `a five-minute stream fills every place in order`() {
        val places = IrisPlaces.past((120 downTo 0 step 5).map { reading(it, 100 + it) })
        assertEquals(25, places.size)
        assertEquals((120 downTo 0 step 5).map { 100 + it }, places.map { it!!.mgdl })
    }

    @Test
    fun `a one-minute stream puts in each place the reading taken at its time`() {
        val places = IrisPlaces.past((120 downTo 0).map { reading(it, 100 + it) })
        assertEquals(105, places[23]!!.mgdl)   // five minutes back, not three
        assertEquals(110, places[22]!!.mgdl)
        assertEquals(100, places[24]!!.mgdl)
    }

    @Test
    fun `a missing reading leaves its place empty`() {
        val places = IrisPlaces.past(listOf(reading(20, 120), reading(10, 110), reading(0, 100)))
        assertEquals(110, places[22]!!.mgdl)
        assertNull(places[23]); assertNull(places[21]); assertEquals(120, places[20]!!.mgdl)
    }

    @Test
    fun `a reading half way between two places goes to one of them only`() {
        val places = IrisPlaces.past(listOf(GlucoseReading(end - 150_000 - 5 * min, 130, Trend.Flat), reading(0, 100)))
        assertEquals(1, places.dropLast(1).count { it != null })
    }

    @Test
    fun `one forecast point fills one place`() {
        val ahead = IrisPlaces.ahead(listOf(PredictedPoint(end + 450_000, 150.0)), end)
        assertEquals(1, ahead.count { it != null })
    }

    @Test
    fun `forecast points every five minutes fill the six places and later ones are left out`() {
        val ahead = IrisPlaces.ahead((1..12).map { PredictedPoint(end + it * 5 * min, 100.0 + it) }, end)
        assertEquals(listOf(101.0, 102.0, 103.0, 104.0, 105.0, 106.0), ahead)
    }
}
