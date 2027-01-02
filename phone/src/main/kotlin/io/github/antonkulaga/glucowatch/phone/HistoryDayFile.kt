package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.os.SystemClock
import android.util.AtomicFile
import glucowatch.core.CompressedText
import glucowatch.core.ExportLog
import glucowatch.core.ExportRow
import glucowatch.core.distinctRows
import glucowatch.core.store.HistoryDay
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * One UTC day of the stored history. Its text, `<name>.json.gz`, is the record: every version of the app writes and reads it, and a version that is
 * installed back sees everything (Livia, 2027-01-02). A finished day also gets a copy in the cache folder as Avro ([HistoryDay]), which reads faster.
 * The copy names the text it was made of: once the text is another one, or the copy is damaged or gone, the text is read and the copy made again.
 *
 * A text that cannot be read whole is never lost: a save sets it aside as `<file>.kept<n>`. [ExerciseHistoryStore] holds its lock around every call.
 */
internal class HistoryDayFile(private val context: Context, private val name: String, private val copying: Copying = Copying()) {
    /** The time one reading may still spend on making and checking copies; the other days get theirs with the next readings, never by a job of its own. */
    class Copying(private var left: Long = 3_000) {
        val on get() = left > 0
        fun <T> spend(what: () -> T): T { val from = SystemClock.elapsedRealtime(); try { return what() } finally { left -= SystemClock.elapsedRealtime() - from } }
    }

    private val base = File(context.filesDir.resolve("exercise-history"), "$name.json")
    private val copy = File(folder(context), "$name.avro")
    private val day = name.takeLast(10)
    /** The compressed text and the plain one of the first versions. Both are there when a save was cut off. */
    private val texts get() = listOf(File(base.path + ".gz"), base).filter { it.isFile || File(it.path + ".bak").isFile }

    /** The name the merged days are noted under. */
    val mark: String get() = base.name
    /** The bytes of the text on disk: another number means that the day was written again. */
    val bytes get() = listOf("", ".bak", ".gz", ".gz.bak").sumOf { File(base.path + it).length() }

    /** [rows] of the texts; [left] are those that say something the rows do not, because they are damaged or hold what this version does not know. */
    private class Told(val rows: List<ExportRow>, val left: List<File>, val error: Exception?)
    private var told: Told? = null

    private fun text(file: File) = CompressedText.decode(AtomicFile(file).openRead().use { glucowatch.core.StravaArchive.bounded(it, PrivateHistoryFile.MAX_BYTES + 65536) }, PrivateHistoryFile.MAX_BYTES)

    private fun texts(having: Set<String> = emptySet()): Told {
        var error: Exception? = null
        val each = texts.map { file ->
            val text = try { text(file) } catch (e: Exception) { error = e; null }
            // Half a year is asked for two fields: a text that names neither has no such row.
            if (text != null && having.isNotEmpty() && having.none { it in text }) Triple(file, emptyList<ExportRow>(), true)
            else { val (rows, whole) = text?.let(ExportLog::decodeStored) ?: (emptyList<ExportRow>() to false); Triple(file, rows, whole) }
        }
        val rows = each.singleOrNull()?.second ?: each.flatMap { it.second }.distinctRows().sortedBy { it.timeMillis }
        // Of two rows of one event that differ in a detail only the first stays: then the other text says something the rows do not.
        val all by lazy { rows.toHashSet() }
        val left = each.filter { (_, own, whole) -> !whole || each.size > 1 && !all.containsAll(own) }.map { it.first }
        if (each.size > 1) HistoryCopies.note(context, day, "two texts", each[0].second.size, each[1].second.size, each[0].second, each[1].second)
        if (left.isNotEmpty()) ExportDiagnostics.event(context, "history_day_incomplete", stage = day, error = error ?: IOException("A stored day could not be read whole"))
        return Told(rows, left, error)
    }

    /** Which text a copy was made of: its form, size, time and last bytes, which in a compressed file are the checksum of its words. */
    private fun stamp() = texts.joinToString { file ->
        val end = runCatching { RandomAccessFile(file, "r").use { f -> ByteArray(minOf(8, f.length().toInt())).also { f.seek(f.length() - it.size); f.readFully(it) } } }.getOrDefault(ByteArray(0))
        "${file.name.length} ${file.length()} ${file.lastModified()} ${end.joinToString("") { "%02x".format(it) }}"
    }

    /**
     * Gives [each] stored row until it answers false; [having] as in [HistoryDay.read]. Of a damaged day it gives what can be read, and the export
     * log says so. A day of which nothing can be read throws: it is never a day without rows. Should a copy turn out damaged on the way, the rows
     * it gave come once more with the text: a caller takes each event once anyway.
     */
    fun read(having: Set<String> = emptySet(), each: (ExportRow) -> Boolean) {
        if (texts.isEmpty()) return
        val stamp = stamp()
        if (copy.isFile) {
            if (having.isEmpty() && copying.on && HistoryCopies.unchecked(context, name, stamp)) { copying.spend { compare(stamp) }.forEach { if (!each(it)) return }; return }
            try { if (copy.inputStream().use { HistoryDay.read(it, having, stamp, each) }) return }
            catch (e: IOException) { copy.delete(); ExportDiagnostics.event(context, "history_copy_damaged", stage = day, error = e) }
        }
        val now = texts(having)
        if (now.rows.isEmpty() && now.left.isNotEmpty()) throw now.error ?: IOException("A stored day cannot be read")
        // Today's text changes with every fetch, and a copy of it would be made again each time.
        val rows = if (having.isEmpty() && now.left.isEmpty() && copying.on && day < LocalDate.now(ZoneOffset.UTC).minusDays(1).toString())
            copying.spend { tidy(now).also { make(it, stamp()) } } else now.rows
        for (row in rows) if (!each(row)) return
    }
    fun all(): List<ExportRow> = ArrayList<ExportRow>().also { all -> read { all.add(it) } }

    /** Every row of the texts that can be read, none when nothing can: for a day that is written again. [write] then knows which texts to set aside. */
    fun forWriting(): List<ExportRow> = (if (texts.isEmpty()) Told(emptyList(), emptyList(), null) else texts()).also { told = it }.rows

    /** Replaces the day with [rows], those of [forWriting] among them. Readers see the old text or the new one, whole. */
    fun write(rows: List<ExportRow>) {
        val left = (told ?: run { forWriting(); told!! }).left
        // A copy, so that the day is in its place all the time.
        left.forEach { file -> AtomicFile(file).openRead().use { from -> aside(file).outputStream().use { to -> from.copyTo(to); to.fd.sync() } } }
        PrivateHistoryFile.write(base, ExportLog.encode(rows))
        told = null
    }

    /**
     * Before a finished day gets its copy, the empty sensor places that old versions stored at every read go from its text ([glucowatch.core.EmptySlots]).
     * It costs nothing of its own: the day is read anyway. The new text is read back before it takes the old one's place, and the log says how many rows went.
     */
    private fun tidy(now: Told): List<ExportRow> {
        val rows = glucowatch.core.EmptySlots.thin(now.rows)
        glucowatch.core.EmptySlots.keptFor(now.rows).takeIf { it.isNotEmpty() }?.let { ExportDiagnostics.event(context, "history_places_kept", stage = "$day ${it.joinToString(" ")}") }
        if (rows.size == now.rows.size || texts.size > 1) return now.rows
        return try {
            val (back, whole) = ExportLog.decodeStored(ExportLog.encode(rows))
            // Whatever the thinning did: every row that says anything more is still there, in its order.
            val plain = glucowatch.core.EmptySlots::isPlain
            if (now.rows.filterNot(plain) != back.filterNot(plain)) throw IOException("A row that is not an empty place would go")
            if (!whole || back != rows) throw IOException("A day without its empty places is not what it was")
            told = now; write(rows); HistoryCopies.note(context, day, "empty places removed", now.rows.size, rows.size, now.rows, rows); rows
        } catch (e: IOException) { ExportDiagnostics.event(context, "history_tidy_failed", stage = day, error = e); now.rows }
    }

    private fun make(rows: List<ExportRow>, stamp: String) {
        val fresh = File(copy.path + ".new")
        try {
            copy.parentFile?.mkdirs()
            fresh.outputStream().use { HistoryDay.write(rows, it, stamp) }
            val back = ArrayList<ExportRow>(); fresh.inputStream().use { file -> HistoryDay.read(file) { back.add(it) } }
            HistoryCopies.note(context, day, "copy made", rows.size, back.size, rows, back)
            if (back != rows) throw IOException("The copy of a stored day is not what was written")
            if (!fresh.renameTo(copy)) throw IOException("The copy of a stored day could not be put in place")
            HistoryCopies.made(name)
        } catch (e: IOException) { ExportDiagnostics.event(context, "history_copy_failed", stage = day, error = e) } finally { fresh.delete() }
    }

    /** Once for each copy, in a later run of the app than the one that made it: both forms are read and compared, and the log says what was found. */
    private fun compare(stamp: String): List<ExportRow> {
        val now = texts(); val back = ArrayList<ExportRow>()
        // A text that became unreadable says nothing about its copy: the copy stays, and nothing is made of what is left of the text (gluco-astra, 2027-01-02).
        if (now.left.isNotEmpty()) { if (now.rows.isEmpty()) throw now.error ?: IOException("A stored day cannot be read"); return now.rows }
        val error = try { if (copy.inputStream().use { file -> HistoryDay.read(file, of = stamp) { back.add(it) } }) null else return now.rows.also { make(it, stamp) } } catch (e: IOException) { e }
        HistoryCopies.note(context, day, if (error == null) "copy checked" else "copy damaged", now.rows.size, back.size, now.rows, back)
        if (error == null && back == now.rows) HistoryCopies.checked(context, name, stamp) else copy.delete()
        return now.rows
    }

    /** A name beside [file] that no file has: what is set aside is never written over, never read as a day and never deleted. */
    private fun aside(file: File): File = generateSequence(1) { it + 1 }.map { File("${file.path}.kept$it") }.first { !it.exists() }

    companion object {
        /** In the cache: Android may clear it when space is short, and the next readings make the copies again. */
        fun folder(context: Context) = context.cacheDir.resolve("history-days")
    }
}

/**
 * Whether the texts of the stored days and their copies agree, one line for each comparison (Livia, 2027-01-02: "add a log to see how it behaves on
 * real phone"). Rows are counted by kind; no reading, dose or account is in it. Share logs sends it.
 */
internal object HistoryCopies {
    const val FILE = "history-copies.csv"
    private const val HEADER = "time,day,what,rows_in_text,rows_in_copy,only_in_text,only_in_copy"
    private const val MAX_BYTES = 256 * 1024
    private const val CHECKED = "history-copies"
    private val made = HashSet<String>()
    private val told = HashSet<String>()

    private fun file(context: Context) = File(PhoneFetchLog.folder(context), FILE)
    /** As after a new start of the app, for the tests. */
    @Synchronized internal fun restarted() = made.clear()
    @Synchronized fun made(name: String) { made.add(name) }
    @Synchronized fun unchecked(context: Context, name: String, stamp: String) = name !in made && prefs(context).getString(name, null) != stamp
    fun checked(context: Context, name: String, stamp: String) = prefs(context).edit().putString(name, stamp).apply()
    private fun prefs(context: Context) = context.getSharedPreferences(CHECKED, Context.MODE_PRIVATE)

    /** For "two texts" the two numbers are those of the compressed and of the plain text. */
    @Synchronized
    fun note(context: Context, day: String, what: String, text: Int, copy: Int, a: List<ExportRow>, b: List<ExportRow>) {
        // A day with two texts that differ is read as such each time: said once in a run of the app.
        if (what == "two texts" && !told.add("$day $text $copy")) return
        runCatching {
            fun only(from: List<ExportRow>, other: List<ExportRow>): String { val there = other.toHashSet(); return from.filter { it !in there }.groupingBy { it.kind }.eachCount().entries.joinToString(" ") { "${it.key}:${it.value}" }.ifEmpty { "0" } }
            val (x, y) = if (a == b) "0" to "0" else only(a, b) to only(b, a)
            val file = file(context)
            if (file.length() > MAX_BYTES) file.writeText(HEADER + "\n" + file.readText().takeLast(MAX_BYTES / 2).substringAfter('\n'))
            if (!file.isFile) file.writeText(HEADER + "\n")
            file.appendText("${glucowatch.core.FetchLogText.format(System.currentTimeMillis())},$day,$what,$text,$copy,$x,$y\n")
        }
    }
    fun text(context: Context): String? = file(context).takeIf { it.isFile }?.readText()
}
