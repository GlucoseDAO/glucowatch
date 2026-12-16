package glucowatch.core.anymodel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PpgStreamTest {
    /** The wrist model's draft manifest of 15 December, its state cut to one pooled and one per-window tensor. */
    private val json = """
        {
          "file": "stream.onnx", "task": "ppg-age", "licence": "AGPL-3.0",
          "input": {
            "kind": "ppg", "invert": true, "tensor": "samples", "valid_tensor": "valid", "rate_hz": 25,
            "chunk_samples": 125, "patch_samples": 5, "window_seconds": 30, "min_seconds": 30, "max_seconds": 600
          },
          "state": {
            "inputs": ["pool_count", "recurrent_state_0"], "outputs": ["pool_count_next", "recurrent_state_0_next"],
            "shapes": {"pool_count": [1], "recurrent_state_0": [2]},
            "start": "zeros", "reset_each_window": ["recurrent_state_0"], "carry_across_windows": ["pool_count"]
          },
          "window_quality": {"metric": "periodicity", "min": 0.35, "max_abs_scaled": 20},
          "output": {"kind": "values", "tensor": "age", "values": [{"name": "ppg_age", "unit": "years", "low": 0, "high": 100}]}
        }
    """.trimIndent()

    @Test fun `the draft manifest of a pulse model parses`() {
        val manifest = AnyManifest.parse(json)
        val input = manifest.input as AnyManifest.PpgInput
        assertEquals(750, input.windowSamples)
        assertTrue(input.invert)
        assertEquals(setOf("recurrent_state_0"), input.state.resetEachWindow)
        assertEquals(listOf(2), input.state.shapes["recurrent_state_0"])
        assertEquals(0.35f, input.minPeriodicity)
        assertEquals("ppg_age", (manifest.output as AnyManifest.ValuesOutput).values.single().name)
        assertFailsWith<IllegalArgumentException> { AnyManifest.parse(json.replace("\"rate_hz\": 25", "\"rate_hz\": 64")) }
        assertFailsWith<IllegalArgumentException> { AnyManifest.parse(json.replace("\"chunk_samples\": 125", "\"chunk_samples\": 120")) }
        assertFailsWith<IllegalArgumentException> { AnyManifest.parse(json.replace("[\"recurrent_state_0\"], \"carry", "[\"other\"], \"carry")) }
    }

    @Test fun `per-window state starts at zero each window, the pooled state carries, six chunks a window`() {
        val input = AnyManifest.parse(json).input as AnyManifest.PpgInput
        val stream = PpgStream(input)
        assertNull(stream.estimate)
        val seen = mutableListOf<Pair<Float, Float>>()
        // The fake graph counts chunks in pool_count and in the per-window state, and answers with both.
        val step = PpgStream.Step { samples, valid, state ->
            assertEquals(125, samples.size); assertEquals(25, valid.size)
            val pool = state.getValue("pool_count")[0] + 1
            val inWindow = state.getValue("recurrent_state_0")[0] + 1
            seen += pool to inWindow
            (pool * 100 + inWindow) to mapOf("pool_count_next" to floatArrayOf(pool), "recurrent_state_0_next" to floatArrayOf(inWindow, 0f))
        }
        assertEquals(606f, stream.window(FloatArray(750), step))
        assertEquals(1206f, stream.window(FloatArray(750), step), "the pooled count goes on, the window's restarts")
        assertEquals(12, seen.size)
        assertEquals(2, stream.accepted)
    }
}
