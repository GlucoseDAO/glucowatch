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
        """"x-prediction":{"baseline":"last_value","high":230,"horizon_s":180,"low":30,"metric":"mean_absolute_error",""" +
        """"smooth_s":30,"start_in_s":60,"step_s":15,"track":"heart_rate","unit":"beats/min"}}"""
    private val pulseId = "717e7500a59109172cf264630290918a64e248b0729f09bc9b24c8fb7fdb9e32"

    @Test fun `the canonical form and the id match the Python reference`() {
        val trial = TrialProtocol.parse(pulse)
        assertEquals(pulseCanonical, trial.canonical())
        assertEquals(pulseId, trial.id)
        assertEquals("e5df7271cf1cbb9fe26e58eb3d6ec2853f2517edb85f6d5ee6d8f3993a733e06",
            TrialProtocol.parse("""{"title":"Lunch","x-prediction":{"track":"glucose"}}""").id)
    }

    @Test fun `a file with every field, other alphabets, quotes and a control character matches too`() {
        val trial = TrialProtocol.parse("""{"title":"Пульс «после» приседаний \"x\" \\ y","summary":"line\u0001bell","organizer":"Lab",
            "x-prediction":{"track":"steps","unit":"count","horizon_s":600,"step_s":60,"smooth_s":120,"start_in_s":30,"low":0,"high":5000}}""")
        assertEquals("""{"dot":"0.1","organizer":"Lab","summary":"line\u0001bell","title":"Пульс «после» приседаний \"x\" \\ y","type":"Protocol",""" +
            """"x-prediction":{"baseline":"last_value","high":5000,"horizon_s":600,"low":0,"metric":"mean_absolute_error",""" +
            """"smooth_s":120,"start_in_s":30,"step_s":60,"track":"steps","unit":"count"}}""", trial.canonical())
        assertEquals("2358c050c287a75b7cf36abea8135a42ff56e470076bc5761bbfd12b619ffa06", trial.id)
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
        val heart = TrialProtocol.parse(pulse).rules
        assertEquals(TrialRules("heart_rate", "beats/min", 60, 180, 15, 30, 30, 230), heart)
        val glucose = TrialProtocol.parse("""{"title":"g","x-prediction":{"track":"glucose"}}""").rules
        assertEquals(TrialRules("glucose", "mg/dL", 0, 1800, 300, 0, 30, 450), glucose)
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
            """{"title":"x"}""" to "x-prediction",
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
        val heart = TrialProtocol.parse(pulse).rules
        val moments = heart.grid(1_000_000)
        assertEquals(listOf(1_060_000L, 1_075_000L, 1_240_000L, 13L), listOf(moments[0], moments[1], moments.last(), moments.size.toLong()))
        assertEquals(1_255_000, heart.ends(1_000_000))
        val glucose = TrialProtocol.parse("""{"title":"g","x-prediction":{"track":"glucose"}}""").rules
        assertContentEquals(longArrayOf(1000, 1300, 1600, 1900, 2200, 2500, 2800).map { it * 1000 }.toLongArray(), glucose.grid(1_000_000))
        assertEquals(2_950_000, glucose.ends(1_000_000))
    }
}
