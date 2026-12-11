package glucowatch.core.anymodel

import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SensorPrepTest {
    private val input = AnyManifest.SensorsInput("sensors",
        listOf("accelerometer.x", "accelerometer.y", "accelerometer.z", "gyroscope.x", "gyroscope.y", "gyroscope.z"), 100, 1, 120)
    private val output = AnyManifest.EventsOutput("strike", 0.3f, 25, "step")

    /** A sensor whose x is its time in seconds, so an interpolated x says which instant was sampled. */
    private fun ramp(fromMs: Long, untilMs: Long, everyMs: Long) =
        (fromMs..untilMs step everyMs).map { SensorPrep.Sample(it * 1_000_000, it / 1000f, -it / 1000f, 2f) }

    @Test
    fun `one clock from the later first reading to the earlier last, every channel interpolated`() {
        val (data, length) = SensorPrep.resample(mapOf(
            "accelerometer" to ramp(0, 3000, 50),   // 20 Hz
            "gyroscope" to ramp(120, 2500, 7),       // jittery, starts later and ends earlier
        ), input)
        // From 0.12 s to 2.5 s at 100 Hz: floor(2.38 / 0.01) + 1 samples.
        assertEquals(239, length)
        assertEquals(6 * length, data.size)
        for (i in 0 until length) {
            val t = 0.12f + i * 0.01f
            assertTrue(abs(data[i] - t) < 1e-4, "accelerometer.x at $i")
            assertTrue(abs(data[length + i] + t) < 1e-4, "accelerometer.y at $i")
            assertEquals(2f, data[2 * length + i])
            assertTrue(abs(data[3 * length + i] - t) < 1e-4, "gyroscope.x at $i")
        }
    }

    @Test
    fun `too short, missing or overlong recordings`() {
        val short = input.copy(minSeconds = 5)
        assertFailsWith<IllegalArgumentException> {
            SensorPrep.resample(mapOf("accelerometer" to ramp(0, 3000, 10), "gyroscope" to ramp(0, 3000, 10)), short)
        }
        assertFailsWith<IllegalArgumentException> { SensorPrep.resample(mapOf("accelerometer" to ramp(0, 3000, 10)), input) }
        val (_, length) = SensorPrep.resample(mapOf("accelerometer" to ramp(0, 5000, 10), "gyroscope" to ramp(0, 5000, 10)),
            input.copy(maxSeconds = 2))
        assertEquals(200, length)
    }

    @Test
    fun `events are peaks above the threshold, the higher of two close ones kept`() {
        val score = FloatArray(200)
        fun bump(at: Int, height: Float) { score[at] = height; score[at - 1] = height / 2; score[at + 1] = height / 2 }
        bump(10, 0.9f)
        bump(30, 0.5f)   // 20 samples after a higher one: dropped
        bump(60, 0.6f)
        bump(80, 0.95f)  // 20 after 60 and higher: 60 goes
        bump(120, 0.29f) // under the threshold
        bump(150, 0.4f)
        score[190] = 0.8f; score[191] = 0.8f // a flat top counts once, at its first sample
        assertEquals(listOf(10, 80, 150, 190), SensorPrep.events(score, output))
    }

    @Test
    fun `summary gives the count, the mean interval and its spread`() {
        val summary = SensorPrep.summary(listOf(0, 50, 100, 160), 100)
        assertEquals(4, summary.count)
        assertEquals(0.5333, summary.meanIntervalS!!, 1e-3)
        assertEquals(0.1083, summary.spread!!, 1e-3)
        assertEquals(listOf("4 steps", "Mean step time: 0.53 s", "Spread of step time: 10.8 % (lower is more even)"), summary.lines("step"))
        assertNull(SensorPrep.summary(listOf(7), 100).meanIntervalS)
        assertEquals(listOf("1 step"), SensorPrep.summary(listOf(7), 100).lines("step"))
    }

    /**
     * The model author's reference walk, when its folder is given (`GAIT_REFERENCE=DIR` holding reference.json and
     * reference_strike.csv): their score must give their steps. The walk is a person's recording, so it is not kept in
     * this repository; the emulator check runs the whole path.
     */
    @Test
    fun `reference walk steps from the author's score`() {
        val dir = System.getenv("GAIT_REFERENCE")?.let(::File)?.takeIf { it.isDirectory } ?: return
        val score = dir.resolve("reference_strike.csv").readLines().mapNotNull { it.trim().split(',').last().toFloatOrNull() }.toFloatArray()
        val expected = Regex("\"step_samples\"\\s*:\\s*\\[([^]]*)]").find(dir.resolve("reference.json").readText())!!
            .groupValues[1].split(',').map { it.trim().toInt() }
        assertContentEquals(expected, SensorPrep.events(score, output))
    }

    @Test fun `beats give a heart rate line first, from the mean interval`() {
        val lines = SensorPrep.Summary(14, 60.0 / 85.1, 0.05).lines("beat")
        assertEquals("Heart rate: 85 bpm", lines.first())
        assertEquals("14 beats", lines[1])
        assertTrue(SensorPrep.Summary(51, 0.58, 0.115).lines("step").none { "Heart rate" in it })
    }

    @Test fun `frames stamped in whole nanoseconds keep their full count`() {
        val input = AnyManifest.CameraInput("ppg", "rear", true, listOf("red_mean"), 30, 10, 60).asSensors()
        val frames = (0 until 300).map { SensorPrep.Sample(it * 33_333_333L, 200f + it % 7, 60f, 40f) }
        val (_, length) = SensorPrep.resample(mapOf("camera" to frames), input)
        assertEquals(300, length)
    }
}
