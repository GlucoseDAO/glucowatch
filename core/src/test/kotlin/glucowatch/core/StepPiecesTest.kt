package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StepPiecesTest {
    private val day = StepPieces.DAY
    private fun bins(a: Long, b: Long) = (a until b step day / 4).map { StepBin(it, 10) }

    @Test fun whatIsAnsweredIsAskedByTheWeek() {
        val asked = ArrayList<Long>(); val r = StepPieces.read(0, 30 * day) { a, b -> asked += b - a; bins(a, b) }
        assertEquals(listOf(7L, 7L, 7L, 7L, 2L), asked.map { it / day }); assertEquals(120, r.bins.size); assertTrue(r.refused.isEmpty()); assertEquals("", StepPieces.words(r.refused, false))
    }
    @Test fun aLimitOnTheLengthCostsNothing() {
        val r = StepPieces.read(0, 30 * day) { a, b -> if (b - a > day) null else bins(a, b) }
        assertEquals(120, r.bins.size); assertTrue(r.refused.isEmpty())
    }
    @Test fun oneBadDayCostsThatDay() {
        val r = StepPieces.read(0, 30 * day) { a, b -> if (9 * day in a until b) null else bins(a, b) }
        assertEquals(116, r.bins.size); assertEquals(listOf(9 * day until 10 * day), r.refused)
        assertEquals("Steps: Health Connect did not answer for 1 day. That day has no steps in the CSV.", StepPieces.words(r.refused, false))
    }
    @Test fun aRefusalOfEverythingStopsSoon() {
        var n = 0; val r = StepPieces.read(0, 90 * day) { _, _ -> n++; null }
        assertEquals(1 + StepPieces.ENOUGH, n); assertEquals(90, r.refused.size); assertEquals(90 * day, r.refused.last().last + 1)
    }
}
