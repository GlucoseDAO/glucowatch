package glucowatch.core.store

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrackImportsTest {
    private val minute = 60_000L

    private fun workout(start: Int, minutes: Int, rate: Double = 150.0) = listOf(
        ImportedTrack("heartrate", (0 until minutes).map { TrackRow((start + it) * minute, 0, value = rate) }),
        ImportedTrack("exercise", listOf(TrackRow(start * minute, 0, end = (start + minutes) * minute, label = "Run"))),
    )

    private fun TrackStore.heart(from: Int = 0, until: Int = 10_000) =
        StoreTracks(this, refresh(), setOf("body")).read("heartrate", from * minute, until * minute).rows

    private fun files(root: Path) = Files.list(root.resolve("segments")).use { it.count() }

    @Test fun `an archive imported again replaces changed workouts whole and skips the rest`() {
        val store = TrackStore.open(Files.createTempDirectory("imports"))
        val imports = TrackImports(store)
        assertTrue(imports.member("body", "strava", "w1", "hash-1", "b1", workout(0, 60)))
        assertTrue(imports.member("body", "strava", "w2", "hash-2", "b1", workout(100, 60)))
        assertTrue(imports.member("body", "strava", "w3", "hash-3", "b1", workout(200, 60)))
        val before = store.generation().sequence

        // Again: w1 unchanged, w2 trimmed by ten minutes, w3 no longer in the archive, w4 new.
        assertFalse(imports.member("body", "strava", "w1", "hash-1", "b2", workout(0, 60)))
        assertTrue(imports.member("body", "strava", "w2", "hash-2b", "b2", workout(100, 50, rate = 151.0)))
        assertTrue(imports.member("body", "strava", "w4", "hash-4", "b2", workout(300, 60)))
        assertEquals(1, imports.complete("body", "strava", setOf("w1", "w2", "w4")))

        assertEquals(before + 3, store.generation().sequence, "the unchanged workout cost no commit")
        assertEquals(60, store.heart(0, 60).size)
        val second = store.heart(100, 160)
        assertEquals(50, second.size, "the ten minutes cut from the workout are gone")
        assertTrue(second.all { it.value == 151.0 })
        assertEquals(0, store.heart(200, 260).size)
        assertEquals(60, store.heart(300, 360).size)
        assertEquals(0, imports.complete("body", "strava", setOf("w1", "w2", "w4")))
    }

    @Test fun `an import that was killed goes on where it stopped`() {
        val root = Files.createTempDirectory("imports")
        val members = (1..5).map { "w$it" to workout(it * 100, 30) }
        val first = TrackStore.open(root)
        var published = 0
        first.checkpoint = { if (it == "segments-in-place" && ++published == 3) throw IOException("killed") }
        assertFailsWith<IOException> {
            members.forEach { (id, tracks) -> TrackImports(first).member("body", "strava", id, "hash-$id", "b1", tracks) }
        }

        val again = TrackStore.open(root)
        assertEquals(2, again.generation().sequence, "two workouts were committed before it died")
        assertEquals(4, files(root), "the third workout's unpublished segments were reclaimed")
        val done = members.map { (id, tracks) -> TrackImports(again).member("body", "strava", id, "hash-$id", "b1", tracks) }
        assertEquals(listOf(false, false, true, true, true), done)
        assertEquals(150, again.heart().size)
    }

    @Test fun `a deletion removes the rows, their files and what a model derived, and an import cannot bring them back`() {
        val root = Files.createTempDirectory("imports")
        val store = TrackStore.open(root)
        val imports = TrackImports(store)
        imports.member("body", "strava", "w1", "hash-1", "b1", workout(0, 60))
        imports.member("body", "strava", "w1", "hash-1b", "b2", workout(0, 60, rate = 152.0))   // the first import stays on disk, retired
        imports.member("body", "strava", "w2", "hash-2", "b1", workout(100, 60))
        val forecast = SegmentSpec("body", "glucose_forecast", "model.kronlstm", "mg/dL", Shape.SAMPLE, "run-1")
        store.publish(listOf(store.writeSegment(forecast, listOf(TrackRow(30 * minute, 30 * minute, value = 140.0), TrackRow(90 * minute, 30 * minute, value = 150.0)))))
        store.publish(listOf(store.writeSegment(forecast.copy(batch = "run-2"), listOf(TrackRow(400 * minute, 400 * minute, value = 120.0)))))
        val gone = store.generation().segments.filter { it.from < 50 * minute && (it.spec.signal == "heartrate" || it.spec.source.startsWith("model.")) }.map { it.file }
        assertEquals(8, files(root))

        val removed = imports.delete("body", "heartrate", 20 * minute, 50 * minute)

        assertEquals(32, removed, "thirty minutes of heart rate, and the two values of the forecast that touched them")
        assertEquals(30, store.heart(0, 60).size, "minutes 0 to 19 and 50 to 59 of the workout stay")
        assertEquals(60, store.heart(100, 160).size, "the other workout is untouched")
        val models = StoreTracks(store, store.generation(), setOf("body")).read("glucose_forecast", 0, 1000 * minute).rows
        assertEquals(listOf(400 * minute), models.map { it.time }, "the forecast that touched the stretch is gone whole, the later one stays")
        gone.forEach { assertFalse(Files.exists(root.resolve("segments").resolve(it)), "$it still on disk") }
        assertEquals(6, files(root), "also the workout's first import, retired earlier, is off the disk")
        val exercise = StoreTracks(store, store.generation(), setOf("body")).read("exercise", 0, 60 * minute).rows
        assertEquals(1, exercise.size, "only heart rate was asked to go")

        // The archive imported again, changed or not, does not resurrect the minutes.
        assertTrue(imports.member("body", "strava", "w1", "hash-1c", "b3", workout(0, 60, rate = 153.0)))
        assertEquals(30, store.heart(0, 60).size)
        val reopened = TrackStore.open(root)
        assertEquals(emptyList(), reopened.problems())
        assertEquals(1, reopened.generation().tombstones.size)
        assertEquals(30, reopened.heart(0, 60).size)

        // Every signal at once.
        TrackImports(reopened).delete("body", null, 0, 60 * minute)
        assertEquals(0, reopened.heart(0, 60).size)
        assertEquals(0, StoreTracks(reopened, reopened.generation(), setOf("body")).read("exercise", 0, 60 * minute).rows.size)
    }

    @Test fun `a deletion cut short after its commit is finished at the next start`() {
        val root = Files.createTempDirectory("imports")
        val store = TrackStore.open(root)
        TrackImports(store).member("body", "strava", "w1", "hash-1", "b1", workout(0, 60))
        val file = store.generation().segments.first { it.spec.signal == "heartrate" }.file
        store.checkpoint = { if (it == "deletion-committed") throw IOException("killed") }
        assertFailsWith<IOException> { TrackImports(store).delete("body", "heartrate", 0, 60 * minute) }
        assertTrue(Files.exists(root.resolve("segments").resolve(file)), "the process died before removing the file")

        val again = TrackStore.open(root)
        assertFalse(Files.exists(root.resolve("segments").resolve(file)))
        assertEquals(0, again.heart().size)
        assertEquals(emptyList(), again.problems())
    }

    @Test fun `a snapshot keeps the deletions, and an import with no room is refused`() {
        val root = Files.createTempDirectory("imports")
        val store = TrackStore.open(root)
        val imports = TrackImports(store)
        imports.member("body", "strava", "w1", "hash-1", "b1", workout(0, 60))
        imports.delete("body", "heartrate", 0, 30 * minute)
        store.publish(emptyList(), snapshot = true)
        Files.list(root.resolve("commits")).use { it.sorted().toList() }.dropLast(1).forEach { Files.delete(it) }

        val again = TrackStore.open(root)
        assertEquals(emptyList(), again.problems())
        assertEquals(1, again.generation().tombstones.size)
        TrackImports(again).member("body", "strava", "w1", "hash-1b", "b2", workout(0, 60))
        assertEquals(30, again.heart(0, 60).size)
        assertFailsWith<IOException> { TrackImports(again).requireRoom(Long.MAX_VALUE / 4) }
        TrackImports(again).requireRoom(1)
    }
}
