package glucowatch.core.store

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TrackGridTest {
    private val minute = 60_000L
    private val five = 5 * minute
    private val nan = Double.NaN

    private fun store() = TrackStore.open(Files.createTempDirectory("trackgrid"))

    private fun spec(signal: String, source: String = "test", owner: String = "body", batch: String = "b1", kind: Kind = Kind.ROWS) =
        SegmentSpec(owner, signal, source, Signals[signal].unit, Signals[signal].shape, batch, kind)

    private fun TrackStore.put(spec: SegmentSpec, vararg rows: TrackRow) = publish(listOf(writeSegment(spec, rows.toList())))

    private fun TrackStore.grid(channel: Channel, from: Long, until: Long, asOf: Long = Long.MAX_VALUE, owners: Set<String> = setOf("body")) =
        TrackGrid.align(StoreTracks(this, refresh(), owners), listOf(channel), from, until, asOf).single()

    @Test fun `each channel is aligned at the step its reader names`() {
        val store = store()
        store.put(spec("glucose"), *(1..6).map { TrackRow(it * five, it * five, value = 100.0 + it) }.toTypedArray())
        store.put(spec("heartrate"), *(1..30).map { TrackRow(it * minute, it * minute, value = 60.0 + it) }.toTypedArray())
        val columns = TrackGrid.align(StoreTracks(store, store.generation(), setOf("body")),
            listOf(Channel("glucose", five), Channel("heartrate", minute)), 0, 30 * minute)

        assertEquals(6, columns[0].values.size)
        assertEquals(30, columns[1].values.size)
        assertContentEquals(doubleArrayOf(101.0, 102.0, 103.0, 104.0, 105.0, 106.0), columns[0].values)
        assertEquals(five, columns[0].times.first())
        assertEquals(90.0, columns[1].values.last())
    }

    @Test fun `a gap in glucose stays missing`() {
        val store = store()
        store.put(spec("glucose"), TrackRow(five, five, value = 100.0), TrackRow(3 * five, 3 * five, value = 120.0))
        assertContentEquals(doubleArrayOf(100.0, nan, 120.0), store.grid(Channel("glucose", five), 0, 3 * five).values)
        assertContentEquals(doubleArrayOf(100.0, 100.0, 120.0, 120.0, nan),
            store.grid(Channel("glucose", five, fill = Fill.CARRIED, carryMs = 2 * five), 0, 5 * five).values,
            "a reading is carried one more step and no further")
    }

    @Test fun `heart rate is the mean over the window, every source together`() {
        val store = store()
        store.put(spec("heartrate", source = "health_connect"), TrackRow(2 * minute, 2 * minute, value = 60.0))
        store.put(spec("heartrate", source = "workout"), TrackRow(8 * minute, 8 * minute, value = 120.0), TrackRow(9 * minute, 9 * minute, value = 140.0))
        val ten = store.grid(Channel("heartrate", five, windowMs = 10 * minute), 0, 10 * minute)
        assertContentEquals(doubleArrayOf(60.0, (60.0 + 120.0 + 140.0) / 3), ten.values)
        assertContentEquals(doubleArrayOf(60.0, 130.0), store.grid(Channel("heartrate", five), 0, 10 * minute).values)
        assertContentEquals(doubleArrayOf(nan, 130.0), store.grid(Channel("heartrate", five, source = "workout"), 0, 10 * minute).values)
    }

    @Test fun `an event channel reads zero only inside a covered stretch`() {
        val store = store()
        store.put(spec("bolus"), TrackRow(7 * minute, 7 * minute, value = 2.0), TrackRow(8 * minute, 8 * minute, value = 1.5))
        val bolus = Channel("bolus", five)
        assertContentEquals(doubleArrayOf(nan, 3.5, nan, nan), store.grid(bolus, 0, 20 * minute).values, "no coverage: nothing logged is unknown")
        store.put(spec("bolus", kind = Kind.COVERAGE), TrackRow(0, 16 * minute, end = 16 * minute))
        assertContentEquals(doubleArrayOf(0.0, 3.5, 0.0, nan), store.grid(bolus, 0, 20 * minute).values, "the last step is only partly covered")
    }

    @Test fun `steps in a block are shared out by time`() {
        val store = store()
        store.put(spec("steps"), TrackRow(0, 10 * minute, end = 10 * minute, value = 200.0))
        store.put(spec("steps", kind = Kind.COVERAGE), TrackRow(0, 15 * minute, end = 15 * minute))
        assertContentEquals(doubleArrayOf(100.0, 100.0, 0.0), store.grid(Channel("steps", five), 0, 15 * minute).values)
    }

    @Test fun `time asleep is the share of the step, without the awake stage`() {
        val store = store()
        store.put(spec("sleep_stage"),
            TrackRow(0, 20 * minute, end = 5 * minute, label = "light"),
            TrackRow(5 * minute, 20 * minute, end = 8 * minute, label = "awake"),
            TrackRow(8 * minute, 20 * minute, end = 10 * minute, label = "deep"))
        store.put(spec("sleep_stage", kind = Kind.COVERAGE), TrackRow(0, 20 * minute, end = 15 * minute))
        val asleep = Channel("sleep_stage", five, exclude = setOf("awake"))
        assertContentEquals(doubleArrayOf(1.0, 0.4, 0.0), store.grid(asleep, 0, 15 * minute).values)
    }

    @Test fun `as of a time, the grid holds only what the phone had learned by then`() {
        val store = store()
        // The sleep is reported when it ends, at minute 20.
        store.put(spec("sleep_stage"), TrackRow(0, 20 * minute, end = 20 * minute, label = "light"))
        store.put(spec("glucose"), TrackRow(five, five, value = 100.0), TrackRow(2 * five, 6 * 60 * minute, value = 110.0))
        val sleep = Channel("sleep_stage", five)
        assertContentEquals(doubleArrayOf(1.0, 1.0), store.grid(sleep, 0, 10 * minute).values)
        assertContentEquals(doubleArrayOf(nan, nan), store.grid(sleep, 0, 10 * minute, asOf = 10 * minute).values)
        assertContentEquals(doubleArrayOf(100.0, nan), store.grid(Channel("glucose", five), 0, 10 * minute, asOf = 10 * minute).values,
            "a pump upload that arrived hours late is not there for a replay of that moment")
    }

    @Test fun `the newest arrival of a record wins, and a retired batch is gone whole`() {
        val store = store()
        store.put(spec("heartrate"), TrackRow(minute, minute, value = 70.0, recordId = "m1"), TrackRow(2 * minute, 2 * minute, value = 71.0))
        store.put(spec("heartrate", batch = "b2"), TrackRow(minute, 9 * minute, value = 75.0, recordId = "m1"))
        val read = { StoreTracks(store, store.refresh(), setOf("body")).read("heartrate", 0, 10 * minute).rows.map { it.value } }
        assertEquals(listOf(75.0, 71.0), read())

        // A workout imported again, ten minutes shorter: the older import is retired, so nothing of it stays.
        val workout = store.writeSegment(spec("heartrate", source = "workout", batch = "import-1"), (20..40).map { TrackRow(it * minute, 50 * minute, value = 150.0) })
        store.publish(listOf(workout))
        val again = store.writeSegment(spec("heartrate", source = "workout", batch = "import-2"), (20..30).map { TrackRow(it * minute, 60 * minute, value = 151.0) })
        store.publish(listOf(again), retires = listOf(workout.file))
        val rows = StoreTracks(store, store.generation(), setOf("body")).read("heartrate", 20 * minute, 41 * minute, source = "workout").rows
        assertEquals(11, rows.size)
        assertTrue(rows.all { it.value == 151.0 })
    }

    @Test fun `a step that touches a damaged segment is missing, never zero`() {
        val root = Files.createTempDirectory("trackgrid")
        val store = TrackStore.open(root)
        val damaged = store.writeSegment(spec("bolus"), listOf(TrackRow(7 * minute, 7 * minute, value = 2.0)))
        store.publish(listOf(damaged, store.writeSegment(spec("bolus", kind = Kind.COVERAGE), listOf(TrackRow(0, 0, end = 20 * minute)))))
        Files.delete(root.resolve("segments").resolve(damaged.file))
        val reopened = TrackStore.open(root)
        assertContentEquals(doubleArrayOf(0.0, nan, 0.0, 0.0), reopened.grid(Channel("bolus", five), 0, 20 * minute).values)
    }

    @Test fun `tracks of another owner are not read, and a dense signal has no grid`() {
        val store = store()
        store.put(spec("glucose", owner = "account-a"), TrackRow(five, five, value = 100.0))
        assertContentEquals(doubleArrayOf(nan), store.grid(Channel("glucose", five), 0, five, owners = setOf("account-b", "body")).values)
        assertContentEquals(doubleArrayOf(100.0), store.grid(Channel("glucose", five), 0, five, owners = setOf("account-a", "body")).values)
        assertFailsWith<IllegalArgumentException> { store.grid(Channel("beat_interval", five), 0, five) }
        assertFailsWith<IllegalArgumentException> { store.grid(Channel("no_such_signal", five), 0, five) }
    }
}
