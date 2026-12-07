package glucowatch.core.store

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrackStoreTest {
    private fun temp(): Path = Files.createTempDirectory("trackstore")

    private fun count(directory: Path) = Files.list(directory).use { it.count() }

    @Test fun `a published segment reads back as written and survives a reopen`() {
        val root = temp()
        val store = TrackStore.open(root)
        val rows = listOf(
            TrackRow(time = 1_000, arrived = 2_000, value = 5.5),
            TrackRow(time = 3_000, arrived = 9_000, end = 4_000, label = "deep", recordId = "a1", offsetMinutes = 120, confidence = 0.5f),
        )
        val segment = store.writeSegment(GLUCOSE, rows)
        assertEquals(0, store.generation().segments.size, "a written segment is not visible before its commit")
        store.publish(listOf(segment))

        val reopened = TrackStore.open(root)
        assertEquals(1, reopened.generation().sequence)
        assertEquals(emptyList(), reopened.problems())
        val found = reopened.generation().segments.single()
        assertEquals(segment, found)
        assertEquals(1_000, found.from)
        assertEquals(4_000, found.until)
        assertEquals(rows, reopened.read(found))
    }

    @Test fun `a replacement retires the old batch and adds the new one in one commit`() {
        val store = TrackStore.open(temp())
        val old = store.writeSegment(GLUCOSE, samples(0, 100))
        val other = store.writeSegment(GLUCOSE.copy(signal = "heartrate"), samples(0, 10))
        val before = store.publish(listOf(old, other))
        val new = store.writeSegment(GLUCOSE.copy(batch = "b2"), samples(0, 90))
        val after = store.publish(listOf(new), retires = listOf(old.file))

        assertEquals(setOf(other.file, new.file), after.segments.map { it.file }.toSet())
        assertEquals(setOf(old.file, other.file), before.segments.map { it.file }.toSet(), "a reader's generation does not change under it")
        assertEquals(100, store.read(old).size, "a retired segment stays readable for a reader that holds the older generation")
    }

    @Test fun `a publish based on an older commit is refused and changes nothing`() {
        val root = temp()
        val store = TrackStore.open(root)
        val based = store.generation().sequence
        store.publish(listOf(store.writeSegment(GLUCOSE, samples(0, 3))))
        val late = store.writeSegment(GLUCOSE, samples(3, 3))
        assertFailsWith<StoreConflict> { store.publish(listOf(late), expected = based) }
        assertFailsWith<StoreConflict> { store.publish(listOf(late), guard = { false }) }
        assertFailsWith<StoreConflict> { store.publish(listOf(late), retires = listOf("nothing.avro")) }
        assertEquals(1, TrackStore.open(root).generation().segments.size)
    }

    @Test fun `two openings of one store see each other's commits`() {
        val root = temp()
        val first = TrackStore.open(root)
        val second = TrackStore.open(root)
        first.publish(listOf(first.writeSegment(GLUCOSE, samples(0, 3))))
        val seen = second.publish(listOf(second.writeSegment(GLUCOSE, samples(3, 3))))
        assertEquals(2, seen.sequence)
        assertEquals(2, seen.segments.size)
        assertEquals(2, first.refresh().segments.size)
    }

    @Test fun `writers in parallel lose no commit`() {
        val root = temp()
        val pool = Executors.newFixedThreadPool(8)
        repeat(8) { writer ->
            pool.execute {
                val store = TrackStore.open(root)
                repeat(10) { store.publish(listOf(store.writeSegment(GLUCOSE.copy(batch = "w$writer-$it"), samples(0, 2)))) }
            }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(120, TimeUnit.SECONDS))
        val store = TrackStore.open(root)
        assertEquals(80, store.generation().sequence)
        assertEquals(80, store.generation().segments.map { it.spec.batch }.toSet().size)
        assertEquals(emptyList(), store.problems())
    }

    @Test fun `a process killed before the commit is in place leaves the old state whole`() {
        for (point in listOf("segments-in-place", "commit-staged")) {
            val root = temp()
            val store = TrackStore.open(root)
            val old = store.writeSegment(GLUCOSE, samples(0, 100))
            store.publish(listOf(old))
            assertEquals(137, crash(root, point, old.file), point)

            val after = TrackStore.open(root)
            assertEquals(emptyList(), after.problems(), point)
            assertEquals(1, after.generation().sequence, point)
            assertEquals(listOf(old), after.generation().segments, point)
            assertEquals(100, after.read(old).size, point)
            assertEquals(1, count(root.resolve("segments")), "$point: the unpublished segment is reclaimed")
            assertTrue(after.publish(listOf(after.writeSegment(GLUCOSE, samples(0, 1)))).sequence == 2L, point)
        }
    }

    @Test fun `a process killed once the commit is in place leaves the new state whole`() {
        val root = temp()
        val store = TrackStore.open(root)
        val old = store.writeSegment(GLUCOSE, samples(0, 100))
        store.publish(listOf(old))
        assertEquals(137, crash(root, "commit-in-place", old.file))

        val after = TrackStore.open(root)
        assertEquals(emptyList(), after.problems())
        assertEquals(2, after.generation().sequence)
        val new = after.generation().segments.single()
        assertEquals("replacement", new.spec.batch)
        assertEquals(90, after.read(new).size)
    }

    @Test fun `a last commit cut short is set aside and the state before it stands`() {
        val root = temp()
        val store = TrackStore.open(root)
        val kept = store.writeSegment(GLUCOSE, samples(0, 5))
        store.publish(listOf(kept))
        store.publish(listOf(store.writeSegment(GLUCOSE, samples(5, 5))))
        val last = root.resolve("commits").resolve(TrackStore.commitName(2))
        Files.write(last, Files.readAllBytes(last).copyOf(40))

        val after = TrackStore.open(root)
        assertEquals(1, after.generation().sequence)
        assertEquals(listOf(kept), after.generation().segments)
        assertEquals(1, after.problems().size)
        assertTrue(after.isWritable())
        assertEquals(1, count(root.resolve("quarantine")))
        assertEquals(2, after.publish(listOf(after.writeSegment(GLUCOSE, samples(5, 5)))).sequence)
    }

    @Test fun `a damaged commit in the middle stops the store from being written`() {
        val root = temp()
        val store = TrackStore.open(root)
        repeat(3) { store.publish(listOf(store.writeSegment(GLUCOSE, samples(it * 5L, 5)))) }
        val middle = root.resolve("commits").resolve(TrackStore.commitName(2))
        val bytes = Files.readAllBytes(middle)
        bytes[bytes.size / 2] = (bytes[bytes.size / 2] + 1).toByte()
        Files.write(middle, bytes)

        val after = TrackStore.open(root)
        assertEquals(1, after.generation().sequence)
        assertFalse(after.isWritable())
        assertEquals(3, count(root.resolve("segments")), "nothing is reclaimed from a store whose chain is damaged")
        assertFailsWith<java.io.IOException> { after.publish(emptyList()) }
    }

    @Test fun `a damaged or missing segment is unavailable and never empty`() {
        val root = temp()
        val store = TrackStore.open(root)
        val good = store.writeSegment(GLUCOSE, samples(0, 5))
        val altered = store.writeSegment(GLUCOSE, samples(5, 500))
        val gone = store.writeSegment(GLUCOSE, samples(900, 5))
        store.publish(listOf(good, altered, gone))
        val path = root.resolve("segments").resolve(altered.file)
        val bytes = Files.readAllBytes(path)
        bytes[bytes.size - 20] = (bytes[bytes.size - 20] + 1).toByte()
        Files.write(path, bytes)
        Files.delete(root.resolve("segments").resolve(gone.file))

        val after = TrackStore.open(root)
        assertEquals(setOf(gone.file), after.generation().unavailable)
        assertEquals(3, after.generation().segments.size, "the commit chain still names all three")
        assertEquals(5, after.read(good).size)
        assertFailsWith<SegmentUnavailable> { after.read(altered) }
        assertFailsWith<SegmentUnavailable> { after.read(gone) }
    }

    @Test fun `after a snapshot the commits before it are not needed`() {
        val root = temp()
        val store = TrackStore.open(root)
        val a = store.writeSegment(GLUCOSE, samples(0, 5))
        val b = store.writeSegment(GLUCOSE, samples(5, 5))
        store.publish(listOf(a))
        store.publish(listOf(b))
        val c = store.writeSegment(GLUCOSE, samples(10, 5))
        store.publish(listOf(c), retires = listOf(a.file), snapshot = true)
        Files.delete(root.resolve("commits").resolve(TrackStore.commitName(1)))
        Files.delete(root.resolve("commits").resolve(TrackStore.commitName(2)))

        val after = TrackStore.open(root)
        assertEquals(emptyList(), after.problems())
        assertEquals(3, after.generation().sequence)
        assertEquals(setOf(b.file, c.file), after.generation().segments.map { it.file }.toSet())
        assertEquals(2, count(root.resolve("segments")), "the retired segment no commit names is reclaimed")
        assertEquals(4, after.publish(listOf(after.writeSegment(GLUCOSE, samples(15, 5)))).sequence)
    }

    /** Runs a replacement of [retire] in a second JVM that halts at [point]; returns its exit code. */
    private fun crash(root: Path, point: String, retire: String): Int {
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val process = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"),
            "glucowatch.core.store.CrashChild", root.toString(), point, retire).inheritIO().start()
        assertTrue(process.waitFor(120, TimeUnit.SECONDS))
        return process.exitValue()
    }

    companion object {
        val GLUCOSE = SegmentSpec("account", "glucose", "dexcom_share", "mg/dL", Shape.SAMPLE, "b1")
        fun samples(start: Long, count: Int) = (0 until count).map { TrackRow(time = (start + it) * 300_000, arrived = (start + it) * 300_000 + 7, value = 100.0 + it) }
    }
}

/** The second JVM of the crash tests: replaces one segment and is killed where it is told to be. */
object CrashChild {
    @JvmStatic fun main(args: Array<String>) {
        val store = TrackStore.open(Path.of(args[0]))
        store.checkpoint = { if (it == args[1]) Runtime.getRuntime().halt(137) }
        val new = store.writeSegment(TrackStoreTest.GLUCOSE.copy(batch = "replacement"), TrackStoreTest.samples(0, 90))
        store.publish(listOf(new), retires = listOf(args[2]))
    }
}
