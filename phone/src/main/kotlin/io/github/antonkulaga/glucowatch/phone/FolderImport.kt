package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.os.Build
import android.provider.DocumentsContract
import glucowatch.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Adds the Dexcom, CareLink and workout files that a browser or the person put into the phone's GlucoPhone folder, without a button (Livia, D63). It looks when the Export or
 * the Files & storage screen comes to the front and never on a timer; each look, file and failure is a line in Share logs, without names of files.
 */
internal class FolderImport(private val context: Context) {
    /** Why a file is not added yet: nothing to compare it with, too little, values that contradict the stored ones, or dates that can be read two ways. */
    enum class Why { PERSON, UNCLEAR, CONTRADICTS, DATES }
    /** A question about [file]. The answer holds for the accounts and the folder it was asked for, [asked], and for no others. */
    data class Waiting(val file: ExportDownloadFolder.Csv, val why: Why, val asked: String)
    /** [archives]: whole Strava archives that were not opened yet. They can hold years, so the person starts them. */
    /** What became of a file of the folder. A file is read once, and what was found then is kept. */
    enum class End(val words: String) {
        ADDED("added"), STORED("already in your data"), WAITS("waiting for your answer above"), ARCHIVE("a whole Strava archive, to be added with the button above"),
        SAVING("still being saved"), LEFT("left out by you"), OTHER("not from Dexcom, CareLink or a workout"), EMPTY("without any readings or events"), LARGE("too large for this phone"),
        FAILED("could not be read"), SEEN("read by an earlier version of the app")
    }
    /** One folder in GlucoPhone/Raw, and how many of its files came to which end; [now]: added by this look. */
    data class Place(val name: String, val ends: Map<End, Int>, val now: Int) { val files get() = ends.values.sum() }
    data class Look(val added: Int, val waiting: List<Waiting>, val failed: Int, val at: Long, val archives: List<ExportDownloadFolder.Csv> = emptyList(), val places: List<Place> = emptyList())

    private val folder = ExportDownloadFolder(context)
    private val prefs = context.getSharedPreferences("folder-import", Context.MODE_PRIVATE)
    private val history = ExerciseHistoryStore(context)
    // Answers and results are kept at once, file by file: a screen that closes in the middle goes on there and asks nothing twice (Livia, 2026-12-31).
    private fun noted(what: String, now: String) = prefs.getStringSet("$what-$now", emptySet()).orEmpty()
    private fun note(what: String, now: String, marks: Collection<String>) { if (marks.isNotEmpty()) prefs.edit().putStringSet("$what-$now", noted(what, now) + marks).apply() }
    private fun valued(what: String, now: String) = noted(what, now).associate { it.substringBefore('=') to it.substringAfter('=') }
    /** A file that waits, with the number of days the history had then: with more days the answer may be found without the person. */
    private fun hold(now: String, mark: String, why: Why, days: Int) = prefs.edit().putStringSet("held-$now", (valued("held", now) + (mark to "$why|$days")).map { "${it.key}=${it.value}" }.toSet()).apply()

    /** Only the app's own Raw folder, or the GlucoPhone folder around it, of which only Raw is read: a permission for any other is not used without a tap. */
    fun ready(): Boolean = tree().let { it == ROOT || it == RAW || it.startsWith("$RAW/") }
    /** Only a part of the app's own folder is allowed, such as Raw/Strava: the rest cannot be seen. Its name, or null. */
    fun part(): String? = tree().takeIf { it.startsWith("$RAW/") }?.removePrefix("$ROOT/")
    /** The person opened this archive on its own page. */
    fun opened(file: ExportDownloadFolder.Csv) = finish(owner(PhoneSettingsStore(context).load()), listOf(file), End.ARCHIVE)
    private fun tree() = folder.tree()?.let { runCatching { DocumentsContract.getTreeDocumentId(it) }.getOrNull() }.orEmpty()
    private fun inside(file: ExportDownloadFolder.Csv) = runCatching { DocumentsContract.getDocumentId(file.uri) }.getOrNull()?.startsWith("$RAW/") == true

    /** The files belong to these connections and this CareLink login; another of either asks again. */
    private fun owner(settings: PhoneSettings) = "${history.accountKey(settings)}|${settings.reportPerson}"
    // A permission for GlucoPhone itself is read as one for Raw: narrowing it asks nothing again.
    private fun asked(owner: String) = "$owner|${tree().let { if (it == ROOT) RAW else it }}"
    /** The person said that the files are theirs, to this version or, with GlucoPhone allowed, to an earlier one. */
    private fun mine(owner: String, now: String) = prefs.getBoolean("mine-$now", false) || now == "$owner|$RAW" && prefs.getBoolean("mine-$owner|$ROOT", false)
    /** The folder of [file] right under GlucoPhone/Raw. */
    private fun place(file: ExportDownloadFolder.Csv) = DocumentsContract.getDocumentId(file.uri).removePrefix("$RAW/").let { if ('/' in it) it.substringBefore('/') else "" }
    private fun now() = asked(owner(PhoneSettingsStore(context).load()))
    /** A file by its place, size and time, whichever permission it is read through: narrowing that from GlucoPhone to Raw makes no file new. */
    private fun mark(file: ExportDownloadFolder.Csv) = digest("${DocumentsContract.getDocumentId(file.uri)}|${file.size}|${file.modified}")
    private fun digest(words: String) = Workout.digest(words.toByteArray()).take(16)
    /** What 0.1.52 noted for the same file, read through either permission. */
    private fun earlier(file: ExportDownloadFolder.Csv) = listOf(ROOT, RAW).map { tree ->
        val uri = DocumentsContract.buildDocumentUriUsingTree(DocumentsContract.buildTreeDocumentUri(file.uri.authority, tree), DocumentsContract.getDocumentId(file.uri))
        digest("$uri|${file.size}|${file.modified}")
    }
    private fun done(owner: String) = prefs.getStringSet("done-$owner", emptySet()).orEmpty()
    private fun ends(owner: String): Map<String, End> = prefs.getStringSet("ends-$owner", emptySet()).orEmpty()
        .mapNotNull { text -> End.entries.firstOrNull { it.name == text.substringAfter('=') }?.let { text.substringBefore('=') to it } }.toMap()
    private fun finish(owner: String, files: List<ExportDownloadFolder.Csv>, end: End) {
        val ends = ends(owner) + files.associate { mark(it) to end }
        prefs.edit().putStringSet("done-$owner", done(owner) + files.map(::mark)).putStringSet("ends-$owner", ends.map { (mark, e) -> "$mark=${e.name}" }.toSet()).apply()
    }

    /** The person said that the files of the folder are of the person whose history is on the phone. */
    fun confirm(files: List<Waiting>) { val now = now(); if (files.all { it.asked == now }) prefs.edit().putBoolean("mine-$now", true).apply() }
    /** They are not, or are not wanted: the files stay where they are and are not asked about again, also when other days come to agree with them, until the person has all files read again. */
    fun leave(files: List<Waiting>) {
        val owner = owner(PhoneSettingsStore(context).load()); val now = asked(owner)
        if (files.any { it.asked != now }) return
        finish(owner, files.map { it.file }, End.LEFT)
        ExportDiagnostics.event(context, "folder_files_left_out", stage = "${files.size}")
    }
    /** All files are read again at the next look: what was found in them, and what was left out, is forgotten. */
    private fun forget(owner: String, now: String) = prefs.edit().remove("done-$owner").remove("ends-$owner").remove("held-$now").apply()

    /**
     * Reads the files that were not seen yet and adds those that are of this person. [allow] are files the person has just said yes to, [orders] the
     * date formats they gave. [again] reads every file, also those read before: what is in the history already is not added twice. The newest come first, since they
     * have days in common with the history, and it stops at the first that only the person can place: the one answer is for all that follow. Null when there is
     * no folder to read, or only demo data.
     */
    suspend fun look(allow: Set<Waiting> = emptySet(), orders: Map<Waiting, HistoricalCsv.DateOrder> = emptyMap(), again: Boolean = false, onFile: (Int, Int) -> Unit = { _, _ -> }): Look? = lock.withLock { withContext(Dispatchers.IO) {
        val settings = PhoneSettingsStore(context).load()
        if (settings.demo || !ready()) return@withContext null
        val owner = owner(settings); val now = asked(owner)
        note("yes", now, allow.filter { it.asked == now }.map { mark(it.file) }); note("form", now, orders.filterKeys { it.asked == now }.map { (waiting, order) -> "${mark(waiting.file)}=$order" })
        if (again) forget(owner, now)
        val seen = done(owner)
        val every = try { folder.walk().filter { inside(it) && !NOTE.matches(it.name) } } catch (e: Exception) {
            ExportDiagnostics.event(context, "folder_read_failed", error = e); return@withContext Look(0, emptyList(), 1, System.currentTimeMillis())
        }
        fun ends(file: ExportDownloadFolder.Csv, vararg with: String) = with.any { file.name.endsWith(it, true) }
        val result = HashMap<ExportDownloadFolder.Csv, End>()
        val old = ends(owner); every.forEach { if (mark(it) in seen || seen.isNotEmpty() && earlier(it).any(seen::contains)) result[it] = old[mark(it)] ?: End.SEEN }
        // A file that this app saved is read like any other: its rows may lie in the history of earlier settings only. What is there already is not added twice.
        val open = every.filter { it !in result }.filter { file ->
            val saving = System.currentTimeMillis() - file.modified < SETTLED_MS && folder.state(file) == ExportDownloadFolder.State.NOT_YET
            if (saving) result[file] = End.SAVING; !saving
        }
        val tables = open.filter { ends(it, ".csv") }; val workouts = open.filter { ends(it, *ExportDownloadFolder.WORKOUTS) }.toSet()
        val archives = open.filter { ends(it, ".zip") && folder.state(it) != ExportDownloadFolder.State.OWN }; archives.forEach { result[it] = End.ARCHIVE }
        open.filter { it !in result && it !in workouts && !ends(it, ".csv") }.forEach { result[it] = if (ends(it, ".zip")) End.ARCHIVE else End.OTHER }
        val (small, large) = (tables + workouts).partition { it.size <= if (it in workouts) FitWorkoutReader.MAX_BYTES else HistoricalCsv.MAX_BYTES }
        large.forEach { result[it] = End.LARGE }
        val fresh = small.filter { file -> (file.size > 0).also { if (!it) result[file] = End.EMPTY } }.sortedByDescending { it.modified }
        ExportDiagnostics.event(context, "folder_read", stage = "${every.size} files, ${fresh.size} ${if (again) "read again" else "new"}" + part()?.let { ", only a part of the folder is allowed" }.orEmpty())
        var added = 0; var failed = 0; val waiting = mutableListOf<Waiting>()
        val yes = noted("yes", now); val forms = valued("form", now).mapValues { HistoricalCsv.DateOrder.valueOf(it.value) }; val held = valued("held", now)
        val mine = mine(owner, now); var days = history.days(settings).size
        fun waits(file: ExportDownloadFolder.Csv, why: Why) { result[file] = End.WAITS; waiting += Waiting(file, why, now) }
        for ((i, file) in fresh.withIndex()) {
            ensureActive()
            val mark = mark(file)
            // One answer is for all: the rest is read when it is there.
            if (waiting.any { it.why == Why.PERSON }) { waits(file, Why.PERSON); continue }
            val before = held[mark]?.split('|')?.takeIf { it[1] == "$days" && mark !in yes }?.let { Why.valueOf(it[0]) }
            if (before != null && !(before == Why.PERSON && mine) && !(before == Why.DATES && mark in forms)) { waits(file, before); continue }
            onFile(i + 1, fresh.size)
            try {
                when (val end = if (file in workouts) addWorkout(file, owner, now, mark in yes) else add(file, settings, owner, now, mark in yes, forms[mark])) {
                    null -> { added++; result[file] = End.ADDED; days = history.days(settings).size }
                    is Why -> {
                        waits(file, end); hold(now, mark, end, days); ExportDiagnostics.event(context, "folder_file_waits", bytes = file.size, fileKey = file.fingerprint, stage = end.name.lowercase())
                    }
                    else -> { end as End; result[file] = end; finish(owner, listOf(file), end); ExportDiagnostics.event(context, "folder_file_skipped", bytes = file.size, fileKey = file.fingerprint, stage = end.words) }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            // One that could not be opened is tried at the next look; one that cannot be understood would fail each time, and is said once.
            catch (e: Exception) { failed++; result[file] = End.FAILED; if (e !is java.io.IOException && e !is SecurityException && e !is IllegalStateException) finish(owner, listOf(file), End.FAILED); ExportDiagnostics.event(context, "folder_file_failed", bytes = file.size, fileKey = file.fingerprint, error = e) }
            catch (e: OutOfMemoryError) { failed++; result[file] = End.LARGE; finish(owner, listOf(file), End.LARGE); ExportDiagnostics.event(context, "folder_file_failed", bytes = file.size, fileKey = file.fingerprint, error = e) }
        }
        Look(added, waiting, failed, System.currentTimeMillis(), archives, every.groupBy(::place).toSortedMap().map { (name, files) ->
            Place(name, files.groupingBy { result[it] ?: End.SEEN }.eachCount().toSortedMap(), files.count { it in fresh && result[it] == End.ADDED }) })
    } }

    /** As [add], for one workout. Nothing in it says whose it is, so the first is asked about, together with any other file of the folder that is. */
    private fun addWorkout(file: ExportDownloadFolder.Csv, owner: String, now: String, yes: Boolean): Any? {
        val name = file.name
        val packed = context.contentResolver.openInputStream(file.uri)?.use(WorkoutStore::readBytes) ?: throw java.io.IOException("Could not open activity.")
        val bytes = if (name.endsWith(".gz", true)) StravaArchive.bounded(java.util.zip.GZIPInputStream(packed.inputStream()), FitWorkoutReader.MAX_BYTES) else packed
        val plain = if (name.endsWith(".gz", true)) name.dropLast(3) else name
        val store = WorkoutStore(context); val id = Workout.digest(bytes)
        if (store.entries().any { it.id == id || it.digest == id || id in it.aliases }) return End.STORED
        val workout = WorkoutRecording.read(bytes, plain)
        if (!yes && !mine(owner, now)) return Why.PERSON
        // No copy is made: the file lies in the app's own folder already.
        val fresh = store.import(StravaArchive.Recording(workout, bytes, plain)).second
        finish(owner, listOf(file), if (fresh) End.ADDED else End.STORED)
        if (!fresh) return End.STORED
        ExportDiagnostics.event(context, "folder_workout_added", bytes = file.size, fileKey = file.fingerprint)
        return null
    }

    /** Null when it was added, a [Why] when it waits for the person, or the [End] of one that is of no use. */
    private fun add(file: ExportDownloadFolder.Csv, settings: PhoneSettings, owner: String, now: String, yes: Boolean, given: HistoricalCsv.DateOrder?): Any? {
        val text = folder.read(file)
        val source = runCatching { HistoricalCsv.source(text) }.getOrNull() ?: return End.OTHER
        val portal = ExportPortal.entries.first { it.source == source }
        val order = if (portal == ExportPortal.CLARITY) HistoricalCsv.DateOrder.DAY_FIRST
            else given ?: HistoricalCsv.inferDateOrder(text) ?: HistoryExportStore(context).learnedOrder(settings) ?: return Why.DATES
        val rows = HistoricalCsv.parse(text, source, ZoneId.systemDefault(), order)
        if (rows.isEmpty()) return End.EMPTY
        // Each stored day is read once, for both questions: is all of it there already (an export took it, or a copy of it), and is it the same person's.
        val here = history.days(settings).toSet(); val telling = HashMap<LocalDate, List<ExportRow>>()
        val kept = OriginalFile.missing(rows) { day ->
            if (day !in here) emptySet() else stored(settings, day) { it.source == source || FileOwner.telling(it) }.also { telling[day] = it.filter(FileOwner::telling) }
                .filter { it.source == source }.mapTo(HashSet(), OriginalFile::key)
        }.isEmpty()
        if (kept) return End.STORED
        if (!yes) {
            when (FileOwner.match(rows, here) { telling[it].orEmpty() }) {
                FileOwner.Match.SAME -> {}
                FileOwner.Match.OTHER -> return Why.CONTRADICTS
                FileOwner.Match.UNCLEAR -> return Why.UNCLEAR
                FileOwner.Match.NOTHING -> if (!mine(owner, now)) return Why.PERSON
            }
        }
        check(owner(PhoneSettingsStore(context).load()) == owner) { "The connected accounts changed." }
        // No copy is made: the file lies in the app's own folder already.
        history.save(rows, settings); StoredDays(context).added(settings, portal, rows); HistoryImports.added()
        if (portal == ExportPortal.CARELINK && given != null) HistoryExportStore(context).learn(settings, given)
        finish(owner, listOf(file), End.ADDED)
        ExportDiagnostics.event(context, "folder_file_added", portal, file.size, file.fingerprint, "${rows.size} rows")
        return null
    }

    private fun stored(settings: PhoneSettings, day: LocalDate, keep: (ExportRow) -> Boolean): List<ExportRow> {
        val from = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        return history.load(settings, from, from + 86_400_000, keep = keep)
    }

    companion object {
        private const val ROOT = ExportDownloadFolder.ROOT
        private const val RAW = ExportDownloadFolder.RAW
        /** A file changed longer ago than this is not being written any more, also when Android has not listed it: one moved with a file manager. */
        private const val SETTLED_MS = 120_000L
        /** The note the app puts into each of its folders; Android numbers it when another installation left one. */
        private val NOTE = Regex("""README( \(\d+\))?\.txt""")
        private val lock = Mutex()
        val supported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    }
}
