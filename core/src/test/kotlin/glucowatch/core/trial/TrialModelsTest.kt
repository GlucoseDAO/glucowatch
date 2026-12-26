package glucowatch.core.trial

import glucowatch.core.PredictedPoint
import glucowatch.core.Prediction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrialModelsTest {
    private val trial = TrialProtocol.parse("""{"title":"Lunch","x-tracks":[{"track":"glucose","horizon_s":1800}]}""")
    private val glucose = trial.track("glucose")!!
    private val t0 = 1_800_000_000_000L
    private val min = 60_000L
    private fun every5(fromMin: Int, toMin: Int, value: (Int) -> Double = { 100.0 + it }) =
        (fromMin..toMin step 5).map { TrialReading(t0 + it * min, value(it)) }
    private fun forecast(fromMin: Int, toMin: Int, value: (Int) -> Double) =
        Prediction("m", (fromMin..toMin step 5).map { PredictedPoint(t0 + it * min, value(it)) })

    @Test fun `a forecast becomes a curve on the guess's grid, joined to the last reading and held to the track's range`() {
        // Locked a minute after the last reading at t0; the forecast's first point is five minutes after it.
        val curve = TrialModels.curve(glucose, t0 + min, forecast(5, 40) { 100.0 + 2 * it }, anchor = t0 to 100.0)!!
        assertEquals(glucose.points, curve.size)
        assertEquals(102.0, curve[0], 1e-9)          // a fifth of the way from 100 at t0 to 110 at t0+5
        assertEquals(112.0, curve[1], 1e-9)          // 6 min: between 110 and 120
        assertEquals(162.0, curve.last(), 1e-9)      // 31 min
        assertEquals(listOf(450.0), TrialModels.curve(glucose, t0, forecast(0, 30) { 900.0 })!!.distinct())
    }

    @Test fun `a forecast that does not cover the whole guess is not a curve`() {
        assertNull(TrialModels.curve(glucose, t0, forecast(0, 20) { 100.0 }))
        assertNull(TrialModels.curve(glucose, t0, forecast(5, 40) { 100.0 }))
        assertNull(TrialModels.curve(glucose, t0, Prediction("m", emptyList())))
    }

    @Test fun `models are scored beside the person on the same guess, kept across a restart, and stood by the person's wins`() {
        val s = TrialSession(trial, "a1", mapOf("glucose" to TrackChoice(share = true, predict = true))).apply { start(t0) }
        s.onReadings("glucose", every5(-30, 0), t0)
        val person = List(glucose.points) { 100.0 + 5 * it }
        s.lock("glucose", person, t0 + min)
        assertFailsWith<GuessRefused> { s.lockModels("glucose", mapOf("bad" to listOf(1.0)), t0 + min) }
        s.lockModels("glucose", mapOf("flat" to List(glucose.points) { 100.0 }, "close" to List(glucose.points) { 100.0 + 5 * it + 1 }), t0 + min)
        assertFailsWith<GuessRefused> { s.lockModels("glucose", mapOf("late" to person), t0 + min) }
        val restored = TrialSession.fromJson(s.toJson())
        assertEquals(setOf("close", "flat"), restored.openModels("glucose").keys)
        // What happened: rising 5 mg/dL every 5 minutes from 100, as the person guessed.
        restored.onReadings("glucose", every5(-30, 45) { if (it <= 0) 100.0 else 100.0 + it }, t0 + 45 * min)
        val results = restored.modelResults.associateBy { it.model }
        assertEquals(setOf("close", "flat"), results.keys)
        assertTrue(results.getValue("flat").error!! > results.getValue("close").error!!)
        assertEquals(restored.results.single().error, results.getValue("flat").personError)
        val standing = restored.modelStanding("glucose").associateBy { it.model }
        assertEquals(1, standing.getValue("flat").personCloser)
        assertEquals(1, standing.getValue("flat").paired)
        assertTrue(restored.openModels("glucose").isEmpty())
        assertEquals(restored.modelResults, TrialSession.fromJson(restored.toJson()).modelResults)
    }

    @Test fun `models wait for the person's own guess and come only at its lock`() {
        val s = TrialSession(trial, "a1", mapOf("glucose" to TrackChoice(share = true, predict = true))).apply { start(t0) }
        s.onReadings("glucose", every5(-30, 0), t0)
        val flat = List(glucose.points) { 100.0 }
        assertFailsWith<GuessRefused> { s.lockModels("glucose", mapOf("flat" to flat), t0 + min) }
        s.lock("glucose", flat, t0 + min)
        assertFailsWith<GuessRefused> { s.lockModels("glucose", mapOf("flat" to flat), t0 + 5 * min) }
    }
}
