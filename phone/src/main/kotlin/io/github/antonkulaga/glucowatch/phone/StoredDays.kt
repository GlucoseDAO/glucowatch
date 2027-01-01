package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/** Counts the files added to the saved history, so that a chart reads it again only after one, never on a timer. */
internal object HistoryImports {
    @Volatile var revision = 0; private set
    @Synchronized fun added() { revision++ }
}

/** Which days this phone holds, for the report screen and its calendar, and which time the added files cover. */
internal class StoredDays(private val context: Context) {
    private val prefs = context.getSharedPreferences("history-files", Context.MODE_PRIVATE)
    private fun key(settings: PhoneSettings, portal: ExportPortal) = "${ExerciseHistoryStore(context).accountKey(settings)}-${portal.name}"

    /** [first] to [last], judged from times alone: the rows themselves are let go as they are read. */
    suspend fun load(first: LocalDate, last: LocalDate, extra: List<ExportRow> = emptyList(), zone: ZoneId = ZoneId.systemDefault()): List<DayCoverage> = withContext(Dispatchers.IO) {
        val settings = PhoneSettingsStore(context).load()
        val owner = PhoneTracks(context).owner(settings)
        val removed = PhoneTracks(context).store.refresh().tombstones.filter { it.owner == owner }
        // A run that began the evening before, or ends the morning after, covers this side of midnight too.
        val from = first.atStartOfDay(zone).toInstant().toEpochMilli() - DayCoverage.PUMP_SILENCE_MS
        val until = last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() + DayCoverage.PUMP_SILENCE_MS
        fun wanted(row: ExportRow) = DayCoverage.counts(row) &&
            removed.none { it.hides(owner, if (row.kind == ExportRow.KIND_GLUCOSE) "glucose" else "bolus", row.timeMillis) }
        val rows = PhoneRepository(context).historyRows(from, until, ::wanted) + extra.filter { it.timeMillis in from until until && wanted(it) }
        withContext(Dispatchers.Default) { DayCoverage.of(rows, first, last, zone, files(settings, ExportPortal.CARELINK)) }
    }

    /** What else is kept of one day: the heart rate and the workouts, which come from the watch, Health Connect, Strava and files. */
    suspend fun others(day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): List<String> = withContext(Dispatchers.IO) {
        val from = day.atStartOfDay(zone).toInstant().toEpochMilli(); val until = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val beats = PhoneTracks(context).heartSamples(from, until).size
        val workouts = WorkoutStore(context).entries().filter { it.start < until && it.end > from }
        listOfNotNull(
            if (beats > 0) "Heart rate: $beats readings" else "Heart rate: none",
            if (workouts.isEmpty()) "Workouts: none" else "Workouts: " + workouts.joinToString { it.name.ifEmpty { it.sport } },
        )
    }

    /** The time each added file of [portal] covers. */
    fun files(settings: PhoneSettings, portal: ExportPortal): List<LongRange> =
        prefs.getStringSet(key(settings, portal), emptySet()).orEmpty().mapNotNull { text ->
            val (from, until) = text.split("..").map { it.toLongOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
            if (from == null || until == null) null else from..until
        }

    /** The days of [days] that a site has given whole. */
    fun given(settings: PhoneSettings, days: List<DayCoverage>, zone: ZoneId = ZoneId.systemDefault()): Map<ExportPortal, Set<LocalDate>> =
        ExportPortal.entries.associateWith { portal -> DayCoverage.given(days.map { it.day }, files(settings, portal), zone) }

    /** A file with [rows] was added: the time it covers is kept, never the dates that were asked for. */
    fun added(settings: PhoneSettings, portal: ExportPortal, rows: List<ExportRow>) = synchronized(HistoryImports) {
        val span = DayCoverage.fileSpan(rows) ?: return
        prefs.edit().putStringSet(key(settings, portal), DayCoverage.addFile(files(settings, portal), span).map { "${it.first}..${it.last}" }.toSet()).apply()
    }

    /** What was noted of files and downloads for the history [earlier] holds for the one of [settings] too: its days were copied there. */
    fun join(earlier: String, settings: PhoneSettings) = synchronized(HistoryImports) {
        val edit = prefs.edit()
        ExportPortal.entries.forEach { portal ->
            val old = "$earlier-${portal.name}"; val new = key(settings, portal)
            val spans = prefs.getStringSet(old, emptySet()).orEmpty().mapNotNull { t -> t.split("..").mapNotNull { it.toLongOrNull() }.takeIf { it.size == 2 }?.let { it[0]..it[1] } }
            edit.putStringSet(new, spans.fold(files(settings, portal)) { all, span -> DayCoverage.addFile(all, span) }.map { "${it.first}..${it.last}" }.toSet())
            listOf(CHECKED, GONE).forEach { edit.putStringSet(it + new, prefs.getStringSet(it + new, emptySet()).orEmpty() + prefs.getStringSet(it + old, emptySet()).orEmpty()) }
        }
        edit.apply()
    }

    /** The person's Dexcom notes in [file] against the stored ones; called before the file is added (D62). */
    fun compareNotes(settings: PhoneSettings, file: List<ExportRow>): ClarityNotes.Change {
        val span = DayCoverage.fileSpan(file) ?: return ClarityNotes.Change(emptyList(), emptyList())
        return ClarityNotes.compare(ExerciseHistoryStore(context).load(settings, span.first, span.last + 1, listOf(ExportRow.SOURCE_DEXCOM_CLARITY), ClarityNotes::isNote), file)
    }

    /**
     * A site has just given [rows]. The day of it is kept for the time they cover, and which stored notes it no longer had. Not for a file
     * added by hand: that one may be old, and says nothing of what the site has now.
     */
    fun downloaded(settings: PhoneSettings, portal: ExportPortal, rows: List<ExportRow>, notes: ClarityNotes.Change?, now: Long = System.currentTimeMillis()) = synchronized(HistoryImports) {
        val span = DayCoverage.fileSpan(rows) ?: return
        val edit = prefs.edit().putStringSet(CHECKED + key(settings, portal),
            (checks(settings, portal).filterNot { (old, _) -> old.first >= span.first && old.last <= span.last } + (span to now)).map { (s, at) -> "${s.first}..${s.last}@$at" }.toSet())
        if (notes != null) edit.putStringSet(GONE + key(settings, portal),
            gone(settings).filterNot { it.substringBefore('|').toLongOrNull()?.let { at -> at in span } ?: true }.toSet() + notes.gone.map(ClarityNotes::key))
        edit.apply()
    }

    private fun checks(settings: PhoneSettings, portal: ExportPortal): List<Pair<LongRange, Long>> =
        prefs.getStringSet(CHECKED + key(settings, portal), emptySet()).orEmpty().mapNotNull { text ->
            val at = text.substringAfter('@', "").toLongOrNull(); val (from, until) = text.substringBefore('@').split("..").map { it.toLongOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
            if (at == null || from == null || until == null) null else (from..until) to at
        }

    /** When [portal] last gave a file with some of every day from [first] to [last], as a day of the calendar; null when it is not known. */
    fun checkedOn(portal: ExportPortal, first: LocalDate, last: LocalDate = first, zone: ZoneId = ZoneId.systemDefault()): LocalDate? {
        val settings = PhoneSettingsStore(context).load(); val checks = checks(settings, portal)
        val days = generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }.map { day ->
            val from = day.atStartOfDay(zone).toInstant().toEpochMilli(); val until = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            checks.filter { (span, _) -> span.first < until && span.last >= from }.maxOfOrNull { it.second }
        }.toList()
        // The oldest of them: "last checked on" must be true of the whole time.
        return if (days.isEmpty() || days.any { it == null }) null else java.time.Instant.ofEpochMilli(days.minOf { it!! }).atZone(zone).toLocalDate()
    }

    /** The stored notes, by [ClarityNotes.key], that the last file from Clarity's own page for their time did not have. */
    fun gone(settings: PhoneSettings): Set<String> = prefs.getStringSet(GONE + key(settings, ExportPortal.CLARITY), emptySet()).orEmpty()

    private companion object { const val CHECKED = "checked-"; const val GONE = "gone-" }
}
