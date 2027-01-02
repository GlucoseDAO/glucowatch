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

    /** What a check found: [missing] rows are not in the history; null when it could not be told, and [why]. [old]: the history changed since, so it says nothing now. */
    data class Verdict(val missing: Int?, val why: String = "", val old: Boolean = false)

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
        val own = found.values.mapNotNullTo(HashSet()) { it.uri.lastPathSegment }
        runCatching { folder.csvFiles(0) + folder.fitFiles(0) + folder.archives() }.getOrDefault(emptyList()).forEach { file ->
            val media = runCatching { MediaStore.getMediaUri(context, file.uri)?.lastPathSegment }.getOrNull()
            if (media != null && media in own) return@forEach
            val name = resolver.query(file.uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return@forEach
            found[file.uri.toString()] = Item(file.uri, name, file.size, file.modified, place(file.uri), false)
        }
        return found.values.sortedByDescending { it.modified }
    }

    /** A file counts where it lies, whoever put it there: moved with a file manager, saved by a browser or by the app. */
    private fun place(uri: Uri): Kind {
        val path = runCatching { android.provider.DocumentsContract.getDocumentId(uri) }.getOrNull().orEmpty()
        fun lies(folder: String) = path.contains("/$folder/", true)
        return when {
            lies(ReportFiles.raw(ExportPortal.CLARITY)) -> Kind.DEXCOM
            lies(ReportFiles.raw(ExportPortal.CARELINK)) -> Kind.CARELINK
            lies(ReportFiles.STRAVA) -> Kind.STRAVA
            else -> Kind.FOLDER
        }
    }

    fun space(): Space {
        fun size(file: File): Long = if (file.isDirectory) file.listFiles().orEmpty().sumOf(::size) else file.length()
        val photos = size(context.filesDir.resolve("food"))
        val history = listOf("exercise-history", "tracks", "workouts").sumOf { size(context.filesDir.resolve(it)) } + size(HistoryDayFile.folder(context))
        val all = listOf("files", "cache", "databases", "shared_prefs", "no_backup").sumOf { size(context.dataDir.resolve(it)) }
        return Space(photos, history, (all - photos - history).coerceAtLeast(0))
    }

    /** Known only for the accounts and the file as they were: another login or another size asks for a new check. */
    private fun key(item: Item, owner: String) = "$owner|${item.uri}|${item.size}|${item.modified}"
    private fun owner(settings: PhoneSettings) = ExerciseHistoryStore(context).accountKey(settings)
    private fun owner() = owner(PhoneSettingsStore(context).load())

    /** What an answer rests on, as it was when the check began: the stored days a table covers, or the app's copy of a workout. */
    private inner class Ground(settings: PhoneSettings) {
        private val days by lazy { ExerciseHistoryStore(context).state(settings) }
        private val workouts by lazy { WorkoutStore(context).entries() }
        fun of(basis: String): String {
            val part = basis.split(' ')
            return when (part[0]) {
                "days" -> Workout.digest(days.filterKeys { it in part[1]..part[2] }.toSortedMap().toString().toByteArray())
                "workout" -> match(workouts, part[1])?.let { "${it.id} ${it.digest}" } ?: "none"
                else -> ""
            }
        }
    }

    /** The answers of the last check; one whose part of the history changed since is [Verdict.old]. */
    fun verdicts(items: List<Item>): Map<Uri, Verdict> {
        val settings = PhoneSettingsStore(context).load(); val owner = owner(settings); val now = Ground(settings)
        return items.filter { it.kind.original }.mapNotNull { item ->
            val (missing, basis, ground, why) = prefs.getString(key(item, owner), null)?.split('|', limit = 4)?.takeIf { it.size == 4 } ?: return@mapNotNull null
            item.uri to if (now.of(basis) == ground) Verdict(missing.toIntOrNull(), why) else Verdict(null, old = true)
        }.toMap()
    }
    fun checkedAt(): Long? = prefs.getLong("at-${owner()}", 0).takeIf { it > 0 }

    /** Reads every original again and looks for each of its rows in the history. [step] is called before each file and may stop the check. */
    fun check(items: List<Item>, step: (Int, Int) -> Unit) {
        // One look at the settings names the owner and reads the history: two could fall on either side of a changed login.
        val settings = PhoneSettingsStore(context).load(); val owner = owner(settings); val originals = items.filter { it.kind.original }
        val before = Ground(settings); before.of("days 0 0"); before.of("workout 0"); val compare = Comparison(settings)
        val found = originals.mapIndexed { i, item -> step(i, originals.size); item to compare.of(item) }
        step(originals.size, originals.size)
        // Half a check is not kept, and none of another account: a login that changed meanwhile starts again.
        check(owner == owner()) { "The connected accounts changed. Check the files again." }
        prefs.edit().apply {
            clear(); found.forEach { (item, answer) -> putString(key(item, owner), "${answer.first.missing ?: "?"}|${answer.second}|${before.of(answer.second)}|${answer.first.why}") }
            putLong("at-$owner", System.currentTimeMillis())
        }.apply()
    }

    /** What the question before a deletion says of [item], compared at that moment and not taken from an earlier check. */
    data class Told(val item: Item, val owner: String, val verdict: Verdict?)
    fun tell(item: Item): Told {
        val settings = PhoneSettingsStore(context).load()
        return Told(item, owner(settings), if (item.kind.original) Comparison(settings).of(item).first else null)
    }

    /** Compares originals with the history of [settings]; each answer comes with its basis, see [Ground]. */
    private inner class Comparison(private val settings: PhoneSettings) {
        private val days = object : LinkedHashMap<LocalDate, Set<String>>(64, .75f, true) { override fun removeEldestEntry(eldest: Map.Entry<LocalDate, Set<String>>) = size > 100 }
        private val history = ExerciseHistoryStore(context); private val order = HistoryExportStore(context).learnedOrder(settings)
        private val workouts = WorkoutStore(context)
        private fun stored(day: LocalDate) = days.getOrPut(day) {
            val from = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            history.load(settings, from, from + 86_400_000).takeIf { day -> day.any { it.source == ExportRow.SOURCE_CARELINK || it.source == ExportRow.SOURCE_DEXCOM_CLARITY } }.orEmpty().mapTo(HashSet(), OriginalFile::key)
        }
        fun of(item: Item): Pair<Verdict, String> = try { if (item.name.endsWith(".csv", true)) table(item, order, ::stored) else workout(item, workouts) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: OutOfMemoryError) { Verdict(null, "too large to check on this phone") to "" }
            catch (e: Exception) { Verdict(null, "could not be read: ${e.message ?: e.javaClass.simpleName}") to "" }
    }

    private fun table(item: Item, learned: HistoricalCsv.DateOrder?, stored: (LocalDate) -> Set<String>): Pair<Verdict, String> {
        val text = resolver.openInputStream(item.uri)?.use { StravaArchive.bounded(it, HistoricalCsv.MAX_BYTES).toString(Charsets.UTF_8) } ?: return Verdict(null, "could not be opened") to ""
        val source = HistoricalCsv.source(text)
        val order = HistoricalCsv.inferDateOrder(text) ?: learned ?: return Verdict(null, "its dates can be read as day / month or month / day") to ""
        val rows = HistoricalCsv.parse(text, source, ZoneId.systemDefault(), order, every = true); val missing = OriginalFile.missing(rows, stored)
        val basis = if (rows.isEmpty()) "" else "days ${OriginalFile.day(rows.minBy { it.timeMillis })} ${OriginalFile.day(rows.maxBy { it.timeMillis })}"
        return Verdict(missing.size, missing.firstOrNull()?.let { "the first is of ${java.time.Instant.ofEpochMilli(it.timeMillis).atZone(ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", java.util.Locale.getDefault()))}" }.orEmpty()) to basis
    }

    private fun workout(item: Item, store: WorkoutStore): Pair<Verdict, String> {
        if (item.name.endsWith(".zip", true)) return Verdict(null, "a whole Strava archive is not checked") to ""
        val raw = resolver.openInputStream(item.uri)?.use(WorkoutStore::readBytes) ?: return Verdict(null, "could not be opened") to ""
        val bytes = if (item.name.endsWith(".gz", true)) StravaArchive.bounded(java.util.zip.GZIPInputStream(raw.inputStream()), FitWorkoutReader.MAX_BYTES) else raw
        val digest = Workout.digest(bytes); val basis = "workout $digest"; val entry = match(store.entries(), digest) ?: return Verdict(1, "this workout is not in the app") to basis
        // Loading it also proves that the app's own copy still has the bytes it was saved with.
        store.load(entry.id)
        return (if (digest == entry.digest) Verdict(0) else Verdict(null, "the app keeps another file of the same workout")) to basis
    }
    private fun match(entries: List<WorkoutStore.Entry>, digest: String) = entries.firstOrNull { digest == it.digest || digest == it.id || digest in it.aliases }

    /** Whether what [told] said still holds: the same accounts, the same file, and the same answer when it is compared once more. */
    private fun holds(told: Told): Boolean = tell(told.item) == told && resolver.query(told.item.uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.SIZE,
        MediaStore.Downloads.DATE_MODIFIED), null, null, null)?.use { it.moveToFirst() && it.getString(0) == told.item.name && it.getLong(1) == told.item.size && it.getLong(2) * 1000 == told.item.modified } == true

    enum class Deletion { GONE, CHANGED, REFUSED }
    /** Only from a tap on this one file, after a question that said [told]. Nothing goes when that is no longer true. */
    fun delete(told: Told): Deletion = when {
        !told.item.own -> Deletion.REFUSED
        !holds(told) -> Deletion.CHANGED
        resolver.delete(told.item.uri, null, null) == 1 -> Deletion.GONE
        else -> Deletion.REFUSED
    }
}
