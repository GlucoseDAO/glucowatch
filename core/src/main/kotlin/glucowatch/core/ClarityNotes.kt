package glucowatch.core

import kotlinx.serialization.json.*
import java.time.LocalDate

/**
 * What a person wrote in the Dexcom app: food, insulin, exercise, illness, a free note. Full glucose says nothing about them, since one
 * can be added or taken back days later, so a new report reads them again and compares (Livia, 2026-12-30, D62).
 */
object ClarityNotes {
    /** [added] was not stored yet; [gone] is stored, lies inside the file's time and is not in the file any more. */
    data class Change(val added: List<ExportRow>, val gone: List<ExportRow>)

    /** Rows Clarity writes by itself: a reading under or over the sensor's range has no number and is no note. */
    private val DEVICE = setOf("EGV", "Calibration", "Alert", "Device")
    private const val MARK = "GlucoWatch"

    fun isNote(row: ExportRow) = row.source == ExportRow.SOURCE_DEXCOM_CLARITY && row.kind in setOf(ExportRow.KIND_MEAL, ExportRow.KIND_OTHER) &&
        row.markerType != null && row.markerType !in DEVICE

    /** As the history knows it, so a note counts as stored exactly when the history would not keep it a second time. */
    fun key(row: ExportRow) = row.identity()

    fun compare(stored: List<ExportRow>, file: List<ExportRow>): Change {
        val span = DayCoverage.fileSpan(file) ?: return Change(emptyList(), emptyList())
        val there = file.filter(::isNote); val had = stored.filter(::isNote)
        val now = there.mapTo(HashSet(), ::key); val before = had.mapTo(HashSet(), ::key)
        return Change(there.filter { key(it) !in before }.distinctBy(::key), had.filter { it.timeMillis in span && key(it) !in now }.distinctBy(::key))
    }

    /** One line for the finished report. */
    fun words(change: Change): String {
        fun count(n: Int) = "$n ${if (n == 1) "note" else "notes"}"
        val gone = if (change.gone.isEmpty()) "" else " ${count(change.gone.size)} stored earlier ${if (change.gone.size == 1) "is" else "are"} no longer in Clarity: kept, and marked in the CSV."
        return "Dexcom notes: " + (if (change.added.isEmpty()) "nothing new." else "${change.added.size} new.") + gone
    }

    /** [row] with a remark that the download of [day] did not have it any more. */
    fun marked(row: ExportRow, day: LocalDate): ExportRow {
        val said = row.detail?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        return row.copy(detail = JsonObject(said.orEmpty() + (MARK to JsonPrimitive("no longer in Clarity on $day"))).toString())
    }
}
