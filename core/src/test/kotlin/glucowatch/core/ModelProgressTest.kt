package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ModelProgressTest {
    private val mb = 1_048_576L

    @Test fun `a download of known size says how far it is`() {
        val half = ModelProgress(ModelProgress.Stage.DOWNLOADING, "decode.onnx", 24 * mb, 48 * mb)
        assertEquals(0.5f, half.fraction)
        assertEquals("Downloading decode.onnx: 24.0 of 48.0 MB (50 %)", half.label)
    }

    @Test fun `a download of unknown size shows what has arrived and no fraction`() {
        val some = ModelProgress(ModelProgress.Stage.DOWNLOADING, "model.onnx", 3 * mb + mb / 2)
        assertNull(some.fraction)
        assertEquals("Downloading model.onnx: 3.5 MB", some.label)
        assertNull(ModelProgress(ModelProgress.Stage.DOWNLOADING, "x", 5, 0).fraction)
    }

    @Test fun `the fraction never leaves 0 to 1 when the server understated the size`() {
        assertEquals(1f, ModelProgress(ModelProgress.Stage.DOWNLOADING, "x", 3 * mb, 2 * mb).fraction)
    }

    @Test fun `listing and checking have no fraction and say what is happening`() {
        assertNull(ModelProgress(ModelProgress.Stage.LISTING).fraction)
        assertNull(ModelProgress(ModelProgress.Stage.CHECKING, bytes = 5, total = 10).fraction)
        assertEquals("Reading the model's file list", ModelProgress(ModelProgress.Stage.LISTING).label)
        assertEquals("Checking the model on this phone", ModelProgress(ModelProgress.Stage.CHECKING).label)
    }

    @Test fun `megabytes are rounded to one decimal`() {
        assertEquals(listOf("0.0", "0.1", "1.0", "1.5", "12.3"),
            listOf(0L, 100_000L, mb, mb + mb / 2, 12 * mb + 314_573).map(ModelProgress::megabytes))
    }

    @Test fun `a meter reports at the start, every step and at the end`() {
        val seen = mutableListOf<ModelProgress>()
        val meter = DownloadMeter("decode.onnx", 1000, step = 400) { seen += it }
        repeat(10) { meter.add(100) }
        meter.done()
        assertEquals(listOf(0L, 400L, 800L, 1000L), seen.map { it.bytes })
        assertEquals(1f, seen.last().fraction)
        assertEquals(setOf("decode.onnx"), seen.map { it.part }.toSet())
    }

    @Test fun `a meter does not repeat its last report and treats no length as unknown`() {
        val seen = mutableListOf<ModelProgress>()
        val meter = DownloadMeter("m", -1, step = 100) { seen += it }
        meter.add(100); meter.done()
        assertEquals(listOf(0L, 100L), seen.map { it.bytes })
        assertNull(seen.last().total)
    }
}
