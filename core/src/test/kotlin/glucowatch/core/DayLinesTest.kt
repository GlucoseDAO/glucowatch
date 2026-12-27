package glucowatch.core

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.*

class DayLinesTest {
    private val zone = ZoneOffset.UTC
    private val hour = 3_600_000L
    private val from = LocalDate.of(2026, 10, 19).atStartOfDay(zone).toInstant().toEpochMilli()
    private fun point(day: Int, h: Double, isf: Double, window: Int = 0) =
        InsulinResponse.Estimate(from + day * 24 * hour + (h * hour).toLong(), isf = isf, windowStart = from + day * 24 * hour + window)
    private fun isf(points: List<InsulinResponse.Estimate>) = DayLines.estimated(points, zone) { it.isf }

    @Test fun oneBolusCountsOnceHoweverManyPointsItGives() {
        assertTrue(isf((0..40).map { point(0, 4 + it / 12.0, 50.0) }).all { it == null })
        val line = isf((0..40).map { point(0, 4 + it / 60.0, 90.0) } + point(1, 4.5, 40.0) + point(2, 4.5, 50.0))
        assertEquals(DayLines.Band(45.0, 50.0, 70.0, 3), line[4])
        assertNotNull(line[3]); assertNotNull(line[5]); assertNull(line[2]); assertNull(line[6])
    }
    @Test fun theHourBeforeMidnightIsBesideTheOneAfter() {
        val line = isf(listOf(point(0, 23.5, 40.0), point(1, 0.5, 50.0), point(2, 0.2, 60.0)))
        assertEquals(50.0, line[0]!!.mid); assertEquals(3, line[23]!!.count); assertNull(line[12])
    }
    @Test fun deliveredIsTheMeanOfTheDaysAndTheBandTheirMiddleHalf() {
        val rates = (0..2).map { from + it * 24 * hour to 1.0 }
        val stop = BasalSpan(from + 6 * hour, from + 6 * hour + hour / 4, 1.0, 0.0, true)
        val raised = BasalSpan(from + 30 * hour, from + 31 * hour, 1.0, 2.0)
        val line = DayLines.delivered(rates, listOf(stop, raised), zone, from, from + 72 * hour)
        assertEquals(DayLines.Band(.75, 3.5 / 3, 1.5, 3, 1.0), line[12]); assertEquals(DayLines.Band(1.0, 4.0 / 3, 1.5, 3, 1.0), line[13])
        assertEquals(DayLines.Band(1.0, 1.0, 1.0, 3, 1.0), line[20])
        assertEquals(DayLines.Difference(13, 33), DayLines.biggestDelivered(line))
    }
    @Test fun everyRateCountsForTheTimeItRan() {
        val minute = 60_000L; val rates = listOf(from to 1.0)
        fun first(rates: List<Pair<Long, Double>>, vararg stops: Pair<Int, Int>) = DayLines.delivered(rates,
            stops.map { (a, b) -> BasalSpan(from + a * minute, from + b * minute, 1.0, 0.0, true) }, zone, from, from + hour)[0]!!
        assertEquals(28 / 30.0, first(rates, 1 to 3).mid, 1e-9)
        assertEquals(28 / 30.0, first(rates, 4 to 6).mid, 1e-9)
        // The pattern steps to 2 U/h at 00:25 and the pump follows it: no difference.
        val step = rates + (from + 25 * minute to 2.0)
        val line = DayLines.delivered(step, emptyList(), zone, from, from + hour); val set = DayLines.scheduled(step, zone, from + hour)
        assertEquals(35 / 30.0, line[0]!!.mid, 1e-9); assertEquals(35 / 30.0, set[0]!!, 1e-9); assertNull(DayLines.biggestDelivered(line))
    }
    @Test fun aHalfHourNotOverYetIsLeftOutAndTheOneThatHoldsTheStartIsWhole() {
        val line = DayLines.delivered(listOf(from to 1.0), emptyList(), zone, from + hour / 4, from + 2 * hour - 1)
        assertEquals(listOf(true, true, true, false, false), line.take(5).map { it != null })
    }
    @Test fun aPatternSetAnewIsNoDifferenceForTheDaysBefore() {
        val rates = (0..3).map { from + it * 24 * hour to if (it < 3) 1.0 else 2.0 }
        val line = DayLines.delivered(rates, emptyList(), zone, from, from + 96 * hour)
        assertEquals(1.25, line[10]!!.mid); assertEquals(2.0, DayLines.scheduled(rates, zone, from + 96 * hour)[10])
        assertNull(DayLines.biggestDelivered(line))
    }
    @Test fun aDayWithNoKnownPatternTakesThePercentAwayButNotTheDelivery() {
        // Stopped with no scheduled rate on the first day, and the pattern followed on the second.
        val stop = BasalSpan(from, from + hour / 2, null, 0.0, true)
        val line = DayLines.delivered(listOf(from + 24 * hour to 1.0), listOf(stop), zone, from, from + 25 * hour)
        assertEquals(.5, line[0]!!.mid); assertEquals(2, line[0]!!.count); assertNull(line[0]!!.beside)
        assertNull(DayLines.biggestDelivered(line))
    }
    @Test fun anUnknownAmountAndASilenceAreLeftOutNotZero() {
        val rates = listOf(from to 1.0)
        val open = BasalSpan(from + 6 * hour, from + 8 * hour, 1.0, null, true, openEnd = true)
        val line = DayLines.delivered(rates, listOf(open), zone, from, from + 24 * hour)
        assertNull(line[12]); assertNotNull(line[11])
        assertTrue(DayLines.delivered(emptyList(), emptyList(), zone, from, from + 24 * hour).all { it == null })
        // A known stop is zero also where the pattern is not known.
        assertEquals(0.0, DayLines.delivered(emptyList(), listOf(BasalSpan(from, from + hour, null, 0.0, true)), zone, from, from + hour)[0]!!.mid)
    }
    @Test fun thePatternIsTheLastOneSeenAtThatTimeOfDay() {
        // The step at 03:00 is seen four minutes late.
        val rates = listOf(from to .8, from + 3 * hour + 240_000 to .7, from + 24 * hour to .9)
        val set = DayLines.scheduled(rates, zone, from + 26 * hour)
        assertEquals(.9, set[0]); assertEquals(.8, set[5]); assertEquals((4 * .8 + 26 * .7) / 30, set[6]!!, 1e-9); assertEquals(.7, set[7]); assertEquals(.7, set[47])
        assertEquals(List<Double?>(48) { null }, DayLines.scheduled(emptyList(), zone, from))
        assertEquals(listOf(0.0), DayLines.scheduled(listOf(from to 0.0), zone, from + hour / 2).filterNotNull())
        // Summer time ends on 25 Oct 2026 in Berlin: the hour that comes twice is no gap.
        val berlin = ZoneId.of("Europe/Berlin"); val sunday = LocalDate.of(2026, 10, 25).atStartOfDay(berlin).toInstant().toEpochMilli()
        assertTrue(DayLines.scheduled(listOf(sunday to 1.0, sunday + 24 * hour to 1.0), berlin, sunday + 25 * hour).none { it == null })
    }
    @Test fun theDifferenceIsSaidWithItsTime() {
        assertEquals("▲ 35 % above the set value at 04:00", DayLines.Difference(4, 35).text(24))
        assertEquals("▼ 8 % below the set value at 13:30", DayLines.Difference(27, -8).text(48))
    }
    @Test fun nothingIsSaidWhereNothingCanBeCompared() {
        val band = DayLines.Band(1.0, 2.0, 3.0, 3)
        assertNull(DayLines.biggest(listOf(band, null), listOf(null, 1.0)))
        assertNull(DayLines.biggest(listOf(band), listOf(0.0)))
        assertNull(DayLines.biggest(listOf(band), listOf(1.96)))
        assertEquals(DayLines.Difference(1, -50), DayLines.biggest(listOf(band, band), listOf(1.8, 4.0)))
    }
}
