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
        """"x-nonce":"","x-tracks":[{"high":230,"horizon_s":3600,"low":30,"predict":true,"smooth_s":300,"start_in_s":0,""" +
        """"step_s":300,"track":"heart_rate","unit":"beats/min"}]}"""
    private val pulseId = "bc32a188f5633c98f6b1dcacb07def1b8c427077c81ef22ad685cd14e730dac5"

    @Test fun `the canonical form and the id match the Python reference`() {
        val trial = TrialProtocol.parse(pulse)
        assertEquals(pulseCanonical, trial.canonical())
        assertEquals(pulseId, trial.id)
        assertEquals("9a18a36eeeee9c58d381b9cebbef1cd31759ca937370e35c581319472e98845d",
            TrialProtocol.parse("""{"title":"Lunch","x-prediction":{"track":"glucose"}}""").id)
    }

    @Test fun `a streamed trial names its subject, matches the Python reference and keeps it across a reparse`() {
        val trial = TrialProtocol.parse("""{"title":"Workshop","x-subject":"host","x-prediction":{"track":"glucose"}}""")
        assertTrue(trial.streamed)
        assertTrue(""""x-nonce":"","x-subject":"host","x-tracks"""" in trial.canonical())
        assertEquals("e41a89be311d800d9097bf231593f826b4c23e3b4b80f9036fe41b74c885c756", trial.id)
        assertEquals(trial, TrialProtocol.parse(trial.canonical()))
        // Left out or empty, the file is what it was before streamed trials: the same id.
        assertEquals("9a18a36eeeee9c58d381b9cebbef1cd31759ca937370e35c581319472e98845d",
            TrialProtocol.parse("""{"title":"Lunch","x-subject":"","x-prediction":{"track":"glucose"}}""").id)
        assertFailsWith<BadTrial> { TrialProtocol.parse("""{"title":"x","x-subject":"p1234","x-prediction":{"track":"glucose"}}""") }
    }

    @Test fun `a consent form is part of the file, matches the Python reference and needs its fields`() {
        val form = """"controller":"Example University","contact":"trials@example.org","purpose":"Teaching","legal_basis":"consent""""
        val trial = TrialProtocol.parse("""{"title":"Workshop","x-subject":"host","x-prediction":{"track":"glucose"},"x-consent":{$form,"retention_days":90}}""")
        assertEquals(TrialConsent("Example University", "trials@example.org", "Teaching", 90, "consent"), trial.consent)
        assertTrue(""""type":"Protocol","x-consent":{"contact":"trials@example.org","controller":"Example University","legal_basis":"consent","link":"","purpose":"Teaching","retention_days":90},"x-nonce"""" in trial.canonical())
        assertEquals("6225cd96dcac4d75ad82767b093758925d6646f6f8fe60b27028a606e8a26a7d", trial.id)
        assertEquals(trial, TrialProtocol.parse(trial.canonical()))
        for (bad in listOf(""""controller":"","contact":"x","purpose":"y","retention_days":90""", """$form,"retention_days":0""", """$form,"retention_days":"90"""",
                """$form,"retention_days":9,"link":"ftp://x"""")) {
            assertFailsWith<BadTrial>(bad) { TrialProtocol.parse("""{"title":"x","x-prediction":{"track":"glucose"},"x-consent":{$bad}}""") }
        }
    }

    @Test fun `a trial using a field this app does not know is refused with a reason, other fields are not rules`() {
        val refused = assertFailsWith<BadTrial> { TrialProtocol.parse("""{"title":"x","x-prediction":{"track":"glucose"},"x-tasks":[]}""") }
        assertTrue("Update the app" in refused.message!!)
        TrialProtocol.parse("""{"title":"x","x-prediction":{"track":"glucose"},"other":1}""")
    }

    @Test fun `a file with every field, other alphabets, quotes and a control character matches too`() {
        val trial = TrialProtocol.parse("""{"title":"Пульс «после» приседаний \"x\" \\ y","summary":"line\u0001bell","organizer":"Lab",
            "x-prediction":{"track":"steps","unit":"count","horizon_s":600,"step_s":60,"smooth_s":120,"start_in_s":30,"low":0,"high":5000}}""")
        assertEquals("""{"dot":"0.1","organizer":"Lab","summary":"line\u0001bell","title":"Пульс «после» приседаний \"x\" \\ y","type":"Protocol",""" +
            """"x-nonce":"","x-tracks":[{"high":5000,"horizon_s":600,"low":0,"predict":true,"smooth_s":120,"start_in_s":30,"step_s":60,"track":"steps","unit":"count"}]}""", trial.canonical())
        assertEquals("00b39690b3086f1b626a4021c5605708a9225744997adf7948c5df1def13233a", trial.id)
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
        assertEquals(TrialRules("heart_rate", "beats/min", 0, 3600, 300, 300, 30, 230, predict = true), heart)
        val glucose = TrialProtocol.parse("""{"title":"g","x-prediction":{"track":"glucose"}}""").tracks.single()
        assertEquals(TrialRules("glucose", "mg/dL", 0, 3600, 300, 0, 30, 450), glucose)
        assertEquals(heart, TrialProtocol.defaultsFor("heart_rate"))
        assertEquals(null, TrialProtocol.defaultsFor("steps"))
    }

    @Test fun `a trial names shared and predicted tracks, in one order whatever the file's`() {
        val one = TrialProtocol.parse("""{"title":"Lunch and pulse","x-tracks":[{"track":"heart_rate","predict":false},{"track":"glucose"},{"track":"steps","unit":"count","predict":false}]}""")
        val two = TrialProtocol.parse("""{"title":"Lunch and pulse","x-tracks":[{"track":"steps","unit":"count","predict":false},{"track":"glucose","predict":true},{"track":"heart_rate","predict":false}]}""")
        assertEquals(listOf("glucose", "heart_rate", "steps"), one.tracks.map { it.track })
        assertEquals("be195deb7aa1cd5afcaf24937ac462a90152578520db3412d1b6163618e2c0b6", one.id)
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

    @Test fun `a random part makes two trials of the same rules two trials`() {
        val salted = TrialProtocol.parse("""{"title":"Squats and pulse","x-nonce":"k3j9x0q2ab","x-prediction":{"track":"heart_rate"}}""")
        assertEquals("60fcdbd72c74bb6b7e4660af168b622d9d576f258ca7cb762a7ad202f6cddf8c", salted.id)
        assertEquals(salted, TrialProtocol.parse(salted.canonical()))
        val fresh = TrialProtocol.newNonce(java.util.Random(1))
        assertTrue(Regex("^[a-z0-9]{10}$").matches(fresh))
        assertNotEquals(fresh, TrialProtocol.newNonce(java.util.Random(2)))
        assertNotEquals(pulseId, TrialProtocol.of("Squats and pulse", "", "", TrialProtocol.parse(pulse).tracks, fresh).id)
        for (bad in listOf("\"with space\"", "\"${"x".repeat(33)}\"", "7", "\"é\"")) {
            assertFailsWith<BadTrial>(bad) { TrialProtocol.parse("""{"title":"x","x-nonce":$bad,"x-prediction":{"track":"glucose"}}""") }
        }
    }

    @Test fun `any changed rule is another trial`() {
        for (change in listOf("\"horizon_s\":1800", "\"start_in_s\":60", "\"smooth_s\":60", "\"step_s\":60")) {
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
        val heart = TrialProtocol.parse("""{"title":"p","x-prediction":{"track":"heart_rate","start_in_s":60,"horizon_s":180,"step_s":15,"smooth_s":30}}""").tracks.single()
        val moments = heart.grid(1_000_000)
        assertEquals(listOf(1_060_000L, 1_075_000L, 1_240_000L, 13L), listOf(moments[0], moments[1], moments.last(), moments.size.toLong()))
        assertEquals(1_255_000, heart.ends(1_000_000))
        val glucose = TrialProtocol.parse("""{"title":"g","x-prediction":{"track":"glucose","horizon_s":1800}}""").tracks.single()
        assertContentEquals(longArrayOf(1000, 1300, 1600, 1900, 2200, 2500, 2800).map { it * 1000 }.toLongArray(), glucose.grid(1_000_000))
        assertEquals(2_950_000, glucose.ends(1_000_000))
    }
}
