package glucowatch.core.trial

import glucowatch.core.HttpRequest
import glucowatch.core.HttpResponse
import glucowatch.core.HttpTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TrialExportTest {
    private val trial = TrialProtocol.parse("""{"title":"Breakfast","x-tracks":[{"track":"glucose","predict":true}],"x-tasks":[
        {"id":"mood","kind":"question","prompt":"How do you feel?","answer":"choice","choices":["Well, rested","=Tired"],"when":"join"},
        {"id":"sleep","kind":"question","prompt":"Hours slept","answer":"number","min":-10,"max":24,"when":"at","at":["08:00"]}]}""")

    /** Keeps rows as a server would: by person and device, paged. */
    private class Store(val kept: Map<Pair<String, String>, List<TrialRow>>, val failAt: String? = null) : TrialBackend {
        val pages = mutableListOf<Long?>()
        override fun devices(trialId: String) = kept.keys.toList()
        override fun rows(trialId: String, person: String, device: String, afterMs: Long?, limit: Int): List<TrialRow> {
            pages += afterMs
            if (device == failAt) throw TrialFailure("The server stopped answering")
            return kept.getValue(person to device).filter { afterMs == null || it.timeMs > afterMs }.take(limit)
        }
        override fun reachable() = true
        override fun register(trial: TrialProtocol, nowMs: Long) = Unit
        override fun protocol(trialId: String): TrialProtocol? = null
        override fun insert(trialId: String, person: String, track: String, rows: List<TrialRow>) = Unit
        override fun readings(trialId: String, person: String, track: String, fromMs: Long) = emptyList<TrialReading>()
        override fun standings(trialId: String, track: String) = emptyList<TrialStanding>()
        override fun participants(trialId: String) = emptySet<String>()
        override fun invite(trial: TrialProtocol, person: String, password: String) = throw TrialFailure("no")
        override fun claim(trialId: String, person: String, device: String, nowMs: Long) = true
    }

    @Test fun `every guess, score, reading, answer and consent has its own row`() {
        val store = Store(mapOf(
            ("b2" to "glucose") to listOf(TrialRow(1_000, mapOf("value" to 101.0)),
                TrialRow(301_000, mapOf("value" to 110.0, "guess" to 120.5, "guess_made" to 1_000.0, "truth" to 110.0, "error" to 10.5, "base_error" to 9.0)),
                TrialRow(601_000, mapOf("guess" to 125.0, "guess_made" to 1_000.0))),
            ("b2" to "mood") to listOf(TrialRow(500, mapOf("value" to 1.0)), TrialRow(600, mapOf("value" to 0.0))),
            ("b2" to "sleep") to listOf(TrialRow(700, mapOf("value" to -2.5, "asked_for" to 0.0))),
            ("b2" to "completion_asked") to listOf(TrialRow(700, mapOf("value" to 3.0))),
            ("a1" to "consent") to listOf(TrialRow(100, mapOf("given" to 1.0)), TrialRow(900, mapOf("given" to 0.0))),
            ("a1" to "glucose") to listOf(TrialRow(1_000, mapOf("value" to 90.0)))))
        val out = StringBuilder(); val id = trial.id.take(12)
        assertEquals(10, TrialExport.write(store, trial, out))
        assertEquals(listOf(TrialExport.HEADER,
            "$id,a1,withdrawn,consent,,,1970-01-01T00:00:00.100Z,,agreed,,,,,,",
            "$id,a1,withdrawn,consent,,,1970-01-01T00:00:00.900Z,,withdrawn,,,,,,",
            "$id,a1,withdrawn,reading,glucose,mg/dL,1970-01-01T00:00:01Z,90,,,,,,,",
            "$id,b2,,reading,glucose,mg/dL,1970-01-01T00:00:01Z,101,,,,,,,",
            "$id,b2,,reading,glucose,mg/dL,1970-01-01T00:05:01Z,110,,,,,,,",
            "$id,b2,,guess,glucose,mg/dL,1970-01-01T00:05:01Z,,,1970-01-01T00:00:01Z,120.5,110,10.5,9,",
            "$id,b2,,guess,glucose,mg/dL,1970-01-01T00:10:01Z,,,1970-01-01T00:00:01Z,125,,,,",
            "$id,b2,,answer,mood,,1970-01-01T00:00:00.500Z,1,'=Tired,,,,,,",
            "$id,b2,,answer,mood,,1970-01-01T00:00:00.600Z,0,\"Well, rested\",,,,,,",
            "$id,b2,,answer,sleep,,1970-01-01T00:00:00.700Z,-2.5,,,,,,,1970-01-01T00:00:00Z"), out.toString().trim().lines())
    }

    /** Read back by other programs in scripts/parquet_export_check.py's way; here its size, ends and the count. */
    @Test fun `Parquet holds the same rows as CSV`() {
        val store = Store(mapOf(("a1" to "glucose") to (1..45_000).map { TrialRow(it * 1_000L, mapOf("value" to it / 7.0)) } +
            TrialRow(50_000_000, mapOf("guess" to 120.5, "guess_made" to 1_000.0)), ("a1" to "mood") to listOf(TrialRow(500, mapOf("value" to 1.0)))))
        val csv = StringBuilder(); val out = java.io.ByteArrayOutputStream()
        assertEquals(TrialExport.write(store, trial, csv), TrialExport.writeParquet(store, trial, out))
        val bytes = out.toByteArray()
        assertEquals("PAR1", String(bytes, 0, 4)); assertEquals("PAR1", String(bytes, bytes.size - 4, 4))
        System.getenv("TRIAL_EXPORT_OUT")?.let { java.io.File(it, "trial.parquet").writeBytes(bytes); java.io.File(it, "trial.csv").writeText(csv.toString()) }
        val empty = java.io.ByteArrayOutputStream()
        assertEquals(0, TrialExport.writeParquet(Store(emptyMap()), trial, empty))
        System.getenv("TRIAL_EXPORT_OUT")?.let { java.io.File(it, "empty.parquet").writeBytes(empty.toByteArray()) }
    }

    @Test fun `a long track is read to its end, each row once`() {
        val many = (1..TrialExport.PAGE * 2).map { TrialRow(it * 1_000L, mapOf("value" to it.toDouble())) }
        val store = Store(mapOf(("a1" to "glucose") to many)); val out = StringBuilder()
        assertEquals(many.size, TrialExport.write(store, trial, out))
        assertEquals(listOf(null, 5_000_000L, 10_000_000L), store.pages)
        assertEquals(many.size, out.lines().filter { ",reading," in it }.toSet().size)
    }

    @Test fun `a server that stops half way fails the export`() {
        val store = Store(mapOf(("a1" to "glucose") to listOf(TrialRow(1, mapOf("value" to 90.0))), ("a1" to "mood") to emptyList()), failAt = "mood")
        assertFailsWith<TrialFailure> { TrialExport.write(store, trial, StringBuilder()) }
    }

    @Test fun `IoTDB's columns are read by name, whichever the device has`() {
        val seen = mutableListOf<String>()
        val client = IotdbClient(TrialEndpoint("http://iotdb.example", "host", "x"), object : HttpTransport {
            override fun execute(request: HttpRequest): HttpResponse { seen += request.body!!
                return HttpResponse(200, """{"expressions":["root.trials.t1.pa1.glucose.guess_made","root.trials.t1.pa1.glucose.value"],"column_names":null,"timestamps":[5,9],"values":[[null,1798226707000],[101.5,null]]}""") }
        })
        assertEquals(listOf(TrialRow(5, mapOf("value" to 101.5)), TrialRow(9, mapOf("guess_made" to 1798226707000.0))), client.rows(trial.id, "a1", "glucose", 4, 100))
        assertTrue("from root.trials.${TrialLayout.shortId(trial.id)}.pa1.glucose where time > 4 order by time asc limit 100" in seen.single())
        assertFailsWith<IllegalArgumentException> { client.rows(trial.id, "a1", "x.y", null, 1) }
    }

    /** Against a real server, only when one is named: IOTDB_TEST_URL, with its first login root / root. */
    @Test fun `a real IoTDB gives back what was written`() {
        val url = System.getenv("IOTDB_TEST_URL") ?: return
        val client = IotdbClient(TrialEndpoint(url, "root", "root")); val person = "x" + System.nanoTime().toString(36)
        client.insert(trial.id, person, "glucose", (1..TrialExport.PAGE + 7).map { TrialRow(it * 1_000L, mapOf("value" to 100.5)) } +
            TrialRow(9_000_000, mapOf("guess" to 120.5, "guess_made" to 1798226707000.0, "truth" to 110.0, "error" to 10.5, "base_error" to 9.0)))
        client.insert(trial.id, person, "mood", listOf(TrialRow(500, mapOf("value" to 1.0))))
        client.insert(trial.id, person, "consent", listOf(TrialRow(100, mapOf("given" to 1.0))))
        // Another who only shared, one who withdrew, and the host's own stream.
        val shares = "s$person"; val left = "w$person"
        client.insert(trial.id, shares, "glucose", listOf(TrialRow(2_000, mapOf("value" to 99.0))))
        client.insert(trial.id, left, "consent", listOf(TrialRow(3_000, mapOf("given" to 1.0)), TrialRow(4_000, mapOf("given" to 0.0))))
        client.insert(trial.id, TrialProtocol.HOST, "glucose", listOf(TrialRow(2_000, mapOf("value" to 99.0))))
        client.insert(trial.id, person, "glucose", (1..3).map { TrialRow(9_000_000L + it * 300_000, mapOf("guess" to 100.0, "guess_made" to 1798226707000.0)) } +
            (1..3).map { TrialRow(20_000_000L + it * 300_000, mapOf("guess" to 100.0, "guess_made" to 1798236707000.0)) })
        Completion(4, 3, 1).rows(5_000_000).forEach { client.insert(trial.id, person, it.track, it.rows) }
        val progress = client.progress(trial).associateBy { it.person }
        assertEquals(TrialProgress(person, 2, 1, Completion(4, 3, 1), 1798236707000), progress[person])
        assertEquals(TrialProgress(shares, 0, 0, null, 2_000), progress[shares])
        assertEquals(TrialProgress(left, 0, 0, null, 4_000, withdrawn = true), progress[left])
        assertTrue(TrialProtocol.HOST !in progress)
        assertEquals(emptyList(), client.progress(TrialProtocol.parse("""{"title":"Nobody $person","x-tracks":[{"track":"glucose"}]}""")))
        // A trial that has people, but no guess yet.
        val quiet = TrialProtocol.parse("""{"title":"Quiet $person","x-tracks":[{"track":"glucose"}]}""")
        client.insert(quiet.id, person, "glucose", listOf(TrialRow(2_000, mapOf("value" to 99.0))))
        assertEquals(listOf(TrialProgress(person, 0, 0, null, 2_000)), client.progress(quiet))
        val out = StringBuilder(); TrialExport.write(client, trial, out)
        val mine = out.lines().filter { ",$person,agreed," in it }
        assertEquals(TrialExport.PAGE + 7 + 3 + 6, mine.size)
        assertTrue(mine.any { it.endsWith(",guess,glucose,mg/dL,1970-01-01T02:30:00Z,,,2026-12-25T19:25:07Z,120.5,110,10.5,9,") }, mine.last { ",guess," in it })
        assertTrue(mine.any { ",answer,mood,,1970-01-01T00:00:00.500Z,1,'=Tired," in it })
    }
}
