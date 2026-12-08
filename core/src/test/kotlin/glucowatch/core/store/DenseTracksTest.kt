package glucowatch.core.store

import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DenseTracksTest {
    private val minute = 60_000L
    private val hour = DenseTracks.HOUR_MS

    /** The start of an hour, so the hour's turn falls where the test says. */
    private val t0 = 490_000L * hour
    private val random = Random(1)

    /** A pulse-like signal in a sensor's counts: a beat at 72 a minute on a baseline, with noise. */
    private fun ppg(time: Long) = (20_000 + 3_000 * sin(2 * PI * 1.2 * time / 1000.0) + random.nextInt(-50, 51)).roundToInt().toDouble()

    private fun spec(signal: String, member: String = "") =
        SegmentSpec("body", signal, "watch", Signals[signal].unit, Shape.SAMPLE, "b1", member = member)

    private fun open(): Pair<TrackStore, Path> = Files.createTempDirectory("dense").let { TrackStore.open(it) to it }

    private fun everyFortyMs(from: Long, count: Int) = LongArray(count) { from + it * 40L }

    @Test fun `a dense segment gives back its counts, its decimals and its rate, and reads a window by time`() {
        val (store, _) = open()
        val times = everyFortyMs(t0, 25 * 60)
        val counts = DoubleArray(times.size) { ppg(times[it]) }
        val accel = DoubleArray(times.size) { 9.81 + 0.37 * sin(it / 7.0) }
        val green = store.writeDense(spec("ppg_green"), 25.0, times, counts)
        val x = store.writeDense(spec("accel_x"), 25.0, times, accel)
        store.publish(listOf(green, x))

        val read = store.readDense(green)
        assertEquals(25.0, read.rateHz)
        assertContentEquals(times, read.times)
        assertContentEquals(counts, read.values)
        assertContentEquals(DoubleArray(accel.size) { accel[it].toFloat().toDouble() }, store.readDense(x).values,
            "an axis is kept as 32-bit decimals")

        val window = store.readDense(green, t0 + 10_000, t0 + 15_000)
        assertEquals(125, window.size, "five seconds at 25 a second")
        assertEquals(t0 + 10_000, window.times.first())
        assertEquals(t0 + 14_960, window.times.last())
        assertEquals(0, store.readDense(green, t0 + 2 * minute, t0 + 3 * minute).size, "after the segment ends")
    }

    @Test fun `a dense segment refuses counts that are not whole, times that do not rise, and a read as rows`() {
        val (store, _) = open()
        assertFailsWith<IllegalArgumentException> { store.writeDense(spec("ppg_green"), 25.0, longArrayOf(t0, t0 + 40), doubleArrayOf(1.0, 1.5)) }
        assertFailsWith<IllegalArgumentException> { store.writeDense(spec("ppg_green"), 25.0, longArrayOf(t0, t0), doubleArrayOf(1.0, 2.0)) }
        val segment = store.writeDense(spec("ppg_green"), 25.0, longArrayOf(t0, t0 + 40), doubleArrayOf(1.0, 2.0))
        store.publish(listOf(segment))
        assertFailsWith<IllegalArgumentException> { store.read(segment) }
        assertFailsWith<IllegalArgumentException> { StoreTracks(store, store.generation(), setOf("body")).read("ppg_green", t0, t0 + hour) }
        assertFailsWith<IllegalArgumentException> { TrackGrid.align(StoreTracks(store, store.generation(), setOf("body")), listOf(Channel("ppg_green", 1000)), t0, t0 + minute) }
    }

    /** 25 minutes of pulse signal and one axis from 50 minutes past an hour: it crosses the hour's turn. */
    private fun record(store: TrackStore): DenseRecorder {
        val recorder = DenseRecorder(store, "body", "watch", mapOf("ppg_green" to 25.0, "accel_x" to 25.0))
        val start = t0 + 50 * minute
        for (i in 0 until 25 * 60 * 25) {
            val time = start + i * 40L
            recorder.add("ppg_green", time, ppg(time))
            recorder.add("accel_x", time, 9.81)
        }
        recorder.flush()
        return recorder
    }

    @Test fun `a recording is committed a chunk at a time, all signals together, and split at the hour`() {
        val (store, _) = open()
        val recorder = record(store)
        // Chunks: 50 to 60 minutes (cut at the hour), 60 to 70 (ten minutes), 70 to 75 (the final flush).
        assertEquals(3, store.generation().sequence, "one commit per chunk")
        val sizes = store.generation().segments.filter { it.spec.signal == "ppg_green" }.map { it.rows }
        assertEquals(listOf(15_000L, 15_000L, 7_500L), sizes)
        assertEquals(6, store.generation().segments.size)

        val read = DenseTracks(store).read(setOf("body"), "ppg_green", t0 + 50 * minute, t0 + 75 * minute)
        assertEquals(37_500, read.samples.size)
        assertTrue((1 until read.samples.size).all { read.samples.times[it] - read.samples.times[it - 1] == 40L }, "no gap and no overlap")
        assertTrue(read.unavailable.isEmpty())

        recorder.add("ppg_green", t0, 1.0)
        assertEquals(1, recorder.dropped, "a sample older than the last one is dropped")
        assertNull(recorder.flush(), "nothing held")
    }

    @Test fun `the chunks of a finished hour are merged into one segment per signal, and reads do not change`() {
        val (store, _) = open()
        record(store)
        val dense = DenseTracks(store)
        val before = dense.read(setOf("body"), "ppg_green", t0, t0 + 2 * hour).samples

        assertEquals(0, dense.compact(t0 + 75 * minute), "the second hour is not over, and the first has one chunk")
        assertEquals(2, dense.compact(t0 + 2 * hour), "the second hour, one per signal")
        assertEquals(4, store.generation().segments.size)
        assertEquals(4, store.generation().sequence)
        val after = dense.read(setOf("body"), "ppg_green", t0, t0 + 2 * hour).samples
        assertContentEquals(before.times, after.times)
        assertContentEquals(before.values, after.values)
        assertEquals(0, dense.compact(t0 + 2 * hour), "nothing left to merge")

        // An imported recording is replaced whole by its import, never merged.
        val a = store.writeDense(spec("ppg_red", member = "m1"), 25.0, longArrayOf(t0 + 3 * hour), doubleArrayOf(1.0))
        val b = store.writeDense(spec("ppg_red", member = "m1"), 25.0, longArrayOf(t0 + 3 * hour + 40), doubleArrayOf(2.0))
        store.publish(listOf(a, b))
        assertEquals(0, dense.compact(t0 + 5 * hour))
    }

    @Test fun `a deletion cuts a dense segment, and a recording does not bring the deleted stretch back`() {
        val (store, _) = open()
        record(store)
        val removed = TrackImports(store).delete("body", "ppg_green", t0 + 65 * minute, t0 + 66 * minute)
        assertEquals(1_500, removed, "one minute at 25 a second")
        val dense = DenseTracks(store)
        assertEquals(37_500 - 1_500, dense.read(setOf("body"), "ppg_green", t0, t0 + 2 * hour).samples.size)
        assertEquals(37_500, dense.read(setOf("body"), "accel_x", t0, t0 + 2 * hour).samples.size, "another signal is untouched")

        val late = DenseRecorder(store, "body", "watch", mapOf("ppg_green" to 25.0))
        late.add("ppg_green", t0 + 65 * minute + 20_000, 5.0)
        assertNull(late.flush(), "the only sample lies in the deleted stretch")
        assertEquals(37_500 - 1_500, dense.read(setOf("body"), "ppg_green", t0, t0 + 2 * hour).samples.size)
    }

    @Test fun `a damaged dense segment is unavailable, never empty`() {
        val (store, root) = open()
        val segment = store.writeDense(spec("ppg_green"), 25.0, everyFortyMs(t0, 100), DoubleArray(100) { 7.0 })
        store.publish(listOf(segment))
        val file = root.resolve("segments").resolve(segment.file)
        val bytes = Files.readAllBytes(file)
        bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 1).toByte()
        Files.write(file, bytes)

        val read = DenseTracks(TrackStore.open(root)).read(setOf("body"), "ppg_green", t0, t0 + hour)
        assertEquals(0, read.samples.size)
        assertEquals(listOf(Span(t0, t0 + 99 * 40 + 1)), read.unavailable)
    }

    @Test fun `every 64th commit is a snapshot, and the commits before the latest one are removed at start-up`() {
        val (store, root) = open()
        repeat(130) { i ->
            store.publish(listOf(store.writeSegment(spec("heartrate").copy(shape = Shape.SAMPLE), listOf(TrackRow(t0 + i * minute, 0, value = 60.0)))))
        }
        val reopened = TrackStore.open(root)
        val commits = Files.list(root.resolve("commits")).use { stream -> stream.iterator().asSequence().map { it.fileName.toString() }.sorted().toList() }
        assertEquals(listOf(128L, 129L, 130L).map { TrackStore.commitName(it) }, commits, "commit 128 is the latest snapshot")
        assertEquals(130, reopened.generation().sequence)
        assertEquals(130, reopened.generation().segments.size)
        assertTrue(reopened.problems().isEmpty())
        reopened.publish(listOf(reopened.writeSegment(spec("heartrate"), listOf(TrackRow(t0, 0, value = 61.0)))))
        assertEquals(131, TrackStore.open(root).generation().segments.size)
    }

    @Test fun `an hour of pulse signal takes under three bytes a sample`() {
        val (store, _) = open()
        val times = everyFortyMs(t0, 25 * 3600)
        val segment = store.writeDense(spec("ppg_green"), 25.0, times, DoubleArray(times.size) { ppg(times[it]) })
        val perSample = segment.bytes.toDouble() / segment.rows
        println("dense: an hour at 25 Hz, synthetic counts with noise: ${segment.bytes} bytes, ${"%.2f".format(perSample)} a sample")
        assertTrue(perSample < 3.0, "$perSample bytes a sample")
    }
}
