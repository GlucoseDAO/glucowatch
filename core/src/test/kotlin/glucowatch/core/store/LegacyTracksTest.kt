package glucowatch.core.store

import glucowatch.core.ExportRow
import glucowatch.core.Workout
import glucowatch.core.WorkoutSample
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LegacyTracksTest {
    private val minute = 60_000L
    private val five = 5 * minute
    private val nan = Double.NaN

    private val rows = listOf(
        ExportRow(five, "dexcom", ExportRow.KIND_GLUCOSE, glucoseMgdl = 110),
        ExportRow(2 * five, "dexcom", ExportRow.KIND_GLUCOSE, glucoseMgdl = 120),
        ExportRow(7 * minute, "carelink", ExportRow.KIND_BOLUS, insulinU = 2.5, bolusId = "b7"),
        ExportRow(8 * minute, "carelink", ExportRow.KIND_MEAL, carbsG = 30.0),
        ExportRow(five, "carelink", ExportRow.KIND_BASAL_DELIVERY, insulinU = 0.05),
        ExportRow(2 * five, "carelink", ExportRow.KIND_BASAL_DELIVERY, insulinU = 0.1),
        ExportRow(2 * five, "carelink", ExportRow.KIND_TEMP_BASAL, basalRateUPerH = 0.4),
        ExportRow(3 * minute, "carelink", ExportRow.KIND_ALARM, value = 9.0),
    )
    private val workout = Workout("w1", "Morning run", "Run", 5 * minute, 12 * minute, null, null, null, null, null,
        samples = (5..11).map { WorkoutSample(it * minute, heartRate = 100 + it, speedMps = 3.0) })
    private val legacy = LegacyTracks({ _, _ -> rows }, { _, _ -> listOf(workout, workout) })

    private fun column(tracks: TrackSource, channel: Channel) = TrackGrid.align(tracks, listOf(channel), 0, 15 * minute).single().values

    @Test fun `the retained history and the workouts read as channels of one grid`() {
        assertContentEquals(doubleArrayOf(110.0, 120.0, nan), column(legacy, Channel("glucose", five)))
        assertContentEquals(doubleArrayOf(nan, 2.5, nan), column(legacy, Channel("bolus", five)), "no coverage in the older files: nothing logged is unknown")
        assertContentEquals(doubleArrayOf(nan, 30.0, nan), column(legacy, Channel("carbs", five)))
        assertContentEquals(doubleArrayOf(0.05, 0.1, nan), column(legacy, Channel("basal_delivered", five)))
        assertContentEquals(doubleArrayOf(nan, 0.4, nan), column(legacy, Channel("basal", five)))
        assertContentEquals(doubleArrayOf(105.0, 108.0, 111.0), column(legacy, Channel("heartrate", five)), "5 | 6 to 10 | 11; a workout listed twice counts once")
        assertContentEquals(doubleArrayOf(nan, 1.0, 0.4), column(legacy, Channel("exercise", five)), "the run is minutes 5 to 12; before it nothing is known")
    }

    @Test fun `a record keeps the identity its source gave it`() {
        val read = legacy.read("bolus", 0, 15 * minute)
        assertEquals("b7", read.rows.single().recordId)
        assertEquals(1, legacy.read("exercise", 0, 15 * minute).rows.size)
        assertEquals(0, legacy.read("glucose", 0, 15 * minute, source = "nightscout").rows.size)
        assertEquals(1, legacy.read("glucose", 0, 2 * five).rows.size, "the end of a read is not included")
    }

    @Test fun `the older history and the store answer together`() {
        val store = TrackStore.open(Files.createTempDirectory("legacy"))
        store.publish(listOf(store.writeSegment(SegmentSpec("body", "heartrate", "health_connect", "bpm", Shape.SAMPLE, "b1"),
            listOf(TrackRow(2 * minute, 2 * minute, value = 60.0), TrackRow(13 * minute, 13 * minute, value = 70.0)))))
        val both = CombinedTracks(listOf(legacy, StoreTracks(store, store.generation(), setOf("body"))))
        assertContentEquals(doubleArrayOf((60.0 + 105.0) / 2, 108.0, (111.0 + 70.0) / 2), column(both, Channel("heartrate", five)))
        assertContentEquals(doubleArrayOf(60.0, nan, 70.0), column(both, Channel("heartrate", five, source = "health_connect")))
    }
}
