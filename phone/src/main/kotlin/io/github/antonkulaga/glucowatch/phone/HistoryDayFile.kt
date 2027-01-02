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
 * is read or written: the Avro file is written and read back, and the text goes only when every row of it is there. A day of Livia's size takes
 * about a second on an emulator, so one reading moves days for [Moving] at most and reads the others as text. [ExerciseHistoryStore] holds its
 * lock around every call.
 */
internal class HistoryDayFile(private val context: Context, private val name: String, private val moving: Moving = Moving()) {
    /** The time one reading may still spend on moving days; what is left moves with the next ones, never by a job of its own. */
    class Moving(private val end: Long = SystemClock.elapsedRealtime() + 3_000) { val on get() = SystemClock.elapsedRealtime() < end }

    private val folder = folder(context)
    private val text = File(folder, "$name.json")
    private val avro = File(folder, "$name.avro")
    private val texts get() = TEXT.map { File(text.path + it) }.filter { it.isFile }

    /** The name the merged days are noted under, whatever the form of the file. */
    val mark = "$name.json"
    /** The bytes on disk in any of the forms: another number means that the day was written again. */
    val bytes get() = avro.length() + texts.sumOf { it.length() }

    /** Gives [each] stored row until it answers false; [having] as in [HistoryDay.read]. A damaged file throws: it is never a day without rows. */
    fun read(having: Set<String> = emptySet(), each: (ExportRow) -> Boolean) {
        val rows = if (texts.isEmpty()) null else move(having)
        if (rows != null) { for (row in rows) if (!each(row)) return } else if (avro.isFile) avro.inputStream().use { HistoryDay.read(it, having, each) }
    }
    fun rows(): List<ExportRow> = ArrayList<ExportRow>().also { all -> read { all.add(it) } }

    /** Replaces the day. Readers see the old file or the new one, whole. */
    fun write(rows: List<ExportRow>) {
        replace(rows)
        // What is still here could not be read whole: its readable rows are among [rows], and the original stays beside them.
        texts.forEach { it.renameTo(File(it.path + ".kept")) }
    }

    /** Moves the text of this day to Avro and gives its rows; null when the Avro file has them all already. */
    private fun move(having: Set<String>): List<ExportRow>? {
        val stored = if (avro.isFile) try { ArrayList<ExportRow>().also { all -> avro.inputStream().use { file -> HistoryDay.read(file) { all.add(it) } } } } catch (e: IOException) { null } else null
        val json = try { PrivateHistoryFile.read(text) } catch (e: Exception) { if (stored == null) throw e; null }
        // Half a year is asked for two fields: a text that names neither has no such row.
        if (stored == null && json != null && having.isNotEmpty() && having.none { it in json }) return emptyList()
        val whole = json?.let(ExportLog::decodeWhole)
        if (whole == null) return if (stored != null) null else ExportLog.decode(json.orEmpty())
        // Both are here when the move was cut off, or after an older version of the app wrote the day once more.
        val all = if (stored == null) whole else (stored + whole).distinctRows().sortedBy { it.timeMillis }
        if (!moving.on) return all
        val time = texts.maxOf { it.lastModified() }
        try {
            if (all != stored) { replace(all); avro.setLastModified(time) }
            texts.forEach { it.delete() }
        } catch (e: IOException) { ExportDiagnostics.event(context, "history_day_stays_text", error = e) }
        return all
    }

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
        private val TEXT = listOf("", ".bak", ".gz", ".gz.bak")
        private val FORMS = listOf(".avro") + TEXT.map { ".json$it" }
        /** `<key>-<day>` of a file that holds a stored day; null for any other. */
        fun nameOf(file: File): String? = FORMS.sortedByDescending { it.length }.firstOrNull { file.name.endsWith(it) }?.let { file.name.removeSuffix(it) }
    }
}
