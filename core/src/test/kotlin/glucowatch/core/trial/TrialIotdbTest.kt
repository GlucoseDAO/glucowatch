package glucowatch.core.trial

import glucowatch.core.HttpRequest
import glucowatch.core.HttpResponse
import glucowatch.core.HttpTransport
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrialIotdbTest {
    private val trial = TrialProtocol.parse("""{"title":"Squats and pulse","x-prediction":{"track":"heart_rate","start_in_s":60,"horizon_s":180,"step_s":15,"smooth_s":30}}""")
    private val endpoint = TrialEndpoint("http://iotdb.example:18080/", "phone", "s3cret")

    private class Fake(val answer: (HttpRequest) -> HttpResponse) : HttpTransport {
        val seen = mutableListOf<HttpRequest>()
        override fun execute(request: HttpRequest): HttpResponse { seen += request; return answer(request) }
    }
    private val ok = HttpResponse(200, """{"code":200,"message":"SUCCESS_STATUS"}""")

    @Test fun `paths carry the short id and one device per track, and no id can smuggle a path`() {
        assertEquals("root.trials.t619bf7c9bde5", TrialLayout.trialPath(trial.id))
        assertEquals("root.trials.t619bf7c9bde5.pa1b2c3d4", TrialLayout.personPath(trial.id, "a1b2c3d4"))
        assertEquals("root.trials.t619bf7c9bde5.pa1b2c3d4.heart_rate", TrialLayout.trackPath(trial.id, "a1b2c3d4", "heart_rate"))
        for (bad in listOf("a.b", "a b", "a'", "**", "", "é")) {
            assertFailsWith<IllegalArgumentException>(bad) { TrialLayout.personPath(trial.id, bad) }
            assertFailsWith<IllegalArgumentException>(bad) { TrialLayout.trackPath(trial.id, "a1", bad) }
        }
    }

    @Test fun `a streamed trial's readings are read back from the host's branch, oldest first, empty before any came`() {
        val fake = Fake { HttpResponse(200, """{"expressions":["root.trials.t619bf7c9bde5.phost.heart_rate.value"],"column_names":null,""" +
            """"timestamps":[3000,1000,2000],"values":[[72.5,70.0,null]]}""") }
        val read = IotdbClient(endpoint, fake).readings(trial.id, TrialProtocol.HOST, "heart_rate", 500)
        assertEquals(listOf(TrialReading(1000, 70.0), TrialReading(3000, 72.5)), read)
        assertTrue("select value from root.trials.t619bf7c9bde5.phost.heart_rate where time >= 500" in fake.seen.single().body!!)
        assertEquals(emptyList(), IotdbClient(endpoint, Fake { HttpResponse(200, """{"expressions":[],"column_names":null,"timestamps":[],"values":[]}""") })
            .readings(trial.id, TrialProtocol.HOST, "heart_rate", 0))
    }

    @Test fun `the leaderboard ranks people by mean error, leaves the host's stream out and puts the unscored last`() {
        val root = "root.trials.t619bf7c9bde5"
        val fake = Fake { HttpResponse(200, """{"expressions":null,"column_names":["Device","count(error)","avg(error)","avg(base_error)"],"timestamps":[],""" +
            """"values":[["$root.pa1.heart_rate","$root.pb2.heart_rate","$root.phost.heart_rate","$root.pc3.heart_rate"],[8,4,0,0],[12.5,3.25,null,null],[10.0,4.0,null,null]]}""") }
        val board = IotdbClient(endpoint, fake).standings(trial.id, "heart_rate")
        assertEquals(listOf("b2", "a1", "c3"), board.map { it.person })
        assertEquals(TrialStanding("b2", 4, 3.25, 4.0), board[0])
        assertTrue(board[0].beatNoChange); assertFalse(board[1].beatNoChange)
        assertTrue("select count(error), avg(error), avg(base_error) from $root.*.heart_rate align by device" in fake.seen.single().body!!)
        assertFailsWith<IllegalArgumentException> { IotdbClient(endpoint, fake).standings(trial.id, "x.y") }
    }

    @Test fun `the insert body matches the Python tool's, types stated`() {
        val body = TrialLayout.insertBody("root.trials.t1.pa", listOf(
            TrialRow(1000, mapOf("value" to 72.0)),
            TrialRow(61000, mapOf("guess" to 90.0, "guess_made" to 1000.0)),
            TrialRow(62000, mapOf("error" to 2.0, "base_error" to null)),
            TrialRow(63000, mapOf("base_error" to null)), TrialRow(64000, mapOf("truth" to Double.NaN))))
        assertEquals("""{"devices":["root.trials.t1.pa","root.trials.t1.pa","root.trials.t1.pa"],"timestamps":[1000,61000,62000],""" +
            """"measurements_list":[["value"],["guess","guess_made"],["error"]],""" +
            """"data_types_list":[["FLOAT"],["FLOAT","INT64"],["FLOAT"]],"values_list":[[72.0],[90.0,1000],[2.0]],"is_aligned":false}""", body.toString())
    }

    @Test fun `an insert posts to the records address with the user's login and never logs the password`() {
        val fake = Fake { ok }
        IotdbClient(endpoint, fake).insert(trial.id, "a1b2c3d4", "heart_rate", listOf(TrialRow(1000, mapOf("value" to 72.0))))
        val request = fake.seen.single()
        assertEquals("POST" to "http://iotdb.example:18080/rest/v2/insertRecords", request.method to request.url)
        assertEquals("Basic cGhvbmU6czNjcmV0", request.headers["Authorization"])
        assertTrue("root.trials.t619bf7c9bde5.pa1b2c3d4.heart_rate" in request.body!!)
        assertFalse("s3cret" in endpoint.toString())
    }

    @Test fun `nothing is sent for rows with no values`() {
        val fake = Fake { ok }
        IotdbClient(endpoint, fake).insert(trial.id, "a1", "heart_rate", listOf(TrialRow(1000, mapOf("error" to null))))
        assertTrue(fake.seen.isEmpty())
    }

    @Test fun `refusals say what happened in plain words`() {
        fun failure(answer: (HttpRequest) -> HttpResponse) = assertFailsWith<IotdbFailure> {
            IotdbClient(endpoint, Fake(answer)).insert(trial.id, "a1", "heart_rate", listOf(TrialRow(1000, mapOf("value" to 72.0))))
        }.message!!
        assertTrue("user name or the password" in failure { HttpResponse(401, """{"code":801,"message":"WRONG_LOGIN_PASSWORD"}""") })
        assertTrue("No permissions" in failure { HttpResponse(200, """{"code":803,"message":"No permissions for this operation"}""") })
        assertTrue("could not be reached" in failure { throw IOException("timeout") })
        assertTrue("did not answer as IoTDB" in failure { HttpResponse(200, "<html>a login page</html>") })
        assertTrue("502" in failure { HttpResponse(502, "Bad Gateway") })
    }

    @Test fun `a trial is stored on the server as its canonical text, quotes doubled for the query`() {
        val fake = Fake { ok }
        val anna = TrialProtocol.parse("""{"title":"Anna's lunch","x-prediction":{"track":"glucose","horizon_s":1800}}""")
        IotdbClient(endpoint, fake).register(anna, 1234)
        val request = fake.seen.single()
        assertEquals("http://iotdb.example:18080/rest/v2/nonQuery", request.url)
        val sql = (kotlinx.serialization.json.Json.parseToJsonElement(request.body!!) as kotlinx.serialization.json.JsonObject)["sql"]!!.toString().let {
            kotlinx.serialization.json.Json.decodeFromString<String>(it)
        }
        assertEquals("insert into root.trial_info.${TrialLayout.shortId(anna.id)}(timestamp, protocol) values(1234, '${anna.canonical().replace("'", "''")}')", sql)
        assertTrue("Anna''s lunch" in sql)
    }

    private fun leaderboardOff(name: String, subject: String = "") =
        TrialProtocol.parse("""{"title":"$name","x-leaderboard":"off",$subject"x-tracks":[{"track":"glucose"}]}""")

    @Test fun `with the leaderboard off an invitation reads its own branch, and the host's only when the host streams`() {
        fun reads(trial: TrialProtocol): List<String> {
            val fake = Fake { ok }; IotdbClient(endpoint, fake).invite(trial, "a1", "T-abc-9x")
            return fake.seen.mapNotNull { Regex("grant read_data, read_schema on (root\\.trials\\S*) ").find(it.body!!)?.groupValues?.get(1) }
        }
        val own = leaderboardOff("Own"); val streamed = leaderboardOff("Streamed", "\"x-subject\":\"host\",")
        assertEquals(listOf("${TrialLayout.personPath(own.id, "a1")}.**"), reads(own))
        assertEquals(listOf("${TrialLayout.personPath(streamed.id, "a1")}.**", "${TrialLayout.personPath(streamed.id, TrialProtocol.HOST)}.**"), reads(streamed))
    }

    /** Against a real server, only when one is named: IOTDB_TEST_URL, with its first login root / root. */
    @Test fun `a real IoTDB keeps other people's data from an invitation when the leaderboard is off`() {
        val url = System.getenv("IOTDB_TEST_URL") ?: return
        val root = IotdbClient(TrialEndpoint(url, "root", "root")); val run = System.nanoTime().toString(36)
        for (streamed in listOf(true, false)) for (board in listOf(true, false)) {
            val trial = leaderboardOff("Rights $run", if (streamed) "\"x-subject\":\"host\"," else "").let { if (board) it.copy(leaderboard = true) else it }
            val what = "streamed $streamed, leaderboard $board"
            root.register(trial, 1_000)
            root.claim(trial.id, "setup", "ab12", 1_000)   // as the server's setup, makes the claims database an invitation may not make
            val a = "a$run${if (streamed) 1 else 0}${if (board) 1 else 0}"; val b = "b$a"
            val (mine, other) = listOf(a, b).map { IotdbClient(root.invite(trial, it, "T-abcdefgh-9x")) }
            root.insert(trial.id, TrialProtocol.HOST, "glucose", listOf(TrialRow(2_000, mapOf("value" to 99.0))))
            assertTrue(mine.claim(trial.id, a, "ab12", 1_000), what)
            for ((client, person) in listOf(mine to a, other to b)) client.insert(trial.id, person, "glucose", listOf(TrialRow(3_000, mapOf("value" to 100.0))))
            assertEquals(trial, mine.protocol(trial.id), what)
            fun sees(person: String) = runCatching { mine.readings(trial.id, person, "glucose", 0) }.getOrDefault(emptyList()).isNotEmpty()
            assertEquals(listOf(true, board || streamed, board), listOf(sees(a), sees(TrialProtocol.HOST), sees(b)), "$what: own, host's, other's")
            assertEquals(board, b in runCatching { mine.participants(trial.id) }.getOrDefault(emptySet()), "$what: who else takes part")
            assertEquals(setOf(a, b), root.participants(trial.id) - TrialProtocol.HOST, what)
        }
    }

    @Test fun `an invitation makes a login held to the person's branch, in the order the server needs`() {
        val fake = Fake { ok }
        val made = IotdbClient(endpoint, fake).invite(trial, "a1b2c3d4", "T-abc-9x")
        assertEquals(TrialEndpoint("http://iotdb.example:18080/", "ua1b2c3d4", "T-abc-9x"), made)
        val sent = fake.seen.map { kotlinx.serialization.json.Json.decodeFromString<String>((kotlinx.serialization.json.Json.parseToJsonElement(it.body!!) as kotlinx.serialization.json.JsonObject)["sql"]!!.toString()) }
        assertEquals(listOf(
            "create user ua1b2c3d4 'T-abc-9x'",
            "grant write_data, write_schema on root.trials.t619bf7c9bde5.pa1b2c3d4.** to user ua1b2c3d4",
            "grant read_data, read_schema on root.trials.t619bf7c9bde5.** to user ua1b2c3d4",
            "grant read_data, read_schema on root.trial_info.t619bf7c9bde5.** to user ua1b2c3d4",
            "grant write_data, write_schema, read_data, read_schema on root.trial_claims.t619bf7c9bde5.pa1b2c3d4.** to user ua1b2c3d4"), sent)
        assertTrue(fake.seen.all { it.headers["Authorization"] == "Basic cGhvbmU6czNjcmV0" })
        assertFailsWith<IllegalArgumentException> { IotdbClient(endpoint, Fake { ok }).invite(trial, "a1b2c3d4", "it's") }
        assertFailsWith<IllegalArgumentException> { IotdbClient(endpoint, Fake { ok }).invite(trial, "a.b", "T-abc-9x") }
    }

    @Test fun `a login that may not create others is told so`() {
        val refused = assertFailsWith<IotdbFailure> {
            IotdbClient(endpoint, Fake { HttpResponse(200, """{"code":803,"message":"No permissions for this operation, please add privilege SECURITY"}""") }).invite(trial, "a1b2c3d4", "T-abc-9x")
        }
        assertTrue("could not be made" in refused.message!! && "SECURITY" in refused.message!!)
    }

    @Test fun `the first phone to claim an invitation holds it and a second one does not`() {
        fun first(device: String) = HttpResponse(200, """{"expressions":["root.trial_claims.t619bf7c9bde5.pa1b2c3d4.device"],"timestamps":[5],"values":[["$device"]]}""")
        val mark = TrialLayout.claimMark(trial.id, "00aa11bb22cc33dd")
        val mine = Fake { if ("nonQuery" in it.url) ok else first(mark) }
        assertTrue(IotdbClient(endpoint, mine).claim(trial.id, "a1b2c3d4", "00aa11bb22cc33dd", 9))
        assertTrue("insert into root.trial_claims.t619bf7c9bde5.pa1b2c3d4(timestamp, device) values(9, '$mark')" in mine.seen.first().body!!)
        assertEquals(2, mine.seen.size)
        assertTrue("order by time limit 1" in mine.seen.last().body!!)
        assertFalse(IotdbClient(endpoint, Fake { if ("nonQuery" in it.url) ok else first("ffff000011112222") }).claim(trial.id, "a1b2c3d4", "00aa11bb22cc33dd", 9))
        assertFailsWith<IllegalArgumentException> { IotdbClient(endpoint, Fake { ok }).claim(trial.id, "a1b2c3d4", "x'; drop", 9) }
    }

    @Test fun `one phone leaves another mark in every trial, and never its own token`() {
        val token = "00aa11bb22cc33dd"
        val marks = listOf(trial.id, "f".repeat(64)).map { TrialLayout.claimMark(it, token) }
        assertEquals(2, marks.toSet().size)
        assertTrue(marks.all { it.length == 32 && token !in it })
        assertEquals(marks[0], TrialLayout.claimMark(trial.id, token))
    }

    @Test fun `a claim made with the bare token by an older version stays this phone's, and the mark replaces it`() {
        val old = """{"expressions":["root.trial_claims.t619bf7c9bde5.pa1b2c3d4.device"],"timestamps":[5],"values":[["00aa11bb22cc33dd"]]}"""
        val fake = Fake { if ("nonQuery" in it.url) ok else HttpResponse(200, old) }
        assertTrue(IotdbClient(endpoint, fake).claim(trial.id, "a1b2c3d4", "00aa11bb22cc33dd", 9))
        assertTrue("values(5, '${TrialLayout.claimMark(trial.id, "00aa11bb22cc33dd")}')" in fake.seen.last().body!!)
        assertFalse(IotdbClient(endpoint, fake).claim(trial.id, "a1b2c3d4", "ffff000011112222", 9))
    }

    /** Against a real server, only when one is named (IOTDB_TEST_URL). */
    @Test fun `a real IoTDB refuses an invitation another trial's file, and keeps an old claim for the same phone`() {
        val url = System.getenv("IOTDB_TEST_URL") ?: return
        val root = IotdbClient(TrialEndpoint(url, "root", "root")); val run = System.nanoTime().toString(36)
        val (first, second) = listOf("One $run", "Two $run").map { leaderboardOff(it) }
        root.register(first, 1_000); root.register(second, 1_000)
        root.claim(first.id, "setup", "ab12", 1_000)
        val person = "c$run"; val mine = IotdbClient(root.invite(first, person, "T-abcdefgh-9x"))
        assertEquals(first, mine.protocol(first.id))
        assertEquals(second, root.protocol(second.id))
        assertNull(runCatching { mine.protocol(second.id) }.getOrNull(), "another trial's file")
        assertTrue(second.title !in runCatching { mine.query("select last protocol from root.trial_info.*").toString() }.getOrDefault(""), "all trials' files")
        // A claim as an older version wrote it: the token itself.
        val path = TrialLayout.claimPath(first.id, person)
        val old = kotlinx.serialization.json.buildJsonObject { put("sql", kotlinx.serialization.json.JsonPrimitive("insert into $path(timestamp, device) values(500, 'ab12')")) }
        val auth = "Basic " + java.util.Base64.getEncoder().encodeToString("root:root".toByteArray())
        glucowatch.core.UrlConnectionTransport(8_000, 15_000).execute(glucowatch.core.HttpRequest("POST", "$url/rest/v2/nonQuery", mapOf("Authorization" to auth, "Content-Type" to "application/json"), old.toString()))
        assertTrue("ab12" in root.query("select device from $path").toString())
        assertTrue(mine.claim(first.id, person, "ab12", 2_000), "the same phone")
        assertTrue("\"ab12\"" !in root.query("select device from $path").toString(), "the token is gone")
        assertTrue(mine.claim(first.id, person, "ab12", 3_000), "the same phone again")
        assertFalse(mine.claim(first.id, person, "cd34", 4_000), "another phone")
    }

    @Test fun `the people who sent something are read from the trial's devices`() {
        val root = "root.trials.t619bf7c9bde5"
        val fake = Fake { HttpResponse(200, """{"column_names":["Device","IsAligned","Template","TTL(ms)"],"values":[["$root.pa1b2c3d4.glucose","$root.pa1b2c3d4.heart_rate","$root.pe5f6a7b8.glucose"],["false","false","false"],["trial_track","trial_track","trial_track"],["INF","INF","INF"]]}""") }
        assertEquals(setOf("a1b2c3d4", "e5f6a7b8"), IotdbClient(endpoint, fake).participants(trial.id))
        assertTrue("show devices $root.**" in fake.seen.single().body!!)
        assertEquals(emptySet(), IotdbClient(endpoint, Fake { HttpResponse(200, """{"column_names":[],"values":[]}""") }).participants(trial.id))
    }

    @Test fun `each person's completion is read from the latest rows their phone sent, all three at one time`() {
        val root = "root.trials.t619bf7c9bde5"
        val fake = Fake { HttpResponse(200, """{"expressions":null,"column_names":["Timeseries","Value","DataType"],"timestamps":[6000,6000,6000],""" +
            """"values":[["$root.pa1.completion_asked.value","$root.pa1.completion_answered.value","$root.pa1.completion_skipped.value"],["12.0","7.0","2.0"],["FLOAT","FLOAT","FLOAT"]]}""") }
        val read = IotdbClient(endpoint, fake).completions(trial.id)
        assertEquals(mapOf("a1" to ReportedCompletion(Completion(12, 7, 2), 6000)), read)
        assertEquals(58, read.getValue("a1").completion.percent)
        assertTrue("select last value from $root.*.completion_asked, $root.*.completion_answered, $root.*.completion_skipped" in fake.seen.single().body!!)
        assertEquals(emptyMap(), IotdbClient(endpoint, Fake { HttpResponse(200, """{"expressions":null,"column_names":["Timeseries","Value","DataType"],"timestamps":[],"values":[[],[],[]]}""") }).completions(trial.id))
    }

    @Test fun `a report cut short after any of its three writes is never mixed with the one before (gluco-astra 654769485)`() {
        val root = "root.trials.t619bf7c9bde5"
        val branch = "$root.pa1"
        val names = listOf("completion_asked", "completion_answered", "completion_skipped")
        // The earlier report at 5000 was 10 asked, 6 answered, 1 skipped; the new one at 9000 is 12, 7, 2, written in this order.
        val old = listOf(10, 6, 1); val new = listOf(12, 7, 2)
        for (written in 1..3) {
            val latestTime = names.indices.map { if (it < written) 9000 else 5000 }
            val latestValue = names.indices.map { if (it < written) new[it] else old[it] }
            val history = """{"expressions":[${names.joinToString(",") { "\"$branch.$it.value\"" }}],"column_names":null,"timestamps":[9000,5000],""" +
                """"values":[${names.indices.joinToString(",") { "[${if (it < written) new[it].toString() + ".0" else "null"},${old[it]}.0]" }}]}"""
            val fake = Fake { request ->
                if ("select last" in request.body!!) HttpResponse(200, """{"expressions":null,"column_names":["Timeseries","Value","DataType"],"timestamps":[${latestTime.joinToString(",")}],""" +
                    """"values":[[${names.joinToString(",") { "\"$branch.$it.value\"" }}],[${latestValue.joinToString(",") { "\"$it.0\"" }}],["FLOAT","FLOAT","FLOAT"]]}""")
                else HttpResponse(200, history)
            }
            val expected = if (written == 3) ReportedCompletion(Completion(12, 7, 2), 9000) else ReportedCompletion(Completion(10, 6, 1), 5000)
            assertEquals(mapOf("a1" to expected), IotdbClient(endpoint, fake).completions(trial.id), "after write $written")
        }
    }

    @Test fun `a participant's completion goes as three small devices with its counts`() {
        val rows = Completion(12, 7, 2).rows(9000)
        assertEquals(listOf("completion_asked", "completion_answered", "completion_skipped"), rows.map { it.track })
        assertEquals(listOf(12.0, 7.0, 2.0), rows.map { it.rows.single().values.getValue(TrialLayout.VALUE) })
        assertTrue(rows.all { it.rows.single().timeMs == 9000L })
    }

    @Test fun `reachable is true only when IoTDB answers its ping`() {
        assertTrue(IotdbClient(endpoint, Fake { ok }).reachable())
        assertFalse(IotdbClient(endpoint, Fake { HttpResponse(404, "") }).reachable())
        assertFalse(IotdbClient(endpoint, Fake { throw IOException("down") }).reachable())
    }

    @Test fun `the trial file kept on the server is read back, and one that does not hash to its id is refused`() {
        fun stored(text: String) = HttpResponse(200, """{"expressions":["Timeseries","Value","DataType"],"timestamps":[1],"values":[["root.trial_info.t619bf7c9bde5.protocol"],[${kotlinx.serialization.json.JsonPrimitive(text)}],["TEXT"]]}""")
        val fake = Fake { stored(trial.canonical()) }
        assertEquals(trial, IotdbClient(endpoint, fake).protocol(trial.id))
        assertTrue("root.trial_info.t619bf7c9bde5" in fake.seen.single().body!!)
        val other = TrialProtocol.parse("""{"title":"Another","x-prediction":{"track":"heart_rate","start_in_s":60,"horizon_s":180,"step_s":15,"smooth_s":30}}""")
        assertNull(IotdbClient(endpoint, Fake { stored(other.canonical()) }).protocol(trial.id))
        assertNull(IotdbClient(endpoint, Fake { HttpResponse(200, """{"expressions":[],"timestamps":[],"values":[]}""") }).protocol(trial.id))
    }

    @Test fun `a server without a storage node is said plainly, with who can fix it`() {
        val said = IotdbClient.plain("DataNode is not enough, please register more. Current DataNodes: [], replicationFactor: 1")
        assertTrue(said.startsWith("the server is not ready to store data"), said)
        assertTrue("whoever runs the server" in said && "replicationFactor" in said, said)
        assertEquals("some other refusal", IotdbClient.plain("some other refusal"))
    }

    @Test fun `a server with no running storage node is caught before a trial is made, but not for a login that may not look`() {
        fun problem(answer: String) = IotdbClient(endpoint, Fake { HttpResponse(200, answer) }).storageProblem()
        val none = """{"expressions":null,"column_names":["NodeID","Status","RpcAddress"],"values":[[],[],[]]}"""
        val down = """{"expressions":null,"column_names":["NodeID","Status","RpcAddress"],"values":[[1],["Unknown"],["10.0.0.2"]]}"""
        val up = """{"expressions":null,"column_names":["NodeID","Status","RpcAddress"],"values":[[1],["Running"],["10.0.0.2"]]}"""
        assertTrue(problem(none)!!.contains("cannot store data"))
        assertTrue(problem(down)!!.contains("cannot store data"))
        assertNull(problem(up))
        assertNull(problem("""{"code":803,"message":"No permissions for this operation"}"""))
    }
}
