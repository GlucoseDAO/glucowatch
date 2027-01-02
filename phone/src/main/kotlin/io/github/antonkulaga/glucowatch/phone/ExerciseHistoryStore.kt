package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.*
import glucowatch.core.link.LinkSource
import java.time.ZoneId

/** Shared durable account-bound health history: one text per account key and UTC day, which is the authority, with a faster copy ([HistoryDayFile]). */
class ExerciseHistoryStore(private val context: Context) {
    private val folder = context.filesDir.resolve("exercise-history")
    internal fun accountKey(s: PhoneSettings) = DebugDefaults.fingerprint("${s.configurationKey}|${s.keyOf(LinkSource.CARELINK)}|${s.carelinkCountry}")
    fun save(rows: List<ExportRow>, settings: PhoneSettings) = synchronized(lock) {
        check(accountKey(PhoneSettingsStore(context).load()) == accountKey(settings)) { "Source changed during import." }
        if (rows.isEmpty()) return@synchronized
        PhoneZones.note(context)
        var changed = false
        val groups = rows.groupBy { java.time.Instant.ofEpochMilli(it.timeMillis).atZone(ZoneId.of("UTC")).toLocalDate() }
        val merged = context.getSharedPreferences(MERGED, Context.MODE_PRIVATE)
        val now = accountKey(settings)
        // Some days at a time: they are indexed in one commit, and only their rows are held.
        groups.entries.chunked(DAYS_AT_ONCE).forEach { part -> val marks = merged.edit(); val written = ArrayList<Triple<HistoryDayFile, List<ExportRow>, String>>(); part.forEach { (day, values) ->
            val file = HistoryDayFile(context, "$now-$day")
            // The phone hands over its whole two-week cache on every fetch, and all but today's rows were merged
            // already: a day whose rows and file are as they were last time is skipped without reading the file.
            // The file's size is in the key, so a file deleted or written by anything else is merged again.
            val digest = Workout.digest(ExportLog.encode(values).toByteArray(Charsets.UTF_8))
            if (merged.getString(file.mark, null) == digest + "|" + file.bytes) return@forEach
            val previous = file.forWriting()
            val combined = glucowatch.core.EmptySlots.thin((values + previous).distinctRows().sortedBy { it.timeMillis })
            // An unchanged day was indexed when it was written; PhoneTracks.prepare indexes older files on reading.
            if (combined != previous) written += Triple(file, combined, digest) else marks.putString(file.mark, digest + "|" + file.bytes)
        }
            // The index first: a day whose file is there counts as indexed.
            if (written.isNotEmpty()) PhoneTracks(context).indexHealthDays(written.flatMap { it.second }, settings)
            written.forEach { (file, combined, digest) -> file.write(combined); changed = true; marks.putString(file.mark, digest + "|" + file.bytes) }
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
        val copying = HistoryDayFile.Copying()
        daysOf(accountKey(settings)).asReversed().any { day ->
            var found = false
            HistoryDayFile(context, "${accountKey(settings)}-$day", copying).read { found = it.source == source; !found }
            found
        }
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
     * The rows from [from] to [until] that [keep] takes. One day's file is read at a time, row by row, so a long history costs the
     * memory of what is kept, not of everything stored: a CareLink refresh leaves several status rows, some hundred times a day.
     * [having] names fields of which a kept row has one: the parts of a day without them are passed over.
     */
    fun load(settings: PhoneSettings, from: Long, until: Long, having: Set<String> = emptySet(), keep: (ExportRow) -> Boolean = { true }): List<ExportRow> =
        loadOf(accountKey(settings), from, until, having, keep)
    internal fun loadOf(key: String, from: Long, until: Long, having: Set<String> = emptySet(), keep: (ExportRow) -> Boolean = { true }): List<ExportRow> = synchronized(lock) {
        // Date filenames allow years of history without reading unrelated days.
        fun day(time: Long) = java.time.Instant.ofEpochMilli(time).atZone(ZoneId.of("UTC")).toLocalDate()
        val kept = ArrayList<ExportRow>(); val copying = HistoryDayFile.Copying()
        daysOf(key).filter { it in day(from)..day(until) }.forEach { day ->
            HistoryDayFile(context, "$key-$day", copying).read(having) { if (it.timeMillis in from until until && keep(it)) kept += it; true }
        }
        kept.distinctRows().sortedBy { it.timeMillis }
    }
    /**
     * The same rows for a caller that goes through the days one after another: the file two neighbouring local days share is decoded once.
     * It holds that one file's rows and nothing older.
     */
    inner class Days(private val settings: PhoneSettings) {
        private val copying = HistoryDayFile.Copying()
        private var held: Pair<java.time.LocalDate, List<ExportRow>>? = null
        fun load(from: Long, until: Long): List<ExportRow> {
            fun day(time: Long) = java.time.Instant.ofEpochMilli(time).atZone(ZoneId.of("UTC")).toLocalDate()
            return generateSequence(day(from)) { it.plusDays(1) }.takeWhile { it <= day(until - 1) }.toList().flatMap { day ->
                val rows = held?.takeIf { it.first == day }?.second ?: synchronized(lock) {
                    HistoryDayFile(context, "${accountKey(settings)}-$day", copying).all()
                }
                held = day to rows
                rows.filter { it.timeMillis in from until until }
            }.distinctRows().sortedBy { it.timeMillis }
        }
    }
    companion object { private val lock = Any(); private val NAME = Regex("^(.+)-\\d{4}-\\d\\d-\\d\\d\\.json"); private const val MERGED = "history-merged"; private const val DAYS_AT_ONCE = 16 }
}
