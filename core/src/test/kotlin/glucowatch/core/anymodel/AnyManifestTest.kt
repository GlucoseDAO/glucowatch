package glucowatch.core.anymodel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AnyManifestTest {
    private val json = """
        {
          "file": "model.onnx", "task": "free", "licence": "Apache-2.0",
          "input": {
            "kind": "image", "tensor": "pixels", "resize_short": 4, "crop": 2,
            "interpolation": "bilinear", "range": "0..1"
          },
          "output": {
            "kind": "values", "tensor": "numbers",
            "values": [{"name": "first", "unit": "g", "low": 0, "high": 50},
                       {"name": "second", "unit": "", "low": -1, "high": 1}]
          }
        }
    """.trimIndent()

    @Test fun `a photo manifest keeps tensor names and the order of the numbers`() {
        val manifest = AnyManifest.parse(json)
        assertEquals("model.onnx", manifest.file)
        assertEquals("free", manifest.task)
        assertEquals("Apache-2.0", manifest.licence)
        assertEquals(AnyManifest.ImageInput("pixels", 4, 2, true), manifest.input)
        assertEquals(AnyManifest.ValuesOutput("numbers", listOf(
            AnyManifest.Value("first", "g", 0f, 50f), AnyManifest.Value("second", "", -1f, 1f),
        )), manifest.output)
        assertEquals(AnyManifest.MAX_BYTES, manifest.maxBytes)
        assertEquals(12345L, AnyManifest.parse(json.replaceFirst("{", """{"max_bytes":12345,""")).maxBytes)
    }

    @Test fun `bad contracts say what needs changing`() {
        fun refused(text: String, words: String) {
            val failure = assertFailsWith<IllegalArgumentException> { AnyManifest.parse(text) }
            assertTrue(words in failure.message.orEmpty(), failure.message)
        }
        refused("[]", "JSON object")
        refused(json.replace("model.onnx", "../model.onnx"), "filename")
        refused(json.replace("model.onnx", "model.zip"), "filename")
        refused(json.replace(""""licence": "Apache-2.0",""", ""), "licence")
        refused(json.replace(""""image"""", """"audio""""), "input kind")
        refused(json.replace(""""kind": "values"""", """"kind": "text""""), "output kind")
        refused(json.replace("bilinear", "bicubic"), "bilinear interpolation")
        refused(json.replace("0..1", "-1..1"), "image range")
        refused(json.replace(""""crop": 2""", """"crop": 5"""), "fit inside")
        refused(json.replace(""""crop": 2""", """"crop": 0"""), "positive whole number")
        refused(json.replace(""""low": -1""", """"low": 2"""), "lowest first")
        refused(json.replace(""""low": -1""", """"low": 1e99"""), "finite")
        refused(json.replace(""""unit": "", """, ""), "unit")
        refused(json.replace(""""second"""", """"first""""), "different name")
        refused(json.replaceFirst("{", """{"max_bytes":209715201,"""), "200 MiB")
    }
}
