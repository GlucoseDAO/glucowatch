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

    private fun files(settings: PhoneSettings, portal: ExportPortal): List<LongRange> =
        prefs.getStringSet(key(settings, portal), emptySet()).orEmpty().mapNotNull { text ->
            val (from, until) = text.split("..").map { it.toLongOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
            if (from == null || until == null) null else from..until
        }

    fun hasFiles(settings: PhoneSettings, portal: ExportPortal) = files(settings, portal).isNotEmpty()

    /** The days of [days] that a site has given whole. */
    fun given(settings: PhoneSettings, days: List<DayCoverage>, zone: ZoneId = ZoneId.systemDefault()): Map<ExportPortal, Set<LocalDate>> =
        ExportPortal.entries.associateWith { portal -> DayCoverage.given(days.map { it.day }, files(settings, portal), zone) }

    /** A file with [rows] was added: the time it covers is kept, never the dates that were asked for. */
    fun added(settings: PhoneSettings, portal: ExportPortal, rows: List<ExportRow>) = synchronized(HistoryImports) {
        val span = DayCoverage.fileSpan(rows) ?: return
        prefs.edit().putStringSet(key(settings, portal), DayCoverage.addFile(files(settings, portal), span).map { "${it.first}..${it.last}" }.toSet()).apply()
    }
}
