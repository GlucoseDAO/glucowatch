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

    /** gluco-astra, 655103893: past 200 meals the first ones were forgotten, and a missed answer with them. */
    @Test fun `a question missed on day one still counts after hundreds of meals or guesses and a restart`() {
        val hour = 60 * min
        for (event in listOf(TrialTask.MEAL, TrialTask.GUESS)) {
            val t = TrialProtocol.parse("""{"title":"x","x-tracks":[{"track":"glucose","horizon_s":1800}],"x-tasks":[
                {"id":"felt","kind":"question","prompt":"p","answer":"scale","min":1,"max":5,"when":"after","after":"$event","delay_s":0}]}""")
            var s = TrialSession(t, "a1", mapOf("glucose" to TrackChoice(share = true, predict = true))).apply { start(t0) }
            repeat(250) { i ->
                val now = t0 + hour + i * 8 * hour
                fresh(s, now)
                if (event == TrialTask.MEAL) s.noteEvents(event, listOf(now), now) else s.lock("glucose", List(t.tracks.single().points) { 100.0 }, now)
                if (i > 0) { val due = s.due(now + min).last(); s.answer("felt", "3", now + min, asking = due.key) }
            }
            val end = t0 + hour + 249 * 8 * hour + 2 * min
            repeat(2) {
                assertEquals(Completion(250, 249, 0), s.completion(end), event)
                assertEquals(Completion(3, 2, 0), s.completion(t0 + 23 * hour), event)
                s = TrialSession.fromJson(s.toJson())
            }
        }
    }

    @Test fun `a host who streams is not asked the participants' questions`() {
        val t = TrialProtocol.parse("""{"title":"x","x-subject":"host","x-tracks":[{"track":"glucose","horizon_s":1800}],"x-tasks":[
            {"id":"felt","kind":"question","prompt":"p","answer":"scale","min":1,"max":5,"when":"join"}]}""")
        val choice = mapOf("glucose" to TrackChoice(share = true, predict = false))
        val host = TrialSession(t, TrialProtocol.HOST, choice).apply { start(t0) }
        assertEquals(emptyList(), ids(host, t0 + min))
        assertEquals(Completion(0, 0, 0), host.completion(t0 + min))
        assertEquals(listOf("felt"), ids(TrialSession(t, "a1", choice).apply { start(t0) }, t0 + min))
    }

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
        // The answer's row says which asking it answers, so a server reads the 20:00 answer as the 20:00 one.
        assertEquals(mapOf(TrialLayout.VALUE to 4.0, TrialLayout.ASKED_FOR to at(20).toDouble()), s.answer("mood", "4", at(20, 6), utc).rows.single().values)
        assertEquals(at(20), s.answers.last().forMs)
        assertTrue(s.due(at(23), utc).none { it.task.id == "mood" })
        // Missed in the morning: still asked at noon, then the evening's asking takes its place.
        assertEquals(at(8, day = 1), s.due(at(12, day = 1), utc).single { it.task.id == "mood" }.forMs)
        assertEquals(at(20, day = 1), s.due(at(21, day = 1), utc).single { it.task.id == "mood" }.forMs)
        s.skip("mood", at(21, day = 1), utc)
        assertTrue(s.due(at(22, day = 1), utc).none { it.task.id == "mood" })
    }

    @Test fun `completion counts each asking that came due once, answered, skipped or left`() {
        val s = timedSession().apply { start(at(9)) }
        assertEquals(Completion(0, 0, 0), s.completion(at(9, 30), utc))
        assertEquals(null, s.completion(at(9, 30), utc).percent)
        s.answer("mood", "4", at(20, 5), utc)
        assertEquals(Completion(1, 1, 0), s.completion(at(21), utc))
        // The next morning's asking was left, the evening's skipped: three asked, one answered.
        s.skip("mood", at(20, 5, day = 1), utc)
        s.noteEvents(TrialTask.MEAL, listOf(at(12, day = 1)), at(12, 1, day = 1))
        val next = s.completion(at(21, day = 1), utc)
        assertEquals(Completion(4, 1, 1), next)
        assertEquals(25, next.percent)
        // Stopped: askings after the stop are not counted.
        s.stop(at(21, day = 1))
        assertEquals(next, s.completion(at(21, day = 3), utc))
    }

    @Test fun `completion counts nothing from while the trial was stopped`() {
        val s = timedSession().apply { start(at(7)); answer("mood", "4", at(8, 5), utc) }
        s.noteEvents("meal", listOf(at(8, 30)), at(8, 40))
        s.stop(at(9), utc)
        // The meal's question would have come at 10:30, after the stop: it was never asked.
        assertEquals(Completion(1, 1, 0), s.completion(at(23, day = 3), utc))
        val back = TrialSession.fromJson(s.toJson()).apply { start(at(7, day = 5)) }
        assertEquals(Completion(1, 1, 0), back.completion(at(7, 30, day = 5), utc))
        assertEquals(Completion(2, 1, 0), back.completion(at(8, 30, day = 5), utc))
    }

    @Test fun `completion keeps what was asked when the time zone changes`() {
        val s = timedSession().apply { start(at(7)) }
        for (day in 0..4) { s.answer("mood", "4", at(8, 5, day), utc); s.answer("mood", "3", at(20, 5, day), utc) }
        val newYork = java.time.ZoneId.of("America/New_York")
        assertEquals(Completion(10, 10, 0), s.completion(at(20, 10, day = 4), newYork))
        assertEquals(Completion(10, 10, 0), TrialSession.fromJson(s.toJson()).completion(at(20, 10, day = 4), newYork))
    }

    @Test fun `completion leaves written answers out, and survives a restart and the trimming of old answers`() {
        val noted = TrialProtocol.parse("""{"title":"Days","x-tasks":[
            {"id":"mood","kind":"question","prompt":"How do you feel?","answer":"scale","min":1,"max":5,"when":"at","at":["08:00","20:00"]},
            {"id":"note","kind":"question","prompt":"Anything else?","answer":"text","when":"at","at":["20:00"]}]}""")
        val s = TrialSession(noted, "a1b2c3d4", emptyMap()).apply { start(at(7)) }
        s.answer("mood", "3", at(8, 5), utc); s.answer("note", "a private note", at(20, 5), utc)
        // The note is not counted, written or not: two askings of the mood, one answered.
        assertEquals(Completion(2, 1, 0), s.completion(at(21), utc))
        assertEquals(s.completion(at(21), utc), TrialSession.fromJson(s.toJson()).completion(at(21), utc))
        // More than the kept answers: the dropped ones are not counted as left.
        val long = TrialSession(noted, "a1b2c3d4", emptyMap()).apply { start(at(7)) }
        val days = TrialSession.KEPT_ANSWERS / 2 + 2
        for (day in 0 until days) { long.answer("mood", "4", at(8, 5, day), utc); long.answer("mood", "4", at(20, 5, day), utc) }
        val day = days
        val c = long.completion(at(21, day = day - 1), utc)
        assertEquals(c.asked, c.answered)
        // The dropped answers still count: every asking was answered.
        assertEquals(days * 2, c.answered)
        assertEquals(c, TrialSession.fromJson(long.toJson()).completion(at(21, day = day - 1), utc))
    }

    private val noted = TrialProtocol.parse("""{"title":"Days","x-tasks":[
        {"id":"mood","kind":"question","prompt":"How do you feel?","answer":"scale","min":1,"max":5,"when":"at","at":["08:00","20:00"]},
        {"id":"note","kind":"question","prompt":"Anything else?","answer":"text","when":"at","at":["20:00"]}]}""")
    /** The [i]-th asking of the mood from the first day's 08:00: 08:00 and 20:00 of each day. */
    private fun moodAsking(i: Int) = at(if (i % 2 == 0) 8 else 20, 0, i / 2)

    @Test fun `a private note never moves the count, before or after old answers are dropped (gluco-astra 654769485)`() {
        val s = TrialSession(noted, "a1b2c3d4", emptyMap()).apply { start(at(7)) }
        // The first asking left, the next 1,999 answered.
        for (i in 1..1999) s.answer("mood", "4", moodAsking(i) + 5 * 60_000L, utc)
        val after = moodAsking(1999) + 6 * 60_000L
        assertEquals(Completion(2000, 1999, 0), s.completion(after, utc))
        // A private note as the last kept entry: the count stays 99 %.
        s.answer("note", "a private note", after, utc)
        assertEquals(Completion(2000, 1999, 0), s.completion(after + 60_000L, utc))
        assertEquals(99, s.completion(after + 60_000L, utc).percent)
        // One more answer drops the oldest kept one; it is still counted, and survives a restart.
        s.answer("mood", "4", moodAsking(2000) + 5 * 60_000L, utc)
        val later = moodAsking(2000) + 6 * 60_000L
        assertEquals(Completion(2001, 2000, 0), s.completion(later, utc))
        assertEquals(Completion(2001, 2000, 0), TrialSession.fromJson(s.toJson()).completion(later, utc))
    }

    @Test fun `a count for a past time counts only what was answered or skipped by then (gluco-astra 654769485)`() {
        val s = TrialSession(noted, "a1b2c3d4", emptyMap()).apply { start(at(7)) }
        s.answer("mood", "4", at(10), utc)
        // At 09:00 the 08:00 question was still unanswered.
        assertEquals(Completion(1, 0, 0), s.completion(at(9), utc))
        assertEquals(Completion(1, 1, 0), s.completion(at(10, 1), utc))
        s.skip("mood", at(20, 30), utc)
        assertEquals(Completion(2, 1, 0), s.completion(at(20, 10), utc))
        assertEquals(Completion(2, 1, 1), s.completion(at(20, 31), utc))
    }

    @Test fun `a question or a track may not take a name the app writes beside it`() {
        for (name in listOf("consent", "completion_asked", "completion_answered", "completion_skipped")) {
            assertFailsWith<BadTrial>(name) { TrialProtocol.parse("""{"title":"Q","x-tasks":[{"id":"$name","kind":"question","prompt":"Ok?","answer":"scale","min":1,"max":5,"when":"join"}]}""") }
            assertFailsWith<BadTrial>(name) { TrialProtocol.parse("""{"title":"Q","x-tracks":[{"track":"$name","unit":"x"}]}""") }
        }
    }

    @Test fun `a question after a meal waits its delay, follows the latest meal, and lapses after a day`() {
        val s = timedSession().apply { start(at(9)) }
        s.noteEvents(TrialTask.MEAL, listOf(at(7), at(12)), at(12, 1))
        assertEquals(listOf(at(12)), s.events(TrialTask.MEAL))
        assertTrue(s.due(at(13, 59), utc).none { it.task.id == "after_meal" })
        val due = s.due(at(14), utc).single { it.task.id == "after_meal" }
        assertEquals(at(12), due.forMs)
        assertEquals(at(12).toDouble(), s.answer("after_meal", "7.2", at(14, 5), utc).rows.single().values[TrialLayout.ASKED_FOR])
        assertTrue(s.due(at(15), utc).none { it.task.id == "after_meal" })
        s.noteEvents(TrialTask.MEAL, listOf(at(12), at(18)), at(18))
        assertEquals(at(18), s.due(at(20), utc).single { it.task.id == "after_meal" }.forMs)
        assertTrue(s.due(at(20, 1, day = 1), utc).none { it.task.id == "after_meal" })
    }

    @Test fun `two meals are both asked, and an answer or a skip typed for one never lands on the other`() {
        // gluco-astra 654587019: meals at 12:00 and 13:00, asked 2 h after each.
        val s = timedSession().apply { start(at(9)) }
        s.noteEvents(TrialTask.MEAL, listOf(at(12), at(13)), at(13))
        val shown = s.due(at(14, 59), utc).filter { it.task.id == "after_meal" }
        assertEquals(listOf(at(12)), shown.map { it.forMs })
        // Saved just after 15:00, when the 13:00 meal is asked too: the answer goes to the 12:00 one it was typed for.
        val both = s.due((at(15) + 30_000), utc).filter { it.task.id == "after_meal" }
        assertEquals(listOf(at(12), at(13)), both.map { it.forMs })
        val row = s.answer("after_meal", "7.1", (at(15) + 30_000), utc, asking = shown.single().key).rows.single()
        assertEquals(at(12).toDouble(), row.values[TrialLayout.ASKED_FOR])
        assertEquals(listOf(at(13)), s.due(at(15, 1), utc).filter { it.task.id == "after_meal" }.map { it.forMs })
        // A skip carries its asking the same way.
        val second = s.due(at(15, 1), utc).single { it.task.id == "after_meal" }
        s.skip("after_meal", at(15, 2), utc, asking = second.key)
        assertTrue(s.due(at(15, 3), utc).none { it.task.id == "after_meal" })
        assertEquals(listOf(at(12), at(13)), s.answers.filter { it.task == "after_meal" }.map { it.forMs })
    }

    @Test fun `two meals answered in one Save are two points in the series, kept at their times on a retry`() {
        // gluco-astra 654616932: one Save of noon 7.1 and 13:00 8.2 gave both rows one time, and the server kept 8.2 only.
        val s = timedSession().apply { start(at(9)) }
        s.noteEvents(TrialTask.MEAL, listOf(at(12), at(13)), at(13))
        val saveAt = at(15, 5)
        val asked = s.due(saveAt, utc).filter { it.task.id == "after_meal" }
        val rows = asked.zip(listOf("7.1", "8.2")).map { (a, typed) -> s.answer("after_meal", typed, saveAt, utc, asking = a.key).rows.single() }
        assertEquals(2, rows.map { it.timeMs }.toSet().size)
        assertEquals(listOf(7.1 to at(12).toDouble(), 8.2 to at(13).toDouble()), rows.map { it.values[TrialLayout.VALUE] to it.values[TrialLayout.ASKED_FOR] })
        // The times are the answers' own, so the session written and read back (a restart before the send went out)
        // holds the same ones, and the next answer at the same instant gets yet another.
        val back = TrialSession.fromJson(s.toJson())
        assertEquals(rows.map { it.timeMs }, back.answers.filter { it.task == "after_meal" }.map { it.timeMs })
        back.noteEvents(TrialTask.MEAL, listOf(at(12), at(13), at(13, 1)), at(15, 5))
        val third = back.due(at(15, 5), utc).filter { it.task.id == "after_meal" }
        assertEquals(listOf(at(13, 1)), third.map { it.forMs })
        assertTrue(back.answer("after_meal", "6.0", saveAt, utc, asking = third.single().key).rows.single().timeMs !in rows.map { it.timeMs })
    }

    @Test fun `an answer or a skip for an asking that is gone is refused, never moved to another`() {
        val s = timedSession().apply { start(at(7)) }
        // Shown at 19:59 for 08:00; saved at 20:01, when 20:00 has replaced it.
        val morning = s.due(at(19, 59), utc).single { it.task.id == "mood" }
        assertEquals(at(8), morning.forMs)
        assertFailsWith<GuessRefused> { s.answer("mood", "3", at(20, 1), utc, asking = morning.key) }
        assertFailsWith<GuessRefused> { s.skip("mood", at(20, 1), utc, asking = morning.key) }
        assertEquals(at(20), s.due(at(20, 1), utc).single { it.task.id == "mood" }.forMs)
        assertTrue(s.answers.none { it.task == "mood" })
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

    private val questionnaire = """{"title":"Morning check","x-tasks":[
        {"id":"sleep","kind":"question","prompt":"How did you sleep?","answer":"scale","min":1,"max":5,"when":"join"},
        {"id":"fasting","kind":"measure","prompt":"Fasting fingerstick","unit":"mmol/L","min":1,"max":33,"when":"every","every_s":86400}]}"""

    @Test fun `a questionnaire has questions and no tracks, and keeps one id whether x-tracks is empty or left out`() {
        val trial = TrialProtocol.parse(questionnaire)
        assertTrue(trial.questionsOnly)
        assertTrue(trial.tracks.isEmpty() && trial.predicted.isEmpty())
        assertEquals(trial.id, TrialProtocol.parse(questionnaire.replace("\"x-tasks\"", "\"x-tracks\":[],\"x-tasks\"")).id)
        assertEquals(trial, TrialProtocol.parse(trial.canonical()))
        assertTrue(!TrialProtocol.parse("""{"title":"x","x-tracks":[{"track":"glucose"}]}""").questionsOnly)
    }

    @Test fun `a trial with no track and no question, or a streamed one with no track, is refused`() {
        assertTrue(assertFailsWith<BadTrial> { TrialProtocol.parse("""{"title":"x","x-tracks":[]}""") }.message!!.contains("x-tasks"))
        assertTrue(assertFailsWith<BadTrial> { TrialProtocol.parse("""{"title":"x"}""") }.message!!.contains("x-tracks"))
        assertTrue(assertFailsWith<BadTrial> { TrialProtocol.parse(questionnaire.replace("{\"title\"", "{\"x-subject\":\"host\",\"title\"")) }.message!!.contains("needs a track"))
    }

    @Test fun `a questionnaire session asks and sends answers with no readings at all`() {
        val s = TrialSession(TrialProtocol.parse(questionnaire), "a1b2c3d4", emptyMap())
        assertEquals(listOf("sleep"), ids(s, t0))
        s.start(t0)
        assertEquals(listOf("fasting", "sleep"), ids(s, t0))
        assertEquals(mapOf(TrialLayout.VALUE to 6.1), s.answer("fasting", "6,1", t0 + min).rows.single().values)
        assertEquals(listOf("sleep"), ids(s, t0 + 2 * min))
        val back = TrialSession.fromJson(s.toJson())
        assertEquals(listOf("sleep"), ids(back, t0 + 2 * min))
    }
}
