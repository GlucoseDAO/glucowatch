package glucowatch.core.trial

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The same files, canonical texts and ids as `scripts/test_trial_rules.py`, so the two languages cannot drift apart. */
class TrialProtocolTest {
    private val pulse = """{"title": "Squats and pulse", "x-prediction": {"track": "heart_rate"}}"""
    private val pulseCanonical = """{"dot":"0.1","organizer":"","summary":"","title":"Squats and pulse","type":"Protocol",""" +
        """"x-tracks":[{"high":230,"horizon_s":180,"low":30,"predict":true,"smooth_s":30,"start_in_s":60,""" +
        """"step_s":15,"track":"heart_rate","unit":"beats/min"}]}"""
    private val pulseId = "e1fec5b02b6cf93561fb22a3442740f34ae5bb072835a7fa66f1ce9cca1780f2"

    @Test fun `the canonical form and the id match the Python reference`() {
        val trial = TrialProtocol.parse(pulse)
        assertEquals(pulseCanonical, trial.canonical())
        assertEquals(pulseId, trial.id)
        assertEquals("dc856ed93e2876d23e2a8fab4610e51ddf3ae5eb01d6433ba8d369f1de725f92",
            TrialProtocol.parse("""{"title":"Lunch","x-prediction":{"track":"glucose"}}""").id)
    }

    @Test fun `a file with every field, other alphabets, quotes and a control character matches too`() {
        val trial = TrialProtocol.parse("""{"title":"Пульс «после» приседаний \"x\" \\ y","summary":"line\u0001bell","organizer":"Lab",
            "x-prediction":{"track":"steps","unit":"count","horizon_s":600,"step_s":60,"smooth_s":120,"start_in_s":30,"low":0,"high":5000}}""")
        assertEquals("""{"dot":"0.1","organizer":"Lab","summary":"line\u0001bell","title":"Пульс «после» приседаний \"x\" \\ y","type":"Protocol",""" +
            """"x-tracks":[{"high":5000,"horizon_s":600,"low":0,"predict":true,"smooth_s":120,"start_in_s":30,"step_s":60,"track":"steps","unit":"count"}]}""", trial.canonical())
        assertEquals("33d9e2c9ef29a88f239ebdfc38e9985c3e41d6aca24ca234ef92c742b2939e61", trial.id)
    }

    @Test fun `key order, spacing and fields of the wrong kind do not change the id`() {
        val other = "{\"x-prediction\": {\"track\": \"heart_rate\"}, \"summary\": 5, \"organizer\": null, \"title\": \"\\t Squats \\n\\r and   pulse \"}"
        assertEquals(pulseId, TrialProtocol.parse(other).id)
    }

    @Test fun `a parsed canonical file is the same trial`() {
        val trial = TrialProtocol.parse(pulse)
        assertEquals(trial, TrialProtocol.parse(trial.canonical()))
    }

    @Test fun `defaults follow the track`() {
        val heart = TrialProtocol.parse(pulse).tracks.single()
        assertEquals(TrialRules("heart_rate", "beats/min", 60, 180, 15, 30, 30, 230, predict = true), heart)
        val glucose = TrialProtocol.parse("""{"title":"g","x-prediction":{"track":"glucose"}}""").tracks.single()
        assertEquals(TrialRules("glucose", "mg/dL", 0, 1800, 300, 0, 30, 450), glucose)
        assertEquals(heart, TrialProtocol.defaultsFor("heart_rate"))
        assertEquals(null, TrialProtocol.defaultsFor("steps"))
    }

    @Test fun `a trial names shared and predicted tracks, in one order whatever the file's`() {
        val one = TrialProtocol.parse("""{"title":"Lunch and pulse","x-tracks":[{"track":"heart_rate","predict":false},{"track":"glucose"},{"track":"steps","unit":"count","predict":false}]}""")
        val two = TrialProtocol.parse("""{"title":"Lunch and pulse","x-tracks":[{"track":"steps","unit":"count","predict":false},{"track":"glucose","predict":true},{"track":"heart_rate","predict":false}]}""")
        assertEquals(listOf("glucose", "heart_rate", "steps"), one.tracks.map { it.track })
        assertEquals("8f6f37fb842507ba54a24f86356b4be746a212e6f0d44a2ad84f82146940d0f3", one.id)
        assertEquals(one.id, two.id)
        assertEquals(listOf("glucose"), one.predicted.map { it.track })
        assertEquals("count", one.track("steps")!!.unit)
        assertEquals(null, one.track("sleep"))
        val built = TrialProtocol.of("Lunch and pulse", "", "", listOf(
            TrialProtocol.defaultsFor("heart_rate", predict = false)!!, TrialProtocol.defaultsFor("glucose")!!,
            TrialRules("steps", "count", 0, 1800, 300, 0, 0, 1000, predict = false)))
        assertEquals(one.id, built.id)
        assertNotEquals(one.id, TrialProtocol.of(one.title, "", "", one.tracks.map { it.copy(predict = false) }).id)
    }

    @Test fun `any changed rule is another trial`() {
        for (change in listOf("\"horizon_s\":240", "\"start_in_s\":0", "\"smooth_s\":60", "\"step_s\":30")) {
            val changed = TrialProtocol.parse("""{"title":"Squats and pulse","x-prediction":{"track":"heart_rate",$change}}""")
            assertNotEquals(pulseId, changed.id, change)
        }
    }

    @Test fun `text is cut by characters, not by UTF-16 units, and keeps a no-break space`() {
        val long = TrialProtocol.parse("""{"title":"${"😀".repeat(100)}","x-prediction":{"track":"glucose"}}""")
        assertEquals("😀".repeat(80), long.title)
        assertEquals("a b", TrialProtocol.parse("{\"title\":\"a b\",\"x-prediction\":{\"track\":\"glucose\"}}").title)
    }

    @Test fun `bad files say which field`() {
        val cases = listOf(
            "[]" to "JSON object", "not json" to "JSON object", "{}" to "title", """{"title":7,"x-prediction":{"track":"glucose"}}""" to "title",
            """{"title":"x"}""" to "x-tracks", """{"title":"x","x-tracks":[]}""" to "x-tracks", """{"title":"x","x-tracks":["glucose"]}""" to "JSON object",
            """{"title":"x","x-tracks":[{"track":"glucose"},{"track":"glucose","predict":false}]}""" to "once",
            """{"title":"x","x-tracks":[{"track":"glucose","predict":"yes"}]}""" to "predict",
            """{"title":"x","x-tracks":[${List(17) { """{"track":"glucose"}""" }.joinToString(",")}]}""" to "16",
            """{"title":"x","x-prediction":{"track":"a b"}}""" to "track", """{"title":"x","x-prediction":{"track":7}}""" to "track",
            """{"title":"x","x-prediction":{"track":"steps"}}""" to "unit",
            """{"title":"x","x-prediction":{"track":"glucose","unit":""}}""" to "unit",
            """{"title":"x","x-prediction":{"track":"glucose","horizon_s":1000}}""" to "steps",
            """{"title":"x","x-prediction":{"track":"glucose","step_s":2.5}}""" to "step_s",
            """{"title":"x","x-prediction":{"track":"glucose","step_s":"300"}}""" to "step_s",
            """{"title":"x","x-prediction":{"track":"glucose","step_s":null}}""" to "step_s",
            """{"title":"x","x-prediction":{"track":"glucose","smooth_s":true}}""" to "smooth_s",
            """{"title":"x","x-prediction":{"track":"glucose","low":500}}""" to "high",
            """{"title":"x","x-prediction":{"track":"heart_rate","horizon_s":7200,"step_s":5}}""" to "steps",
        )
        for ((file, word) in cases) {
            val bad = assertFailsWith<BadTrial>(file) { TrialProtocol.parse(file) }
            assertTrue(word in bad.message!!, "$file -> ${bad.message}")
        }
    }

    @Test fun `a curve starts after the delay and has both ends`() {
        val heart = TrialProtocol.parse(pulse).tracks.single()
        val moments = heart.grid(1_000_000)
        assertEquals(listOf(1_060_000L, 1_075_000L, 1_240_000L, 13L), listOf(moments[0], moments[1], moments.last(), moments.size.toLong()))
        assertEquals(1_255_000, heart.ends(1_000_000))
        val glucose = TrialProtocol.parse("""{"title":"g","x-prediction":{"track":"glucose"}}""").tracks.single()
        assertContentEquals(longArrayOf(1000, 1300, 1600, 1900, 2200, 2500, 2800).map { it * 1000 }.toLongArray(), glucose.grid(1_000_000))
        assertEquals(2_950_000, glucose.ends(1_000_000))
    }
}
