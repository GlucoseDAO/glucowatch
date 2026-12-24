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

    private val timed = TrialProtocol.parse("""{"title":"Days","x-tracks":[{"track":"glucose","horizon_s":1800}],"x-tasks":[
        {"id":"mood","kind":"question","prompt":"How do you feel?","answer":"scale","min":1,"max":5,"when":"at","at":["08:00","20:00"]},
        {"id":"after_meal","kind":"measure","prompt":"Fingerstick after the meal","unit":"mmol/L","min":1,"max":33,"when":"after","after":"meal","delay_s":7200},
        {"id":"felt","kind":"question","prompt":"Did it feel right?","answer":"scale","min":1,"max":5,"when":"after","after":"guess","delay_s":600}]}""")
    private val utc = java.time.ZoneOffset.UTC
    /** [hour]:[minute] UTC on the day of t0 (2027-01-15). */
    private fun at(hour: Int, minute: Int = 0, day: Int = 0) = java.time.LocalDate.of(2027, 1, 15).plusDays(day.toLong()).atTime(hour, minute).toInstant(utc).toEpochMilli()
    private fun timedSession() = TrialSession(timed, "a1b2c3d4", mapOf("glucose" to TrackChoice(share = true, predict = true)))

    @Test fun `a question at times of day is asked from each time on, once per time, and not for a time before the start`() {
        val s = timedSession().apply { start(at(9)) }
        assertTrue(s.due(at(9, 30), utc).none { it.task.id == "mood" })
        val evening = s.due(at(20, 5), utc).single { it.task.id == "mood" }
        assertEquals(at(20), evening.forMs)
        s.answer("mood", "4", at(20, 6), utc)
        assertEquals(at(20), s.answers.last().forMs)
        assertTrue(s.due(at(23), utc).none { it.task.id == "mood" })
        // Missed in the morning: still asked at noon, then the evening's asking takes its place.
        assertEquals(at(8, day = 1), s.due(at(12, day = 1), utc).single { it.task.id == "mood" }.forMs)
        assertEquals(at(20, day = 1), s.due(at(21, day = 1), utc).single { it.task.id == "mood" }.forMs)
        s.skip("mood", at(21, day = 1), utc)
        assertTrue(s.due(at(22, day = 1), utc).none { it.task.id == "mood" })
    }

    @Test fun `a question after a meal waits its delay, follows the latest meal, and lapses after a day`() {
        val s = timedSession().apply { start(at(9)) }
        s.noteEvents(TrialTask.MEAL, listOf(at(7), at(12)), at(12, 1))
        assertEquals(listOf(at(12)), s.events(TrialTask.MEAL))
        assertTrue(s.due(at(13, 59), utc).none { it.task.id == "after_meal" })
        val due = s.due(at(14), utc).single { it.task.id == "after_meal" }
        assertEquals(at(12), due.forMs)
        s.answer("after_meal", "7.2", at(14, 5))
        assertTrue(s.due(at(15), utc).none { it.task.id == "after_meal" })
        s.noteEvents(TrialTask.MEAL, listOf(at(12), at(18)), at(18))
        assertEquals(at(18), s.due(at(20), utc).single { it.task.id == "after_meal" }.forMs)
        assertTrue(s.due(at(20, 1, day = 1), utc).none { it.task.id == "after_meal" })
    }

    @Test fun `a question after a guess is tied to that guess`() {
        val s = timedSession().apply { start(at(9)) }
        fresh(s, at(10))
        s.lock("glucose", List(timed.track("glucose")!!.points) { 110.0 }, at(10))
        assertTrue(s.due(at(10, 9), utc).none { it.task.id == "felt" })
        val due = s.due(at(10, 10), utc).single { it.task.id == "felt" }
        assertEquals(at(10), due.guessMs)
        assertEquals(mapOf("value" to 3.0, TrialLayout.GUESS_MADE to at(10).toDouble()), s.answer("felt", "3", at(10, 11)).rows.single().values)
    }

    @Test fun `events and the asking an answer was for survive a restart`() {
        val s = timedSession().apply { start(at(9)) }
        s.noteEvents(TrialTask.MEAL, listOf(at(12)), at(12))
        s.answer("after_meal", "6.5", at(14, 1), utc)
        val back = TrialSession.fromJson(s.toJson())
        assertEquals(s.events(TrialTask.MEAL), back.events(TrialTask.MEAL))
        assertEquals(at(12), back.answers.last().forMs)
        assertTrue(back.due(at(15), utc).none { it.task.id == "after_meal" })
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
