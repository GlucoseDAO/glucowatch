package glucowatch.core.anymodel

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PulseReadingTest {
    private val json = """
        {
          "file": "stream.onnx", "task": "ppg-age", "licence": "AGPL-3.0",
          "input": {
            "kind": "ppg", "invert": true, "tensor": "samples", "valid_tensor": "valid", "rate_hz": 25,
            "chunk_samples": 125, "patch_samples": 5, "window_seconds": 30, "min_seconds": 30, "max_seconds": 600
          },
          "state": {"inputs": ["pool_count"], "outputs": ["pool_count_next"], "shapes": {"pool_count": [1]}, "reset_each_window": []},
          "window_quality": {"metric": "periodicity", "min": 0.35, "max_abs_scaled": 20},
          "output": {"kind": "values", "tensor": "age", "values": [{"name": "ppg_age", "unit": "years", "low": 0, "high": 100}]}
        }
    """.trimIndent()

    @Test fun `a recording is read as the makers' fixtures are written`() {
        assertContentEquals(doubleArrayOf(1958293.852448, 1959615.691157), PulseReading.parse("raw\n1958293.852448\n1959615.691157\n"))
        assertContentEquals(doubleArrayOf(1.0, 2.0), PulseReading.parse("1\r\n2\r\n\r\n"))
        assertContentEquals(doubleArrayOf(1.5, -2.0), PulseReading.parse("green,time\n1.5,0\n-2,40"))
        assertContentEquals(doubleArrayOf(3.0), PulseReading.parse("\"raw\"\n\"3\""))
    }

    @Test fun `a recording with a hole or nothing in it is refused`() {
        assertFailsWith<IllegalArgumentException> { PulseReading.parse("raw\n1\nabc\n2") }
        assertFailsWith<IllegalArgumentException> { PulseReading.parse("raw\n1\nNaN") }
        assertFailsWith<IllegalArgumentException> { PulseReading.parse("raw\n") }
        assertFailsWith<IllegalArgumentException> { PulseReading.parse("") }
    }

    @Test fun `the stretches are counted in words`() {
        assertEquals("from 2 of 3 half-minute stretches", PulseReading.from(2, 3, 30))
        assertEquals("from the one half-minute stretch", PulseReading.from(1, 1, 30))
        assertEquals("from 4 of 5 20-second stretches", PulseReading.from(4, 5, 20))
        assertEquals("None of the 3 half-minute stretches was steady enough to read. Wear the watch snugly, keep your arm still, and record again.",
            PulseReading.noneUsable(3, 30))
        assertEquals("54 years", PulseReading.value(53.6f, "years"))
        assertEquals("1.3 ms", PulseReading.value(1.26f, "ms"))
    }

    @Test fun `the caveat is the makers' words or none at all`() {
        val bare = AnyManifest.parse(json)
        assertNull(bare.caveat)
        assertEquals("The model's manifest gives no error for this number. Read its card on the Hub before trusting it.", PulseReading.caveat(bare))
        val words = "The number is rough: off by about 10 years on average."
        val quoted = AnyManifest.parse(json.replace("\"licence\": \"AGPL-3.0\",", "\"licence\": \"AGPL-3.0\", \"caveat\": \"$words\","))
        assertEquals(words, PulseReading.caveat(quoted))
        assertFailsWith<IllegalArgumentException> { AnyManifest.parse(json.replace("\"licence\": \"AGPL-3.0\",", "\"licence\": \"AGPL-3.0\", \"caveat\": \"\",")) }
        assertFailsWith<IllegalArgumentException> { AnyManifest.parse(json.replace("\"licence\": \"AGPL-3.0\",", "\"licence\": \"AGPL-3.0\", \"caveat\": 3,")) }
    }
}
