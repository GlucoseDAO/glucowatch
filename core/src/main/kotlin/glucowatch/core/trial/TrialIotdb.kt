package glucowatch.core.trial

import glucowatch.core.HttpRequest
import glucowatch.core.HttpTransport
import glucowatch.core.UrlConnectionTransport
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** IoTDB refused or could not be reached; the text is for the person. */
class IotdbFailure(message: String, refused: Boolean = false) : TrialFailure(message, refused)

/**
 * How a trial is laid out in IoTDB, the same for every tool (`scripts/trial_iotdb.py` holds the same layout).
 * Each person has one device per track:
 *
 *     root.trials.t<id>.p<person>.<track>.value        a reading
 *     root.trials.t<id>.p<person>.<track>.guess        one point of a drawn curve, stored at the moment it is about
 *     root.trials.t<id>.p<person>.<track>.guess_made   beside each such point: when the curve was locked, epoch ms
 *     root.trials.t<id>.p<person>.<track>.truth        what really was at that moment, by the track's smoothing rule
 *     root.trials.t<id>.p<person>.<track>.error        |guess - truth| at that moment
 *     root.trials.t<id>.p<person>.<track>.base_error   the same for "no change"
 *     root.trials.t<id>.p<person>.<task>.asked_for     beside an answer: the asking it answers (a time of day it fell due, or the event it follows), epoch ms
 *     root.trials.t<id>.p<person>.consent.given        1 when the person agreed to the trial's consent form, 0 when they withdrew
 *     root.trial_info.t<id>.protocol                   the trial file itself, as text
 *     root.trial_claims.t<id>.p<person>.device         which phone took a per-person invitation
 *
 * <id> is the first 12 hex digits of the trial's id; <person> is a pseudonym of letters and digits.
 */
object TrialLayout {
    /** The device of a person's consent record, beside their tracks: [GIVEN] is 1 when they agreed, 0 when they withdrew. */
    const val CONSENT = "consent"
    const val GIVEN = "given"
    const val VALUE = "value"
    const val GUESS = "guess"
    const val GUESS_MADE = "guess_made"
    const val TRUTH = "truth"
    const val ERROR = "error"
    const val BASE_ERROR = "base_error"
    /** Beside an answer to an "at" or "after" task: the time of day it fell due, or the event it follows, epoch ms. */
    const val ASKED_FOR = "asked_for"
    /**
     * The devices, beside a person's tracks, where their phone writes how much of the trial's questions they did
     * ([Completion]): one number under [VALUE] in each, the latest row being the current count.
     */
    const val COMPLETION_ASKED = "completion_asked"
    const val COMPLETION_ANSWERED = "completion_answered"
    const val COMPLETION_SKIPPED = "completion_skipped"
    /** Names a trial may not give a track or a question, since the app writes devices of its own under them. */
    val RESERVED = setOf(CONSENT, COMPLETION_ASKED, COMPLETION_ANSWERED, COMPLETION_SKIPPED)
    /** The series written as whole milliseconds; every other one is a decimal. */
    val WHOLE = setOf(GUESS_MADE, ASKED_FOR)

    fun shortId(trialId: String): String = "t${trialId.take(12)}"

    fun trialPath(trialId: String): String = "root.trials.${shortId(trialId)}"

    private fun plain(text: String, extra: Char? = null) = text.isNotEmpty() && text.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == extra }

    fun personPath(trialId: String, person: String): String {
        require(plain(person)) { "A person id is letters and digits" }
        return "${trialPath(trialId)}.p$person"
    }

    /** Where the phone that took an invitation leaves its mark; outside the templated branch, so it can hold text. */
    fun claimPath(trialId: String, person: String): String {
        require(plain(person)) { "A person id is letters and digits" }
        return "root.trial_claims.${shortId(trialId)}.p$person"
    }

    /** Where the trial file is kept, apart from every other trial's. */
    fun infoPath(trialId: String): String = "root.trial_info.${shortId(trialId)}"

    /**
     * The mark a phone leaves in one trial's claims: made from the phone's own token and the trial's id, so whoever reads
     * the claims of two trials cannot see that one phone took part in both.
     */
    fun claimMark(trialId: String, device: String): String =
        MessageDigest.getInstance("SHA-256").digest("$trialId:$device".toByteArray()).take(16).joinToString("") { "%02x".format(it) }

    /** The device one person's readings and guesses of one track are written to. */
    fun trackPath(trialId: String, person: String, track: String): String {
        require(plain(track, '_')) { "A track name is letters, digits and _" }
        return "${personPath(trialId, person)}.$track"
    }

    /**
     * The body of IoTDB's REST `insertRecords` for one device. `guess_made` and `asked_for` are whole numbers of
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
                kept.forEach { (_, values) -> add(buildJsonArray { values.keys.forEach { add(JsonPrimitive(if (it in WHOLE) "INT64" else "FLOAT")) } }) }
            })
            put("values_list", buildJsonArray {
                kept.forEach { (_, values) -> add(buildJsonArray {
                    values.forEach { (name, value) -> add(if (name in WHOLE) JsonPrimitive(value!!.toLong()) else JsonPrimitive(value!!)) }
                }) }
            })
            put("is_aligned", false)
        }
    }
}

/**
 * The Apache IoTDB backend: talks to one IoTDB over its REST API. [transport] is the app's plain HTTP
 * transport, or a fake in tests.
 */
class IotdbClient(private val endpoint: TrialEndpoint, private val transport: HttpTransport = UrlConnectionTransport(8_000, 15_000)) : TrialBackend {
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
        if (response.status !in 200..299) throw IotdbFailure("The trial's server answered ${response.status}: ${said(json) ?: response.body.take(120)}")
        return json ?: throw IotdbFailure("The trial's server did not answer as IoTDB does")
    }

    /** The server's own words for what went wrong, when it gave any, with the ones a person can act on put plainly. */
    private fun said(answer: JsonObject?): String? = (answer?.get("message") as? JsonPrimitive)?.content?.take(300)?.let(::plain)

    internal companion object {
        /**
         * IoTDB's own words where they mean the server itself is broken, not anything the person typed: then the
         * fix is with whoever runs the server, which the person must be told. The original stays at the end.
         */
        fun plain(said: String): String = when {
            "DataNode is not enough" in said || "Current DataNodes: []" in said ->
                "the server is not ready to store data (its IoTDB storage node is not running). Ask whoever runs the server to restart it. Server said: $said"
            else -> said
        }
    }

    private fun accepted(answer: JsonObject, what: String) {
        val code = (answer["code"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull()
        if (code != 200) throw IotdbFailure("$what: ${said(answer) ?: "refused"}", refused = true)
    }

    /**
     * IoTDB keeps data on its DataNodes: with none running it answers every query and stores nothing. A login that
     * may not list them gets null (cannot tell), never a false alarm.
     */
    override fun storageProblem(): String? {
        val answer = runCatching { query("show datanodes") }.getOrNull() ?: return null
        val columns = (answer["column_names"] as? JsonArray)?.map { it.jsonPrimitive.content } ?: return null
        val values = answer["values"] as? JsonArray ?: return null
        val status = columns.indexOf("Status").takeIf { it >= 0 }?.let { values.getOrNull(it) as? JsonArray }
            ?.map { it.jsonPrimitive.content } ?: (values.firstOrNull() as? JsonArray)?.map { "Running" }.orEmpty()
        return if (status.none { it.equals("Running", ignoreCase = true) })
            "The trial server is up but cannot store data: its IoTDB storage node is not running. Ask whoever runs the server to restart it."
        else null
    }

    /** True when an IoTDB answers at the address. */
    override fun reachable(): Boolean = runCatching { accepted(call("/ping", null), "ping") }.isSuccess

    /** Writes [rows] of one track for one person of one trial. Nothing is sent for an empty list. */
    override fun insert(trialId: String, person: String, track: String, rows: List<TrialRow>) {
        val body = TrialLayout.insertBody(TrialLayout.trackPath(trialId, person, track), rows)
        if (body["timestamps"]!!.jsonArray.isEmpty()) return
        accepted(call("/rest/v2/insertRecords", body.toString()), "The readings were not taken")
    }

    /** Runs a query and gives IoTDB's own answer: `expressions`, `timestamps` and `values`, one list per column. */
    fun query(sql: String): JsonObject {
        val answer = call("/rest/v2/query", buildJsonObject { put("sql", sql) }.toString())
        if ("code" in answer && (answer["code"] as? JsonPrimitive)?.content != "200") throw IotdbFailure(said(answer) ?: "The query was refused")
        return answer
    }

    /**
     * Stores the trial file on the server, so everyone who knows its id reads the same rules. The writing
     * user may do it: a new trial needs nothing from the server's administrator.
     */
    override fun register(trial: TrialProtocol, nowMs: Long) {
        val text = trial.canonical().replace("'", "''")
        val sql = "insert into ${TrialLayout.infoPath(trial.id)}(timestamp, protocol) values($nowMs, '$text')"
        accepted(call("/rest/v2/nonQuery", buildJsonObject { put("sql", sql) }.toString()), "The trial was not stored")
    }

    override fun readings(trialId: String, person: String, track: String, fromMs: Long): List<TrialReading> {
        val device = TrialLayout.trackPath(trialId, person, track)
        val answer = try {
            query("select ${TrialLayout.VALUE} from $device where time >= $fromMs")
        } catch (e: IotdbFailure) {
            // Nothing streamed yet: IoTDB has no such series and says so; that is no reading, not a failure.
            if (e.message.orEmpty().contains("does not exist", ignoreCase = true) || e.message.orEmpty().contains("not exist", ignoreCase = true)) return emptyList()
            throw e
        }
        val times = (answer["timestamps"] as? JsonArray)?.map { it.jsonPrimitive.content.toLong() } ?: return emptyList()
        val values = ((answer["values"] as? JsonArray)?.firstOrNull() as? JsonArray) ?: return emptyList()
        return times.indices.mapNotNull { i ->
            val v = (values.getOrNull(i) as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()
            v?.takeIf { it.isFinite() }?.let { TrialReading(times[i], it) }
        }.sortedBy { it.timeMs }
    }

    override fun standings(trialId: String, track: String): List<TrialStanding> {
        require(track.isNotEmpty() && track.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' }) { "A track name is letters, digits and _" }
        val root = TrialLayout.trialPath(trialId)
        val answer = query("select count(${TrialLayout.ERROR}), avg(${TrialLayout.ERROR}), avg(${TrialLayout.BASE_ERROR}) from $root.*.$track align by device")
        val columns = (answer["values"] as? JsonArray)?.map { it as? JsonArray } ?: return emptyList()
        if (columns.size < 4 || columns.any { it == null }) return emptyList()
        fun number(column: Int, row: Int) = (columns[column]!!.getOrNull(row) as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.takeIf { it.isFinite() }
        val rows = columns[0]!!.indices.mapNotNull { row ->
            // A device is root.trials.t<id>.p<person>.<track>: the person is the part after the trial's.
            val person = (columns[0]!![row] as? JsonPrimitive)?.content?.removePrefix("$root.")?.substringBefore('.')
                ?.takeIf { it.startsWith("p") && it.length > 1 }?.drop(1) ?: return@mapNotNull null
            if (person == TrialProtocol.HOST) return@mapNotNull null
            TrialStanding(person, number(1, row)?.toInt() ?: 0, number(2, row), number(3, row))
        }
        return rows.sortedWith(compareBy({ it.meanError == null }, { it.meanError ?: 0.0 }, { -it.scored }))
    }

    /**
     * Each person's latest complete report: the three counts their phone wrote at one time. A report cut short
     * (the phone wrote the asked count, then lost the network before the others) is never mixed with an older one:
     * the person's last report whose three rows share one time stands until a complete newer one arrives.
     */
    override fun completions(trialId: String): Map<String, ReportedCompletion> {
        val root = TrialLayout.trialPath(trialId)
        val names = listOf(TrialLayout.COMPLETION_ASKED, TrialLayout.COMPLETION_ANSWERED, TrialLayout.COMPLETION_SKIPPED)
        val answer = try { query("select last ${TrialLayout.VALUE} from " + names.joinToString(", ") { "$root.*.$it" }) }
            catch (e: IotdbFailure) { if (e.message.orEmpty().contains("not exist", ignoreCase = true)) return emptyMap() else throw e }
        val times = (answer["timestamps"] as? JsonArray)?.map { it.jsonPrimitive.content.toLong() } ?: return emptyMap()
        val columns = (answer["values"] as? JsonArray)?.map { it as? JsonArray } ?: return emptyMap()
        val series = columns.getOrNull(0) ?: return emptyMap()
        val values = columns.getOrNull(1) ?: return emptyMap()
        // Each row is one series, root.trials.t<id>.p<person>.<device>.value, and its latest value.
        val byPerson = mutableMapOf<String, MutableMap<String, Pair<Long, Int>>>()
        series.indices.forEach { i ->
            val path = (series[i] as? JsonPrimitive)?.content?.removePrefix("$root.") ?: return@forEach
            val person = path.substringBefore('.').takeIf { it.startsWith("p") && it.length > 1 }?.drop(1) ?: return@forEach
            val device = path.substringAfter('.').substringBefore('.')
            val number = count(values.getOrNull(i)) ?: return@forEach
            byPerson.getOrPut(person) { mutableMapOf() }[device] = (times.getOrNull(i) ?: 0L) to number
        }
        return byPerson.mapNotNull { (person, got) ->
            val latest = names.map { got[it] }
            val report = if (latest.all { it != null } && latest.map { it!!.first }.toSet().size == 1)
                ReportedCompletion(Completion(latest[0]!!.second, latest[1]!!.second, latest[2]!!.second), latest[0]!!.first)
            else lastComplete(trialId, person)
            report?.let { person to it }
        }.toMap()
    }

    /** One person's latest report whose three counts share one time, read back through their recent rows; null when there is none. */
    private fun lastComplete(trialId: String, person: String): ReportedCompletion? {
        val branch = TrialLayout.personPath(trialId, person)
        val names = listOf(TrialLayout.COMPLETION_ASKED, TrialLayout.COMPLETION_ANSWERED, TrialLayout.COMPLETION_SKIPPED)
        val answer = runCatching { query("select ${TrialLayout.VALUE} from " + names.joinToString(", ") { "$branch.$it" } + " order by time desc limit 200") }.getOrNull() ?: return null
        val times = (answer["timestamps"] as? JsonArray)?.map { it.jsonPrimitive.content.toLong() } ?: return null
        val expressions = (answer["expressions"] as? JsonArray)?.map { it.jsonPrimitive.content } ?: return null
        val columns = (answer["values"] as? JsonArray)?.map { it as? JsonArray } ?: return null
        val at = names.map { name -> expressions.indexOfFirst { it == "$branch.$name.${TrialLayout.VALUE}" }.takeIf { it >= 0 } ?: return null }
        return times.indices.sortedByDescending { times[it] }.firstNotNullOfOrNull { row ->
            val counts = at.map { count(columns.getOrNull(it)?.getOrNull(row)) ?: return@firstNotNullOfOrNull null }
            ReportedCompletion(Completion(counts[0], counts[1], counts[2]), times[row])
        }
    }

    override fun progress(trial: TrialProtocol): List<TrialProgress> {
        val root = TrialLayout.trialPath(trial.id)
        val devices = devices(trial.id)
        val people = devices.map { it.first }.toSortedSet().apply { remove(TrialProtocol.HOST) }
        if (people.isEmpty()) return emptyList()
        // One guess is many points: the points share the moment it was locked, which tells the guesses apart.
        val locked = mutableMapOf<String, MutableSet<Pair<String, Long>>>()
        val scored = mutableMapOf<String, MutableSet<Pair<String, Long>>>()
        val last = mutableMapOf<String, Long>()
        fun seen(person: String, at: Long) { last[person] = maxOf(last[person] ?: 0L, at) }
        trial.predicted.map { it.track }.filter { track -> devices.any { it.second == track } }.forEach { track ->
            var offset = 0
            while (true) {
                val answer = query("select ${TrialLayout.GUESS_MADE}, ${TrialLayout.ERROR} from $root.*.$track where ${TrialLayout.GUESS_MADE} > 0 " +
                    "limit ${TrialExport.PAGE} offset $offset align by device")
                val names = (answer["expressions"] as? JsonArray ?: answer["column_names"] as? JsonArray)?.map { it.jsonPrimitive.content.substringAfterLast('.') }.orEmpty()
                val columns = (answer["values"] as? JsonArray)?.map { it as? JsonArray }.orEmpty()
                fun column(name: String) = columns.getOrNull(names.indexOf(name))
                val where = column("Device") ?: break
                where.indices.forEach { i ->
                    val person = person(root, where[i]) ?: return@forEach
                    val made = (column(TrialLayout.GUESS_MADE)?.getOrNull(i) as? JsonPrimitive)?.content?.toDoubleOrNull()?.toLong() ?: return@forEach
                    locked.getOrPut(person) { mutableSetOf() } += track to made
                    seen(person, made)
                    if ((column(TrialLayout.ERROR)?.getOrNull(i) as? JsonPrimitive)?.content?.toDoubleOrNull() != null) scored.getOrPut(person) { mutableSetOf() } += track to made
                }
                if (where.size < TrialExport.PAGE) break
                offset += TrialExport.PAGE
            }
        }
        // The newest reading, answer or count of each device, and the latest word on consent. The points of a guess lie
        // ahead of now, so their own times say nothing about when a person was last there.
        val withdrawn = mutableSetOf<String>()
        val answer = query("select last ${TrialLayout.VALUE}, ${TrialLayout.GIVEN} from $root.*.*")
        val times = (answer["timestamps"] as? JsonArray)?.map { it.jsonPrimitive.content.toLong() }.orEmpty()
        val columns = (answer["values"] as? JsonArray)?.map { it as? JsonArray }.orEmpty()
        times.forEachIndexed { i, at ->
            val person = person(root, columns.getOrNull(0)?.getOrNull(i)) ?: return@forEachIndexed
            seen(person, at)
            val series = (columns[0]!![i] as JsonPrimitive).content
            if (series.endsWith(".${TrialLayout.CONSENT}.${TrialLayout.GIVEN}") && (columns.getOrNull(1)?.getOrNull(i) as? JsonPrimitive)?.content?.toDoubleOrNull() == 0.0) withdrawn += person
        }
        val done = if (trial.tasks.isEmpty()) emptyMap() else completions(trial.id)
        return people.map { TrialProgress(it, locked[it]?.size ?: 0, scored[it]?.size ?: 0, done[it]?.completion, last[it], it in withdrawn) }
    }

    /** The person of a device or series root.trials.t<id>.p<person>.…, or null when the path is not one. */
    private fun person(root: String, path: kotlinx.serialization.json.JsonElement?): String? =
        (path as? JsonPrimitive)?.content?.removePrefix("$root.")?.substringBefore('.')?.takeIf { it.startsWith("p") && it.length > 1 }?.drop(1)

    private fun count(cell: kotlinx.serialization.json.JsonElement?): Int? =
        (cell as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }?.toInt()

    override fun participants(trialId: String): Set<String> = devices(trialId).map { it.first }.toSet()

    override fun devices(trialId: String): List<Pair<String, String>> {
        val root = TrialLayout.trialPath(trialId)
        val devices = (query("show devices $root.**")["values"] as? JsonArray)?.firstOrNull() as? JsonArray ?: return emptyList()
        // A device is root.trials.t<id>.p<person>.<track>: the person is the part after the trial's.
        return devices.mapNotNull {
            val path = it.jsonPrimitive.content.removePrefix("$root.")
            val person = path.substringBefore('.').takeIf { part -> part.startsWith("p") && part.length > 1 }?.drop(1) ?: return@mapNotNull null
            person to path.substringAfter('.', "")
        }
    }

    override fun rows(trialId: String, person: String, device: String, afterMs: Long?, limit: Int): List<TrialRow> {
        val path = TrialLayout.trackPath(trialId, person, device)
        // IoTDB leaves a series the device does not have out of its answer, so the columns are read by their names.
        val answer = query("select ${TrialExport.SERIES.joinToString(", ")} from $path" + (afterMs?.let { " where time > $it" } ?: "") + " order by time asc limit $limit")
        val times = (answer["timestamps"] as? JsonArray)?.map { it.jsonPrimitive.content.toLong() } ?: return emptyList()
        val names = (answer["expressions"] as? JsonArray)?.map { it.jsonPrimitive.content.substringAfterLast('.') } ?: return emptyList()
        val columns = (answer["values"] as? JsonArray)?.map { it as? JsonArray } ?: return emptyList()
        return times.indices.map { row ->
            TrialRow(times[row], names.indices.associate { c ->
                names[c] to (columns.getOrNull(c)?.getOrNull(row) as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.takeIf { it.isFinite() }
            }.filterValues { it != null })
        }
    }

    private fun run(sql: String, what: String) = accepted(call("/rest/v2/nonQuery", buildJsonObject { put("sql", sql) }.toString()), what)

    /**
     * The participant's login is `u<person>`. It may write under `root.trials.t<id>.p<person>` and under
     * its own claim branch, and read what [readable] names and this trial's file. On IoTDB 2.0 creating a login needs the
     * SECURITY right, which is broad (its holder can change other logins): it suits a host who runs the
     * server or shares it with hosts they trust (docs/citizen-trials.md).
     */
    override fun invite(trial: TrialProtocol, person: String, password: String): TrialEndpoint {
        val branch = TrialLayout.personPath(trial.id, person)
        val user = "u$person"
        require(password.isNotEmpty() && password.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }) { "A generated password is letters, digits and -" }
        run("create user $user '$password'", "The invitation could not be made")
        run("grant write_data, write_schema on $branch.** to user $user", "The invitation could not be limited to its branch")
        readable(trial, person).forEach { run("grant read_data, read_schema on $it.** to user $user", "The invitation could not be given the trial to read") }
        run("grant read_data, read_schema on ${TrialLayout.infoPath(trial.id)}.** to user $user", "The invitation could not be given the trial's rules to read")
        run("grant write_data, write_schema, read_data, read_schema on ${TrialLayout.claimPath(trial.id, person)}.** to user $user", "The invitation could not be given its claim")
        return endpoint.copy(user = user, password = password)
    }

    /**
     * What an invited person may read: the whole trial, which the leaderboard is made from. With the leaderboard off,
     * their own branch, and the host's where everyone guesses the host's readings: the server then refuses the rest.
     */
    private fun readable(trial: TrialProtocol, person: String): List<String> =
        if (trial.leaderboard) listOf(TrialLayout.trialPath(trial.id))
        else listOfNotNull(person, trial.subject.takeIf { trial.streamed }).map { TrialLayout.personPath(trial.id, it) }

    override fun claim(trialId: String, person: String, device: String, nowMs: Long): Boolean {
        require(device.isNotEmpty() && device.all { it in 'a'..'f' || it in '0'..'9' }) { "A device token is hex digits" }
        val path = TrialLayout.claimPath(trialId, person)
        val mark = TrialLayout.claimMark(trialId, device)
        fun write(atMs: Long) = run("insert into $path(timestamp, device) values($atMs, '$mark')", "The invitation could not be claimed")
        write(nowMs)
        val answer = query("select device from $path order by time limit 1")
        val first = ((answer["values"] as? JsonArray)?.firstOrNull() as? JsonArray)?.firstOrNull()?.jsonPrimitive?.content
        // An older version left the token as it is: that claim is still this phone's, and the mark takes its place.
        if (first == device) (answer["timestamps"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.content?.toLongOrNull()?.let(::write)
        return first == null || first == mark || first == device
    }

    /** The trial file kept on this server for [trialId], or null when it was never registered there. */
    override fun protocol(trialId: String): TrialProtocol? {
        val values = query("select last protocol from ${TrialLayout.infoPath(trialId)}")["values"] as? JsonArray ?: return null
        val text = (values.getOrNull(1) as? JsonArray)?.firstOrNull()?.jsonPrimitive?.content ?: return null
        return runCatching { TrialProtocol.parse(text) }.getOrNull()?.takeIf { it.id.take(12) == trialId.take(12) }
    }
}
