package glucowatch.core.trial

import glucowatch.core.store.TrackStore
import glucowatch.core.store.TrackImports
import glucowatch.core.store.ImportedTrack
import glucowatch.core.store.TrackRow
import kotlinx.serialization.json.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrialArchiveTest {
    private val minute = 60_000L
    private val base = 1_760_000_000_000L
    private fun store() = TrackStore.open(Files.createTempDirectory("trial-archive"))
    private val owner = TrialArchive.owner("abcdef0123456789abcdef", "p7")

    private val readings = Outgoing("glucose", (0 until 5).map { TrialRow(base + it * 5 * minute, mapOf(TrialLayout.VALUE to 120.0 + it)) })
    private val guess = Outgoing("glucose", (1..3).map {
        TrialRow(base + 30 * minute + it * 5 * minute, mapOf(TrialLayout.GUESS to 130.0 + it, TrialLayout.GUESS_MADE to (base + 25 * minute).toDouble()))
    })
    private val score = Outgoing("heart_rate", listOf(TrialRow(base + 40 * minute,
        mapOf(TrialLayout.TRUTH to 72.0, TrialLayout.ERROR to 3.5, TrialLayout.BASE_ERROR to null))))

    @Test fun `a kept batch reads back as the same rows`() {
        val store = store()
        for (out in listOf(readings, guess)) {
            val id = TrialArchive.keep(store, owner, out, base)
            assertEquals(out, TrialArchive.read(store, owner, id))
        }
        // A missing value stays missing: it is not stored and does not come back as a number.
        val id = TrialArchive.keep(store, owner, score, base)
        assertEquals(Outgoing("heart_rate", listOf(TrialRow(base + 40 * minute, mapOf(TrialLayout.TRUTH to 72.0, TrialLayout.ERROR to 3.5)))),
            TrialArchive.read(store, owner, id))
    }

    @Test fun `every column a trial sends has its own signal, so an answer tied to a meal is kept and read back`() {
        // The emulator, 2026-12-24: saving an after-meal answer crashed the phone (no signal trial_asked_for).
        TrialArchive.COLUMNS.forEach { glucowatch.core.store.Signals[TrialArchive.signal(it)] }
        val store = store()
        val answers = Outgoing("after_meal", listOf(
            TrialRow(base + 60 * minute, mapOf(TrialLayout.VALUE to 7.1, TrialLayout.ASKED_FOR to (base - 60 * minute).toDouble())),
            TrialRow(base + 60 * minute + 1, mapOf(TrialLayout.VALUE to 8.2, TrialLayout.ASKED_FOR to base.toDouble()))))
        val id = TrialArchive.keep(store, owner, answers, base + 60 * minute)
        assertEquals(answers, TrialArchive.read(store, owner, id))
    }

    @Test fun `the same rows keep one id and are written once, whatever their order`() {
        val store = store()
        val first = TrialArchive.keep(store, owner, readings, base)
        val segments = store.refresh().segments.size
        assertEquals(first, TrialArchive.keep(store, owner, readings.copy(rows = readings.rows.reversed()), base + minute))
        assertEquals(segments, store.refresh().segments.size)
        assertNotEquals(first, TrialArchive.id(readings.copy(track = "heart_rate")))
    }

    @Test fun `ids come oldest first, and deleting the trial removes every batch`() {
        val store = store()
        val later = TrialArchive.keep(store, owner, guess, base)
        val earlier = TrialArchive.keep(store, owner, readings, base)
        val other = TrialArchive.owner("abcdef0123456789abcdef", "p8")
        TrialArchive.keep(store, other, readings, base)
        assertEquals(listOf(earlier, later), TrialArchive.ids(store, owner))
        assertEquals(2, TrialArchive.delete(store, owner))
        assertTrue(TrialArchive.ids(store, owner).isEmpty())
        assertNull(TrialArchive.read(store, owner, earlier))
        // Another person's copy of the same trial is not touched.
        assertEquals(1, TrialArchive.ids(store, other).size)
    }

    @Test fun `a solo trial keeps readings older than a day and every result in the store, past the session's own limits`() {
        val store = store()
        val trial = TrialProtocol.parse("""{"title":"Alone","x-tracks":[{"track":"glucose","horizon_s":1800}]}""")
        val session = TrialSession(trial, "p1", mapOf("glucose" to TrackChoice(true, true)), localOnly = true)
        val solo = TrialArchive.owner(trial.id, "p1")
        val start = base
        session.start(start)
        fun keep(out: Outgoing, at: Long) { if (out.rows.isNotEmpty()) TrialArchive.keep(store, solo, out, at) }
        // 201 rounds of 40 minutes (over five days): readings every five minutes, a guess at each round's start
        // that is scored by its end. The session itself keeps 26 hours of readings and 200 results.
        val rounds = TrialSession.KEPT_RESULTS + 1
        for (round in 0 until rounds) {
            val at = start + round * 40 * minute
            val history = (0..40 step 5).map { TrialReading(at - 40 * minute + it * minute, 110.0) }
            keep(session.onReadings("glucose", history, at), at)
            keep(session.lock("glucose", List(trial.track("glucose")!!.points) { 112.0 }, at), at)
            val later = (5..39 step 5).map { TrialReading(at + it * minute, 110.0) }
            keep(session.onReadings("glucose", history + later, at + 39 * minute), at + 39 * minute)
        }
        val kept = TrialArchive.readBatches(store, solo, TrialArchive.ids(store, solo)).values
        val readingTimes = kept.flatMap { out -> out.rows.filter { TrialLayout.VALUE in it.values }.map { it.timeMs } }
        val scored = kept.count { out -> out.rows.any { TrialLayout.TRUTH in it.values } }
        assertEquals(start, readingTimes.min(), "the first reading, from days ago, is still kept")
        assertTrue(readingTimes.max() - readingTimes.min() > TrialSession.KEEP_MS)
        assertEquals(rounds, scored, "every scored guess, the 201st included")
        assertEquals(TrialSession.KEPT_RESULTS, session.results.size, "the session's own list stays the screen's short memory")
    }

    @Test fun `a batch with nothing usable keeps nothing and reads back as nothing`() {
        val store = store()
        val empty = Outgoing("glucose", listOf(TrialRow(base, mapOf(TrialLayout.VALUE to Double.NaN))))
        val id = TrialArchive.keep(store, owner, empty, base)
        assertNull(TrialArchive.read(store, owner, id))
        assertTrue(TrialArchive.ids(store, owner).isEmpty())
    }

    @Test fun `legacy chart history and unscored curves stay private and survive cache trimming and restart`() {
        val folder = Files.createTempDirectory("trial-migration")
        val store = TrackStore.open(folder)
        val trial = TrialProtocol.parse("""{"title":"Private archive","x-tracks":[{"track":"glucose"}]}""")
        val session = TrialSession(trial, "p1", mapOf("glucose" to TrackChoice(true, true)))
        session.start(base)
        session.onReadings("glucose", listOf(TrialReading(base - minute, 110.0)), base)
        session.lock("glucose", List(trial.track("glucose")!!.points) { 112.0 }, base)
        TrialArchive.keepSession(store, session, base)
        val sequence = store.refresh().sequence
        TrialArchive.keepSession(store, session, base + 1)
        assertEquals(sequence, store.refresh().sequence, "An unchanged screen cache should not rewrite the archive")
        session.onReadings("glucose", emptyList(), base + TrialSession.KEEP_MS + minute)
        assertTrue(session.readings("glucose").isEmpty())
        assertNull(session.results.single().error)
        TrialArchive.keepSession(store, session, base + TrialSession.KEEP_MS + minute)
        val trimmed = JsonObject(Json.parseToJsonElement(session.toJson()).jsonObject + ("results" to JsonArray(emptyList())))
        TrialArchive.keepSession(store, TrialSession.fromJson(trimmed.toString()), base + TrialSession.KEEP_MS + 2 * minute)
        val reopened = TrackStore.open(folder)
        val own = TrialArchive.owner(trial.id, "p1")
        assertTrue(TrialArchive.ids(reopened, own).isEmpty(), "Private history must not be eligible for a server resend")
        val rows = reopened.refresh().segments.filter { it.spec.owner == own }.flatMap { reopened.read(it) }
        assertTrue(rows.any { it.time == base - minute && it.value == 110.0 })
        val curve = rows.single { it.recordId?.startsWith("curve-") == true }.label!!.let { Json.parseToJsonElement(it).jsonObject }
        assertEquals(112.0, curve["open"]!!.jsonObject["guesses"]!!.jsonArray.first().jsonPrimitive.double)
        assertEquals(0, curve["result"]!!.jsonObject["known"]!!.jsonPrimitive.int)
        assertTrue("error" !in curve["result"]!!.jsonObject)
        TrialArchive.delete(reopened, own)
        assertTrue(reopened.refresh().segments.none { it.spec.owner == own })
    }

    @Test fun `explicit member deletion leaves another record at the same time and unrelated sources intact`() {
        val store = store()
        val imports = TrackImports(store)
        val tracks = listOf(ImportedTrack("carbs", listOf(TrackRow(base, base, 20.0))))
        imports.member("body", "phone_log", "meal-a", "a", "meals", tracks)
        imports.member("body", "phone_log", "meal-b", "b", "meals", tracks)
        imports.member("body", "other", "meal-a", "a", "other", tracks)
        assertEquals(1, imports.removeMember("body", "phone_log", "meal-a"))
        assertEquals(0, imports.removeMember("body", "phone_log", "meal-a"))
        assertEquals(2, store.refresh().segments.size)
        assertTrue(store.refresh().segments.any { it.spec.member == "meal-b" })
        assertTrue(store.refresh().segments.any { it.spec.source == "other" })
    }
}
