package glucowatch.core.trial

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrialSessionTest {
    private val trial = TrialProtocol.parse("""{"title":"Lunch and pulse","x-tracks":[{"track":"glucose","horizon_s":1800},{"track":"heart_rate","predict":false,"start_in_s":60,"horizon_s":180,"step_s":15,"smooth_s":30}]}""")
    private val glucose = trial.track("glucose")!!
    private val t0 = 1_800_000_000_000L
    private val min = 60_000L
    private fun every5(fromMin: Int, toMin: Int, value: (Int) -> Double = { 100.0 + it }) =
        (fromMin..toMin step 5).map { TrialReading(t0 + it * min, value(it)) }
    private fun session(share: Boolean = true, predict: Boolean = true) = TrialSession(trial, "a1b2c3d4",
        mapOf("glucose" to TrackChoice(share, predict), "heart_rate" to TrackChoice(share = true, predict = true)))

    @Test fun `nothing is sent before start or after stop`() {
        val s = session()
        assertTrue(s.onReadings("glucose", every5(-30, 0), t0).rows.isEmpty())
        s.start(t0)
        assertEquals(listOf(t0, t0 + 5 * min), s.onReadings("glucose", every5(-30, 5), t0 + 5 * min).rows.map { it.timeMs })
        s.stop(t0 + 6 * min)
        assertTrue(s.onReadings("glucose", every5(-30, 10), t0 + 10 * min).rows.isEmpty())
    }

    @Test fun `only readings taken since the start are sent, each once, earlier history stays on the phone`() {
        val s = session().apply { start(t0) }
        val first = s.onReadings("glucose", every5(-120, 10), t0 + 10 * min)
        assertEquals(listOf(t0, t0 + 5 * min, t0 + 10 * min), first.rows.map { it.timeMs })
        assertEquals(mapOf("value" to 105.0), first.rows[1].values)
        assertEquals(listOf(t0 + 15 * min), s.onReadings("glucose", every5(-120, 15), t0 + 15 * min).rows.map { it.timeMs })
        assertTrue(s.onReadings("glucose", every5(-120, 15), t0 + 16 * min).rows.isEmpty())
        assertEquals(t0 - 120 * min, s.readings("glucose").first().timeMs)
    }

    @Test fun `a track the person did not tick is never shared, and one the trial does not name is ignored`() {
        val s = session(share = false).apply { start(t0) }
        assertTrue(s.onReadings("glucose", every5(0, 10), t0 + 10 * min).rows.isEmpty())
        assertTrue(s.onReadings("steps", every5(0, 10), t0 + 10 * min).rows.isEmpty())
        assertEquals(2, s.onReadings("heart_rate", listOf(TrialReading(t0 + 1000, 70.0), TrialReading(t0 + 2000, 71.0)), t0 + 3000).rows.size)
    }

    @Test fun `only a person who gives their own glucose needs a glucose source`() {
        assertTrue(session().sharesGlucose)
        assertFalse(session(share = false).sharesGlucose, "heart rate alone")
        val pulse = TrialProtocol.parse("""{"title":"Pulse","x-tracks":[{"track":"heart_rate","predict":false}]}""")
        assertFalse(TrialSession(pulse, "a1b2c3d4", mapOf("heart_rate" to TrackChoice(share = true, predict = false))).sharesGlucose)
        val streamed = TrialProtocol.parse("""{"title":"Guess mine","x-subject":"host","x-tracks":[{"track":"glucose"}]}""")
        val choices = mapOf("glucose" to TrackChoice(share = true, predict = true))
        assertFalse(TrialSession(streamed, "a1b2c3d4", choices).sharesGlucose, "a follower guesses the host's")
        assertTrue(TrialSession(streamed, TrialProtocol.HOST, choices).sharesGlucose, "the host streams their own")
    }

    @Test fun `the trial decides what may be guessed and the person may only narrow it`() {
        val s = session()
        assertEquals(TrackChoice(share = true, predict = true), s.choices["glucose"])
        assertEquals(TrackChoice(share = true, predict = false), s.choices["heart_rate"])
        assertEquals(TrackChoice(share = false, predict = false), session(share = false, predict = true).choices["glucose"])
        assertEquals(setOf("glucose", "heart_rate"), TrialSession(trial, "a1", emptyMap()).choices.keys)
    }

    @Test fun `a locked curve is sent at the moments it is about, then scored when its time has passed`() {
        val s = session().apply { start(t0) }
        s.onReadings("glucose", every5(-30, 0), t0)
        val guesses = listOf(100.0, 106.0, 111.0, 115.0, 119.0, 126.0, 131.0)
        val locked = s.lock("glucose", guesses, t0 + 1 * min)
        assertEquals(glucose.grid(t0 + min).toList(), locked.rows.map { it.timeMs })
        assertEquals(mapOf("guess" to 106.0, "guess_made" to (t0 + min).toDouble()), locked.rows[1].values)
        assertEquals(guesses, s.openCurve("glucose")!!.guesses)

        val early = s.onReadings("glucose", every5(-30, 20), t0 + 20 * min)
        assertTrue(early.rows.all { "value" in it.values })
        assertTrue(s.onReadings("glucose", every5(-30, 35), t0 + 36 * min).rows.none { "error" in it.values }, "late readings get one step of grace")
        val late = s.onReadings("glucose", every5(-30, 35), t0 + 39 * min)
        val scored = late.rows.filter { "error" in it.values }
        assertEquals(glucose.grid(t0 + min).toList().drop(1), scored.map { it.timeMs })
        assertNull(s.openCurve("glucose"))
        val result = s.results.single()
        assertEquals(listOf(6, 7), listOf(result.known, result.of))
        // Truth is the nearest reading within 2.5 min: at +6 min it is the +5 reading (105), and so on.
        assertEquals((1.0 + 1.0 + 0.0 + 1.0 + 1.0 + 1.0) / 6, result.error!!, 1e-9)
        assertEquals((5.0 + 10 + 15 + 20 + 25 + 30) / 6, result.baseError!!, 1e-9)
        assertEquals(Triple(result.error, result.baseError, 1), s.standing("glucose"))
    }

    @Test fun `a guess needs a running session, a predicted track, fresh data, the right shape and no open curve`() {
        val s = session()
        val flat = List(7) { 100.0 }
        fun refused(block: () -> Unit) = assertFailsWith<GuessRefused> { block() }.message!!
        assertTrue("Start" in refused { s.lock("glucose", flat, t0) })
        s.start(t0)
        assertTrue("fresh" in refused { s.lock("glucose", flat, t0) })
        s.onReadings("glucose", every5(-30, 0), t0)
        assertTrue("off for heart_rate" in refused { s.lock("heart_rate", List(13) { 70.0 }, t0) })
        assertTrue("7 points" in refused { s.lock("glucose", flat.take(3), t0) })
        assertTrue("between 30 and 450" in refused { s.lock("glucose", flat.dropLast(1) + 900.0, t0) })
        assertTrue("fresh" in refused { s.lock("glucose", flat, t0 + 11 * min) })
        s.lock("glucose", flat, t0 + 9 * min)
        assertTrue("still running" in refused { s.lock("glucose", flat, t0 + 9 * min) })
        assertTrue("no track" in refused { s.lock("sleep", flat, t0) })
    }

    @Test fun `a curve with too few readings is kept as missing, not as a score`() {
        val s = session().apply { start(t0) }
        s.onReadings("glucose", every5(-30, 0), t0)
        s.lock("glucose", List(7) { 100.0 }, t0)
        val rows = s.onReadings("glucose", every5(-30, 10), t0 + 40 * min).rows
        assertTrue(rows.none { "error" in it.values || "truth" in it.values }, "an unscored curve sends no errors for a dashboard to average")
        val result = s.results.single()
        assertEquals(listOf(null, 2, 7), listOf(result.error, result.known, result.of))
        assertEquals(Triple(null, null, 0), s.standing("glucose"))
    }

    @Test fun `stopping drops an open curve, and starting again goes on from there`() {
        val s = session().apply { start(t0) }
        s.onReadings("glucose", every5(-30, 0), t0)
        s.lock("glucose", List(7) { 100.0 }, t0)
        s.stop(t0 + 5 * min)
        assertNull(s.openCurve("glucose"))
        s.start(t0 + 20 * min)
        assertEquals(t0, s.startedMs)
        // What was read while the session was stopped (+10 and +15) stays on the phone.
        assertEquals(listOf(t0 + 20 * min), s.onReadings("glucose", every5(-30, 20), t0 + 20 * min).rows.map { it.timeMs })
        assertEquals(listOf(t0 + 25 * min), s.onReadings("glucose", every5(-30, 25), t0 + 26 * min).rows.map { it.timeMs })
    }

    @Test fun `a reading that arrives after a newer one still goes out, once`() {
        val s = session().apply { start(t0) }
        fun at(minute: Int) = TrialReading(t0 + minute * min, 100.0 + minute)
        assertEquals(listOf(t0 + 5 * min, t0 + 15 * min), s.onReadings("glucose", listOf(at(5), at(15)), t0 + 16 * min).rows.map { it.timeMs })
        assertEquals(listOf(t0 + 10 * min), s.onReadings("glucose", listOf(at(5), at(10), at(15)), t0 + 17 * min).rows.map { it.timeMs })
        assertTrue(s.onReadings("glucose", listOf(at(5), at(10), at(15)), t0 + 18 * min).rows.isEmpty())
    }

    @Test fun `no change is what was on the screen at the lock, even when an older reading turns up later`() {
        val s = session().apply { start(t0) }
        s.onReadings("glucose", every5(-30, 0) { 100.0 }, t0)
        s.lock("glucose", List(7) { 100.0 }, t0 + min)
        assertEquals(100.0, s.openCurve("glucose")!!.base)
        // A reading from just before the lock, far from what was shown, reaches the phone only now.
        val late = every5(-30, 35) { 100.0 } + TrialReading(t0 + 30_000, 300.0)
        s.onReadings("glucose", late, t0 + 39 * min)
        assertEquals(0.0, s.results.single().baseError)
    }

    @Test fun `values outside the track's range and unfinished numbers are never sent`() {
        val s = session().apply { start(t0) }
        val rows = s.onReadings("glucose", listOf(TrialReading(t0 + 1, 20.0), TrialReading(t0 + 2, Double.NaN), TrialReading(t0 + 3, 120.0),
            TrialReading(t0 + 4, 999.0), TrialReading(t0 + 10 * min, 130.0)), t0 + 5 * min).rows
        assertEquals(listOf(120.0), rows.map { it.values["value"] })
    }

    @Test fun `a session survives a restart of the app with its open curve, its results and what was sent`() {
        val s = session().apply { start(t0) }
        s.onReadings("glucose", every5(-30, 0), t0)
        s.lock("glucose", List(7) { 100.0 + it }, t0)
        s.onReadings("glucose", every5(-30, 35), t0 + 39 * min)
        s.lock("glucose", List(7) { 140.0 }, t0 + 40 * min)
        val again = TrialSession.fromJson(s.toJson())
        assertEquals(s.toJson(), again.toJson())
        assertEquals(listOf(trial.id, "a1b2c3d4", true, t0), listOf(again.trial.id, again.person, again.running, again.startedMs))
        assertEquals(s.results, again.results)
        assertEquals(s.openCurve("glucose"), again.openCurve("glucose"))
        assertEquals(1, again.results.size)
        assertEquals(listOf(t0 + 40 * min, t0 + 45 * min), again.onReadings("glucose", every5(-30, 45), t0 + 45 * min).rows.map { it.timeMs })
    }

    @Test fun `a new person gets a new eight-digit pseudonym`() {
        val one = TrialSession.newPerson(java.util.Random(1))
        assertTrue(Regex("^[0-9a-f]{8}$").matches(one))
        assertNotEquals(one, TrialSession.newPerson(java.util.Random(2)))
        TrialLayout.personPath(trial.id, one)
    }

    @Test fun `generated passwords and device tokens fit what the server and the link accept`() {
        val password = TrialSession.newPassword(java.util.Random(3))
        assertTrue(Regex("^T-[A-Za-z0-9]{20}-9x$").matches(password), password)
        assertNotEquals(password, TrialSession.newPassword(java.util.Random(4)))
        assertTrue(Regex("^[0-9a-f]{16}$").matches(TrialSession.newDevice(java.util.Random(5))))
    }

    @Test fun `solo sessions hand out the same rows as shared ones, for the phone to keep, and score across restart`() {
        val s = TrialSession(trial, "a1b2c3d4", mapOf("glucose" to TrackChoice(true, true)), localOnly = true)
        assertTrue(s.onReadings("glucose", every5(-30, 0), t0).rows.isEmpty(), "nothing before Start")
        assertTrue(s.readings("glucose").isEmpty(), "not started yet")
        s.start(t0)
        assertEquals(listOf(t0), s.onReadings("glucose", every5(-30, 0), t0).rows.map { it.timeMs })
        assertTrue(s.readings("glucose").isNotEmpty())
        assertEquals(7, s.lock("glucose", List(7) { 100.0 + it * 5 }, t0).rows.size)
        assertFailsWith<GuessRefused> { s.lock("glucose", List(7) { 100.0 }, t0 + min) }
        val again = TrialSession.fromJson(s.toJson())
        assertTrue(again.localOnly && again.running)
        assertEquals(s.openCurve("glucose"), again.openCurve("glucose"))
        val settled = again.onReadings("glucose", every5(-30, 35), t0 + 39 * min).rows
        assertTrue(settled.any { TrialLayout.TRUTH in it.values }, "the score comes out as rows too")
        assertNull(again.openCurve("glucose"))
        assertEquals(0.0, again.results.single().error)
        assertEquals(6, again.results.single().known, "the reading at lock time is the baseline, not future truth")
        assertEquals(again.results, TrialSession.fromJson(again.toJson()).results)
        assertEquals(7, again.lock("glucose", List(7) { 135.0 }, t0 + 39 * min).rows.size, "another guess is allowed after the previous one settles")
        again.stop(t0 + 40 * min)
        assertTrue(again.onReadings("glucose", every5(-30, 45), t0 + 45 * min).rows.isEmpty(), "nothing after Stop")
        assertNull(again.openCurve("glucose"))
    }

    @Test fun `solo mode preserves per-track selection and live-data requirements`() {
        val s = TrialSession(trial, "a1b2c3d4", mapOf("glucose" to TrackChoice(false, true), "heart_rate" to TrackChoice(true, false)), localOnly = true)
        s.start(t0)
        assertTrue(s.onReadings("glucose", every5(-30, 0), t0).rows.isEmpty(), "glucose is not ticked")
        assertTrue(s.readings("glucose").isEmpty())
        assertFalse(s.choices.getValue("glucose").predict)
        assertFailsWith<GuessRefused> { s.lock("glucose", List(7) { 100.0 }, t0) }
        val enabled = TrialSession(trial, "a1b2c3d4", mapOf("glucose" to TrackChoice(true, true)), localOnly = true).apply { start(t0) }
        assertFailsWith<GuessRefused> { enabled.lock("glucose", List(7) { 100.0 }, t0) }
        assertTrue(enabled.onReadings("heart_rate", listOf(TrialReading(t0, 80.0)), t0).rows.isEmpty())
        assertTrue(enabled.readings("heart_rate").isEmpty())
    }

    @Test fun `older shared sessions without a local flag retain their sharing behavior`() {
        val old = session().apply { start(t0) }.toJson()
        assertFalse("localOnly" in old)
        val restored = TrialSession.fromJson(old)
        assertFalse(restored.localOnly)
        assertTrue(restored.onReadings("glucose", every5(-30, 5), t0 + 5 * min).rows.isNotEmpty())
    }

    @Test fun `a participant of a streamed trial guesses the host's readings, sends none of them, and is scored on them`() {
        val streamed = TrialProtocol.parse("""{"title":"Workshop","x-subject":"host","x-tracks":[{"track":"glucose","horizon_s":1800}]}""")
        val host = TrialSession(streamed, TrialProtocol.HOST, mapOf("glucose" to TrackChoice(share = true, predict = false))).apply { start(t0) }
        val follower = TrialSession(streamed, "a1b2c3d4", mapOf("glucose" to TrackChoice(share = true, predict = true))).apply { start(t0) }
        assertFalse(host.follows); assertTrue(follower.follows)
        // The host's phone sends its readings, the last three hours with them; a follower's session takes the same
        // readings back and sends none of them.
        assertEquals(every5(-180, 0).map { it.timeMs }, host.onReadings("glucose", every5(-240, 0) { 120.0 }, t0).rows.map { it.timeMs })
        assertTrue(follower.onReadings("glucose", every5(-30, 0), t0).rows.isEmpty())
        val locked = follower.lock("glucose", listOf(100.0, 106.0, 111.0, 115.0, 119.0, 126.0, 131.0), t0 + min)
        assertTrue(locked.rows.all { "guess" in it.values })
        val late = follower.onReadings("glucose", every5(-30, 35), t0 + 39 * min)
        assertTrue(late.rows.none { "value" in it.values })
        assertEquals(6, late.rows.count { "error" in it.values })
        assertEquals((1.0 + 1.0 + 0.0 + 1.0 + 1.0 + 1.0) / 6, follower.results.single().error!!, 1e-9)
        assertTrue(TrialSession.fromJson(follower.toJson()).follows)
    }

    @Test fun `a participant's guess waits for a host whose readings come late, and is scored on what came after two hours`() {
        val streamed = TrialProtocol.parse("""{"title":"Workshop","x-subject":"host","x-tracks":[{"track":"glucose","horizon_s":1800}]}""")
        fun follower() = TrialSession(streamed, "a1b2c3d4", mapOf("glucose" to TrackChoice(share = true, predict = true))).apply {
            start(t0)
            onReadings("glucose", every5(-30, 0), t0)
            lock("glucose", listOf(100.0, 106.0, 111.0, 115.0, 119.0, 126.0, 131.0), t0 + min)
        }
        // The host's phone sent up to minute 20 and then nothing: due at minute 39, the guess is not scored yet.
        val waiting = follower()
        assertTrue(waiting.onReadings("glucose", every5(-30, 20), t0 + 39 * min).rows.none { "error" in it.values })
        assertTrue(waiting.results.isEmpty())
        // The rest arrives an hour late: scored then, on all six points.
        assertEquals(6, waiting.onReadings("glucose", every5(-30, 35), t0 + 100 * min).rows.count { "error" in it.values })
        // A host that never sends the rest: two hours after it was due, the guess is scored on what came.
        val gone = follower()
        assertTrue(gone.onReadings("glucose", every5(-30, 20), t0 + 150 * min).results().isEmpty())
        gone.onReadings("glucose", every5(-30, 20), t0 + 160 * min)
        assertEquals(1, gone.results.size)
    }

    private fun Outgoing.results() = rows.filter { "error" in it.values }
}
