package glucowatch.core.hrv

import glucowatch.core.GlucoseReading
import glucowatch.core.GlucoseUnit
import glucowatch.core.Trend
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NightHrvTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private val morning = LocalDate.of(2026, 12, 16)
    /** The clock these numbers were written for; the default window is wider (NightSourcesTest). */
    private val clock = NightClock(LocalTime.of(23, 0), LocalTime.of(7, 0))
    private val nightStart = clock.from(morning, zone)
    private val min = 60_000L

    /** Beats alternating 800 and 800+step ms from [start], [count] of them: RMSSD is exactly [step]. */
    private fun beats(start: Long, count: Int, step: Double = 40.0): List<Beat> {
        var t = start
        return List(count) { i -> val ibi = if (i % 2 == 0) 800.0 else 800.0 + step; t += ibi.toLong(); Beat(t, ibi) }
    }

    @Test
    fun `rmssd of alternating intervals is their difference`() {
        assertEquals(40.0, Rmssd.of(listOf(800.0, 840.0, 800.0, 840.0))!!, 1e-9)
        assertNull(Rmssd.of(listOf(800.0, 840.0)), "one pair is not enough")
    }

    @Test
    fun `the filter drops an interval more than 20 percent from the one before it, and out-of-range beats`() {
        // 1100 jumps 37.5 % from 800; 820 falls 25 % from 1100; 250 ms is no heartbeat; 810 jumps from 250.
        assertEquals(listOf(true, false, false, false, false), Rmssd.clean(listOf(800.0, 1100.0, 820.0, 250.0, 810.0)).toList())
        // Only neighbouring kept intervals form a difference: 800 then a dropped one gives none.
        val intervals = listOf(800.0, 840.0, 2500.0, 800.0, 840.0, 800.0)
        val k = Rmssd.clean(intervals)
        assertEquals(listOf(true, true, false, false, true, true), k.toList())
        assertEquals(40.0, Rmssd.of(intervals, k)!!, 1e-9)
    }

    @Test
    fun `no difference is taken across a gap in the recording`() {
        // Fifteen 800 ms beats, 90 s with none, fifteen 900 ms beats: each stretch is perfectly steady.
        var t = 0L
        val first = List(15) { t += 800; Beat(t, 800.0) }
        t += 90_000
        val second = List(15) { t += 900; Beat(t, 900.0) }
        val window = Rmssd.window(first + second, 0, 180_000, moved = false)
        assertEquals(0.0, window.rmssd!!, 1e-9, "the 100 ms step is across the gap, not between two beats")
        assertEquals(30, window.kept, "the first beat after the gap is compared with nothing")
        val c = Rmssd.continuous(first + second)
        assertFalse(c[0]); assertTrue(c[1]); assertFalse(c[15]); assertTrue(c[16])
        // One missed 800 ms beat: the next one is 1600 ms on, twice its interval, and is not the next beat.
        assertFalse(Rmssd.continuous(listOf(Beat(1000, 800.0), Beat(2600, 800.0)))[1])
        // A beat a little off its own interval (timing jitter) still follows.
        assertTrue(Rmssd.continuous(listOf(Beat(1000, 800.0), Beat(1850, 800.0)))[1])
        assertFalse(Rmssd.continuous(listOf(Beat(1000, 800.0), Beat(2000, 800.0)))[1], "200 ms off: a quarter of 800")
    }

    @Test
    fun `a window needs 30 clean intervals and 60 percent of them`() {
        assertNotNull(Rmssd.window(beats(0, 40), 0, 180_000, moved = false).rmssd)
        assertNull(Rmssd.window(beats(0, 20), 0, 180_000, moved = false).rmssd, "too few")
        // Every other interval doubles: each is more than 20 % from its neighbour, so nearly all are dropped.
        val noisy = List(60) { i -> Beat(i * 1000L, if (i % 2 == 0) 600.0 else 1300.0) }
        assertNull(Rmssd.window(noisy, 0, 180_000, moved = false).rmssd, "too few kept")
        val moved = Rmssd.window(beats(0, 40), 0, 180_000, moved = true)
        assertNull(moved.rmssd); assertTrue(moved.moved)
    }

    @Test
    fun `the night is the median of its calm windows, and only with four of them`() {
        val steps = listOf(30.0, 50.0, 40.0, 60.0, 20.0)
        val all = steps.flatMapIndexed { i, s -> beats(nightStart + i * 30 * min, 100, s) }
        val night = NightHrvs.night(all, morning, zone, clock)
        assertEquals(5, night.accepted)
        assertEquals(40.0, night.rmssd!!, 1e-6)
        assertEquals(null, NightHrvs.night(all.filter { it.timeMillis < nightStart + 90 * min }, morning, zone, clock).rmssd)
    }

    @Test
    fun `a window that overlaps a movement is skipped and counted, beats outside the night are not read`() {
        val all = (0 until 6).flatMap { i -> beats(nightStart + i * 30 * min, 100) } + beats(nightStart - 60 * min, 100) +
            beats(clock.until(morning, zone) + min, 100)
        val night = NightHrvs.night(all, morning, zone, clock, listOf(Movement(nightStart + 30 * min, nightStart + 31 * min)))
        assertEquals(6, night.windows.size)
        assertEquals(5, night.accepted); assertEquals(1, night.skipped)
        assertTrue(night.skippedForMovement)
    }

    @Test
    fun `the night clock is a parameter, and last night is today's from five in the morning`() {
        val late = NightClock(LocalTime.of(22, 0), LocalTime.of(6, 30))
        assertEquals(LocalDate.of(2026, 12, 15).atTime(22, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), late.from(morning, zone))
        val fourAm = morning.atTime(4, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals(morning.minusDays(1), clock.lastMorning(fourAm, zone))
        assertEquals(morning, clock.lastMorning(fourAm + 2 * 60 * min, zone))
    }

    @Test
    fun `nights with no beats are left out of the run`() {
        val all = beats(nightStart, 100) + beats(clock.from(morning.minusDays(3), zone), 100)
        val nights = NightHrvs.nights(all, morning, 14, zone, clock)
        assertEquals(listOf(morning.minusDays(3), morning), nights.map { it.morning })
    }

    @Test
    fun `usual needs seven nights, is the middle half, rounded, and judges last night`() {
        assertNull(UsualBand.of(List(6) { 40.0 }))
        val usual = UsualBand.of(listOf(36.0, 38.0, 40.0, 42.0, 44.0, 39.0, 41.0, 43.0, 37.0))!!
        assertEquals(Usual(38, 42, 9), usual)
        assertEquals(Position.BELOW, usual.position(34.0))
        assertEquals(Position.WITHIN, usual.position(41.6))
        assertEquals(Position.ABOVE, usual.position(47.0))
        assertEquals(14, UsualBand.of(List(20) { it.toDouble() })!!.nights, "at most 14 nights")
    }

    @Test
    fun `resting heart rate is the lowest five-minute mean`() {
        val samples = (0 until 60).map { HeartRateAt(nightStart + it * min, if (it in 20..24) 52.0 else 60.0) }
        assertEquals(52.0, RestingHeart.night(samples, nightStart, nightStart + 8 * 60 * min)!!, 1e-9)
        assertNull(RestingHeart.night(samples.take(2), nightStart, nightStart + 60 * min), "too few samples")
        assertNull(RestingHeart.night(samples, nightStart - 120 * min, nightStart))
    }

    @Test
    fun `resting heart rate needs two hours of heart rate after midnight, so an evening awake is not one`() {
        val midnight = nightStart + 4 * 60 * min
        val evening = (0 until 240).map { HeartRateAt(nightStart + it * min, 69.0) }
        assertNull(RestingHeart.asleep(evening, midnight, midnight + 10 * 60 * min), "heart rate stops at midnight")
        val asleep = (0 until 180).map { HeartRateAt(midnight + 60 * min + it * min, if (it in 90..94) 44.0 else 50.0) }
        assertEquals(44.0, RestingHeart.asleep(evening + asleep, midnight, midnight + 10 * 60 * min)!!, 1e-9)
        assertNull(RestingHeart.asleep(asleep.take(100), midnight, midnight + 10 * 60 * min), "under two hours")
    }

    private fun reading(minute: Long, mgdl: Int) = GlucoseReading(nightStart + minute * min, mgdl, Trend.Flat)

    @Test
    fun `high stretches end at the first reading back in range or at a gap`() {
        val r = (0L..24L).map { reading(it * 5, if (it in 2..5) 200 else 120) } + reading(300, 210) + reading(305, 215)
        val highs = MorningDebrief.highStretches(r, nightStart - 60 * min, nightStart + 8 * 60 * min)
        assertEquals(listOf(HighStretch(nightStart + 10 * min, nightStart + 30 * min), HighStretch(nightStart + 300 * min, nightStart + 310 * min)), highs)
    }

    @Test
    fun `yesterday's lines appear only with data and in the person's unit`() {
        val highs = listOf(HighStretch(nightStart + 120 * min, nightStart + 250 * min))
        val meal = MealSeen(nightStart - 80 * min, 70.0, "pasta")
        assertEquals(listOf("9,800 steps", "Last meal 21:40 (pasta, 70 g carbs)", "2 h 10 min above 10 mmol/L, from 01:00"),
            MorningDebrief.lines(9800, meal, highs, GlucoseUnit.MMOL, zone))
        assertEquals(listOf("Last meal 21:40", "2 h 10 min above 180 mg/dL, from 01:00"),
            MorningDebrief.lines(null, MealSeen(meal.timeMillis), highs, GlucoseUnit.MGDL, zone))
        assertTrue(MorningDebrief.lines(0, null, emptyList(), GlucoseUnit.MMOL, zone).isEmpty())
    }

    @Test
    fun `the factual line needs the lowest calm window inside a high stretch`() {
        val steps = listOf(40.0, 45.0, 20.0, 50.0, 42.0)
        val night = NightHrvs.night(steps.flatMapIndexed { i, s -> beats(nightStart + i * 60 * min, 100, s) }, morning, zone, clock)
        val during = listOf(HighStretch(nightStart + 110 * min, nightStart + 180 * min))
        assertEquals("Last night HRV was lowest while glucose was above 10 mmol/L (00:50–02:00).",
            MorningDebrief.lowestWhileHigh(night, during, GlucoseUnit.MMOL, zone))
        assertNull(MorningDebrief.lowestWhileHigh(night, listOf(HighStretch(nightStart, nightStart + 30 * min)), GlucoseUnit.MMOL, zone))
        assertFalse(MorningDebrief.usualLine(Usual(36, 44, 14), "ms").isEmpty())
        assertEquals("usual for you 36–44 ms · last 14 nights", MorningDebrief.usualLine(Usual(36, 44, 14), "ms"))
    }

    @Test
    fun `rmssd matches the textbook formula on irregular intervals`() {
        val x = listOf(812.0, 790.0, 835.0, 801.0, 777.0)
        val d = x.zipWithNext { a, b -> b - a }
        assertEquals(sqrt(d.sumOf { it * it } / d.size), Rmssd.of(x)!!, 1e-9)
    }

    @Test
    fun `a missing beat takes no difference across it`() {
        // Steady 800 ms beats with one beat left out: the beat after it ends 1600 ms after the one before.
        var t = 0L
        val beats = ArrayList<Beat>()
        repeat(40) { k -> t += 800; if (k != 20) beats += Beat(t, if (k % 2 == 0) 800.0 else 820.0) }
        val c = Rmssd.continuous(beats)
        assertEquals(1, c.drop(1).count { !it }, "only the beat after the missing one starts afresh")
        val window = Rmssd.window(beats, 0, 180_000, moved = false)
        assertEquals(20.0, window.rmssd!!, 1e-9, "every difference is between two real neighbours")
    }
}
