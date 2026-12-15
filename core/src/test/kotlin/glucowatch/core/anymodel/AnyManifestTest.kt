package glucowatch.core.anymodel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    @Test fun `a newer card that only names another camera may be taken in, nothing else`() {
        val tensor = "\"tensor\": \"pixels\""
        val old = AnyManifest.parse(json)
        val front = AnyManifest.parse(json.replaceFirst(tensor, "$tensor, \"camera\": \"front\""))
        assertTrue(old.onlyCameraChanged(front))
        assertFalse(old.onlyCameraChanged(old), "no change")
        val alsoCrop = AnyManifest.parse(json.replaceFirst(tensor, "$tensor, \"camera\": \"front\"").replace("\"crop\": 2", "\"crop\": 3").replace("\"resize_short\": 4", "\"resize_short\": 4"))
        assertFalse(old.onlyCameraChanged(alsoCrop), "the graph's feeding changed too")
    }

    @Test fun `a photo input opens the rear camera unless it names the front`() {
        val tensor = "\"tensor\": \"pixels\""
        assertEquals("rear", (AnyManifest.parse(json).input as AnyManifest.ImageInput).camera)
        val front = AnyManifest.parse(json.replaceFirst(tensor, "$tensor, \"camera\": \"front\"")).input
        assertEquals("front", (front as AnyManifest.ImageInput).camera)
        assertFailsWith<IllegalArgumentException> { AnyManifest.parse(json.replaceFirst(tensor, "$tensor, \"camera\": \"back\"")) }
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

    private val sensors = """
        {
          "file": "gait.onnx", "task": "gait-steps", "licence": "CC-BY-NC-4.0",
          "input": {
            "kind": "sensors", "tensor": "sensors",
            "channels": ["accelerometer.x", "accelerometer.y", "accelerometer.z", "gyroscope.x", "gyroscope.y", "gyroscope.z"],
            "rate_hz": 100, "min_seconds": 10, "max_seconds": 120
          },
          "output": {"kind": "events", "tensor": "strike", "threshold": 0.3, "min_gap_samples": 25, "event": "step"}
        }
    """.trimIndent()

    @Test fun `a sensor manifest lists its channels, clock and events`() {
        val manifest = AnyManifest.parse(sensors)
        val input = manifest.input as AnyManifest.SensorsInput
        assertEquals(6, input.channels.size)
        assertEquals(listOf("accelerometer", "gyroscope"), input.sensors)
        assertEquals(100, input.rateHz)
        assertEquals(10 to 120, input.minSeconds to input.maxSeconds)
        assertEquals(AnyManifest.EventsOutput("strike", 0.3f, 25, "step"), manifest.output)
    }

    @Test fun `bad sensor contracts say what needs changing`() {
        fun refused(text: String, words: String) {
            val failure = assertFailsWith<IllegalArgumentException> { AnyManifest.parse(text) }
            assertTrue(words in failure.message.orEmpty(), failure.message)
        }
        refused(sensors.replace("gyroscope.z", "barometer.z"), "Unknown sensor channel")
        refused(sensors.replace("gyroscope.z", "gyroscope.w"), "Unknown sensor channel")
        refused(sensors.replace("gyroscope.z", "gyroscope.y"), "once")
        refused(sensors.replace(""""rate_hz": 100""", """"rate_hz": 1000"""), "rate_hz")
        refused(sensors.replace(""""min_seconds": 10""", """"min_seconds": 200"""), "shortest first")
        refused(sensors.replace(""""min_gap_samples": 25""", """"min_gap_samples": 0"""), "min_gap_samples")
        refused(sensors.replace(""""kind": "events", "tensor": "strike", "threshold": 0.3, "min_gap_samples": 25, "event": "step"""",
            """"kind": "values", "tensor": "n", "values": [{"name": "a", "unit": "", "low": 0, "high": 1}]"""), "sensor model with events")
    }

    @Test fun `a camera model is a recording of colour means with an optional quality score`() {
        val text = """{"file":"finger_hr.onnx","task":"heart-rate-finger","licence":"CC-BY-4.0",
            "input":{"kind":"camera","camera":"rear","torch":true,"tensor":"ppg","channels":["red_mean"],"rate_hz":30,"min_seconds":10,"max_seconds":60},
            "output":{"kind":"events","tensor":"beat","threshold":0.5,"min_gap_samples":10,"event":"beat"},
            "quality":{"tensor":"quality","min":0.7}}"""
        val manifest = AnyManifest.parse(text)
        val camera = manifest.input as AnyManifest.CameraInput
        assertEquals("rear", camera.camera); assertTrue(camera.torch)
        assertEquals(listOf("camera.x"), manifest.recorded!!.channels)
        assertEquals(AnyManifest.Quality("quality", 0.7f), manifest.quality)
        for (bad in listOf(text.replace("\"red_mean\"", "\"lux\""), text.replace("\"rate_hz\":30", "\"rate_hz\":120"),
                text.replace("\"rear\"", "\"side\""), text.replace("\"tensor\":\"quality\"", "\"tensor\":\"beat\""))) {
            assertFailsWith<IllegalArgumentException>(bad) { AnyManifest.parse(bad) }
        }
    }

    @Test fun `quality show_from is optional, finite and no greater than min, and grades a score`() {
        fun text(quality: String) = """{"file":"finger_hr.onnx","task":"heart-rate-finger","licence":"CC-BY-4.0",
            "input":{"kind":"camera","camera":"rear","torch":true,"tensor":"ppg","channels":["red_mean"],"rate_hz":30,"min_seconds":10,"max_seconds":60},
            "output":{"kind":"events","tensor":"beat","threshold":0.5,"min_gap_samples":10,"event":"beat"},
            "quality":$quality}"""
        val quality = AnyManifest.parse(text("""{"tensor":"quality","min":0.7,"show_from":0.4}""")).quality!!
        assertEquals(AnyManifest.Quality("quality", 0.7f, 0.4f), quality)
        assertEquals(AnyManifest.Quality.Grade.TRUSTED, quality.grade(0.7f))
        assertEquals(AnyManifest.Quality.Grade.UNCERTAIN, quality.grade(0.56f))
        assertEquals(AnyManifest.Quality.Grade.UNCERTAIN, quality.grade(0.4f))
        assertEquals(AnyManifest.Quality.Grade.UNCLEAR, quality.grade(0.39f))
        assertEquals(AnyManifest.Quality.Grade.UNCLEAR, quality.grade(null))
        assertEquals(AnyManifest.Quality.Grade.UNCLEAR, quality.grade(Float.NaN))
        // Without show_from there is no uncertain band.
        assertEquals(AnyManifest.Quality.Grade.UNCLEAR, AnyManifest.parse(text("""{"tensor":"quality","min":0.7}""")).quality!!.grade(0.56f))
        // Equal to min is allowed: the band is empty.
        assertEquals(0.7f, AnyManifest.parse(text("""{"tensor":"quality","min":0.7,"show_from":0.7}""")).quality!!.showFrom)
        for (bad in listOf("""{"tensor":"quality","min":0.7,"show_from":0.8}""", """{"tensor":"quality","min":0.7,"show_from":"0.4"}""",
                """{"tensor":"quality","min":0.7,"show_from":1e99}""", """{"tensor":"quality","min":0.7,"show_from":null}""")) {
            assertFailsWith<IllegalArgumentException>(bad) { AnyManifest.parse(text(bad)) }
        }
    }
}
