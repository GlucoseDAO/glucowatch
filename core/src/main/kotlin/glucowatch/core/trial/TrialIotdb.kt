package glucowatch.core.trial

import glucowatch.core.HttpRequest
import glucowatch.core.HttpTransport
import glucowatch.core.UrlConnectionTransport
import java.io.IOException
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Where a trial's records go: an Apache IoTDB, reached by its REST API (docs/citizen-trials.md). The person
 * or the trial's organiser gives the address and a user that may write; the app knows no server by name.
 */
data class IotdbEndpoint(val url: String, val user: String, val password: String) {
    override fun toString() = "IotdbEndpoint(url=$url, user=$user, password=redacted)"
}

/** One row for IoTDB: a time in epoch milliseconds and the series written at it. A null value is left out. */
data class TrialRow(val timeMs: Long, val values: Map<String, Double?>)

/** IoTDB refused or could not be reached; the text is for the person. */
class IotdbFailure(message: String) : IOException(message)

/**
 * How a trial is laid out in IoTDB, the same for every tool (`scripts/trial_iotdb.py` holds the same layout):
 *
 *     root.trials.t<id>.p<person>.<track>      a reading
 *     root.trials.t<id>.p<person>.guess        one point of a drawn curve, stored at the moment it is about
 *     root.trials.t<id>.p<person>.guess_made   beside each such point: when the curve was locked, epoch ms
 *     root.trials.t<id>.p<person>.truth        what really was at that moment, by the trial's smoothing rule
 *     root.trials.t<id>.p<person>.error        |guess - truth| at that moment
 *     root.trials.t<id>.p<person>.base_error   the same for "no change"
 *
 * <id> is the first 12 hex digits of the trial's id; <person> is a pseudonym of letters and digits.
 */
object TrialLayout {
    const val GUESS = "guess"
    const val GUESS_MADE = "guess_made"
    const val TRUTH = "truth"
    const val ERROR = "error"
    const val BASE_ERROR = "base_error"

    fun trialPath(trialId: String): String = "root.trials.t${trialId.take(12)}"

    fun personPath(trialId: String, person: String): String {
        require(person.isNotEmpty() && person.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }) { "A person id is letters and digits" }
        return "${trialPath(trialId)}.p$person"
    }

    /**
     * The body of IoTDB's REST `insertRecords` for one device. `guess_made` is a whole number of
     * milliseconds and every other series a decimal, as the trial's template in IoTDB says; with the types
     * stated here, a series is created right even where no template was set up.
     */
    fun insertBody(device: String, rows: List<TrialRow>): JsonObject {
        val kept = rows.map { row -> row.timeMs to row.values.filterValues { it != null && it.isFinite() } }.filter { it.second.isNotEmpty() }
        return buildJsonObject {
            put("devices", buildJsonArray { kept.forEach { add(JsonPrimitive(device)) } })
            put("timestamps", buildJsonArray { kept.forEach { add(JsonPrimitive(it.first)) } })
            put("measurements_list", buildJsonArray { kept.forEach { (_, values) -> add(buildJsonArray { values.keys.forEach { add(JsonPrimitive(it)) } }) } })
            put("data_types_list", buildJsonArray {
                kept.forEach { (_, values) -> add(buildJsonArray { values.keys.forEach { add(JsonPrimitive(if (it == GUESS_MADE) "INT64" else "FLOAT")) } }) }
            })
            put("values_list", buildJsonArray {
                kept.forEach { (_, values) -> add(buildJsonArray {
                    values.forEach { (name, value) -> add(if (name == GUESS_MADE) JsonPrimitive(value!!.toLong()) else JsonPrimitive(value!!)) }
                }) }
            })
            put("is_aligned", false)
        }
    }
}

/** Talks to one IoTDB over REST. [transport] is the app's plain HTTP transport, or a fake in tests. */
class IotdbClient(private val endpoint: IotdbEndpoint, private val transport: HttpTransport = UrlConnectionTransport(8_000, 15_000)) {
    private val base = endpoint.url.trim().trimEnd('/')
    private val auth = "Basic " + Base64.getEncoder().encodeToString("${endpoint.user}:${endpoint.password}".toByteArray(Charsets.UTF_8))

    private fun call(path: String, body: String?): JsonObject {
        val headers = mapOf("Authorization" to auth) + if (body != null) mapOf("Content-Type" to "application/json") else emptyMap()
        val response = try {
            transport.execute(HttpRequest(if (body == null) "GET" else "POST", base + path, headers, body))
        } catch (e: IOException) {
            throw IotdbFailure("The trial's server could not be reached: ${e.message ?: e.javaClass.simpleName}")
        }
        if (response.status == 401) throw IotdbFailure("The trial's server refused the user name or the password")
        val json = runCatching { Json.parseToJsonElement(response.body) as JsonObject }.getOrNull()
        if (response.status !in 200..299) throw IotdbFailure("The trial's server answered ${response.status}: ${json?.get("message")?.jsonPrimitive?.content ?: response.body.take(120)}")
        return json ?: throw IotdbFailure("The trial's server did not answer as IoTDB does")
    }

    private fun accepted(answer: JsonObject, what: String) {
        val code = (answer["code"] as? JsonPrimitive)?.takeIf { !it.isString }?.int
        if (code != 200) throw IotdbFailure("$what: ${answer["message"]?.jsonPrimitive?.content ?: "refused"}")
    }

    /** True when an IoTDB answers at the address. */
    fun reachable(): Boolean = runCatching { accepted(call("/ping", null), "ping") }.isSuccess

    /** Writes [rows] for one person of one trial. Nothing is sent for an empty list. */
    fun insert(trialId: String, person: String, rows: List<TrialRow>) {
        val body = TrialLayout.insertBody(TrialLayout.personPath(trialId, person), rows)
        if (body["timestamps"]!!.jsonArray.isEmpty()) return
        accepted(call("/rest/v2/insertRecords", body.toString()), "The readings were not taken")
    }

    /** Runs a query and gives IoTDB's own answer: `expressions`, `timestamps` and `values`, one list per column. */
    fun query(sql: String): JsonObject {
        val answer = call("/rest/v2/query", buildJsonObject { put("sql", sql) }.toString())
        if ("code" in answer && (answer["code"] as? JsonPrimitive)?.content != "200") throw IotdbFailure(answer["message"]?.jsonPrimitive?.content ?: "The query was refused")
        return answer
    }

    /** The trial file kept on this server for [trialId], or null when it was never registered there. */
    fun protocol(trialId: String): TrialProtocol? {
        val values = query("select last protocol from root.trial_info.t${trialId.take(12)}")["values"] as? JsonArray ?: return null
        val text = (values.getOrNull(1) as? JsonArray)?.firstOrNull()?.jsonPrimitive?.content ?: return null
        return runCatching { TrialProtocol.parse(text) }.getOrNull()?.takeIf { it.id.take(12) == trialId.take(12) }
    }
}
