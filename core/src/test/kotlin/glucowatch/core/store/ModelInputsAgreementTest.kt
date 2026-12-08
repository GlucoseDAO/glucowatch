package glucowatch.core.store

import glucowatch.core.ForecastTherapy
import glucowatch.core.GlucoseReading
import glucowatch.core.InsulinKind
import glucowatch.core.MaskedForecastHistory
import glucowatch.core.TherapyRange
import glucowatch.core.Treatment
import glucowatch.core.Trend
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

/** The store's way of feeding the glucose forecasters must give what the live path gives, value for value. */
class ModelInputsAgreementTest {
    private val five = 300_000L
    private val steps = 48

    private val manifest = ModelManifest.parse("""{"id":"agreement","inputs":[{"tensor":"history","step_minutes":5,"steps":$steps,
        "channels":["glucose",{"signal":"basal_delivered","fill":"sum","times":12},"bolus","carbs"],
        "rule":{"name":"masked_history","bridge_steps":3,"basal_carry_steps":2}}],
        "output":{"tensor":"forecast","kind":"forecast","unit":"mg/dL","step_minutes":5,"steps":24}}""")

    @Test fun `on the same data the store and the live path build the same tensor`() {
        var withValues = 0
        repeat(40) { seed ->
            val random = Random(seed)
            val origin = 1_700_000_000_000L / five * five + steps * five
            val first = origin - (steps - 1) * five
            // Glucose on the grid with holes, some longer than the bridge; the origin always has a reading.
            val readings = (0 until steps).filter { it == steps - 1 || random.nextDouble() < 0.7 }.filter { it !in 20..(20 + random.nextInt(8)) || it == steps - 1 }
                .map { GlucoseReading(first + it * five, 80 + random.nextInt(150), Trend.None) }
            val boluses = List(random.nextInt(4)) { Treatment(first + random.nextLong(steps * five) - five + 1, insulin = 0.5 + random.nextInt(8)) }
            val meals = List(random.nextInt(4)) { Treatment(first + random.nextLong(steps * five) - five + 1, carbs = 10.0 + random.nextInt(60)) }
            val pulses = (0 until steps).filter { random.nextDouble() < 0.6 }
                .map { Treatment(first + it * five - random.nextLong(five), insulin = 0.025 * (1 + random.nextInt(4)), insulinKind = InsulinKind.BASAL) }
            val from = first - five + random.nextInt(10) * five
            val range = TherapyRange(from, from + (10 + random.nextInt(30)) * five)

            val live = MaskedForecastHistory.prepare(readings, boluses + meals + pulses, ForecastTherapy(listOf(range)), steps, bridgeSteps = 3, basalCarrySteps = 2)

            val store = TrackStore.open(Files.createTempDirectory("agreement"))
            fun put(signal: String, rows: List<TrackRow>, covered: Boolean = false) {
                val spec = SegmentSpec("account", signal, "test", Signals[signal].unit, Signals[signal].shape, "b1")
                val adds = ArrayList<Segment>()
                if (rows.isNotEmpty()) adds += store.writeSegment(spec, rows)
                if (covered) adds += store.writeSegment(spec.copy(kind = Kind.COVERAGE), listOf(TrackRow(range.start, 0, end = range.end)))
                store.publish(adds)
            }
            put("glucose", readings.map { TrackRow(it.timeMillis, it.timeMillis, value = it.mgdl.toDouble()) })
            put("bolus", boluses.map { TrackRow(it.timeMillis, it.timeMillis, value = it.insulin) }, covered = true)
            put("carbs", meals.map { TrackRow(it.timeMillis, it.timeMillis, value = it.carbs) }, covered = true)
            put("basal_delivered", pulses.map { TrackRow(it.timeMillis, it.timeMillis, value = it.insulin) })
            val stored = ModelInputs.build(manifest, "history", StoreTracks(store, store.generation(), setOf("account")), origin)

            assertContentEquals(live.shape, stored.shape, "seed $seed")
            for (channel in 0 until 4) {
                val expected = FloatArray(steps) { live.values[it * 4 + channel] }
                val actual = FloatArray(steps) { stored.data[it * 4 + channel] }
                for (i in 0 until steps) assertTrue(expected[i].isNaN() && actual[i].isNaN() || kotlin.math.abs(expected[i] - actual[i]) < 1e-5f,
                    "seed $seed, channel $channel, step $i: the live path has ${expected[i]}, the store ${actual[i]}")
                withValues += actual.count { it.isFinite() }
            }
        }
        assertTrue(withValues > 2000, "the comparison is of real values, not of two empty tensors: $withValues")
    }
}
