package glucowatch.core

import kotlinx.serialization.json.*
import java.time.LocalDate

/**
 * What a person wrote in the Dexcom app: food, insulin, exercise, illness, a free note. Full glucose says nothing about them, since one
 * can be added or taken back days later, so a new report reads them again and compares (Livia, 2026-12-30, D62).
 */
object ClarityNotes {
    /** [added] was not stored yet; [gone] is stored, lies inside the file's time and is not in the file. */
    data class Change(val added: List<ExportRow>, val gone: List<ExportRow>)

    /** Rows Clarity writes by itself: a reading under or over the sensor's range has no number and is no note. */
    private val DEVICE = setOf("EGV", "Calibration", "Alert", "Device")
    private const val MARK = "GlucoWatch"
    /** What Clarity numbers or adds anew in each file, what a row's own fields hold already, and our own remark: none of it is the person's words. */
    private val NOT_CONTENT = setOf("Index", "Event Type", "Source Device ID", "Device Info", MARK)
    private val NOT_CONTENT_START = listOf("Timestamp", "Transmitter", "Glucose", "Insulin Value", "Carb Value")

    fun isNote(row: ExportRow) = row.source == ExportRow.SOURCE_DEXCOM_CLARITY && row.kind in setOf(ExportRow.KIND_MEAL, ExportRow.KIND_OTHER) &&
        row.markerType != null && row.markerType !in DEVICE

    /** The kind and the words of a note: an illness and a stress of the same second are two notes (astra's review, 2026-12-30). Part of [ExportRow.identity]. */
    fun content(row: ExportRow): String {
        val said = row.detail?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return ""
        return said.filterKeys { name -> name !in NOT_CONTENT && NOT_CONTENT_START.none(name::startsWith) }.toSortedMap()
            .map { (name, value) -> "|$name=${(value as? JsonPrimitive)?.contentOrNull ?: value}" }.joinToString("")
    }

    /** As the history knows it, so a note counts as stored exactly when the history would not keep it a second time. */
    fun key(row: ExportRow) = row.identity()

    fun compare(stored: List<ExportRow>, file: List<ExportRow>): Change {
        val span = DayCoverage.fileSpan(file) ?: return Change(emptyList(), emptyList())
        val there = file.filter(::isNote); val had = stored.filter(::isNote)
        val now = there.mapTo(HashSet(), ::key); val before = had.mapTo(HashSet(), ::key)
        return Change(there.filter { key(it) !in before }.distinctBy(::key), had.filter { it.timeMillis in span && key(it) !in now }.distinctBy(::key))
    }

    /** One line for the finished report. [fromSite]: the file has just come from Clarity; one added by hand may be old and says nothing of what is there now. */
    fun words(change: Change, fromSite: Boolean = true): String {
        fun count(n: Int) = "$n ${if (n == 1) "note" else "notes"}"
        val gone = if (change.gone.isEmpty() || !fromSite) "" else " ${count(change.gone.size)} stored earlier ${if (change.gone.size == 1) "is" else "are"} not in the file Clarity gave now: kept, and marked in the CSV."
        return "Dexcom notes: " + (if (change.added.isEmpty()) "nothing new." else "${change.added.size} new.") + gone
    }

    /** [row] with a remark that the file downloaded on [day] does not have it. */
    fun marked(row: ExportRow, day: LocalDate): ExportRow {
        val said = row.detail?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        return row.copy(detail = JsonObject(said.orEmpty() + (MARK to JsonPrimitive("not in the file Clarity gave on $day"))).toString())
    }
}
