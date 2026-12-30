package glucowatch.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Whether a downloaded original holds anything that the stored history does not (Livia, 2026-12-30: "so I know when to clean"). */
object OriginalFile {
    private val MEASURED = setOf(ExportRow.KIND_GLUCOSE, ExportRow.KIND_METER, ExportRow.KIND_CALIBRATION)

    /**
     * What must be kept of a row. The history takes two rows of one time, kind and value for one, though their words may differ (two alarms of
     * one second), so the words count here too. CareLink numbers its rows anew in each file: that number says nothing.
     */
    fun key(row: ExportRow): String = "${row.source}|${row.identity()}|" + if (row.kind in MEASURED) "" else words(row.detail)

    private fun words(detail: String?): String = if (detail == null) "" else runCatching {
        (Json.parseToJsonElement(detail) as JsonObject).filterKeys { it != "Index" }.entries.sortedBy { it.key }.joinToString("|") { "${it.key}=${it.value}" }
    }.getOrDefault(detail)

    fun day(row: ExportRow): LocalDate = Instant.ofEpochMilli(row.timeMillis).atZone(ZoneOffset.UTC).toLocalDate()

    /** The rows of [file] that are not among [stored], which gives the [key]s that the history has for one UTC day. */
    fun missing(file: List<ExportRow>, stored: (LocalDate) -> Set<String>): List<ExportRow> =
        file.groupBy(::day).toSortedMap().flatMap { (day, rows) -> val kept = stored(day); rows.distinctBy(::key).filter { key(it) !in kept } }
}
