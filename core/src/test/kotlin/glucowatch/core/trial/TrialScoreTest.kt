package glucowatch.core.trial

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** The same examples as `scripts/test_trial_rules.py`, with seconds written as milliseconds. */
class TrialScoreTest {
    private val pulse = TrialProtocol.parse("""{"title":"Squats and pulse","x-prediction":{"track":"heart_rate","start_in_s":60,"horizon_s":180,"step_s":15,"smooth_s":30}}""").tracks.single()
    private val sugar = TrialProtocol.parse("""{"title":"Lunch","x-prediction":{"track":"glucose","horizon_s":1800}}""").tracks.single()
    private fun readings(vararg pairs: Pair<Int, Number>) = pairs.map { TrialReading(it.first * 1000L, it.second.toDouble()) }
    private val locked = 1_000_000L

    @Test fun `without smoothing the nearest reading within half a step counts`() {
        val seen = readings(1290 to 100, 1310 to 104, 1700 to 150)
        assertEquals(100.0, TrialScoring.truthAt(sugar, seen, 1_300_000, locked))
        assertEquals(150.0, TrialScoring.truthAt(sugar, seen, 1_600_000, locked))
        assertNull(TrialScoring.truthAt(sugar, seen, 2_200_000, locked))
    }

    @Test fun `with smoothing the truth is the mean of the window`() {
        val seen = (0 until 7).map { TrialReading((1045 + it * 5) * 1000L, 100.0 + it) }
        assertEquals(103.0, TrialScoring.truthAt(pulse, seen, 1_060_000, locked))
        assertEquals(103.0, TrialScoring.truthAt(pulse, seen + TrialReading(1_500_000, 999.0), 1_060_000, locked))
    }

    @Test fun `a reading from before the lock is never the truth`() {
        val seen = readings(990 to 80, 1000 to 82, 1005 to 90)
        assertEquals(90.0, TrialScoring.truthAt(sugar, seen, locked, locked))
        assertNull(TrialScoring.truthAt(sugar, seen.take(2), locked, locked))
    }

    @Test fun `no change is the last reading, or the last window when smoothing`() {
        assertEquals(110.0, TrialScoring.lastValue(sugar, readings(700 to 100, 1000 to 110, 1300 to 150), locked))
        assertEquals(74.0, TrialScoring.lastValue(pulse, readings(940 to 60, 975 to 70, 985 to 74, 1000 to 78, 1010 to 200), locked))
        assertEquals(66.0, TrialScoring.lastValue(pulse, readings(900 to 66), locked))
        assertNull(TrialScoring.lastValue(sugar, readings(1300 to 150), locked))
    }

    @Test fun `a curve is scored point by point against truth and no change`() {
        val seen = readings(1000 to 100) + (1..6).map { TrialReading((1000 + 300 * it) * 1000L, 100.0 + 10 * it) }
        val result = TrialScoring.score(sugar, locked, listOf(100.0, 108.0, 118.0, 130.0, 142.0, 150.0, 158.0), seen)
        assertEquals(listOf(true, 6, 7), listOf(result.scored, result.known, result.points.size))
        assertNull(result.points[0].truth)
        assertEquals(8.0 / 6, result.error!!, 1e-9)
        assertEquals(35.0, result.baseError!!, 1e-9)
        assertEquals(100.0, result.base)
    }

    @Test fun `a curve with truth for under half its points is missing, never a score`() {
        val three = TrialScoring.score(sugar, locked, List(7) { 100.0 }, readings(1000 to 100, 1300 to 110, 1600 to 120, 1900 to 130))
        assertEquals(listOf(false, 3, null), listOf(three.scored, three.known, three.error))
        val four = TrialScoring.score(sugar, locked, List(7) { 100.0 }, readings(1000 to 100, 1300 to 110, 1600 to 120, 1900 to 130, 2200 to 140))
        assertEquals(true, four.scored)
    }

    @Test fun `a smoothed track with long steps averages only its smoothing window`() {
        val rules = TrialProtocol.parse("""{"title":"x","x-prediction":{"track":"heart_rate","step_s":300,"horizon_s":600,"smooth_s":60,"start_in_s":0}}""").tracks.single()
        val seen = readings(1200 to 200, 1280 to 80, 1320 to 90, 1400 to 200)
        assertEquals(85.0, TrialScoring.truthAt(rules, seen, 1_300_000, locked))
        assertEquals(1_630_000, rules.ends(locked))
    }

    @Test fun `a kept baseline is not changed by a reading that arrives late`() {
        val late = readings(990 to 300) + (1..6).map { TrialReading((1000 + 300 * it) * 1000L, 100.0) }
        val kept = TrialScoring.score(sugar, locked, List(7) { 100.0 }, late, base = 100.0)
        assertEquals(listOf(100.0, 0.0), listOf(kept.base, kept.baseError))
        assertEquals(300.0, TrialScoring.score(sugar, locked, List(7) { 100.0 }, late).base)
        assertNull(TrialScoring.score(sugar, locked, List(7) { 100.0 }, late, base = null).baseError)
    }

    @Test fun `a curve of the wrong length is refused`() {
        assertFailsWith<IllegalArgumentException> { TrialScoring.score(sugar, locked, listOf(100.0, 110.0), emptyList()) }
    }

    @Test fun `a first guess with nothing seen before has no baseline`() {
        val seen = (1..6).map { TrialReading((1000 + 300 * it) * 1000L, 100.0) }
        val result = TrialScoring.score(sugar, locked, List(7) { 100.0 }, seen)
        assertEquals(listOf(0.0, null, null), listOf(result.error, result.baseError, result.base))
    }
}
