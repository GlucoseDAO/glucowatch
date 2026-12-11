package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.*
import glucowatch.core.link.LinkSource
import java.time.ZoneId

/** Shared durable account-bound health history. Existing exercise-history files remain authoritative. */
class ExerciseHistoryStore(private val context: Context) {
    private val folder = context.filesDir.resolve("exercise-history")
    internal fun accountKey(s: PhoneSettings) = DebugDefaults.fingerprint("${s.configurationKey}|${s.keyOf(LinkSource.CARELINK)}|${s.carelinkCountry}")
    fun save(rows: List<ExportRow>, settings: PhoneSettings) = synchronized(lock) {
        check(accountKey(PhoneSettingsStore(context).load()) == accountKey(settings)) { "Source changed during import." }
        if (rows.isEmpty()) return@synchronized
        folder.mkdirs()
        var changed = false
        val groups = rows.groupBy { java.time.Instant.ofEpochMilli(it.timeMillis).atZone(ZoneId.of("UTC")).toLocalDate() }
        val merged = context.getSharedPreferences(MERGED, Context.MODE_PRIVATE)
        groups.forEach { (day, values) ->
            val file = folder.resolve("${accountKey(settings)}-$day.json")
            // The phone hands over its whole two-week cache on every fetch, and all but today's rows were merged
            // already: a day whose rows and file are as they were last time is skipped without reading the file.
            // The file's size is in the key, so a file deleted or written by anything else is merged again.
            val digest = Workout.digest(ExportLog.encode(values).toByteArray(Charsets.UTF_8))
            if (merged.getString(file.name, null) == digest + "|" + stored(file)) return@forEach
            val previous = PrivateHistoryFile.read(file)?.let(ExportLog::decode).orEmpty()
            val combined = (values + previous).distinctBy { it.source + it.identity() }.sortedBy { it.timeMillis }
            // An unchanged day was indexed when it was written; PhoneTracks.prepare indexes older files on reading.
            if(combined!=previous) {
                PhoneTracks(context).indexHealthDay(combined,settings)
                PrivateHistoryFile.write(file, ExportLog.encode(combined)); changed = true
            }
            merged.edit().putString(file.name, digest + "|" + stored(file)).apply()
        }
        if(changed)WorkoutUpdates.changed()
    }
    fun days(settings: PhoneSettings): List<java.time.LocalDate> {
        val prefix=accountKey(settings)+"-"
        return folder.listFiles().orEmpty().filter {it.name.startsWith(prefix)}.mapNotNull {
            val name=it.name.removePrefix(prefix).removeSuffix(".bak").removeSuffix(".gz").removeSuffix(".json")
            runCatching {java.time.LocalDate.parse(name)}.getOrNull()
        }.distinct().sorted()
    }
    fun bytes(settings:PhoneSettings):Long = folder.listFiles().orEmpty().filter {it.name.startsWith(accountKey(settings)+"-")}.sumOf {it.length()}
    fun load(settings: PhoneSettings, from: Long, until: Long): List<ExportRow> = synchronized(lock) {
        val prefix = accountKey(settings) + "-"
        // Date filenames allow years of history without decoding unrelated days.
        val first = java.time.Instant.ofEpochMilli(from).atZone(ZoneId.of("UTC")).toLocalDate().toString()
        val last = java.time.Instant.ofEpochMilli(until).atZone(ZoneId.of("UTC")).toLocalDate().toString()
        folder.listFiles().orEmpty().filter { f ->
            val name = f.name.removeSuffix(".bak")
            name.startsWith(prefix) && (name.endsWith(".json") || name.endsWith(".json.gz")) &&
                name.removePrefix(prefix).removeSuffix(".gz").removeSuffix(".json") in first..last
        }.map { java.io.File(it.path.removeSuffix(".bak").removeSuffix(".gz")) }.distinctBy { it.path }
            .flatMap { PrivateHistoryFile.read(it)?.let(ExportLog::decode).orEmpty() }.filter { it.timeMillis in from until until }
            .distinctBy { it.source + it.identity() }.sortedBy { it.timeMillis }
    }
    /** The bytes on disk for [base] in any of the forms PrivateHistoryFile keeps it. */
    private fun stored(base: java.io.File) = listOf("", ".bak", ".gz", ".gz.bak").sumOf { java.io.File(base.path + it).length() }
    companion object { private val lock = Any(); private const val MERGED = "history-merged" }
}
