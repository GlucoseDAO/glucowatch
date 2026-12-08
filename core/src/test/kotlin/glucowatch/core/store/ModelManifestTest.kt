package glucowatch.core.store

import glucowatch.core.ExportRow
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ModelManifestTest {
    private val five = 300_000L
    private val nan = Float.NaN

    private fun manifest(inputs: String, output: String = """{"tensor":"forecast","kind":"forecast","unit":"mg/dL","step_minutes":5,"steps":24}""") =
        """{"id":"timestral-r81","source":{"hub":"GlucoseDao/timestral","commit":"13bded1c","licence":"Apache-2.0"},
           "inputs":[$inputs],"output":$output,"checks":{"plausible":[20,600]}}"""

    private val history = """{"tensor":"history","step_minutes":5,"steps":8,
        "channels":["glucose",{"signal":"basal_delivered","fill":"sum","times":12},"bolus","carbs"],
        "rule":{"name":"masked_history","bridge_steps":2,"basal_carry_steps":1}}"""

    @Test fun `a manifest is read with its inputs, its output and its checks`() {
        val read = ModelManifest.parse(manifest(history))
        assertEquals("timestral-r81", read.id)
        assertEquals("13bded1c", read.commit)
        val input = read.inputs.single()
        assertEquals(listOf("glucose", "basal_delivered", "bolus", "carbs"), input.channels.map { it.channel.signal })
        assertEquals(12.0, input.channels[1].times)
        assertEquals(Fill.SUM, input.channels[1].channel.fill)
        assertEquals(MaskedHistory(2, 1), input.maskedHistory)
        assertEquals(24, read.output.steps)
        assertEquals(20.0..600.0, read.output.plausible)
    }

    @Test fun `a manifest that names what the store cannot give is refused when read`() {
        fun refused(inputs: String, output: String? = null) =
            assertFailsWith<IllegalArgumentException> { ModelManifest.parse(if (output == null) manifest(inputs) else manifest(inputs, output)) }
        refused("""{"tensor":"x","step_minutes":5,"steps":8,"channels":["blood_pressure"]}""")
        refused("""{"tensor":"x","step_minutes":5,"steps":8,"channels":["beat_interval"]}""")
        refused("""{"tensor":"x","step_minutes":5,"steps":0,"channels":["glucose"]}""")
        refused("""{"tensor":"x","steps":8,"channels":["glucose"]}""")
        refused("""{"tensor":"x","step_minutes":5,"steps":8,"channels":["glucose","bolus"],"rule":{"name":"masked_history","bridge_steps":2,"basal_carry_steps":1}}""")
        refused("""{"tensor":"x","step_minutes":5,"steps":8,"channels":[{"signal":"glucose","fill":"median"}]}""")
        refused(history, """{"tensor":"age","kind":"poem","unit":"years"}""")
        refused(history, """{"tensor":"forecast","kind":"forecast","unit":"mg/dL"}""")
        val dense = ModelManifest.parse(manifest("""{"tensor":"samples","channel":"ppg_green","read":"as stored"}""",
            """{"tensor":"age","kind":"number","unit":"years"}"""))
        assertTrue(dense.inputs.single().asStored)
        assertFailsWith<IllegalArgumentException> { ModelInputs.build(dense, "samples", LegacyTracks({ _, _ -> emptyList() }, { _, _ -> emptyList() }), 0) }
    }

    @Test fun `the masked-history rule is applied as the live path applies it`() {
        val n = Double.NaN
        //                         0     1     2      3      4      5      6      7      8      9
        val glucose = doubleArrayOf(n, 100.0,    n,     n,     n, 110.0, 111.0,     n, 113.0, 114.0)
        val basal   = doubleArrayOf(n,   0.5,    n,     n,     n,   0.6,     n,     n,     n,   0.7)
        val bolus   = doubleArrayOf(n,   2.0,    n,     n,     n,     n,     n,   1.5,     n,     n)
        val carbs   = doubleArrayOf(n,     n,    n,     n,     n,   0.0,     n,     n,     n,  20.0)
        val out = ModelInputs.masked(listOf(glucose, basal, bolus, carbs), MaskedHistory(bridgeSteps = 2, basalCarrySteps = 1))
        // Three missing steps after step 1 exceed the bridge of two, so the stretch starts at step 5.
        assertContentEquals(doubleArrayOf(n, n, n, n, n, 110.0, 111.0, n, 113.0, 114.0), out[0])
        assertContentEquals(doubleArrayOf(n, n, n, n, n, 0.6, 0.6, n, n, 0.7), out[1], "basal is carried one step and no further")
        assertContentEquals(doubleArrayOf(n, n, n, n, n, n, n, 1.5, 0.0, 0.0), out[2], "missing until this stretch logs a bolus, then zero")
        assertContentEquals(doubleArrayOf(n, n, n, n, n, n, n, n, n, 20.0), out[3], "a logged zero does not start the channel")
    }

    @Test fun `a model is fed from the older history as its manifest says`() {
        val rows = listOf(
            ExportRow(3 * five, "dexcom", ExportRow.KIND_GLUCOSE, glucoseMgdl = 110),
            ExportRow(4 * five, "dexcom", ExportRow.KIND_GLUCOSE, glucoseMgdl = 115),
            ExportRow(6 * five, "dexcom", ExportRow.KIND_GLUCOSE, glucoseMgdl = 125),
            ExportRow(8 * five, "dexcom", ExportRow.KIND_GLUCOSE, glucoseMgdl = 135),
            ExportRow(9 * five, "dexcom", ExportRow.KIND_GLUCOSE, glucoseMgdl = 999),   // after the origin: never read
            ExportRow(4 * five, "carelink", ExportRow.KIND_BASAL_DELIVERY, insulinU = 0.05),
            ExportRow(6 * five - 1000, "carelink", ExportRow.KIND_BOLUS, insulinU = 3.0),
        )
        val tracks = LegacyTracks({ _, _ -> rows }, { _, _ -> emptyList() })
        val tensor = ModelInputs.build(ModelManifest.parse(manifest(history)), "history", tracks, origin = 8 * five)

        assertContentEquals(longArrayOf(1, 8, 4), tensor.shape)
        fun column(c: Int) = FloatArray(8) { tensor.data[it * 4 + c] }
        assertContentEquals(floatArrayOf(nan, nan, 110f, 115f, nan, 125f, nan, 135f), column(0), "steps 1 to 8; the reading after the origin is not there")
        assertContentEquals(floatArrayOf(nan, nan, nan, 0.6f, 0.6f, nan, nan, nan), column(1), "0.05 U in five minutes is 0.6 U/h, carried one step")
        assertContentEquals(floatArrayOf(nan, nan, nan, nan, nan, 3f, 0f, 0f), column(2))
        assertContentEquals(floatArrayOf(nan, nan, nan, nan, nan, nan, nan, nan), column(3))
    }

    @Test fun `a model runs on the phone unless its manifest names an endpoint, and never carries a credential`() {
        assertEquals(Runner.OnPhone, ModelManifest.parse(manifest(history)).runner)
        fun withRunner(runner: String) = """{"id":"remote","inputs":[$history],
            "output":{"tensor":"forecast","kind":"forecast","unit":"mg/dL","step_minutes":5,"steps":24},"runner":$runner}"""
        assertEquals(Runner.Endpoint("openai", "https://api.example.org/v1", "some-model"),
            ModelManifest.parse(withRunner("""{"kind":"endpoint","protocol":"openai","url":"https://api.example.org/v1","model":"some-model"}""")).runner)
        assertEquals(Runner.OnPhone, ModelManifest.parse(withRunner("""{"kind":"onnx"}""")).runner)
        assertFailsWith<IllegalArgumentException> { ModelManifest.parse(withRunner("""{"kind":"endpoint","protocol":"openai","url":"http://plain.example.org"}""")) }
        assertFailsWith<IllegalArgumentException> { ModelManifest.parse(withRunner("""{"kind":"endpoint","protocol":"grpc","url":"https://x.example.org"}""")) }
        assertFailsWith<IllegalArgumentException> { ModelManifest.parse(withRunner("""{"kind":"endpoint","protocol":"hf-inference","url":"https://x.example.org","token":"hf_abc"}""")) }
        assertFailsWith<IllegalArgumentException> { ModelManifest.parse(withRunner("""{"kind":"cloud"}""")) }
    }
}
