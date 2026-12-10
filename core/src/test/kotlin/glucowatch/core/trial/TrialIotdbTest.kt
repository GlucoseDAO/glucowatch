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
    private val trial = TrialProtocol.parse("""{"title":"Squats and pulse","x-prediction":{"track":"heart_rate"}}""")
    private val endpoint = IotdbEndpoint("http://iotdb.example:18080/", "phone", "s3cret")

    private class Fake(val answer: (HttpRequest) -> HttpResponse) : HttpTransport {
        val seen = mutableListOf<HttpRequest>()
        override fun execute(request: HttpRequest): HttpResponse { seen += request; return answer(request) }
    }
    private val ok = HttpResponse(200, """{"code":200,"message":"SUCCESS_STATUS"}""")

    @Test fun `paths carry the short id, and a person id cannot smuggle a path`() {
        assertEquals("root.trials.t717e7500a591", TrialLayout.trialPath(trial.id))
        assertEquals("root.trials.t717e7500a591.pa1b2c3d4", TrialLayout.personPath(trial.id, "a1b2c3d4"))
        for (bad in listOf("a.b", "a b", "a'", "**", "", "é")) assertFailsWith<IllegalArgumentException>(bad) { TrialLayout.personPath(trial.id, bad) }
    }

    @Test fun `the insert body matches the Python tool's, types stated`() {
        val body = TrialLayout.insertBody("root.trials.t1.pa", listOf(
            TrialRow(1000, mapOf("heart_rate" to 72.0)),
            TrialRow(61000, mapOf("guess" to 90.0, "guess_made" to 1000.0)),
            TrialRow(62000, mapOf("error" to 2.0, "base_error" to null)),
            TrialRow(63000, mapOf("base_error" to null)), TrialRow(64000, mapOf("truth" to Double.NaN))))
        assertEquals("""{"devices":["root.trials.t1.pa","root.trials.t1.pa","root.trials.t1.pa"],"timestamps":[1000,61000,62000],""" +
            """"measurements_list":[["heart_rate"],["guess","guess_made"],["error"]],""" +
            """"data_types_list":[["FLOAT"],["FLOAT","INT64"],["FLOAT"]],"values_list":[[72.0],[90.0,1000],[2.0]],"is_aligned":false}""", body.toString())
    }

    @Test fun `an insert posts to the records address with the user's login and never logs the password`() {
        val fake = Fake { ok }
        IotdbClient(endpoint, fake).insert(trial.id, "a1b2c3d4", listOf(TrialRow(1000, mapOf("heart_rate" to 72.0))))
        val request = fake.seen.single()
        assertEquals("POST" to "http://iotdb.example:18080/rest/v2/insertRecords", request.method to request.url)
        assertEquals("Basic cGhvbmU6czNjcmV0", request.headers["Authorization"])
        assertTrue("root.trials.t717e7500a591.pa1b2c3d4" in request.body!!)
        assertFalse("s3cret" in endpoint.toString())
    }

    @Test fun `nothing is sent for rows with no values`() {
        val fake = Fake { ok }
        IotdbClient(endpoint, fake).insert(trial.id, "a1", listOf(TrialRow(1000, mapOf("error" to null))))
        assertTrue(fake.seen.isEmpty())
    }

    @Test fun `refusals say what happened in plain words`() {
        fun failure(answer: (HttpRequest) -> HttpResponse) = assertFailsWith<IotdbFailure> {
            IotdbClient(endpoint, Fake(answer)).insert(trial.id, "a1", listOf(TrialRow(1000, mapOf("heart_rate" to 72.0))))
        }.message!!
        assertTrue("user name or the password" in failure { HttpResponse(401, """{"code":801,"message":"WRONG_LOGIN_PASSWORD"}""") })
        assertTrue("No permissions" in failure { HttpResponse(200, """{"code":803,"message":"No permissions for this operation"}""") })
        assertTrue("could not be reached" in failure { throw IOException("timeout") })
        assertTrue("did not answer as IoTDB" in failure { HttpResponse(200, "<html>a login page</html>") })
        assertTrue("502" in failure { HttpResponse(502, "Bad Gateway") })
    }

    @Test fun `reachable is true only when IoTDB answers its ping`() {
        assertTrue(IotdbClient(endpoint, Fake { ok }).reachable())
        assertFalse(IotdbClient(endpoint, Fake { HttpResponse(404, "") }).reachable())
        assertFalse(IotdbClient(endpoint, Fake { throw IOException("down") }).reachable())
    }

    @Test fun `the trial file kept on the server is read back, and one that does not hash to its id is refused`() {
        fun stored(text: String) = HttpResponse(200, """{"expressions":["Timeseries","Value","DataType"],"timestamps":[1],"values":[["root.trial_info.t717e7500a591.protocol"],[${kotlinx.serialization.json.JsonPrimitive(text)}],["TEXT"]]}""")
        val fake = Fake { stored(trial.canonical()) }
        assertEquals(trial, IotdbClient(endpoint, fake).protocol(trial.id))
        assertTrue("root.trial_info.t717e7500a591" in fake.seen.single().body!!)
        val other = TrialProtocol.parse("""{"title":"Another","x-prediction":{"track":"heart_rate"}}""")
        assertNull(IotdbClient(endpoint, Fake { stored(other.canonical()) }).protocol(trial.id))
        assertNull(IotdbClient(endpoint, Fake { HttpResponse(200, """{"expressions":[],"timestamps":[],"values":[]}""") }).protocol(trial.id))
    }
}
