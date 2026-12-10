package glucowatch.core.anymodel

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

class ImagePrepTest {
    private fun rgb(r: Int, g: Int, b: Int) = (0xff shl 24) or (r shl 16) or (g shl 8) or b
    private val input = AnyManifest.ImageInput("pixels", 2, 2, false)

    @Test fun `the middle of a four by two photo is planar RGB`() {
        val pixels = IntArray(8) { i -> rgb(i, 10 + i, 20 + i) }
        assertContentEquals(floatArrayOf(1f, 2f, 5f, 6f, 11f, 12f, 15f, 16f, 21f, 22f, 25f, 26f),
            ImagePrep.prepare(pixels, 4, 2, input))
        assertContentEquals(floatArrayOf(2f, 3f, 4f, 5f, 12f, 13f, 14f, 15f, 22f, 23f, 24f, 25f),
            ImagePrep.prepare(pixels, 2, 4, input))
    }

    @Test fun `downsampling reads between pixels before scaling the range`() {
        val pixels = IntArray(8) { i -> rgb(17 * i, 255, 0) }
        assertContentEquals(floatArrayOf(1f / 6f, 1f, 0f),
            ImagePrep.prepare(pixels, 4, 2, input.copy(resizeShort = 1, crop = 1, unitRange = true)))
    }

    @Test fun `upsampling blends both axes and repeats pixels at the edges`() {
        val pixels = intArrayOf(rgb(0, 0, 0), rgb(40, 0, 0), rgb(80, 0, 0), rgb(120, 0, 0))
        val expected = floatArrayOf(0f, 10f, 30f, 40f, 20f, 30f, 50f, 60f, 60f, 70f, 90f, 100f, 80f, 90f, 110f, 120f)
        assertContentEquals(expected + FloatArray(32), ImagePrep.prepare(pixels, 2, 2, input.copy(resizeShort = 4, crop = 4)))
        assertFailsWith<IllegalArgumentException> { ImagePrep.prepare(pixels, 2, 3, input) }
    }
}
