package glucowatch.core.hrv

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NightSourcesTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private val morning = LocalDate.of(2026, 12, 16)
    private val min = 60_000L
    private fun at(date: LocalDate, hour: Int, minute: Int = 0) = date.atTime(hour, minute).toInstant(ZoneOffset.UTC).toEpochMilli()

    /** Beats alternating 800 and 840 ms from [start], [count] of them: RMSSD is exactly 40. */
    private fun beats(start: Long, count: Int): List<Beat> {
        var t = start
        return List(count) { i -> val ibi = if (i % 2 == 0) 800.0 else 840.0; t += ibi.toLong(); Beat(t, ibi) }
    }

    @Test
    fun `a night slept from 01 00 to 10 00 keeps all its windows in the default window`() {
        // A window every 30 minutes from 01:00 to 10:00: 19 of them.
        val all = (0 until 19).flatMap { beats(at(morning, 1) + it * 30 * min, 100) }
        val night = NightHrvs.night(all, morning, zone)
        assertEquals(19, night.windows.size)
        assertEquals(19, night.accepted)
        assertEquals(40.0, night.rmssd!!, 1e-6)
        // The old 23:00-07:00 window dropped everything from 07:00 on.
        assertEquals(12, NightHrvs.night(all, morning, zone, NightClock(java.time.LocalTime.of(23, 0), java.time.LocalTime.of(7, 0))).windows.size)
    }

    @Test
    fun `the chart spans the hours that have data, rounded out to the hour`() {
        val clock = NightClock()
        val from = clock.from(morning, zone); val until = clock.until(morning, zone)
        assertEquals(at(morning, 1) to at(morning, 10), NightSpan.of(listOf(at(morning, 1, 12), at(morning, 9, 40)), from, until, zone))
        assertEquals(at(morning, 1) to at(morning, 9), NightSpan.of(listOf(at(morning, 1), at(morning, 9)), from, until, zone))
        assertEquals(from to until, NightSpan.of(emptyList(), from, until, zone), "no data: the whole window")
        assertEquals(at(morning, 3) to at(morning, 4), NightSpan.of(listOf(at(morning, 3, 10)), from, until, zone), "at least an hour")
        assertEquals(from to until, NightSpan.of(listOf(from - min, from, until - 1), from, until, zone), "samples outside are not read")
    }

    @Test
    fun `ready-made rmssd values are one window each, and movement skips one`() {
        val samples = listOf(RmssdAt(at(morning, 2), 30.0), RmssdAt(at(morning, 4), 50.0), RmssdAt(at(morning, 6), 44.0),
            RmssdAt(at(morning.minusDays(1), 18), 99.0))
        val night = ReadyNights.night(samples, morning, zone)
        assertEquals(3, night.windows.size)
        assertEquals(44.0, night.rmssd!!, 1e-9)
        val moved = ReadyNights.night(samples, morning, zone, movements = listOf(Movement(at(morning, 4, 1), at(morning, 4, 2))))
        assertEquals(1, moved.skipped); assertTrue(moved.skippedForMovement)
        assertEquals(37.0, moved.rmssd!!, 1e-9)
        // One value a night (what many apps write) is a night; minValues can ask for more.
        assertEquals(52.0, ReadyNights.night(listOf(RmssdAt(at(morning, 7), 52.0)), morning, zone).rmssd!!, 1e-9)
        assertNull(ReadyNights.night(listOf(RmssdAt(at(morning, 7), 52.0)), morning, zone, minValues = 2).rmssd)
    }

    @Test
    fun `ready-made nights feed the same usual band`() {
        val samples = (0 until 9).map { RmssdAt(at(morning.minusDays(it.toLong()), 3), 36.0 + it) }
        val nights = ReadyNights.nights(samples, morning, 15, zone)
        assertEquals(9, nights.size)
        assertEquals(morning, nights.last().morning)
        val usual = UsualBand.of(nights.dropLast(1).map { it.rmssd!! })!!
        assertEquals(Usual(39, 42, 8), usual)
    }

    @Test
    fun `resting heart rate from records is the lowest in the night, else one dated on the morning`() {
        fun one(samples: List<RestingAt>) = ReadyNights.resting(samples, listOf(morning), zone).singleOrNull()?.second
        val inNight = listOf(RestingAt(at(morning, 3), 55.0), RestingAt(at(morning, 5), 52.0), RestingAt(at(morning, 15), 48.0))
        assertEquals(52.0, one(inNight)!!, 1e-9)
        assertEquals(48.0, one(listOf(RestingAt(at(morning, 15), 48.0)))!!, 1e-9)
        assertNull(one(listOf(RestingAt(at(morning.minusDays(2), 15), 48.0))))
    }

    @Test
    fun `one resting heart rate record counts for one night only`() {
        // 21:00 on the 15th is inside the night that ends on the 16th; it is not also the 15th's daily value.
        val evening = listOf(RestingAt(at(morning.minusDays(1), 21), 50.0))
        assertEquals(listOf(morning to 50.0), ReadyNights.resting(evening, listOf(morning.minusDays(1), morning), zone))
    }

    @Test
    fun `a ready-made value is a point, drawn at its time and judged over a window centred on it`() {
        val t = at(morning, 1, 2) + 30_000L
        val night = ReadyNights.night(listOf(RmssdAt(t, 40.0)), morning, zone)
        val w = night.windows.single()
        assertEquals(t, (w.start + w.end) / 2, "a five-minute value kept at 01:02:30 is drawn at 01:02:30")
        assertTrue(ReadyNights.night(listOf(RmssdAt(t, 40.0)), morning, zone, movements = listOf(Movement(at(morning, 1, 3), at(morning, 1, 4)))).windows.single().moved)
        assertTrue(!ReadyNights.night(listOf(RmssdAt(t, 40.0)), morning, zone, movements = listOf(Movement(at(morning, 1, 5), at(morning, 1, 6)))).windows.single().moved)
    }

    @Test
    fun `a Samsung five-minute value is checked for movement over all five minutes, a point over a minute and a half each side`() {
        val middle = at(morning, 1, 2) + 30_000L
        // Walking at 01:04:30, inside Samsung's 01:00 to 01:05 but outside 01:01 to 01:04.
        val walk = listOf(Movement(at(morning, 1, 4) + 30_000L, at(morning, 1, 4) + 40_000L))
        val samsung = ReadyNights.night(listOf(RmssdAt.samsung(middle, 40.0)), morning, zone, movements = walk).windows.single()
        assertTrue(samsung.moved)
        assertEquals(at(morning, 1, 0), samsung.start); assertEquals(at(morning, 1, 5), samsung.end)
        assertFalse(ReadyNights.night(listOf(RmssdAt(middle, 40.0)), morning, zone, movements = walk).windows.single().moved)
    }

    private fun hrvOf(vararg c: Pair<NightSource, List<NightHrv>>) = c.map { (s, n) -> s to { n } }
    private fun bpmOf(vararg c: Pair<NightSource, List<Pair<LocalDate, Double>>>) = c.map { (s, n) -> s to { n } }

    @Test
    fun `the card prefers Health Connect HRV, then beats, then the Samsung export, then resting heart rate`() {
        val hc = ReadyNights.nights(listOf(RmssdAt(at(morning, 3), 45.0)), morning, 15, zone)
        val watch = NightHrvs.nights((0 until 5).flatMap { beats(at(morning, 1) + it * 30 * min, 100) }, morning, 15, zone)
        val samsung = ReadyNights.nights(listOf(RmssdAt(at(morning, 3), 30.0)), morning, 15, zone)
        val resting = NightSource.HEALTH_CONNECT_RESTING to listOf(morning to 52.0)
        var heartAsked = false
        val heart = NightSource.HEART_RATE to { heartAsked = true; listOf(morning to 58.0) }
        fun pick(vararg hrv: Pair<NightSource, List<NightHrv>>, bpm: List<Pair<NightSource, () -> List<Pair<LocalDate, Double>>>> = bpmOf(resting) + heart) =
            NightPick.pick(morning, hrvOf(*hrv), bpm)
        assertEquals(NightSource.HEALTH_CONNECT_HRV, pick(NightSource.HEALTH_CONNECT_HRV to hc, NightSource.WATCH_BEATS to watch)!!.source)
        assertEquals(45.0, pick(NightSource.HEALTH_CONNECT_HRV to hc)!!.value, 1e-9)
        assertEquals(NightSource.WATCH_BEATS, pick(NightSource.HEALTH_CONNECT_HRV to emptyList(), NightSource.WATCH_BEATS to watch, NightSource.SAMSUNG_HRV to samsung)!!.source)
        assertEquals(NightSource.SAMSUNG_HRV, pick(NightSource.WATCH_BEATS to emptyList(), NightSource.SAMSUNG_HRV to samsung)!!.source)
        assertEquals(NightSource.HEALTH_CONNECT_RESTING, pick()!!.source)
        assertTrue(!heartAsked, "heart rate is not read while a better source has last night")
        val last = pick(bpm = listOf(heart))!!
        assertEquals(NightSource.HEART_RATE, last.source); assertEquals(58.0, last.value, 1e-9)
        // A source counts only with last night: older Health Connect HRV does not hide last night's beats.
        val old = ReadyNights.nights(listOf(RmssdAt(at(morning.minusDays(1), 3), 45.0)), morning, 15, zone)
        assertEquals(NightSource.WATCH_BEATS, pick(NightSource.HEALTH_CONNECT_HRV to old, NightSource.WATCH_BEATS to watch)!!.source)
        assertNull(NightPick.pick(morning, emptyList(), bpmOf(NightSource.HEALTH_CONNECT_RESTING to listOf(morning.minusDays(1) to 50.0))))
        assertEquals("From Health Connect", NightSource.HEALTH_CONNECT_HRV.label)
        assertEquals("From your watch's beats", NightSource.WATCH_BEATS.label)
    }

    @Test
    fun `Samsung's HRV is its own source, never mixed with Health Connect's`() {
        val hc = listOf(RmssdAt(at(morning, 3), 60.0))
        val samsung = listOf(RmssdAt(at(morning, 2), 30.0), RmssdAt(at(morning, 4), 32.0))
        val bySource = mapOf("health_connect:com.app" to hc, BodySources.SAMSUNG to samsung)
        val candidates = NightPick.ordered(bySource.mapNotNull { (source, values) ->
            BodySources.hrv(source)?.let { it to { ReadyNights.nights(values, morning, 15, zone) } } })
        val metric = NightPick.pick(morning, candidates, emptyList())!!
        assertEquals(NightSource.HEALTH_CONNECT_HRV, metric.source)
        assertEquals(60.0, metric.value, 1e-9, "Health Connect's own value, not the median of both")
        val samsungOnly = NightPick.pick(morning, listOf(NightSource.SAMSUNG_HRV to { ReadyNights.nights(samsung, morning, 15, zone) }), emptyList())!!
        assertEquals(31.0, samsungOnly.value, 1e-9)
        assertEquals("From your Samsung Health export", samsungOnly.source.label)
        assertEquals(NightSource.SAMSUNG_BEATS, BodySources.beats(BodySources.SAMSUNG))
        assertEquals("From your Samsung Health export", NightSource.SAMSUNG_BEATS.label)
        assertEquals(NightSource.WATCH_BEATS, BodySources.beats(BodySources.WATCH))
        assertNull(BodySources.hrv("workout"))
        assertEquals(listOf(NightSource.HEALTH_CONNECT_HRV, NightSource.WATCH_BEATS, NightSource.SAMSUNG_HRV, NightSource.SAMSUNG_BEATS),
            NightPick.ordered(listOf(NightSource.SAMSUNG_BEATS to 1, NightSource.SAMSUNG_HRV to 2, NightSource.WATCH_BEATS to 3, NightSource.HEALTH_CONNECT_HRV to 4)).map { it.first })
    }

    @Test
    fun `only Health Connect and the paired watch are live, never imports or the debug nights`() {
        assertTrue(BodySources.live("health_connect:com.sec.android.app.shealth"))
        assertTrue(BodySources.live(BodySources.WATCH))
        listOf(BodySources.SAMSUNG, BodySources.DEBUG, "workout", "phone_log").forEach { assertTrue(!BodySources.live(it), it) }
    }

    @Test
    fun `yesterday's walks are summed per sport, the two longest, inside the day`() {
        val day = morning.minusDays(1)
        val from = at(day, 0); val until = at(morning, 0)
        val sessions = listOf(Session("Walk", at(day, 9), at(day, 9, 30)), Session("walk", at(day, 18), at(day, 18, 12)),
            Session("Run", at(day, 7), at(day, 7, 20)), Session("Yoga", at(day, 20), at(day, 20, 5)),
            // Half of it falls before the day began.
            Session("Cycling", at(day.minusDays(1), 23, 30), at(day, 1, 0)))
        assertEquals("Cycling 1 h, Walk 42 min", MorningDebrief.activity(sessions, from, until))
        assertEquals("Walk 42 min", MorningDebrief.activity(sessions.take(2), from, until))
        assertNull(MorningDebrief.activity(emptyList(), from, until))
        assertNull(MorningDebrief.activity(listOf(Session("Walk", at(day.minusDays(1), 9), at(day.minusDays(1), 10))), from, until))
        assertEquals("Exercise 1 h", MorningDebrief.activity(listOf(Session(" ", at(day, 9), at(day, 10))), from, until))
        assertEquals(listOf("9,800 steps", "Walk 42 min"),
            MorningDebrief.lines(9800, null, emptyList(), glucowatch.core.GlucoseUnit.MMOL, zone, "Walk 42 min"))
    }
}
