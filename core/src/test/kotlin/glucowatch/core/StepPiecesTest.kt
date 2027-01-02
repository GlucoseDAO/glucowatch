package glucowatch.core

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StepPiecesTest {
    private val day = 86_400_000L; private val utc = ZoneOffset.UTC
    private fun bins(a: Long, b: Long) = (a until b step day / 4).map { StepBin(it, 10) }

    @Test fun whatIsAnsweredIsAskedByTheWeek() {
        val asked = ArrayList<Long>(); val r = StepPieces.read(0, 30 * day, utc) { a, b -> asked += b - a; bins(a, b) }
        assertEquals(listOf(7L, 7L, 7L, 7L, 2L), asked.map { it / day }); assertEquals(120, r.bins.size); assertTrue(r.refused.isEmpty()); assertEquals("", StepPieces.words(r.refused, false))
    }
    @Test fun aLimitOnTheLengthCostsNothing() {
        val r = StepPieces.read(0, 30 * day, utc) { a, b -> if (b - a > day) null else bins(a, b) }
        assertEquals(120, r.bins.size); assertTrue(r.refused.isEmpty())
    }
    @Test fun oneBadDayCostsThatDay() {
        val r = StepPieces.read(0, 30 * day, utc) { a, b -> if (9 * day in a until b) null else bins(a, b) }
        assertEquals(116, r.bins.size); assertEquals(listOf(9 * day until 10 * day), r.refused)
        assertEquals("Steps: Health Connect did not answer for 1 day. That day has no steps in the CSV.", StepPieces.words(r.refused, false))
    }
    /** gluco-astra, 2027-01-02: three refused days at the start cost the 27 after them. */
    @Test fun refusedDaysCostNoOtherDay() {
        val r = StepPieces.read(0, 30 * day, utc) { a, b -> if (a < 3 * day) null else bins(a, b) }
        assertEquals(27 * 4, r.bins.size); assertEquals(3, r.refused.size)
    }
    @Test fun aRefusalOfEverythingEnds() {
        var n = 0; val r = StepPieces.read(0, 90 * day, utc) { _, _ -> n++; null }
        assertEquals(103, n); assertEquals(90, r.refused.size)
    }
    /** gluco-astra, 2027-01-02: the day the clocks go back counted as two. */
    @Test fun aDayIsACalendarDay() {
        val berlin = ZoneId.of("Europe/Berlin")
        for ((date, hours) in listOf(LocalDate.of(2026, 10, 25) to 25, LocalDate.of(2026, 3, 29) to 23)) {
            val from = date.atStartOfDay(berlin).toInstant().toEpochMilli(); val until = date.plusDays(1).atStartOfDay(berlin).toInstant().toEpochMilli(); assertEquals(hours * 3_600_000L, until - from)
            val r = StepPieces.read(from, until, berlin) { _, _ -> null }; assertEquals(1, r.refused.size); assertTrue("for 1 day." in StepPieces.words(r.refused, false))
            val week = date.minusDays(3).atStartOfDay(berlin).toInstant().toEpochMilli(); val some = StepPieces.read(week, until, berlin) { a, b -> if (b - a > 25 * 3_600_000L || a == from) null else bins(a, b) }
            assertEquals(listOf(from until until), some.refused)
        }
    }
}
