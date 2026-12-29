package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import glucowatch.core.InsulinKind
import java.io.File

/**
 * One entry the user logged on this phone: a meal (carbs, optionally a photo, and what else is known of it:
 * fat, protein, weight, energy), a dose of insulin, or both. Dexcom Share carries glucose only, so for a
 * Share user this is the only insulin data. [estimated] says the meal's numbers began as a model's reading
 * of the photo; the person saw them and may have corrected them before saving. [morePhotos] are further
 * pictures of the same meal (RM28), and [label] is what the model called the meal ("Chocolate cake slice"),
 * apart from [note], which holds the person's own words and is what a food model may read. [comment] is what
 * the person wrote for themselves afterwards about how the meal went: it is never sent to a model.
 */
data class FoodEntry(
    val timeMillis: Long,
    val carbs: Double,
    val photo: String?,
    val note: String = "",
    val insulin: Double = 0.0,
    val insulinKind: InsulinKind = InsulinKind.BOLUS,
    val fat: Double? = null,
    val protein: Double? = null,
    val mass: Double? = null,
    val kcal: Double? = null,
    val estimated: Boolean = false,
    val morePhotos: List<String> = emptyList(),
    val label: String = "",
    /** Every food model's raw answer about this meal, as [glucowatch.core.food.FoodComparison.encode] writes them; empty with none. */
    val answers: String = "",
    /** The person's own comment on how the meal went, written on the meal's page. It stays on the phone. */
    val comment: String = "",
) {
    val isMeal get() = carbs > 0 || photo != null || mass != null
}

/**
 * Meals and insulin logged on the phone. Photos, doses and notes are health data: they stay in this
 * app's private storage and are never relayed to the watch. One thing can take a photo off the phone, and
 * only when the person asks for it: an estimate of that one meal, which sends that photo to the food service
 * they set up (see [FoodService][glucowatch.core.food.FoodService]). Nothing expires (docs/DECISIONS.md,
 * D19): an entry and its photo go only when the person removes them, and every field is also kept in the
 * track store ([PhoneTracks.syncManual]).
 */
class FoodLog(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("food", Context.MODE_PRIVATE)
    private val photos get() = app.filesDir.resolve("food").apply { mkdirs() }

    fun all(): List<FoodEntry> = decode(prefs.getString(ENTRIES, "").orEmpty()).sortedBy { it.timeMillis }

    /** Heart rate and the logged meals between two times, for a report. The comment on a meal is left out: it is the person's own (see [FoodEntry]). */
    internal fun reportBody(from: Long, until: Long) = glucowatch.core.ReportBody(PhoneTracks(app).heartSamples(from, until),
        all().filter { it.isMeal && it.timeMillis in from until until }.map { e ->
            glucowatch.core.ReportMealDetail(e.timeMillis, e.carbs, glucowatch.core.MealOrigin.of(e.estimated, e.carbs, e.answers), e.label, e.note, e.fat, e.protein, e.kcal, e.mass,
                (listOfNotNull(e.photo) + e.morePhotos).mapNotNull(::photoFile), glucowatch.core.food.FoodComparison.decode(e.answers)?.words().orEmpty())
        }, PhoneTracks(app).bodyRows(from, until))

    /** The file the camera writes into; [add] keeps it only if the user finishes the entry. */
    fun newPhotoFile(): File = photos.resolve("${System.currentTimeMillis()}.jpg")

    fun photoFile(name: String): File? = photos.resolve(name).takeIf { it.isFile && it.parentFile == photos }

    fun add(carbs: Double, note: String, photo: File?, insulin: Double = 0.0, insulinKind: InsulinKind = InsulinKind.BOLUS,
            fat: Double? = null, protein: Double? = null, mass: Double? = null, kcal: Double? = null, estimated: Boolean = false,
            more: List<File> = emptyList(), label: String = "", answers: String = "", at: Long = System.currentTimeMillis()): FoodEntry = synchronized(lock) {
        val shrunk = photo?.takeIf { it.isFile }?.let(::shrink)
        val entry = FoodEntry(glucowatch.core.food.MealTime.free(at, all().map { it.timeMillis }), carbs, shrunk?.name, note.trim(), insulin, insulinKind, fat, protein, mass, kcal, estimated,
            more.filter { it.isFile }.mapNotNull(::shrink).map { it.name }, label.trim(), answers)
        write(all() + entry)
        entry
    }

    /**
     * Replaces the entry logged at [changed]'s time with [changed]: the person corrected a meal. Its photos
     * stay, and [more] (new pictures of the same meal) join them. Its comment stays as the log has it: only
     * [comment] changes that.
     */
    fun update(changed: FoodEntry, more: List<File> = emptyList()) = synchronized(lock) {
        val added = more.filter { it.isFile }.mapNotNull(::shrink).map { it.name }
        write(all().map { if (it.timeMillis == changed.timeMillis) changed.copy(photo = it.photo, morePhotos = it.morePhotos + added, note = changed.note.trim(), label = changed.label.trim(), comment = it.comment) else it })
    }

    /**
     * Moves the entry logged at [from] to [to], the time it was really eaten, with its photos, answers and comment.
     * Returns it as it now stands, or null when there is no such entry. The stored copy of the old time goes first: if
     * the app is closed in between, the next [PhoneTracks.syncManual] writes the entry again as the log has it.
     */
    fun move(from: Long, to: Long): FoodEntry? = synchronized(lock) {
        val entries = all()
        val entry = entries.firstOrNull { it.timeMillis == from } ?: return@synchronized null
        val moved = entry.copy(timeMillis = glucowatch.core.food.MealTime.free(to, entries.filter { it !== entry }.map { it.timeMillis }))
        if (moved.timeMillis == from) return@synchronized entry
        if (entries.none { it !== entry && it.timeMillis == from })
            glucowatch.core.store.TrackImports(PhoneTracks(app).store).removeMember(PhoneTracks.BODY, "phone_log", from.toString())
        write(entries.map { if (it === entry) moved else it })
        moved
    }

    /** The person's own comment on the meal logged at [timeMillis]; an empty text removes it. Returns the meal as it now stands. */
    fun comment(timeMillis: Long, text: String): FoodEntry? = synchronized(lock) {
        write(all().map { if (it.timeMillis == timeMillis) it.copy(comment = text.trim()) else it })
        all().firstOrNull { it.timeMillis == timeMillis }
    }

    /**
     * A copy of a photo small enough to send for an estimate: at most [UPLOAD_PIXELS] on its longer side, as
     * JPEG. Null when the file is not a picture.
     */
    fun jpegForEstimate(file: File): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val largest = maxOf(bounds.outWidth, bounds.outHeight)
        if (largest <= 0) return null
        var sample = 1
        while (largest / sample > 2 * UPLOAD_PIXELS) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = UPLOAD_PIXELS.toFloat() / maxOf(bitmap.width, bitmap.height)
        val scaled = if (scale >= 1f) bitmap else
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        return java.io.ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    /** Only an explicit removal retires this member and this meal's photo; no sweep of other files. */
    fun remove(timeMillis: Long) = synchronized(lock) {
        val entries = all()
        val removed = entries.filter { it.timeMillis == timeMillis }
        glucowatch.core.store.TrackImports(PhoneTracks(app).store).removeMember(PhoneTracks.BODY, "phone_log", timeMillis.toString())
        val kept = entries.filterNot { it.timeMillis == timeMillis }
        write(kept)
        removed.flatMap { listOfNotNull(it.photo) + it.morePhotos }.filter { name -> kept.none { it.photo == name || name in it.morePhotos } }.forEach { photoFile(it)?.delete() }
    }

    /** Thumbnail-sized JPEG in place of the camera's full-resolution file, to keep storage small. */
    private fun shrink(source: File): File? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.path, bounds)
        val largest = maxOf(bounds.outWidth, bounds.outHeight)
        if (largest <= 0) return null.also { source.delete() }
        var sample = 1
        while (largest / sample > 2 * MAX_PIXELS) sample *= 2
        val bitmap = BitmapFactory.decodeFile(source.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null.also { source.delete() }
        val scale = MAX_PIXELS.toFloat() / maxOf(bitmap.width, bitmap.height)
        val scaled = if (scale >= 1f) bitmap else
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        return runCatching {
            source.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            source
        }.getOrElse { source.delete(); null }
    }

    private fun write(entries: List<FoodEntry>) {
        check(prefs.edit().putString(ENTRIES, encode(entries)).commit()) { "Could not save meals" }
    }

    /**
     * `time,carbs,photo,note,insulin,kind,fat,protein,mass,kcal,estimated,morePhotos,label,answers,comment` per row, each field
     * percent-encoded, rows joined with `;`; further photos are joined with `|`. An unknown number is an empty
     * field. Rows written before insulin was added have four fields, those from before the meal's other numbers
     * six, those from before the further photos eleven, those from before the models' answers thirteen, and those
     * from before the comment fourteen; all read back with the rest empty.
     */
    private fun encode(entries: List<FoodEntry>) = entries.joinToString(";") {
        listOf(it.timeMillis.toString(), it.carbs.toString(), it.photo.orEmpty(), it.note, it.insulin.toString(), it.insulinKind.name,
            it.fat?.toString().orEmpty(), it.protein?.toString().orEmpty(), it.mass?.toString().orEmpty(), it.kcal?.toString().orEmpty(),
            if (it.estimated) "1" else "", it.morePhotos.joinToString("|"), it.label, it.answers, it.comment)
            .joinToString(",") { field -> Uri.encode(field) }
    }

    private fun decode(text: String): List<FoodEntry> = text.split(';').mapNotNull { row ->
        val parts = row.split(',').map(Uri::decode)
        if (parts.size !in 4..15) return@mapNotNull null
        fun amount(index: Int) = parts.getOrNull(index)?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
        FoodEntry(
            timeMillis = parts[0].toLongOrNull() ?: return@mapNotNull null,
            carbs = parts[1].toDoubleOrNull() ?: return@mapNotNull null,
            photo = parts[2].takeIf(String::isNotEmpty),
            note = parts[3],
            insulin = parts.getOrNull(4)?.toDoubleOrNull() ?: 0.0,
            insulinKind = if (parts.size < 6) InsulinKind.BOLUS else
                InsulinKind.entries.firstOrNull { it.name == parts[5] } ?: return@mapNotNull null,
            fat = amount(6), protein = amount(7), mass = amount(8), kcal = amount(9), estimated = parts.getOrNull(10) == "1",
            morePhotos = parts.getOrNull(11).orEmpty().split('|').filter(String::isNotEmpty), label = parts.getOrNull(12).orEmpty(), answers = parts.getOrNull(13).orEmpty(), comment = parts.getOrNull(14).orEmpty(),
        )
    }

    companion object {
        internal val lock = Any()
        private const val ENTRIES = "entries"
        private const val MAX_PIXELS = 640
        private const val UPLOAD_PIXELS = 1024
    }
}
