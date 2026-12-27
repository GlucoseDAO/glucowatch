package glucowatch.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.URI
import java.net.UnknownHostException
import java.net.URLEncoder
import java.util.Base64
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A CareLink sign-in: the OAuth tokens of Medtronic's CarePartner app (Auth0), which GlucoWatch
 * refreshes itself. The first sign-in needs a browser, because the page has a reCAPTCHA; see
 * docs/carelink.md. [country] picks CareLink's EU or US servers. The refresh token rotates, so a
 * sign-in belongs to one device: two devices refreshing the same one log each other out.
 */
data class CareLinkToken(
    val country: String,
    val clientId: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long,
) {
    /** The account's stable id (`sub` of the access token), or null if the token is not a JWT. */
    val subject: String? get() = claims()?.string("sub")

    fun expiresSoon(now: Long) = now >= expiresAt - 60_000L

    /** JSON with the same fields scripts/carelink_login.py writes. */
    fun encode(): String = buildJsonObject {
        put("country", country)
        put("client_id", clientId)
        put("access_token", accessToken)
        put("refresh_token", refreshToken)
        put("expires_at", expiresAt)
    }.toString()

    private fun claims(): JsonObject? = runCatching {
        val payload = accessToken.split('.')[1]
        Json.parseToJsonElement(String(Base64.getUrlDecoder().decode(payload))) as JsonObject
    }.getOrNull()

    override fun toString() = "CareLinkToken(country=$country, subject=$subject, expiresAt=$expiresAt)"

    companion object {
        fun decode(text: String?): CareLinkToken? {
            val obj = runCatching { Json.parseToJsonElement(text ?: return null) as JsonObject }.getOrNull() ?: return null
            return CareLinkToken(
                country = obj.string("country")?.uppercase() ?: return null,
                clientId = obj.string("client_id") ?: return null,
                accessToken = obj.string("access_token") ?: return null,
                refreshToken = obj.string("refresh_token") ?: return null,
                expiresAt = obj.string("expires_at")?.toLongOrNull() ?: 0L,
            )
        }
    }
}

/**
 * Where the app keeps its [CareLinkToken]. [replace] stores [new] only while the stored token is
 * still [old], so a refresh that finishes after the user signed in again cannot bring back the
 * old sign-in.
 */
interface CareLinkLogin {
    fun load(): CareLinkToken?

    fun replace(old: CareLinkToken, new: CareLinkToken)
}

sealed class CareLinkException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** The sign-in is gone (refresh token revoked, expired or used on another device): sign in again. */
    class SignInNeeded(message: String) : CareLinkException(message)
    class Server(val status: Int, message: String) : CareLinkException(message)
    class Network(cause: Throwable) : CareLinkException("Network error: ${cause.message}", cause)
}

/** One `display/message` answer: the last day the pump uploaded to CareLink. */
data class CareLinkData(
    val readings: List<GlucoseReading>,
    val treatments: List<Treatment>,
    /** Active insulin as the pump computed it; CareLink has no carbs on board and no forecast. */
    val loop: LoopStatus?,
    /** When the phone app (the conduit) last uploaded, corrected like the readings. */
    val lastUploadMillis: Long?,
    /**
     * One row per sensor point, marker and pump snapshot, including fields the chart does not
     * draw. The phone keeps these for CSV export. See docs/export.md.
     */
    val exportRows: List<ExportRow> = emptyList(),
    /** What the answer said about basal and insulin and what became of it, for the phone's CareLink log ([CareLinkLog]). */
    val notes: List<CareLinkNote> = emptyList(),
    /** The pump's upload time when this answer says in so many words that no temporary basal runs; else null. */
    val noTempAt: Long? = null,
)

/**
 * Read-only client for the CareLink CarePartner API, the one Medtronic's CarePartner app and
 * xDrip+ use. Two JSON files describe the servers ([DISCOVERY_URL] and the Auth0 configuration it
 * points at); [config] keeps what was learnt from them and [session] the account's role and
 * patient, so later runs skip those requests.
 */
class CareLinkClient(
    private val login: CareLinkLogin,
    var config: String? = null,
    var session: String? = null,
    private val transport: HttpTransport = UrlConnectionTransport(),
) {
    /** The last day of readings, boluses, delivered basal pulses, carbs and active insulin. */
    fun recent(now: Long = System.currentTimeMillis()): CareLinkData {
        val servers = servers()
        val who = who(servers)
        val body = buildJsonObject {
            put("username", who.username)
            put("role", who.role)
            who.patientId?.let { put("patientId", it) }
            put("appVersion", APP_VERSION)
        }.toString()
        val json = call(HttpRequest("POST", servers.cumulus + "/display/message", JSON_HEADERS, body))
        val patient = (json as? JsonObject)?.get("patientData") as? JsonObject
            ?: throw CareLinkException.Server(200, "CareLink sent no pump data. Is the pump uploading through the MiniMed app?")
        return parse(patient, now)
    }

    private data class Servers(val careLink: String, val cumulus: String, val tokenUrl: String)

    private data class Who(val username: String, val role: String, val patientId: String?)

    private fun servers(): Servers {
        val token = login.load() ?: throw CareLinkException.SignInNeeded("Sign in to CareLink")
        val cached = config?.let { runCatching { Json.parseToJsonElement(it) as JsonObject }.getOrNull() }
        if (cached != null && cached.string("country") == token.country) {
            val careLink = cached.string("careLink")
            val cumulus = cached.string("cumulus")
            val tokenUrl = cached.string("tokenUrl")
            if (careLink != null && cumulus != null && tokenUrl != null) return Servers(careLink, cumulus, tokenUrl)
        }
        val disco = getJson(DISCOVERY_URL) as? JsonObject ?: throw CareLinkException.Server(200, "CareLink discovery changed")
        val region = (disco["supportedCountries"] as? JsonArray).orEmpty().firstNotNullOfOrNull {
            ((it as? JsonObject)?.get(token.country) as? JsonObject)?.string("region")
        } ?: throw CareLinkException.Server(200, "CareLink does not serve country ${token.country}")
        val cp = (disco["CP"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().firstOrNull { it.string("region") == region }
            ?: throw CareLinkException.Server(200, "CareLink discovery has no $region servers")
        val ssoUrl = cp.string(cp.string("UseSSOConfiguration") ?: "SSOConfiguration") ?: cp.string("SSOConfiguration")
            ?: throw CareLinkException.Server(200, "CareLink discovery has no sign-in server")
        val sso = getJson(ssoUrl) as? JsonObject ?: throw CareLinkException.Server(200, "CareLink sign-in configuration changed")
        val server = sso["server"] as? JsonObject
        val host = server?.string("hostname") ?: throw CareLinkException.Server(200, "CareLink sign-in configuration changed")
        val port = server.string("port")?.toIntOrNull()?.takeIf { it != 443 }?.let { ":$it" }.orEmpty()
        val prefix = server.string("prefix").orEmpty().trim('/').let { if (it.isEmpty()) "" else "/$it" }
        val tokenPath = (sso["system_endpoints"] as? JsonObject)?.string("token_endpoint_path") ?: "/oauth/token"
        val result = Servers(
            careLink = cp.string("baseUrlCareLink") ?: throw CareLinkException.Server(200, "CareLink discovery changed"),
            cumulus = cp.string("baseUrlCumulus") ?: throw CareLinkException.Server(200, "CareLink discovery changed"),
            tokenUrl = "https://$host$port$prefix$tokenPath",
        )
        config = buildJsonObject {
            put("country", token.country)
            put("careLink", result.careLink)
            put("cumulus", result.cumulus)
            put("tokenUrl", result.tokenUrl)
        }.toString()
        return result
    }

    /** The account's role and, for a care partner, the patient it follows (the first one). */
    private fun who(servers: Servers): Who {
        val subject = login.load()?.subject
        session?.let { runCatching { Json.parseToJsonElement(it) as JsonObject }.getOrNull() }?.let { s ->
            val username = s.string("username")
            val role = s.string("role")
            if (username != null && role != null && s.string("subject") == subject) return Who(username, role, s.string("patientId"))
        }
        val user = call(HttpRequest.get(servers.careLink + "/users/me", JSON_HEADERS)) as? JsonObject
            ?: throw CareLinkException.Server(200, "CareLink sent no account")
        val carePartner = user.string("role").orEmpty().uppercase().startsWith("CARE_PARTNER")
        val username = user.string("username") ?: user.string("loginName") ?: user.string("preferred_username")
            ?: throw CareLinkException.Server(200, "CareLink sent no username")
        val patientId = if (carePartner) {
            val patients = call(HttpRequest.get(servers.careLink + "/links/patients", JSON_HEADERS)) as? JsonArray
            (patients?.firstOrNull() as? JsonObject)?.string("username")
                ?: throw CareLinkException.Server(200, "This care partner account follows no patient yet")
        } else {
            null
        }
        val who = Who(username, if (carePartner) "carepartner" else "patient", patientId)
        session = buildJsonObject {
            subject?.let { put("subject", it) }
            put("username", who.username)
            put("role", who.role)
            who.patientId?.let { put("patientId", it) }
        }.toString()
        return who
    }

    /** An API call with the access token, refreshed first when it is about to expire and once more on 401. */
    private fun call(request: HttpRequest): JsonElement {
        var token = fresh(login.load() ?: throw CareLinkException.SignInNeeded("Sign in to CareLink"), force = false)
        var response = execute(request.withBearer(token.accessToken))
        if (response.status == 401) {
            token = fresh(token, force = true)
            response = execute(request.withBearer(token.accessToken))
        }
        val json = runCatching { Json.parseToJsonElement(response.body.ifBlank { "null" }) }.getOrNull()
        if (response.status in 200..299 && json != null) return json
        throw when (response.status) {
            204 -> CareLinkException.Server(204, "CareLink has no data for this account. Use a care partner account that follows the patient")
            401, 403 -> CareLinkException.SignInNeeded("CareLink refused the sign-in (HTTP ${response.status}). Sign in again")
            else -> CareLinkException.Server(response.status, "CareLink: HTTP ${response.status}")
        }
    }

    private fun fresh(token: CareLinkToken, force: Boolean): CareLinkToken {
        if (!force && !token.expiresSoon(System.currentTimeMillis())) return token
        val servers = servers()
        val form = listOf("grant_type" to "refresh_token", "client_id" to token.clientId, "refresh_token" to token.refreshToken)
            .joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }
        val response = execute(HttpRequest("POST", servers.tokenUrl, mapOf("Content-Type" to "application/x-www-form-urlencoded"), form))
        val json = runCatching { Json.parseToJsonElement(response.body) as JsonObject }.getOrNull()
        // Auth0 answers 403 invalid_grant for a revoked, expired or reused refresh token.
        if (response.status in 400..403) {
            throw CareLinkException.SignInNeeded("CareLink sign-in expired${json?.string("error_description")?.let { ": $it" }.orEmpty()}. Sign in again")
        }
        val access = json?.string("access_token")
        if (response.status !in 200..299 || access == null) throw CareLinkException.Server(response.status, "CareLink token refresh failed (HTTP ${response.status})")
        val renewed = token.copy(
            accessToken = access,
            refreshToken = json.string("refresh_token") ?: token.refreshToken,
            expiresAt = System.currentTimeMillis() + (json.string("expires_in")?.toLongOrNull() ?: 3600L) * 1000L,
        )
        login.replace(token, renewed)
        return renewed
    }

    private fun getJson(url: String): JsonElement? {
        val response = execute(HttpRequest.get(url))
        if (response.status !in 200..299) throw CareLinkException.Server(response.status, "CareLink: HTTP ${response.status} for its configuration")
        return runCatching { Json.parseToJsonElement(response.body) }.getOrNull()
    }

    private fun execute(request: HttpRequest): HttpResponse = try {
        executeCareLink(transport, request)
    } catch (e: IOException) {
        throw CareLinkException.Network(e)
    }

    private fun HttpRequest.withBearer(token: String) = copy(headers = headers + ("Authorization" to "Bearer $token"))

    companion object {
        const val DISCOVERY_URL = "https://clcloud.minimed.eu/connect/carepartner/v13/discover/android/3.8"
        private const val APP_VERSION = "3.8.0"
        private val JSON_HEADERS = mapOf("Content-Type" to "application/json", "User-Agent" to "Dalvik/2.1.0 (Linux; U; Android 14)")

        /** Whole hours between the pump clock and the server, the same shift applied to every row. */
        internal fun clockShiftMillis(patient: JsonObject): Long {
            val deviceUpload = patient.time("lastConduitDateTime")
            val serverUpload = patient.time("lastConduitUpdateServerDateTime")
            val pumpClock = patient.time("medicalDeviceTime")
            val pumpUpload = patient.time("lastMedicalDeviceDataUpdateServerTime")
            val localAnchor = if (pumpClock != null && pumpUpload != null) pumpClock else deviceUpload
            val serverAnchor = if (pumpClock != null && pumpUpload != null) pumpUpload else serverUpload
            val shiftHours = if (localAnchor != null && serverAnchor != null && localAnchor > 0 && serverAnchor > 0) {
                ((serverAnchor - localAnchor) / 3_600_000.0).roundToInt().takeIf { abs(it) in 1..25 } ?: 0
            } else {
                0
            }
            return shiftHours * 3_600_000L
        }

        /**
         * Readings, boluses, basal pulses, carbs and active insulin from `patientData`. CareLink reports times
         * in the pump's clock, often labelled UTC whatever the pump's time zone; when the pump's
         * last upload time and the server's differ by whole hours, every time is moved by that much.
         */
        internal fun parse(patient: JsonObject, now: Long): CareLinkData {
            val deviceUpload = patient.time("lastConduitDateTime")
            val serverUpload = patient.time("lastConduitUpdateServerDateTime")
            val pumpUpload = patient.time("lastMedicalDeviceDataUpdateServerTime")
            // The pump and the uploading phone may use different time zones. Marker/SG/IOB
            // timestamps belong to the pump, so use its own paired clock/server anchors first.
            val shift = clockShiftMillis(patient)
            fun JsonObject.at(vararg keys: String) = time(*keys)?.plus(shift)

            val readings = (patient["sgs"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { sg ->
                // 0 marks a gap (warm-up, lost signal); under 40 are not glucose values.
                val value = sg.double("sg")?.roundToInt()?.takeIf { it >= 40 } ?: return@mapNotNull null
                val time = sg.at("timestamp", "datetime") ?: return@mapNotNull null
                GlucoseReading(time, value, Trend.None)
            }.distinctBy { it.timeMillis }.sortedBy { it.timeMillis }.filter { it.timeMillis <= now + 5 * 60_000L }
            val withTrend = readings.lastOrNull()?.let { last ->
                val trend = trend(patient.string("lastSGTrend"), readings)
                readings.dropLast(1) + last.copy(trend = trend)
            } ?: readings

            val markersUpload = pumpUpload ?: serverUpload
            val treatments = (patient["markers"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().flatMap { marker ->
                val values = ((marker["data"] as? JsonObject)?.get("dataValues") as? JsonObject) ?: marker
                val time = marker.at("timestamp", "displayTime", "dateTime") ?: return@flatMap emptyList()
                read(markerType(marker), values, marker, time, markersUpload, bolusLeft(patient))?.let { listOfNotNull(it.treatment, it.extended) }.orEmpty()
            }.toMutableList()

            // A running temp, when the upload carries one, as well as the marker that started it.
            fun JsonObject.tempObject(): MarkerRead {
                val start = at("startDateTime", "startTime", "timestamp", "displayTime", "dateTime")
                val remaining = tempDurationMinutes(this, this, "remainingDuration", "durationRemaining")
                val programmed = tempDurationMinutes(this, this)
                // Remaining is measured at this fetch. With a start and no programmed length,
                // the stored duration is elapsed time plus what is left, so the end stays put.
                val (eventTime, minutes) = when {
                    start != null && programmed != null -> start to programmed
                    start != null && remaining != null ->
                        start to ((now - start) / 60_000.0).coerceAtLeast(0.0) + remaining
                    remaining != null -> now to remaining
                    else -> return MarkerRead(null, NO_DURATION)
                }
                return tempBasal(this, this, eventTime, minutes)
            }
            (patient["tempBasal"] as? JsonObject)?.tempObject()?.treatment?.let { treatments += it }
            // The place other CareLink readers know it from: the `basal` object, beside the pattern's rate (issue #41).
            val basalTime = pumpUpload ?: serverUpload
            fun JsonObject.runningTemp() = runningTemp(this, patient, basalTime)
            val inBasal = (patient["basal"] as? JsonObject)?.runningTemp()
            // The marker that started it knows its start. The pump's clock times the marker and the server's the
            // upload, so their ends may be some minutes apart and it is still one temporary basal.
            val started = inBasal?.treatment?.let { t -> treatments.any { it.startsTemp && it.basalPercent == t.basalPercent && it.basalRate == t.basalRate &&
                it.timeMillis <= t.timeMillis && kotlin.math.abs(it.endMillis - t.endMillis) <= CLOCK_SLACK_MS } } == true
            val markerRuns = basalTime != null && treatments.tempBasals().any { it.runningAt(basalTime) }
            if (!started) inBasal?.treatment?.let { treatments += it }

            // A reported rate setting is not a delivered basal pulse or a reconstructed schedule.
            // Keep its actual upload time; never fabricate a day of basal delivery from this value.
            val basal = patient["basal"] as? JsonObject
            basal?.double("basalRate")?.takeIf { it.isFinite() && it >= 0 }?.let { rate ->
                if (basalTime != null) treatments += Treatment(basalTime, insulinKind = InsulinKind.BASAL, basalRate = rate)
            }

            val active = patient["activeInsulin"] as? JsonObject
            val iob = active?.double("amount")?.takeIf { it >= 0 }
            val iobTime = active?.at("datetime") ?: pumpUpload ?: serverUpload
            val loop = if (iob != null && iobTime != null) LoopStatus(timeMillis = iobTime, iob = iob) else null
            val uploaded = pumpUpload ?: serverUpload ?: deviceUpload?.plus(shift)
            // A suspend ends a temporary basal that was running (issue #41); the export keeps the suspend itself.
            val suspends = (patient["markers"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { marker ->
                marker.at("timestamp", "displayTime", "dateTime")?.takeIf {
                    markerType(marker) in CareLinkRows.SUSPEND_MARKERS && !CareLinkRows.notSuspended(marker)
                }
            }
            // The export gets the events as CareLink gave them; its suspend row already says what ended the temporary basal.
            val asGiven = treatments.sortedBy { it.timeMillis }
            val sorted = asGiven.endedBy(suspends)
            val exportRows = CareLinkRows.build(patient, shift, now, asGiven, loop, uploaded)
            // A log must never cost a reading: whatever goes wrong in it, the answer is still used.
            val notes = runCatching { CareLinkLog.notes(patient, basalTime,
                time = { it.at("timestamp", "displayTime", "dateTime") },
                marker = { m ->
                    val values = ((m["data"] as? JsonObject)?.get("dataValues") as? JsonObject) ?: m
                    val eventTime = m.at("timestamp", "displayTime", "dateTime")
                    read(markerType(m), values, m, eventTime ?: 0, markersUpload, bolusLeft(patient))?.let { if (eventTime == null) "not used: it has no time" else it.said }
                },
                running = { key, obj -> if (key == "basal") inBasal?.said?.let { if (started) "used: the one its marker started" else it } else obj.tempObject().said }) }.getOrDefault(emptyList())
            return CareLinkData(withTrend, sorted, loop, uploaded, exportRows, notes, basalTime?.takeIf { !markerRuns && noTemp(patient) })
        }

        /** What a marker about insulin or carbs becomes; null for every other type. */
        private fun read(type: String?, values: JsonObject, marker: JsonObject, time: Long, upload: Long?, left: Double?): MarkerRead? = when (type) {
            "INSULIN" -> {
                val units = listOfNotNull(values.double("deliveredFastAmount"), values.double("deliveredExtendedAmount")).sum()
                    .takeIf { it > 0 } ?: values.double("insulinUnits")
                // The 780G's automatic correction boluses; everything else the user started.
                val automatic = values.string("activationType").equals("AUTOCORRECTION", ignoreCase = true)
                val slow = values.double("deliveredExtendedAmount")
                val planned = values.double("programmedExtendedAmount")
                val parts = if (slow == null && (planned ?: 0.0) <= 0) emptyList() else ExtendedBolus.parts(
                    time, values.double("deliveredFastAmount"), slow, planned, values.double("programmedDuration"), values.double("effectiveDuration"),
                    values.string("completed")?.toBooleanStrictOrNull(), upload, automatic, values.double("programmedFastAmount"), left)
                val doses = parts.ifEmpty { listOfNotNull(units?.takeIf { it.isFinite() && it > 0 }?.let { Treatment(time, insulin = it, automatic = automatic) }) }
                if (doses.isEmpty()) MarkerRead(null, "not used: no insulin was delivered")
                else {
                    MarkerRead(doses.first(), "used: " + doses.joinToString(" and ") { p ->
                        "${if (p.isExtended) "extended bolus" else if (automatic) "automatic bolus" else "bolus"} ${formatAmount(p.insulin, 3)} U" +
                            (if (p.isExtended) " over ${formatAmount(p.durationMinutes!!, 0)} min" else if (p.length != null) ", set and not reported yet" else "") +
                            (p.plan?.let { " so far, of ${formatAmount(it.units, 3)} U in ${formatAmount(it.minutes, 0)} min" }.orEmpty())
                    } + when (doses.last().length) {
                        ExtendedLength.BANNER -> "; the length is from the pump's banner"
                        null -> ""
                        else -> "; no duration in it, ${formatAmount(ExtendedBolus.USUAL_MINUTES, 0)} min assumed"
                    }, doses.getOrNull(1))
                }
            }
            "MEAL" -> values.double("amount")?.takeIf { it.isFinite() && it > 0 }.let { MarkerRead(it?.let { g -> Treatment(time, carbs = g) }, if (it == null) "not used: no carbs in it" else "used: ${formatAmount(it)} g") }
            "AUTO_BASAL_DELIVERY" -> values.double("bolusAmount")?.takeIf { it.isFinite() && it >= 0 }.let {
                MarkerRead(it?.let { u -> Treatment(time, insulin = u, automatic = true, insulinKind = InsulinKind.BASAL) },
                    if (it == null) "not used: no amount in it" else "used: basal ${formatAmount(it, 3)} U")
            }
            in TEMP_MARKERS -> tempBasal(values, marker, time)
            else -> null
        }

        private val TEMP_MARKERS = setOf("TEMP_BASAL", "MANUAL_TEMP_BASAL", "USER_TEMP_BASAL")
        private const val CLOCK_SLACK_MS = 10 * 60_000L
        private val Treatment.endMillis get() = timeMillis + ((durationMinutes ?: 0.0) * 60_000).toLong()
        private const val NO_DURATION = "not used: it has no duration"

        private fun markerType(marker: JsonObject) = marker.string("type")?.uppercase()?.replace(' ', '_')?.replace('-', '_')

        /** What one entry became, or null with the reason in [said]. */
        private class MarkerRead(val treatment: Treatment?, val said: String, val extended: Treatment? = null)

        /**
         * The temporary basal in the `basal` object: `tempBasalPercentage` or `tempBasalRate`, with
         * `tempBasalDurationRemaining` in minutes, or the `timeRemaining` of the pump's `TEMP_BASAL` banner. Read as
         * paul1956/CareLink and two other followers read it; no answer of a pump running one has been seen here, which
         * is what [CareLinkLog] is for. What is left is counted from [at], the pump's upload, not from the fetch:
         * an answer read twice then stays one temporary basal. Null when none runs.
         */
        private fun runningTemp(basal: JsonObject, patient: JsonObject, at: Long?): MarkerRead? {
            val banner = CareLinkLog.banners(patient).firstOrNull { markerType(it) == "TEMP_BASAL" }
            val left = tempDurationMinutes(basal, basal, "tempBasalDurationRemaining")?.takeIf { it > 0 }
                ?: banner?.let { tempDurationMinutes(it, it, "timeRemaining") }?.takeIf { it > 0 }
                ?: return if (banner != null) MarkerRead(null, NO_DURATION) else null
            if (at == null) return MarkerRead(null, "not used: the answer has no upload time")
            if (stopped(patient)) return MarkerRead(null, "not used: insulin delivery is suspended")
            val rate = basal.double("tempBasalRate")?.takeIf { it.isFinite() && it >= 0 }
            val percent = basal.double("tempBasalPercentage")?.takeIf { it.isFinite() && it in 0.0..500.0 }
            // With no type named, a 0 may only mean "not this kind": a percentage counts when it is above 0, else the rate.
            val percentMode = tempMode(basal.string("tempBasalType")) ?: (percent != null && (percent > 0 || rate == null))
            // `basal.basalRate` is the pattern's own rate, never the temporary one's.
            return temp(at, left, percentMode, percent, rate)
        }

        /** Minutes left on the banner a pump shows while a dual or square wave bolus runs, when it says so. */
        private fun bolusLeft(patient: JsonObject): Double? = CareLinkLog.banners(patient)
            .firstOrNull { markerType(it) in setOf("DUAL_BOLUS", "SQUARE_BOLUS") }?.let { tempDurationMinutes(it, it, "timeRemaining") }?.takeIf { it > 0 }

        private fun stopped(patient: JsonObject) = patient.string("pumpSuspended").equals("true", ignoreCase = true) ||
            CareLinkLog.banners(patient).any { markerType(it) in setOf("DELIVERY_SUSPEND", "SUSPENDED_ON_LOW", "SUSPENDED_BEFORE_LOW", "NO_DELIVERY") }

        /**
         * Whether the answer says that no temporary basal runs: a remaining time of 0, given, beside a pattern's rate,
         * no setting of one, and no `TEMP_BASAL` banner; the caller also looks for a marker that still runs. An absent field says nothing, and an answer of a pump out of reach has only zeros.
         */
        private fun noTemp(patient: JsonObject): Boolean {
            val basal = patient["basal"] as? JsonObject ?: return false
            return basal.double("tempBasalDurationRemaining") == 0.0 && (basal.double("basalRate") ?: 0.0) > 0 &&
                (basal.double("tempBasalPercentage") ?: 0.0) == 0.0 && (basal.double("tempBasalRate") ?: 0.0) == 0.0 &&
                (patient["tempBasal"] as? JsonObject) == null && CareLinkLog.banners(patient).none { markerType(it) == "TEMP_BASAL" }
        }

        /** True for a percentage, false for U/h, null when [mode] says neither. */
        private fun tempMode(mode: String?): Boolean? = when (mode?.uppercase()) {
            "PERCENT", "PERCENTAGE" -> true
            "ABSOLUTE", "RATE", "UNITS" -> false
            else -> null
        }

        private fun temp(time: Long, duration: Double, percentMode: Boolean, percent: Double?, rate: Double?): MarkerRead {
            if (duration > 0 && percentMode && percent == null) return MarkerRead(null, "not used: it has no percentage")
            if (duration > 0 && !percentMode && rate == null) return MarkerRead(null, "not used: it has no rate")
            val said = if (duration == 0.0) "used: ends the temporary basal"
                else "used: ${if (percentMode) "${formatAmount(percent!!)}%" else "${formatAmount(rate!!)} U/h"} for ${formatAmount(duration)} min"
            return MarkerRead(Treatment(
                time, insulinKind = InsulinKind.BASAL,
                basalRate = if (percentMode) null else rate,
                basalPercent = if (percentMode) percent else null,
                durationMinutes = duration,
                percentOfProfile = percentMode && percent != null,
            ), said)
        }

        /**
         * A MiniMed temporary basal. Percent mode is the pump's percent of the scheduled rate
         * (100 is unchanged). Absolute mode is U/h. The rate is not turned into a delivered dose.
         * Duration is minutes; a number past 24 hours is milliseconds. Zero duration cancels the temp.
         */
        private fun tempBasal(values: JsonObject, marker: JsonObject, time: Long, minutes: Double? = null): MarkerRead {
            val duration = minutes ?: tempDurationMinutes(values, marker) ?: return MarkerRead(null, NO_DURATION)
            val percent = (values.double("percentage") ?: values.double("percent") ?: values.double("basalPercent"))
                ?.takeIf { it.isFinite() && it in 0.0..500.0 }
            val rate = (values.double("rate") ?: values.double("tempBasalRate") ?: values.double("basalRate"))
                ?.takeIf { it.isFinite() && it >= 0 }
            val mode = tempMode(values.string("basalType") ?: values.string("tempBasalType") ?: marker.string("basalType"))
            return temp(time, duration, mode ?: (percent != null), percent, rate)
        }

        /** Minutes, unless the number is longer than a day, in which case it is milliseconds. */
        private fun tempDurationMinutes(values: JsonObject, marker: JsonObject, vararg keys: String): Double? {
            val names = keys.ifEmpty { arrayOf("duration", "programmedDuration", "effectiveDuration", "durationMinutes") }
            val raw = names.firstNotNullOfOrNull { values.double(it) }
                ?: names.firstNotNullOfOrNull { marker.double(it) }
                ?: return null
            if (!raw.isFinite() || raw < 0) return null
            return if (raw > 24 * 60) raw / 60_000.0 else raw
        }

        /** Medtronic arrows: one per 1 mg/dL/min of change, none when steadier; mapped onto Dexcom's. */
        private fun trend(value: String?, readings: List<GlucoseReading>): Trend = when (value?.uppercase()) {
            "UP" -> Trend.FortyFiveUp
            "UP_DOUBLE" -> Trend.SingleUp
            "UP_TRIPLE" -> Trend.DoubleUp
            "DOWN" -> Trend.FortyFiveDown
            "DOWN_DOUBLE" -> Trend.SingleDown
            "DOWN_TRIPLE" -> Trend.DoubleDown
            else -> {
                val last = readings.last()
                val prev = readings.dropLast(1).lastOrNull { last.timeMillis - it.timeMillis in 4 * 60_000L..16 * 60_000L }
                if (prev == null) Trend.None
                else Trend.fromRate((last.mgdl - prev.mgdl) / ((last.timeMillis - prev.timeMillis) / 60_000.0))
            }
        }
    }
}

/**
 * MiniMed publishes the same CarePartner service on `.eu` and `.com`. Some roaming/mobile DNS
 * resolvers intermittently fail the `.eu` name while resolving `.com`. Retry only that exact DNS
 * failure on the other official hostname; every request still uses HTTPS and normal certificate
 * verification. Route, TLS and server failures are not hidden by this fallback.
 */
internal fun executeCareLink(transport: HttpTransport, request: HttpRequest): HttpResponse = try {
    transport.execute(request)
} catch (error: IOException) {
    val uri = URI(request.url)
    if (uri.host != CARELINK_EU_HOST || !error.hasUnknownHost()) throw error
    val alternate = URI(uri.scheme, uri.userInfo, CARELINK_GLOBAL_HOST, uri.port, uri.path, uri.query, uri.fragment).toString()
    transport.execute(request.copy(url = alternate))
}

private fun Throwable.hasUnknownHost(): Boolean {
    var error: Throwable? = this
    repeat(12) {
        if (error is UnknownHostException) return true
        error = error?.cause?.takeIf { it !== error } ?: return false
    }
    return false
}

private const val CARELINK_EU_HOST = "clcloud.minimed.eu"
private const val CARELINK_GLOBAL_HOST = "clcloud.minimed.com"

private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.double(key: String) = string(key)?.toDoubleOrNull()
private fun JsonObject.time(vararg keys: String) = keys.firstNotNullOfOrNull { key -> string(key)?.let(NightscoutClient::parseTime) }
