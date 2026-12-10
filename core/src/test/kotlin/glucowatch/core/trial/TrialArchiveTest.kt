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

    @Test fun `a batch with nothing usable keeps nothing and reads back as nothing`() {
        val store = store()
        val empty = Outgoing("glucose", listOf(TrialRow(base, mapOf(TrialLayout.VALUE to Double.NaN))))
        val id = TrialArchive.keep(store, owner, empty, base)
        assertNull(TrialArchive.read(store, owner, id))
        assertTrue(TrialArchive.ids(store, owner).isEmpty())
    }
}
