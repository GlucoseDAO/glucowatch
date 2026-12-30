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
 * Adds the Dexcom and CareLink files that a browser saved in the phone's GlucoPhone folder, without a button (Livia, D63). It looks when the export or
 * the storage screen comes to the front and never on a timer; each look, file and failure is a line in Share logs, without names of files.
 */
internal class FolderImport(private val context: Context) {
    /** Why a file is not added yet: nothing to compare it with, too little, values that contradict the stored ones, or dates that can be read two ways. */
    enum class Why { PERSON, UNCLEAR, CONTRADICTS, DATES }
    /** A question about [file]. The answer holds for the accounts and the folder it was asked for, [asked], and for no others. */
    data class Waiting(val file: ExportDownloadFolder.Csv, val why: Why, val asked: String)
    data class Look(val added: Int, val waiting: List<Waiting>, val failed: Int, val at: Long)

    private val folder = ExportDownloadFolder(context)
    private val prefs = context.getSharedPreferences("folder-import", Context.MODE_PRIVATE)
    private val history = ExerciseHistoryStore(context)
    /** The date formats given for files that still wait for another answer. */
    private val formats = mutableMapOf<String, HistoricalCsv.DateOrder>()

    /** Only the app's own Raw folder, or the GlucoPhone folder around it, of which only Raw is read: a permission for any other is not used without a tap. */
    fun ready(): Boolean = tree().let { it == ROOT || it == RAW || it.startsWith("$RAW/") }
    private fun tree() = folder.tree()?.let { runCatching { DocumentsContract.getTreeDocumentId(it) }.getOrNull() }.orEmpty()
    private fun inside(file: ExportDownloadFolder.Csv) = runCatching { DocumentsContract.getDocumentId(file.uri) }.getOrNull()?.startsWith("$RAW/") == true

    /** The files belong to these connections and this CareLink login; another of either asks again. */
    private fun owner(settings: PhoneSettings) = "${history.accountKey(settings)}|${settings.reportPerson}"
    private fun asked(owner: String) = "$owner|${tree()}"
    private fun now() = asked(owner(PhoneSettingsStore(context).load()))
    private fun mark(file: ExportDownloadFolder.Csv) = Workout.digest(file.fingerprint.toByteArray()).take(16)
    private fun done(owner: String) = prefs.getStringSet("done-$owner", emptySet()).orEmpty()
    private fun finish(owner: String, file: ExportDownloadFolder.Csv) = prefs.edit().putStringSet("done-$owner", done(owner) + mark(file)).apply()

    /** The person said that the files of the folder are of the person whose history is on the phone. */
    fun confirm(files: List<Waiting>) { val now = now(); if (files.all { it.asked == now }) prefs.edit().putBoolean("mine-$now", true).apply() }
    /** They are not, or are not wanted: the files stay where they are and are not asked about again. */
    fun leave(files: List<Waiting>) {
        val owner = owner(PhoneSettingsStore(context).load()); val now = asked(owner)
        if (files.any { it.asked != now }) return
        prefs.edit().putStringSet("done-$owner", done(owner) + files.map { mark(it.file) }).apply()
        ExportDiagnostics.event(context, "folder_files_left_out", stage = "${files.size}")
    }

    /**
     * Reads the files that were not seen yet and adds those that are of this person. [allow] are files the person has just said yes to, [orders] the
     * date formats they gave. Null when there is no folder to read, or only demo data.
     */
    suspend fun look(allow: Set<Waiting> = emptySet(), orders: Map<Waiting, HistoricalCsv.DateOrder> = emptyMap()): Look? = lock.withLock { withContext(Dispatchers.IO) {
        val settings = PhoneSettingsStore(context).load()
        if (settings.demo || !ready()) return@withContext null
        val owner = owner(settings); val now = asked(owner); val seen = done(owner)
        orders.forEach { (waiting, order) -> if (waiting.asked == now) formats[now + mark(waiting.file)] = order }
        val all = try { folder.csvFiles(0).filter(::inside) } catch (e: Exception) {
            ExportDiagnostics.event(context, "folder_read_failed", error = e); return@withContext Look(0, emptyList(), 1, System.currentTimeMillis())
        }
        val fresh = all.filter { mark(it) !in seen && folder.state(it) == ExportDownloadFolder.State.READY }
        ExportDiagnostics.event(context, "folder_read", stage = "${all.size} files, ${fresh.size} new")
        var added = 0; var failed = 0; val waiting = mutableListOf<Waiting>()
        for (file in fresh) {
            ensureActive()
            try {
                val yes = allow.any { it.file == file && it.asked == now }
                when (val end = add(file, settings, owner, now, yes, formats[now + mark(file)])) {
                    null -> added++
                    is Why -> { waiting += Waiting(file, end, now); ExportDiagnostics.event(context, "folder_file_waits", bytes = file.size, fileKey = file.fingerprint, stage = end.name.lowercase()) }
                    else -> { finish(owner, file); ExportDiagnostics.event(context, "folder_file_skipped", bytes = file.size, fileKey = file.fingerprint, stage = end.toString()) }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            // One that could not be opened is tried at the next look; one that cannot be understood would fail each time, and is said once.
            catch (e: Exception) { failed++; if (e !is java.io.IOException && e !is SecurityException && e !is IllegalStateException) finish(owner, file); ExportDiagnostics.event(context, "folder_file_failed", bytes = file.size, fileKey = file.fingerprint, error = e) }
            catch (e: OutOfMemoryError) { failed++; finish(owner, file); ExportDiagnostics.event(context, "folder_file_failed", bytes = file.size, fileKey = file.fingerprint, error = e) }
        }
        Look(added, waiting, failed, System.currentTimeMillis())
    } }

    /** Null when it was added, a [Why] when it waits for the person, or words for why it is of no use. */
    private fun add(file: ExportDownloadFolder.Csv, settings: PhoneSettings, owner: String, now: String, yes: Boolean, given: HistoricalCsv.DateOrder?): Any? {
        val text = folder.read(file)
        val source = runCatching { HistoricalCsv.source(text) }.getOrNull() ?: return "neither a Dexcom nor a CareLink file"
        val portal = ExportPortal.entries.first { it.source == source }
        val order = if (portal == ExportPortal.CLARITY) HistoricalCsv.DateOrder.DAY_FIRST
            else given ?: HistoricalCsv.inferDateOrder(text) ?: HistoryExportStore(context).learnedOrder(settings) ?: return Why.DATES
        val rows = HistoricalCsv.parse(text, source, ZoneId.systemDefault(), order)
        if (rows.isEmpty()) return "no events"
        // A download that an export has taken already, or a copy of one.
        val kept = OriginalFile.missing(rows) { day -> stored(settings, day).mapTo(HashSet(), OriginalFile::key) }.isEmpty()
        if (kept) return "already in the history"
        if (!yes) {
            val both = history.days(settings).toSet().intersect(rows.mapTo(HashSet(), OriginalFile::day)).sortedDescending().take(COMPARED).toSet()
            when (FileOwner.match(rows.filter { OriginalFile.day(it) in both }, both.flatMap { stored(settings, it) })) {
                FileOwner.Match.SAME -> {}
                FileOwner.Match.OTHER -> return Why.CONTRADICTS
                FileOwner.Match.UNCLEAR -> return Why.UNCLEAR
                FileOwner.Match.NOTHING -> if (!prefs.getBoolean("mine-$now", false)) return Why.PERSON
            }
        }
        check(owner(PhoneSettingsStore(context).load()) == owner) { "The connected accounts changed." }
        // No copy is made: the file lies in the app's own folder already.
        history.save(rows, settings); StoredDays(context).added(settings, portal, rows); HistoryImports.added()
        if (portal == ExportPortal.CARELINK && given != null) HistoryExportStore(context).learn(settings, given)
        finish(owner, file)
        ExportDiagnostics.event(context, "folder_file_added", portal, file.size, file.fingerprint, "${rows.size} rows")
        return null
    }

    private fun stored(settings: PhoneSettings, day: LocalDate): List<ExportRow> {
        val from = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        return history.load(settings, from, from + 86_400_000)
    }

    companion object {
        private const val ROOT = "primary:Download/GlucoPhone"
        private const val RAW = "$ROOT/Raw"
        /** Days compared at most: five of them hold over a thousand readings. */
        private const val COMPARED = 5
        private val lock = Mutex()
        val supported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    }
}
