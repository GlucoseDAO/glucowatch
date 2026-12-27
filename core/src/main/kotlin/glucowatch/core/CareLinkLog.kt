package glucowatch.core

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One thing a CareLink answer said about basal or insulin, and what GlucoWatch made of it. [state] is true for what describes
 * the moment (the rate now, the banner), written again only when it changes, and false for an event with its own time.
 */
data class CareLinkNote(val entry: String, val eventMillis: Long?, val reported: String, val used: String, val state: Boolean)

/**
 * The CareLink log (issues #41 and #52; Livia, 2026-12-25: "do a separate logging for medtronic to see what they
 * send"). CareLink's answers are not documented and differ by pump, so this keeps what one really said about basal,
 * insulin and suspends, field by field, with the reason when GlucoWatch leaves something out.
 *
 * It holds doses, basal settings and their times, which are health data: it stays in the phone's private files, a week
 * at most, until the person shares it. It never holds a name, a login, a serial number, a glucose value or free text.
 * What may be written is listed here ([VALUES], [CODES]), not what may not: of any other field only the name and the
 * kind of value are written.
 */
object CareLinkLog {
    const val HEADER = "seen,entry,event_time,reported,used"
    const val MAX_BYTES = 800_000L

    /** Marker types that say nothing about insulin. */
    private val ORDINARY = setOf("MEAL", "CALIBRATION", "BG_READING", "BLOOD_GLUCOSE", "BG", "ALARM",
        "AUTO_MODE_STATUS", "AUTO_MODE", "TIME_CHANGE", "EXERCISE", "NOTE")
    /** The banners about delivery. The others (a calibration due, a blood glucose wanted) are left out. */
    private val DELIVERY_BANNERS = setOf("TEMP_BASAL", "DELIVERY_SUSPEND", "SUSPENDED_ON_LOW", "SUSPENDED_BEFORE_LOW", "NO_DELIVERY", "LOAD_RESERVOIR", "TEMP_TARGET",
        "DUAL_BOLUS", "SQUARE_BOLUS")
    /** Fields whose number, truth value or time is written, by their whole names. Another number shows as "(number)", which says what to add here. */
    private val VALUES = setOf("timestamp", "displayTime", "dateTime", "datetime", "startDateTime", "startTime", "endTime", "endDateTime",
        "basalRate", "tempBasalRate", "tempBasalPercentage", "tempBasalDurationRemaining", "tempBasalDuration", "percentage", "percent", "basalPercent", "rate",
        "duration", "programmedDuration", "effectiveDuration", "durationMinutes", "remainingDuration", "durationRemaining", "timeRemaining",
        "amount", "bolusAmount", "maxAutoBasalRate", "insulinUnits", "units", "insulinType", "completed",
        "programmedFastAmount", "deliveredFastAmount", "programmedExtendedAmount", "deliveredExtendedAmount", "programmedDurationMinutes",
        "deliverySuspended", "pumpSuspended", "suspended", "maxBasalRate", "basalUnits", "basalAmount")
    /** Fields whose code in capitals is written. A preset's or pattern's own name is not among them: a person may have typed it. */
    private val CODES = setOf("type", "activationType", "bolusType", "basalType", "tempBasalType", "programmedType", "completionType",
        "autoModeShieldState", "modelNumber", "deliverySuspended", "insulinType")
    private val PATTERNS = setOf("BASAL1", "BASAL2", "BASAL3", "BASAL4", "BASAL5", "WORKDAY", "DAYOFF", "SICKDAY", "TEMP", "TEMP_BASAL", "NA")
    /** Fields that say where a marker stands in the answer or how to draw it. They may change with every answer. */
    private val PLACE = setOf("index", "relativeOffset", "views", "version", "kind", "resourceValues")
    private val CODE = Regex("[A-Z0-9][A-Z0-9_-]{0,39}")
    private val TIME = Regex("\\d{4}-\\d\\d-\\d\\dT[0-9:.]{5,12}(Z|[+-]\\d\\d:?\\d\\d)?")

    /**
     * The notes of one answer. [marker] says what became of a marker, [running] what became
     * of the `basal` and `tempBasal` objects; both are null when there was nothing to use.
     */
    internal fun notes(patient: JsonObject, at: Long?, time: (JsonObject) -> Long?, marker: (JsonObject) -> String?, running: (String, JsonObject) -> String?): List<CareLinkNote> {
        val out = ArrayList<CareLinkNote>()
        val markers = (patient["markers"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        val types = markers.map { type(it) }
        out += CareLinkNote("marker types", at, types.distinct().sorted().joinToString(" ").ifEmpty { "none" }, "", true)
        markers.zip(types).filter { it.second !in ORDINARY }.forEach { (m, type) ->
            val aboutInsulin = listOf("BASAL", "SUSPEND", "INSULIN", "RESUME").any { it in type }
            // Of a type nobody here has seen, the names of its fields only: a value could be anything.
            val reported = if (aboutInsulin) fields(m) else "fields: " + names(m).joinToString(" ")
            if (type in CareLinkRows.SUSPEND_MARKERS && CareLinkRows.notSuspended(m)) {
                // It comes with every answer under a new time: written once, without the time.
                out += CareLinkNote("marker $type", null, "deliverySuspended=false", "not a suspend: insulin was being delivered", true)
                return@forEach
            }
            val used = when {
                type in CareLinkRows.SUSPEND_MARKERS -> "a suspend: ends a temporary basal that was running"
                else -> marker(m) ?: "not used: this type is not known to GlucoWatch"
            }
            out += CareLinkNote("marker $type", time(m), reported, used, false)
        }
        for (key in listOf("basal", "tempBasal")) {
            val value = patient[key]
            if (value == null || value is JsonNull) {
                if (key == "basal") out += CareLinkNote(key, at, "absent", "", true)
            } else out += CareLinkNote(key, at, if (value is JsonObject) fields(value) else scalar(key, value),
                (value as? JsonObject)?.let { running(key, it) } ?: "no temporary basal in it", true)
        }
        val banners = banners(patient).filter { type(it) in DELIVERY_BANNERS }
        out += CareLinkNote("banner", at, banners.joinToString(" + ") { fields(it) }.ifEmpty { "none about delivery" }, "", true)
        // Whether the pump's active insulin counts an extended bolus before it is over is not known: kept for two hours from its start.
        if (at != null && markers.zip(types).any { (m, type) -> type == "INSULIN" && (time(m) ?: 0) in (at - 2 * 3_600_000L)..at && flat(m).any { (k, v) ->
                k == "programmedExtendedAmount" && ((v as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0) > 0 } })
            (patient["activeInsulin"] as? JsonObject)?.let { out += CareLinkNote("activeInsulin", at, fields(it), "the pump's own number", true) }
        // Any other place CareLink may keep it: a field of the answer itself with basal or suspend in its name.
        patient.filterKeys { k -> k !in setOf("basal", "tempBasal") && listOf("basal", "suspend").any { it in k.lowercase() } }
            .forEach { (k, v) -> out += CareLinkNote(word(k), at, if (v is JsonObject) fields(v) else scalar(k, v), "not read", true) }
        (patient["therapyAlgorithmState"] as? JsonObject)?.get("autoModeShieldState")?.let {
            out += CareLinkNote("SmartGuard", at, scalar("autoModeShieldState", it), "", true)
        }
        (patient["medicalDeviceInformation"] as? JsonObject)?.get("modelNumber")?.let {
            out += CareLinkNote("pump model", null, scalar("modelNumber", it), "", true)
        }
        return out
    }

    /** The pump's banners, a list or one object. */
    internal fun banners(patient: JsonObject): List<JsonObject> = when (val b = patient["pumpBannerState"]) {
        is JsonArray -> b.filterIsInstance<JsonObject>()
        is JsonObject -> listOf(b)
        else -> emptyList()
    }

    private fun type(o: JsonObject) = word(((o["type"] as? JsonPrimitive)?.content ?: "UNKNOWN").uppercase().replace(' ', '_').replace('-', '_'))
    private fun word(text: String) = text.filter { it.isLetterOrDigit() || it == '_' }.take(40).ifEmpty { "UNKNOWN" }

    /** Every field, nested ones flattened, without [PLACE]. */
    private fun flat(o: JsonObject): List<Pair<String, JsonElement>> = o.entries.filter { it.key !in PLACE }
        .flatMap { (k, v) -> if (v is JsonObject) flat(v) else listOf(k to v) }
    private fun names(o: JsonObject) = flat(o).map { word(it.first) }.distinct()
    private fun fields(o: JsonObject): String = flat(o).joinToString(" ") { (k, v) -> "${word(k)}=${scalar(k, v)}" }.ifEmpty { "empty" }

    private fun scalar(key: String, v: JsonElement): String {
        if (v is JsonNull) return "null"
        if (v is JsonArray) return "(${v.size} items)"
        val text = (v as? JsonPrimitive)?.content ?: return "(object)"
        val plain = text.toDoubleOrNull()?.isFinite() == true || text == "true" || text == "false"
        return when {
            (plain || TIME.matches(text)) && key in VALUES -> text
            CODE.matches(text) && (key in CODES || key == "activeBasalPattern" && text in PATTERNS) -> text
            plain -> "(number)"
            else -> "(text of ${text.length})"
        }
    }

    /** [notes] as text for the source's cache, to hand them from the fetch to the log's file. */
    fun encode(notes: List<CareLinkNote>): String = notes.joinToString("\n") { n ->
        listOf(n.entry, n.eventMillis?.toString().orEmpty(), n.reported, n.used, if (n.state) "1" else "0").joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }
    }

    fun decode(text: String): List<CareLinkNote> = text.split('\n').mapNotNull { line ->
        val f = line.split('\t')
        if (f.size != 5) null else CareLinkNote(f[0], f[1].toLongOrNull(), f[2], f[3], f[4] == "1")
    }

    /**
     * The lines to add to the log file for an answer seen at [now]; empty when it said nothing new. An event is written
     * once, by its time in UTC so that a journey does not repeat the day, and again only when what became of it changed; a state is written when it differs from its last line.
     */
    fun added(old: List<String>, notes: List<CareLinkNote>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<String> {
        val had = body(old)
        val events = had.mapTo(HashSet()) { it.substringAfter(',') }
        val states = HashMap<String, List<String>>()
        had.forEach { line -> line.split(',').let { if (it.size == 5) states[it[1]] = listOf(it[3], it[4]) } }
        return notes.mapNotNull { n ->
            val rest = listOf(n.entry, n.eventMillis?.let { Instant.ofEpochMilli(it).truncatedTo(ChronoUnit.SECONDS).toString() }.orEmpty(), FetchLogText.field(n.reported, 600), FetchLogText.field(n.used, 200))
            val new = if (n.state) states[n.entry] != rest.drop(2) else events.add(rest.joinToString(","))
            if (n.state && new) states[n.entry] = rest.drop(2)
            if (new) (listOf(FetchLogText.format(now, zone)) + rest).joinToString(",") else null
        }
    }

    /**
     * What of the log is kept, shown and shared at [now]: a week. While the log is being written the last line of each
     * state stays longer, so that what still holds is always in it; once nothing came for a week, nothing stays.
     */
    fun recent(lines: List<String>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<String> {
        val had = body(lines)
        val since = FetchLogText.format(now - FetchLogText.KEEP_MS, zone)
        if (had.none { it >= since }) return emptyList()
        val lastOf = had.indices.groupBy { had[it].split(',').getOrNull(1) }.filterKeys { it?.startsWith("marker ") == false }.values.map { it.last() }.toSet()
        var kept = had.indices.filter { had[it] >= since || it in lastOf }
        while (kept.size > lastOf.size + 1 && kept.sumOf { had[it].length + 1L } > MAX_BYTES) kept = kept.drop(kept.size / 4 + 1).let { rest -> (lastOf + rest).sorted() }
        return kept.map { had[it] }
    }

    fun body(lines: List<String>): List<String> = lines.filter { it.isNotBlank() && it != HEADER }
}
