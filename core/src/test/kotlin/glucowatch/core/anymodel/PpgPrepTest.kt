package glucowatch.core.anymodel

import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PpgPrepTest {
    @Test fun `the band-pass is scipy's 2nd-order Butterworth from 0_5 to 8 Hz at 25 Hz`() {
        // scipy.signal.butter(2, [0.5, 8], btype="band", fs=25, output="sos"), paired differently: compare the products.
        val sections = PpgPrep.bandPass(2, 0.5, 8.0, 25.0)
        assertEquals(2, sections.size)
        val gain = sections.fold(1.0) { g, s -> g * s.b0 }
        assertEquals(0.39133577 * 1.0, gain, 1e-7)
        val a1 = sections.map { it.a1 }.sorted()
        assertTrue(abs(a1[0] + 1.82263746) < 1e-7 && abs(a1[1] - 0.48628856) < 1e-7, "$a1")
        val a2 = sections.sortedBy { it.a1 }.map { it.a2 }
        assertTrue(abs(a2[0] - 0.8382713) < 1e-7 && abs(a2[1] - 0.23359467) < 1e-7, "$a2")
    }

    @Test fun `zero-phase filtering matches scipy's sosfiltfilt with 60 samples of padding`() {
        // A pulse at 1.2 Hz, a slow wave at 0.1 Hz and a drift, 12 s at 25 Hz; scipy gives these samples.
        val x = DoubleArray(300) { i -> val t = i / 25.0; sin(2 * PI * 1.2 * t) + 0.3 * sin(2 * PI * 0.1 * t) + 0.05 * t }
        val y = PpgPrep.filtFilt(PpgPrep.bandPass(2, 0.5, 8.0, 25.0), x, 60)
        val expected = mapOf(0 to -0.001868, 1 to 0.291709, 50 to 0.58123, 150 to 0.93956, 299 to 0.001776)
        expected.forEach { (i, v) -> assertEquals(v, y[i], 2e-6, "sample $i") }
    }

    @Test fun `robust scaling uses numpy's linear percentiles`() {
        val scaled = PpgPrep.robustScale(doubleArrayOf(1.0, 2.0, 3.0, 4.0, 10.0))
        // median 3, IQR 4 - 2 = 2, so the scale is 2 / 1.349.
        assertEquals((10.0 - 3.0) / (2.0 / 1.349), scaled[4], 1e-12)
        assertEquals(0.0, scaled[2], 1e-12)
    }

    /**
     * The model makers' fixtures, when this machine has them (`GLUCOWATCH_PPG_FIXTURES` names a model folder with
     * `fixtures/`): the scaled windows' first samples within their tolerance. The data stays with the model.
     */
    @Test fun `the published fixtures' scaled windows, when present`() {
        val root = System.getenv("GLUCOWATCH_PPG_FIXTURES")?.let(::File)?.resolve("fixtures") ?: return
        val folders = root.listFiles { f -> f.resolve("fixture.json").isFile }.orEmpty()
        assertTrue(folders.isNotEmpty(), "no fixtures under $root")
        for (folder in folders) {
            val raw = folder.resolve("raw.csv").readLines().drop(1).filter { it.isNotBlank() }.map { it.trim().toDouble() }.toDoubleArray()
            val fixture = kotlinx.serialization.json.Json.parseToJsonElement(folder.resolve("fixture.json").readText()) as kotlinx.serialization.json.JsonObject
            val windows = PpgPrep.windows(raw, 25.0, invert = true, windowSamples = 750)
            val expected = fixture["windows"] as kotlinx.serialization.json.JsonArray
            assertEquals(expected.size, windows.size, folder.name)
            expected.forEachIndexed { w, entry ->
                val first = ((entry as kotlinx.serialization.json.JsonObject)["scaled_first8"] as kotlinx.serialization.json.JsonArray)
                    .map { (it as kotlinx.serialization.json.JsonPrimitive).content.toDouble() }
                first.forEachIndexed { i, v -> assertEquals(v, windows[w][i], 1e-3, "${folder.name} window $w sample $i") }
                val verdict = PpgPrep.gate(windows[w], 25.0, 0.35, 20.0)
                val expectedEntry = entry as kotlinx.serialization.json.JsonObject
                assertEquals((expectedEntry["accepted"] as kotlinx.serialization.json.JsonPrimitive).content.toBoolean(), verdict.accepted, "${folder.name} window $w")
                assertEquals((expectedEntry["reason"] as kotlinx.serialization.json.JsonPrimitive).content, verdict.reason, "${folder.name} window $w")
                (expectedEntry["periodicity"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()?.let {
                    assertEquals(it, verdict.periodicity!!, 1e-3, "${folder.name} window $w periodicity")
                }
            }
        }
    }

    @Test fun `the gate refuses by the first failure in the makers' order`() {
        val pulse = DoubleArray(750) { i -> sin(2 * PI * 1.2 * i / 25.0) * 1.3 }
        val ok = PpgPrep.gate(pulse, 25.0, 0.35, 20.0)
        assertTrue(ok.accepted && ok.periodicity!! > 0.9, "$ok")
        assertEquals("outlier", PpgPrep.gate(pulse.copyOf().also { it[3] = 25.0; it[4] = Double.NaN }.also { it[4] = 0.0 }, 25.0, 0.35, 20.0).reason)
        assertEquals("non-finite", PpgPrep.gate(pulse.copyOf().also { it[3] = 25.0; it[4] = Double.NaN }, 25.0, 0.35, 20.0).reason)
        assertEquals("flat", PpgPrep.gate(DoubleArray(750), 25.0, 0.35, 20.0).reason)
        assertEquals("clipped", PpgPrep.gate(DoubleArray(750) { i -> if (i % 10 == 0) 2.0 else (i % 7) / 7.0 }, 25.0, 0.35, 20.0).reason)
        val noise = java.util.Random(3).let { r -> DoubleArray(750) { r.nextGaussian() } }
        assertEquals("aperiodic", PpgPrep.gate(noise, 25.0, 0.35, 20.0).reason)
    }
}
