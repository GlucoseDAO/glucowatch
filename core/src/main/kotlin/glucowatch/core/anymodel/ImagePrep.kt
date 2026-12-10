package glucowatch.core.anymodel

/** Samples only the centre crop, so a wide photo needs no full-size resized copy. */
object ImagePrep {
    fun prepare(pixels: IntArray, width: Int, height: Int, input: AnyManifest.ImageInput): FloatArray {
        require(width > 0 && height > 0 && width.toLong() * height == pixels.size.toLong()) { "The photo has the wrong number of pixels" }
        val short = minOf(width, height)
        val resizedWidth = width.toLong() * input.resizeShort / short
        val resizedHeight = height.toLong() * input.resizeShort / short
        val crop = input.crop
        val left = (resizedWidth - crop) / 2
        val top = (resizedHeight - crop) / 2
        val plane = crop * crop
        val output = FloatArray(3 * plane)
        val scale = if (input.unitRange) 255f else 1f
        // Pixel centres line up at the half pixel. Clamp at the source edge when upsampling.
        fun source(at: Long, size: Int, resized: Long) =
            ((at + 0.5) * size / resized - 0.5).coerceIn(0.0, size - 1.0)
        for (y in 0 until crop) {
            val sy = source(top + y, height, resizedHeight)
            val y0 = sy.toInt() * width
            val y1 = minOf(sy.toInt() + 1, height - 1) * width
            val fy = (sy - sy.toInt()).toFloat()
            for (x in 0 until crop) {
                val sx = source(left + x, width, resizedWidth)
                val x0 = sx.toInt()
                val x1 = minOf(x0 + 1, width - 1)
                val fx = (sx - x0).toFloat()
                for (channel in 0..2) {
                    val shift = 16 - 8 * channel
                    val a = (pixels[y0 + x0] ushr shift) and 255
                    val b = (pixels[y0 + x1] ushr shift) and 255
                    val c = (pixels[y1 + x0] ushr shift) and 255
                    val d = (pixels[y1 + x1] ushr shift) and 255
                    val upper = a + (b - a) * fx
                    val lower = c + (d - c) * fx
                    output[channel * plane + y * crop + x] = (upper + (lower - upper) * fy) / scale
                }
            }
        }
        return output
    }
}
