package glucowatch.core.trial

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrialTasksTest {
    private val trial = TrialProtocol.parse("""{"title":"Lunch","x-tracks":[{"track":"glucose","horizon_s":1800}],"x-tasks":[
        {"id":"meal","kind":"question","prompt":"What did you eat?","answer":"choice","choices":["Pasta","Salad"],"when":"join"},
        {"id":"hunger","kind":"question","prompt":"How hungry are you?","answer":"scale","min":1,"max":5,"when":"guess"},
        {"id":"finger","kind":"measure","prompt":"Type your fingerstick glucose","answer":"number","unit":"mmol/L","min":1,"max":33,"when":"every","every_s":3600},
        {"id":"mood","kind":"question","prompt":"How do you feel?","answer":"text","when":"join"}]}""")
    private val t0 = 1_800_000_000_000L
    private val min = 60_000L
    private fun session(localOnly: Boolean = false) = TrialSession(trial, "a1b2c3d4", mapOf("glucose" to TrackChoice(share = true, predict = true)), localOnly)
    private fun ids(s: TrialSession, now: Long) = s.due(now).map { it.task.id }
    private fun fresh(s: TrialSession, now: Long) = s.onReadings("glucose", (0..6).map { TrialReading(now - 30 * min + it * 5 * min, 100.0) }, now)

    @Test fun `join questions are asked before the start, the others only while it runs`() {
        val s = session()
        assertEquals(listOf("meal", "mood"), ids(s, t0))
        s.start(t0)
        assertEquals(listOf("finger", "meal", "mood"), ids(s, t0))
    }

    @Test fun `a choice is sent as its position, a text answer stays on the phone, and an answer is asked once`() {
        val s = session().apply { start(t0) }
        val meal = s.answer("meal", "Salad", t0)
        assertEquals("meal", meal.track)
        assertEquals(mapOf("value" to 1.0), meal.rows.single().values)
        assertTrue(s.answer("mood", "fine, a bit tired", t0).rows.isEmpty())
        assertEquals("fine, a bit tired", s.answers.last().text)
        assertEquals(listOf("finger"), ids(s, t0))
        assertFailsWith<GuessRefused> { s.answer("meal", "Pasta", t0) }
    }

    @Test fun `a blank or out of range answer is refused and the question stays asked`() {
        val s = session().apply { start(t0) }
        assertFailsWith<GuessRefused> { s.answer("finger", "  ", t0) }
        assertFailsWith<GuessRefused> { s.answer("finger", "120", t0) }
        assertFailsWith<GuessRefused> { s.answer("meal", "Soup", t0) }
        assertEquals(listOf("finger", "meal", "mood"), ids(s, t0))
        assertEquals(6.4, s.answer("finger", "6,4", t0).rows.single().values["value"])
    }

    @Test fun `a measurement asked every hour comes back an hour after its answer or skip`() {
        val s = session().apply { start(t0) }
        s.skip("finger", t0 + 5 * min)
        assertTrue("finger" !in ids(s, t0 + 64 * min))
        assertTrue("finger" in ids(s, t0 + 65 * min))
        s.answer("finger", "7.1", t0 + 66 * min)
        assertTrue("finger" !in ids(s, t0 + 120 * min))
        assertTrue("finger" in ids(s, t0 + 126 * min))
    }

    @Test fun `a guess question is asked for the latest guess, tied to it, and skipping it keeps the guess`() {
        val s = session().apply { start(t0) }
        assertTrue("hunger" !in ids(s, t0))
        fresh(s, t0 + min)
        s.lock("glucose", List(trial.track("glucose")!!.points) { 110.0 }, t0 + min)
        val due = s.due(t0 + 2 * min).first { it.task.id == "hunger" }
        assertEquals(t0 + min, due.guessMs)
        assertFailsWith<GuessRefused> { s.answer("hunger", "0", t0 + 2 * min) }
        s.skip("hunger", t0 + 2 * min)
        assertTrue("hunger" !in ids(s, t0 + 3 * min))
        assertNotNull(s.openCurve("glucose"))
    }

    @Test fun `answers survive a restart of the app`() {
        val s = session(localOnly = true).apply { start(t0) }
        s.answer("meal", "Pasta", t0)
        s.skip("finger", t0)
        val back = TrialSession.fromJson(s.toJson())
        assertEquals(s.answers, back.answers)
        assertEquals(listOf("mood"), ids(back, t0 + min))
        assertNull(back.answers.last().value)
    }
}
