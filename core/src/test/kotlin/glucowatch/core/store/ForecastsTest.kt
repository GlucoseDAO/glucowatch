package glucowatch.core.store

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class ForecastsTest {
    private val minute = 60_000L
    private val five = 5 * minute

    private fun store() = TrackStore.open(Files.createTempDirectory("forecasts"))

    /** A forecast made at [madeAt] steps for the six steps after it, each value [offset] above 100 + its step. */
    private fun forecast(model: String, madeAt: Int, offset: Double, sequence: Long = 7) = Forecast(model, "abc123", madeAt * five, sequence,
        LongArray(6) { (madeAt + 1 + it) * five }, DoubleArray(6) { 100.0 + madeAt + 1 + it + offset })

    private fun TrackStore.glucose(steps: IntRange) = publish(listOf(writeSegment(
        SegmentSpec("body", "glucose", "dexcom_share", "mg/dL", Shape.SAMPLE, "b1"),
        steps.map { TrackRow(it * five + 20_000, it * five + 20_000, value = 100.0 + it) })))

    @Test fun `forecasts that overlap are kept apart and whole, with the time each was made`() {
        val store = store()
        Forecasts.save(store, "body", forecast("kronlstm", 0, 5.0))
        Forecasts.save(store, "body", forecast("kronlstm", 1, 6.0))
        Forecasts.save(store, "body", forecast("timestral", 1, -4.0, sequence = 9))

        val all = Forecasts.load(store, store.generation(), "body", 0, 10 * five)
        assertEquals(listOf(0L to "kronlstm", five to "kronlstm", five to "timestral"), all.map { it.madeAt to it.model })
        assertContentEquals(LongArray(6) { (it + 1) * five }, all[0].times)
        assertContentEquals(DoubleArray(6) { 106.0 + it }, all[0].values)
        assertEquals("abc123", all[2].modelCommit)
        assertEquals(9, all[2].readSequence)
        assertEquals(1, Forecasts.load(store, store.generation(), "body", five, 10 * five, model = "timestral").size)
        assertEquals(0, Forecasts.load(store, store.generation(), "someone-else", 0, 10 * five).size)

        val glucose = TrackGrid.align(StoreTracks(store, store.generation(), setOf("body")), listOf(Channel("glucose", five)), 0, 6 * five).single()
        assertEquals(true, glucose.values.all { it.isNaN() }, "a forecast is never read as a glucose reading")
    }

    @Test fun `the same moment forecast again replaces the first`() {
        val store = store()
        Forecasts.save(store, "body", forecast("kronlstm", 0, 5.0))
        Forecasts.save(store, "body", forecast("kronlstm", 0, 8.0))
        val kept = Forecasts.load(store, store.generation(), "body", 0, five).single()
        assertEquals(109.0, kept.values.first())
    }

    @Test fun `a forecast is scored against the readings that came, and only where one came`() {
        val store = store()
        store.glucose(1..4)   // readings for steps 1 to 4, twenty seconds after each step; steps 5 and 6 have none
        Forecasts.save(store, "body", forecast("kronlstm", 0, 5.0))
        Forecasts.save(store, "body", forecast("kronlstm", 1, 5.0))
        Forecasts.save(store, "body", forecast("timestral", 0, -10.0))
        val truth = StoreTracks(store, store.generation(), setOf("body"))
        val scores = Forecasts.load(store, store.generation(), "body", 0, 10 * five).flatMap { Forecasts.score(it, truth) }

        assertEquals(4 + 3 + 4, scores.size)
        val errors = Forecasts.errors(scores)
        val first = errors.first { it.model == "kronlstm" && it.minutesAhead == 5 }
        assertEquals(2, first.count, "two forecasts of this model reach five minutes ahead")
        assertEquals(5.0, first.mae)
        assertEquals(100 * (5.0 / 101 + 5.0 / 102) / 2, first.mard, 1e-9)
        assertEquals(10.0, errors.first { it.model == "timestral" && it.minutesAhead == 20 }.mae)
        assertEquals(listOf(5, 10, 15, 20), errors.filter { it.model == "timestral" }.map { it.minutesAhead })
    }

    @Test fun `deleting a stretch of glucose removes the forecasts that reach into it`() {
        val store = store()
        store.glucose(1..12)
        Forecasts.save(store, "body", forecast("kronlstm", 0, 5.0))    // for steps 1 to 6
        Forecasts.save(store, "body", forecast("kronlstm", 8, 5.0))    // for steps 9 to 14
        TrackImports(store).delete("body", "glucose", 2 * five, 4 * five)
        assertEquals(listOf(8 * five), Forecasts.load(store, store.generation(), "body", 0, 20 * five).map { it.madeAt })
    }
}
