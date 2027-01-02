package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.os.SystemClock
import glucowatch.core.ExportLog
import glucowatch.core.ExportRow
import glucowatch.core.distinctRows
import glucowatch.core.store.HistoryDay
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * One UTC day of the stored history: `<base>.avro` ([HistoryDay]). Until 0.1.54 it was compressed JSON text, which is moved the first time the day
 * is read or written: the Avro file is written and read back, and the text goes only when every row of it is there. A
 * file that is damaged, or says more than this version can read, is never deleted or written over: it is set aside as `<file>.kept<n>`.
 *
 * A day of Livia's size takes about a second on an emulator, so one reading moves days for [Moving] at most and reads the others as text.
 * [ExerciseHistoryStore] holds its lock around every call.
 */
internal class HistoryDayFile(private val context: Context, private val name: String, private val moving: Moving = Moving()) {
    /**
     * The time one reading may still spend on moving days; what is left moves with the next ones, never by a job of its own. Only the moving counts:
     * the days read on the way to a text would use the time up, and the last texts would never move.
     */
    class Moving(private var left: Long = 3_000) {
        val on get() = left > 0
        fun <T> spend(what: () -> T): T { val from = SystemClock.elapsedRealtime(); try { return what() } finally { left -= SystemClock.elapsedRealtime() - from } }
    }

    private val folder = folder(context)
    private val text = File(folder, "$name.json")
    private val avro = File(folder, "$name.avro")
    private val texts get() = TEXT.map { File(text.path + it) }.filter { it.isFile }

    /** The name the merged days are noted under, whatever the form of the file. */
    val mark = "$name.json"
    /** The bytes on disk in any of the forms: another number means that the day was written again. */
    val bytes get() = avro.length() + texts.sumOf { it.length() }

    /** The files of this day that hold something [rows] does not, as they were [forWriting] read them; null before. */
    private var unread: List<File>? = null

    /**
     * Gives [each] stored row until it answers false; [having] as in [HistoryDay.read]. Of a damaged day it gives what can be read, and the export
     * log says so. A damaged day of which nothing can be read throws: it is never a day without rows.
     */
    fun read(having: Set<String> = emptySet(), each: (ExportRow) -> Boolean) {
        if (texts.isNotEmpty()) { for (row in both(having)) if (!each(row)) return; return }
        if (!avro.isFile) return
        var given = false
        try { avro.inputStream().use { file -> HistoryDay.read(file, having) { given = true; each(it) } } }
        catch (e: IOException) { incomplete(e); if (!given) throw e }
    }

    fun all(): List<ExportRow> = ArrayList<ExportRow>().also { all -> read { all.add(it) } }

    /** Every row that can be read, none when nothing can: for a day that is written again. [write] then knows which files were not read whole. */
    fun forWriting(): List<ExportRow> {
        if (texts.isNotEmpty()) return both(emptySet(), writing = true)
        val rows = ArrayList<ExportRow>(); unread = emptyList()
        if (avro.isFile) readAvro(rows)?.let { unread = listOf(avro); incomplete(it) }
        return rows
    }

    /** Replaces the day with [rows], those of [forWriting] among them. Readers see the old file or the new one, whole; a file not read whole is set aside first. */
    fun write(rows: List<ExportRow>) {
        val left = unread ?: run { forWriting(); unread!! }
        // A copy, so that the day is in its place all the time.
        if (avro in left) avro.inputStream().use { from -> FileOutputStream(aside(avro)).use { to -> from.copyTo(to); to.fd.sync() } }
        replace(rows)
        texts.forEach { if (it in left) it.renameTo(aside(it)) else it.delete() }
        unread = null
    }

    /** What the Avro file gives; the error that ended it when it is damaged. */
    private fun readAvro(into: MutableList<ExportRow>): IOException? =
        try { avro.inputStream().use { file -> HistoryDay.read(file) { into.add(it) } }; null } catch (e: IOException) { e }

    /**
     * The rows of a day that has a text, alone or beside an Avro file: both are there when the move was cut off, or after an older version of the app
     * wrote the day once more. The day is moved when every file was read whole and nothing in the text is missing from the rows.
     */
    private fun both(having: Set<String>, writing: Boolean = false): List<ExportRow> {
        val stored = ArrayList<ExportRow>(); val damage = if (avro.isFile) readAvro(stored) else null
        var error: Exception? = damage
        val json = try { PrivateHistoryFile.read(text) } catch (e: Exception) { error = e; null }
        // Half a year is asked for two fields: a text that names neither has no such row.
        if (!avro.isFile && json != null && having.isNotEmpty() && having.none { it in json }) return emptyList()
        val (told, whole) = json?.let(ExportLog::decodeStored) ?: (emptyList<ExportRow>() to false)
        val all = if (stored.isEmpty()) told else (stored + told).distinctRows().sortedBy { it.timeMillis }
        // Two rows of one event can differ in a detail, and only the first stays: then the text has something the rows do not.
        val covered = whole && (stored.isEmpty() || all.toHashSet().containsAll(told))
        unread = listOfNotNull(avro.takeIf { damage != null }) + if (covered) emptyList() else texts
        if (!whole || damage != null) incomplete(error ?: IOException("The text of a stored day could not be read whole"))
        if (all.isEmpty() && !whole && !writing) throw error ?: IOException("A stored day cannot be read")
        if (damage != null || !whole || writing || !moving.on) return all
        val time = texts.maxOf { it.lastModified() }; val was = if (avro.isFile) null else stateOf(texts)
        try { moving.spend {
            if (all != stored || !avro.isFile) { replace(all); avro.setLastModified(time) }
            if (was != null) context.getSharedPreferences(MOVED, Context.MODE_PRIVATE).edit().putString(name, stateOf(listOf(avro)) + was).apply()
            texts.forEach { if (covered) it.delete() else it.renameTo(aside(it)) }
        } } catch (e: IOException) { ExportDiagnostics.event(context, "history_day_stays_text", error = e) }
        return all
    }

    private fun incomplete(error: Exception) = ExportDiagnostics.event(context, "history_day_incomplete", stage = name.takeLast(10), error = error)

    /** A name beside [file] that no file has: what is set aside is never written over, never read as a day and never deleted. */
    private fun aside(file: File): File = generateSequence(1) { it + 1 }.map { File("${file.path}.kept$it") }.first { !it.exists() }

    private fun replace(rows: List<ExportRow>) {
        folder.mkdirs()
        val fresh = File(avro.path + ".new")
        try {
            FileOutputStream(fresh).use { out -> HistoryDay.write(rows, out); out.fd.sync() }
            if (!fresh.inputStream().use { HistoryDay.holds(rows, it) }) throw IOException("The stored day did not come back as it was written")
            if (!fresh.renameTo(avro)) throw IOException("The stored day could not be put in place")
        } finally { fresh.delete() }
    }

    companion object {
        fun folder(context: Context) = context.filesDir.resolve("exercise-history")
        private const val MOVED = "history-moved"
        private fun stateOf(files: List<File>) = files.sortedBy { it.name }.map { "${it.name.length} ${it.length()} ${it.lastModified()}" }.toString()
        /**
         * The names, sizes and times of a day's [files]: another value means that the day was written again. A move writes no new day, so a moved one
         * keeps the value of its text: what was noted of it before, such as that an earlier account's days were added, still holds.
         */
        fun state(context: Context, name: String, files: List<File>): String {
            val now = stateOf(files); val moved = context.getSharedPreferences(MOVED, Context.MODE_PRIVATE).getString(name, null)
            return if (moved != null && moved.startsWith(now)) moved.removePrefix(now) else now
        }
        private val TEXT = listOf("", ".bak", ".gz", ".gz.bak")
        private val FORMS = listOf(".avro") + TEXT.map { ".json$it" }
        /** `<key>-<day>` of a file that holds a stored day; null for any other. */
        fun nameOf(file: File): String? = FORMS.sortedByDescending { it.length }.firstOrNull { file.name.endsWith(it) }?.let { file.name.removeSuffix(it) }
    }
}
