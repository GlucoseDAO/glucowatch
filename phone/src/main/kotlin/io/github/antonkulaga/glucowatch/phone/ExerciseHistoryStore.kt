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
        val now = accountKey(settings)
        // Some days at a time: they are indexed in one commit, and only their rows are held.
        groups.entries.chunked(DAYS_AT_ONCE).forEach { part -> val marks = merged.edit(); val written = ArrayList<Triple<java.io.File, List<ExportRow>, String>>(); part.forEach { (day, values) ->
            val file = folder.resolve("$now-$day.json")
            // The phone hands over its whole two-week cache on every fetch, and all but today's rows were merged
            // already: a day whose rows and file are as they were last time is skipped without reading the file.
            // The file's size is in the key, so a file deleted or written by anything else is merged again.
            val digest = Workout.digest(ExportLog.encode(values).toByteArray(Charsets.UTF_8))
            if (merged.getString(file.name, null) == digest + "|" + stored(file)) return@forEach
            val previous = PrivateHistoryFile.read(file)?.let(ExportLog::decode).orEmpty()
            val combined = (values + previous).distinctBy { it.source + it.identity() }.sortedBy { it.timeMillis }
            // An unchanged day was indexed when it was written; PhoneTracks.prepare indexes older files on reading.
            if (combined != previous) written += Triple(file, combined, digest) else marks.putString(file.name, digest + "|" + stored(file))
        }
            // The index first: a day whose file is there counts as indexed.
            if (written.isNotEmpty()) PhoneTracks(context).indexHealthDays(written.flatMap { it.second }, settings)
            written.forEach { (file, combined, digest) -> PrivateHistoryFile.write(file, ExportLog.encode(combined)); changed = true; marks.putString(file.name, digest + "|" + stored(file)) }
            marks.apply()
        }
        if(changed)WorkoutUpdates.changed()
    }
    /** The settings this phone has saved days under, the ones in use among them. */
    internal fun keys(): List<String> = folder.listFiles().orEmpty().mapNotNull {NAME.find(it.name)?.groupValues?.get(1)}.distinct().sorted()
    fun days(settings: PhoneSettings): List<java.time.LocalDate> = daysOf(accountKey(settings))
    internal fun daysOf(key: String): List<java.time.LocalDate> {
        val prefix="$key-"
        return folder.listFiles().orEmpty().filter {it.name.startsWith(prefix)}.mapNotNull {
            val name=it.name.removePrefix(prefix).removeSuffix(".bak").removeSuffix(".gz").removeSuffix(".json")
            runCatching {java.time.LocalDate.parse(name)}.getOrNull()
        }.distinct().sorted()
    }
    /** Whether any stored day has a row of [source]: one look at the folder, newest day first, and no day is read after the first that has one. */
    fun holds(settings: PhoneSettings, source: String): Boolean = synchronized(lock) {
        val prefix = accountKey(settings) + "-"
        folder.listFiles().orEmpty().filter { it.name.startsWith(prefix) }
            .map { java.io.File(it.path.removeSuffix(".bak").removeSuffix(".gz")) }.filter { it.name.endsWith(".json") }
            .distinctBy { it.path }.sortedByDescending { it.name }
            .any { file -> PrivateHistoryFile.read(file)?.takeIf { source in it }?.let(ExportLog::decode).orEmpty().any { it.source == source } }
    }
    /** Each stored day (UTC) with the size and time of its file: another value means that the day was written again. */
    fun state(settings: PhoneSettings): Map<String, String> = stateOf(accountKey(settings))
    internal fun stateOf(key: String): Map<String, String> = synchronized(lock) {
        val prefix = "$key-"
        folder.listFiles().orEmpty().filter { it.name.startsWith(prefix) }.sortedBy { it.name }
            .groupBy({ it.name.removePrefix(prefix).take(10) }) { "${it.name.length} ${it.length()} ${it.lastModified()}" }.mapValues { it.value.toString() }
    }
    fun bytes(settings:PhoneSettings):Long = folder.listFiles().orEmpty().filter {it.name.startsWith(accountKey(settings)+"-")}.sumOf {it.length()}
    /**
     * The rows from [from] to [until] that [keep] takes. One day's file is read at a time and the rest of it let go, so a long
     * history costs the memory of what is kept, not of everything stored: a CareLink refresh leaves several status rows, some
     * hundred times a day. A day whose text holds none of [words] is not decoded at all.
     */
    fun load(settings: PhoneSettings, from: Long, until: Long, words: List<String> = emptyList(), keep: (ExportRow) -> Boolean = { true }): List<ExportRow> =
        loadOf(accountKey(settings), from, until, words, keep)
    internal fun loadOf(key: String, from: Long, until: Long, words: List<String> = emptyList(), keep: (ExportRow) -> Boolean = { true }): List<ExportRow> = synchronized(lock) {
        val prefix = "$key-"
        // Date filenames allow years of history without decoding unrelated days.
        val first = java.time.Instant.ofEpochMilli(from).atZone(ZoneId.of("UTC")).toLocalDate().toString()
        val last = java.time.Instant.ofEpochMilli(until).atZone(ZoneId.of("UTC")).toLocalDate().toString()
        folder.listFiles().orEmpty().filter { f ->
            val name = f.name.removeSuffix(".bak")
            name.startsWith(prefix) && (name.endsWith(".json") || name.endsWith(".json.gz")) &&
                name.removePrefix(prefix).removeSuffix(".gz").removeSuffix(".json") in first..last
        }.map { java.io.File(it.path.removeSuffix(".bak").removeSuffix(".gz")) }.distinctBy { it.path }
            
            .flatMap { file -> PrivateHistoryFile.read(file)?.takeIf { text -> words.isEmpty() || words.any(text::contains) }
                ?.let(ExportLog::decode).orEmpty().filter { it.timeMillis in from until until && keep(it) } }
            .distinctBy { it.source + it.identity() }.sortedBy { it.timeMillis }
    }
    /**
     * The same rows for a caller that goes through the days one after another: the file two neighbouring local days share is decoded once.
     * It holds that one file's rows and nothing older.
     */
    inner class Days(private val settings: PhoneSettings) {
        private var held: Pair<java.time.LocalDate, List<ExportRow>>? = null
        fun load(from: Long, until: Long): List<ExportRow> {
            fun day(time: Long) = java.time.Instant.ofEpochMilli(time).atZone(ZoneId.of("UTC")).toLocalDate()
            return generateSequence(day(from)) { it.plusDays(1) }.takeWhile { it <= day(until - 1) }.toList().flatMap { day ->
                val rows = held?.takeIf { it.first == day }?.second ?: synchronized(lock) {
                    PrivateHistoryFile.read(folder.resolve("${accountKey(settings)}-$day.json"))?.let(ExportLog::decode).orEmpty()
                }
                held = day to rows
                rows.filter { it.timeMillis in from until until }
            }.distinctBy { it.source + it.identity() }.sortedBy { it.timeMillis }
        }
    }
    /** The bytes on disk for [base] in any of the forms PrivateHistoryFile keeps it. */
    private fun stored(base: java.io.File) = listOf("", ".bak", ".gz", ".gz.bak").sumOf { java.io.File(base.path + it).length() }
    companion object { private val lock = Any(); private val NAME = Regex("^(.+)-\\d{4}-\\d\\d-\\d\\d\\.json"); private const val MERGED = "history-merged"; private const val DAYS_AT_ONCE = 16 }
}
