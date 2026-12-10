package glucowatch.core.trial

import glucowatch.core.store.TrackStore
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
        val trial = TrialProtocol.parse("""{"title":"Alone","x-tracks":[{"track":"glucose"}]}""")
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
        val kept = TrialArchive.ids(store, solo).mapNotNull { TrialArchive.read(store, solo, it) }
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
}
