package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.*
import glucowatch.core.link.LinkSource
import java.time.ZoneId

/** Durable account-bound provider rows, separate from the short live cache and pending exports. */
class ExerciseHistoryStore(private val context: Context) {
    private val folder = context.filesDir.resolve("exercise-history")
    internal fun accountKey(s: PhoneSettings) = DebugDefaults.fingerprint("${s.configurationKey}|${s.keyOf(LinkSource.CARELINK)}|${s.carelinkCountry}")
    fun save(rows: List<ExportRow>, settings: PhoneSettings) = synchronized(lock) {
        check(accountKey(PhoneSettingsStore(context).load()) == accountKey(settings)) { "Source changed during import." }
        if (rows.isEmpty()) return@synchronized
        folder.mkdirs()
        val groups = rows.groupBy { java.time.Instant.ofEpochMilli(it.timeMillis).atZone(ZoneId.of("UTC")).toLocalDate() }
        groups.forEach { (day, values) ->
            val file = folder.resolve("${accountKey(settings)}-$day.json")
            val previous = PrivateHistoryFile.read(file)?.let(ExportLog::decode).orEmpty()
            val combined = (previous + values).distinctBy { it.source + it.identity() }.sortedBy { it.timeMillis }
            PrivateHistoryFile.write(file, ExportLog.encode(combined))
        }
        WorkoutUpdates.changed()
    }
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
    companion object { private val lock = Any() }
}
