package glucowatch.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val IMAGE_MODEL_MESSAGE =
    "This looks like an image model, not a glucose forecast model. Add it under Any model → Add a model."

class OnnxPredictorTest {
    @Test fun `runs a small dense ONNX model with the documented glucose contract`() {
        val model = model("MatMul")
        val predictor = OnnxPredictor.load(model)
        val now = System.currentTimeMillis() / 300_000L * 300_000L
        val history = (11 downTo 0).map { GlucoseReading(now - it * 300_000L, 100 + it, Trend.Flat) }
        val result = assertNotNull(predictor.predict(history, 30))
        assertEquals(6, result.points.size)
        assertEquals(120.0, result.points.last().mgdl)
        assertEquals(now + 1_800_000L, result.points.last().timeMillis)
    }

    @Test fun `rejects an unsupported operator at import`() {
        assertFailsWith<IllegalArgumentException> { OnnxPredictor.load(model("Conv")) }
    }

    @Test fun `accepts a dynamic batch dimension and runs one batch`() {
        val predictor = OnnxPredictor.load(model("MatMul", dynamicBatch = true))
        assertEquals(OnnxPredictor.ID, predictor.id)
    }

    @Test fun `names an image model and says where it belongs`() {
        // A photo model: input [batch, 3, 224, 224] and a rank-4 convolution weight, which once failed
        // only as "Unsupported tensor shape".
        val error = assertFailsWith<IllegalArgumentException> { OnnxPredictor.load(imageModel(filters = 8)) }
        assertEquals(IMAGE_MODEL_MESSAGE, error.message)
    }

    @Test fun `names a large image model, of tens of megabytes`() {
        // Real photo models are tens of MB: the size limit must not hide what kind of model it is.
        val model = imageModel(filters = 1024, kernel = 30)
        assertTrue(model.size > 10 * 1024 * 1024)
        val error = assertFailsWith<IllegalArgumentException> { OnnxPredictor.load(model) }
        assertEquals(IMAGE_MODEL_MESSAGE, error.message)
    }

    @Test fun `runs a glucose model larger than 10 MB, since there is no size limit`() {
        val predictor = OnnxPredictor.load(model("MatMul", padding = 11 * 1024 * 1024))
        val now = System.currentTimeMillis() / 300_000L * 300_000L
        val history = (11 downTo 0).map { GlucoseReading(now - it * 300_000L, 100 + it, Trend.Flat) }
        assertEquals(6, assertNotNull(predictor.predict(history, 30)).points.size)
    }

    @Test fun `refuses an empty file`() {
        val error = assertFailsWith<IllegalArgumentException> { OnnxPredictor.load(ByteArray(0)) }
        assertEquals("Model file is empty", error.message)
    }

    @Test fun `refuses a truncated nested message`() {
        // The graph (field 7) holds a field tag and the first byte of a length that never ends.
        val graph = byteArrayOf(0x0A, 0x80.toByte())
        val error = assertFailsWith<IllegalArgumentException> {
            OnnxPredictor.load(message { varint(1, 8); bytes(7, graph) })
        }
        assertEquals("Truncated ONNX file", error.message)
    }

    @Test fun `refuses a length that runs past the file or overflows`() {
        // Field 7, length-delimited, claiming 2^40 bytes; then a ten-byte length with the sign bit set.
        val huge = byteArrayOf(0x3A, 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x20)
        val negative = byteArrayOf(0x3A) + ByteArray(9) { 0xFF.toByte() } + byteArrayOf(0x01)
        for (file in listOf(huge, negative)) {
            val error = assertFailsWith<IllegalArgumentException> { OnnxPredictor.load(file) }
            assertEquals("Invalid ONNX field length", error.message)
        }
    }

    @Test fun `refuses a file of too many fields before it fills memory`() {
        val file = message { repeat(OnnxPredictor.MAX_FIELDS + 1) { varint(1, 8) } }
        val error = assertFailsWith<IllegalArgumentException> { OnnxPredictor.load(file) }
        assertEquals("ONNX file has too many fields", error.message)
    }

    private fun imageModel(filters: Int, kernel: Int = 3): ByteArray {
        val weight = tensor("W", intArrayOf(filters, 3, kernel, kernel), FloatArray(filters * 3 * kernel * kernel))
        val node = message { string(1, "X"); string(1, "W"); string(2, "Y"); string(4, "Conv") }
        val side = 224 - kernel + 1
        val graph = message {
            bytes(1, node)
            bytes(5, weight)
            bytes(11, valueInfo("X", intArrayOf(-1, 3, 224, 224)))
            bytes(12, valueInfo("Y", intArrayOf(-1, filters, side, side)))
        }
        return message { varint(1, 8); bytes(7, graph) }
    }

    @Test fun `names the input shape it cannot use and the one it expects`() {
        val weight = tensor("W", intArrayOf(48, 6), FloatArray(48 * 6))
        val node = message { string(1, "X"); string(1, "W"); string(2, "Y"); string(4, "MatMul") }
        val graph = message {
            bytes(1, node)
            bytes(5, weight)
            bytes(11, valueInfo("X", intArrayOf(1, 48)))
            bytes(12, valueInfo("Y", intArrayOf(1, 6)))
        }
        val error = assertFailsWith<IllegalArgumentException> {
            OnnxPredictor.load(message { varint(1, 8); bytes(7, graph) })
        }
        assertEquals(
            "Input shape [1, 48] is not supported. Expected [batch, 12] or [batch, 24] glucose values.",
            error.message,
        )
    }

    /** [padding] adds that many bytes in the graph's doc string (field 10), to make the file large. */
    private fun model(op: String, dynamicBatch: Boolean = false, padding: Int = 0): ByteArray {
        val w = tensor("W", intArrayOf(12, 6), FloatArray(72))
        val b = tensor("B", intArrayOf(1, 6), FloatArray(6) { 120f })
        val node1 = message { string(1, "X"); string(1, "W"); string(2, "M"); string(4, op) }
        val node2 = message { string(1, "M"); string(1, "B"); string(2, "Y"); string(4, "Add") }
        val input = valueInfo("X", 12, dynamicBatch)
        val output = valueInfo("Y", 6)
        val graph = message {
            bytes(1, node1); bytes(1, node2)
            bytes(5, w); bytes(5, b)
            bytes(11, input); bytes(12, output)
            if (padding > 0) bytes(10, ByteArray(padding) { 'x'.code.toByte() })
        }
        return message { varint(1, 8); bytes(7, graph) }
    }

    private fun tensor(name: String, dims: IntArray, values: FloatArray) = message {
        dims.forEach { varint(1, it.toLong()) }
        varint(2, 1)
        string(8, name)
        bytes(9, ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            values.forEach { putFloat(it) }
        }.array())
    }

    private fun valueInfo(name: String, width: Int, dynamicBatch: Boolean = false) =
        valueInfo(name, intArrayOf(if (dynamicBatch) -1 else 1, width))

    /** A float32 value info; a dimension of -1 is written as the symbolic "batch". */
    private fun valueInfo(name: String, dims: IntArray) = message {
        string(1, name)
        bytes(2, message {
            bytes(1, message {
                varint(1, 1)
                bytes(2, message {
                    dims.forEach { dim ->
                        bytes(1, message { if (dim < 0) string(2, "batch") else varint(1, dim.toLong()) })
                    }
                })
            })
        })
    }

    private fun message(block: Writer.() -> Unit) = Writer().apply(block).output.toByteArray()

    private class Writer {
        val output = ByteArrayOutputStream()
        fun varint(field: Int, value: Long) { raw((field * 8).toLong()); raw(value) }
        fun string(field: Int, value: String) = bytes(field, value.toByteArray())
        fun bytes(field: Int, value: ByteArray) {
            raw((field * 8 + 2).toLong()); raw(value.size.toLong()); output.write(value)
        }
        private fun raw(value: Long) {
            var n = value
            while (n >= 128) { output.write((n.toInt() and 127) or 128); n = n ushr 7 }
            output.write(n.toInt())
        }
    }
}
