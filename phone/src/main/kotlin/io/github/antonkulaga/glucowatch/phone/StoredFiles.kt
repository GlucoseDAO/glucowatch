package io.github.antonkulaga.glucowatch.phone

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import glucowatch.core.*
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** What the app keeps and writes on this phone, how much space it takes, and whether an original can go (RM40). Read when the screen is open, never otherwise. */
internal class StoredFiles(private val context: Context) {
    enum class Kind(val label: String, val original: Boolean) {
        DEXCOM("Dexcom", true), CARELINK("CareLink", true), STRAVA("Strava", true), FOLDER("Your download folder", true),
        PDF("Reports (PDF)", false), CSV("Exported CSV files", false), TRACKS("Other exports", false)
    }
    /** [own]: this app wrote it, so Android lets the person delete it from here. */
    data class Item(val uri: Uri, val name: String, val size: Long, val modified: Long, val kind: Kind, val own: Boolean)
    data class Space(val photos: Long, val history: Long, val rest: Long)

    /** What a check found: [missing] rows are not in the history; null when it could not be told, and [why]. */
    data class Verdict(val missing: Int?, val why: String = "")

    private val resolver = context.contentResolver
    private val prefs = context.getSharedPreferences("storage-check", Context.MODE_PRIVATE)

    fun items(): List<Item> {
        val found = linkedMapOf<String, Item>(); val root = "${Environment.DIRECTORY_DOWNLOADS}/${ReportFiles.ROOT}/"
        resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.SIZE,
            MediaStore.Downloads.DATE_MODIFIED, MediaStore.Downloads.RELATIVE_PATH),
            "${MediaStore.Downloads.OWNER_PACKAGE_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} LIKE ? AND ${MediaStore.Downloads.IS_PENDING} = 0",
            arrayOf(context.packageName, "$root%"), null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1).orEmpty(); if (name == "README.txt") continue
                val path = c.getString(4).orEmpty().removePrefix("${Environment.DIRECTORY_DOWNLOADS}/").trimEnd('/')
                val kind = when {
                    path == ReportFiles.raw(ExportPortal.CLARITY) -> Kind.DEXCOM
                    path == ReportFiles.raw(ExportPortal.CARELINK) -> Kind.CARELINK
                    path == ReportFiles.STRAVA || path.startsWith("${ReportFiles.STRAVA}/") -> Kind.STRAVA
                    path == ReportFiles.exports("application/pdf") -> Kind.PDF
                    path == ReportFiles.exports("text/csv") -> Kind.CSV
                    else -> Kind.TRACKS
                }
                val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0))
                found[uri.toString()] = Item(uri, name, c.getLong(2), c.getLong(3) * 1000, kind, true)
            }
        }
        // A folder the person gave the app may hold files that a browser or an earlier installation put there.
        val folder = ExportDownloadFolder(context)
        runCatching { folder.csvFiles(0) + folder.fitFiles(0) }.getOrDefault(emptyList()).forEach { file ->
            val media = runCatching { MediaStore.getMediaUri(context, file.uri)?.lastPathSegment }.getOrNull()
            if (media != null && found.values.any { it.uri.lastPathSegment == media }) return@forEach
            val name = resolver.query(file.uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return@forEach
            found[file.uri.toString()] = Item(file.uri, name, file.size, file.modified, Kind.FOLDER, false)
        }
        return found.values.sortedByDescending { it.modified }
    }

    fun space(): Space {
        fun size(file: File): Long = if (file.isDirectory) file.listFiles().orEmpty().sumOf(::size) else file.length()
        val photos = size(context.filesDir.resolve("food"))
        val history = listOf("exercise-history", "tracks", "workouts").sumOf { size(context.filesDir.resolve(it)) }
        val all = listOf("files", "cache", "databases", "shared_prefs", "no_backup").sumOf { size(context.dataDir.resolve(it)) }
        return Space(photos, history, (all - photos - history).coerceAtLeast(0))
    }

    /** Known only for the accounts and the file as they were: another login or another size asks for a new check. */
    private fun key(item: Item, owner: String) = "$owner|${item.uri}|${item.size}|${item.modified}"
    private fun owner() = ExerciseHistoryStore(context).accountKey(PhoneSettingsStore(context).load())
    fun verdicts(items: List<Item>): Map<Uri, Verdict> { val owner = owner()
        return items.filter { it.kind.original }.mapNotNull { item -> prefs.getString(key(item, owner), null)?.let { item.uri to Verdict(it.substringBefore('|').toIntOrNull(), it.substringAfter('|')) } }.toMap()
    }
    fun checkedAt(): Long? = prefs.getLong("at-${owner()}", 0).takeIf { it > 0 }

    /** Reads every original again and looks for each of its rows in the history. [step] is called before each file and may stop the check. */
    fun check(items: List<Item>, step: (Int, Int) -> Unit) {
        val settings = PhoneSettingsStore(context).load(); val owner = owner(); val originals = items.filter { it.kind.original }
        val days = object : LinkedHashMap<LocalDate, Set<String>>(64, .75f, true) { override fun removeEldestEntry(eldest: Map.Entry<LocalDate, Set<String>>) = size > 100 }
        val history = ExerciseHistoryStore(context); val order = HistoryExportStore(context).learnedOrder(settings)
        fun stored(day: LocalDate) = days.getOrPut(day) {
            val from = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            history.load(settings, from, from + 86_400_000, listOf(ExportRow.SOURCE_CARELINK, ExportRow.SOURCE_DEXCOM_CLARITY)).mapTo(HashSet(), OriginalFile::key)
        }
        val workouts = WorkoutStore(context)
        val found = originals.mapIndexed { i, item ->
            step(i, originals.size)
            item to try { if (item.name.endsWith(".csv", true)) table(item, order, ::stored) else workout(item, workouts) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: OutOfMemoryError) { Verdict(null, "too large to check on this phone") }
            catch (e: Exception) { Verdict(null, "could not be read: ${e.message ?: e.javaClass.simpleName}") }
        }
        step(originals.size, originals.size)
        // Half a check is not kept, and none of another account: a login that changed meanwhile starts again.
        check(owner == owner()) { "The connected accounts changed. Check the files again." }
        prefs.edit().apply {
            clear(); found.forEach { (item, verdict) -> putString(key(item, owner), "${verdict.missing ?: "?"}|${verdict.why}") }
            putLong("at-$owner", System.currentTimeMillis())
        }.apply()
    }

    private fun table(item: Item, learned: HistoricalCsv.DateOrder?, stored: (LocalDate) -> Set<String>): Verdict {
        val text = resolver.openInputStream(item.uri)?.use { StravaArchive.bounded(it, HistoricalCsv.MAX_BYTES).toString(Charsets.UTF_8) } ?: return Verdict(null, "could not be opened")
        val source = HistoricalCsv.source(text)
        val order = HistoricalCsv.inferDateOrder(text) ?: learned ?: return Verdict(null, "its dates can be read as day / month or month / day")
        val missing = OriginalFile.missing(HistoricalCsv.parse(text, source, ZoneId.systemDefault(), order, every = true), stored)
        return Verdict(missing.size, missing.firstOrNull()?.let { "the first is of ${java.time.Instant.ofEpochMilli(it.timeMillis).atZone(ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", java.util.Locale.getDefault()))}" }.orEmpty())
    }

    private fun workout(item: Item, store: WorkoutStore): Verdict {
        if (item.name.endsWith(".zip", true)) return Verdict(null, "a whole Strava archive is not checked")
        val raw = resolver.openInputStream(item.uri)?.use(WorkoutStore::readBytes) ?: return Verdict(null, "could not be opened")
        val bytes = if (item.name.endsWith(".gz", true)) StravaArchive.bounded(java.util.zip.GZIPInputStream(raw.inputStream()), FitWorkoutReader.MAX_BYTES) else raw
        val digest = Workout.digest(bytes); val entry = store.entries().firstOrNull { digest == it.digest || digest == it.id || digest in it.aliases } ?: return Verdict(1, "this workout is not in the app")
        // Loading it also proves that the app's own copy still has the bytes it was saved with.
        store.load(entry.id)
        return if (digest == entry.digest) Verdict(0) else Verdict(null, "the app keeps another file of the same workout")
    }

    /** Only from a tap on this one file, after a question. */
    fun delete(item: Item): Boolean = item.own && resolver.delete(item.uri, null, null) == 1
}
