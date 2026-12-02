package io.github.antonkulaga.glucowatch.phone

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.AtomicFile
import glucowatch.core.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

/** Persistent, local, unbacked originals. The small index is queried before any FIT is decoded. */
class WorkoutStore(private val context: Context) {
    data class Entry(override val id: String, val name: String, val file: String, override val start: Long, override val end: Long, val zone: String, val uri: String?, override val sport: String = "") : WorkoutCalendar.Entry {
        fun overlaps(start: Long, endExclusive: Long) = this.start < endExclusive && end > start
    }
    private val folder = context.filesDir.resolve("workouts/strava")
    private val index get() = folder.resolve("index.json")
    fun entries(): List<Entry> = synchronized(lock) {
        if (!index.isFile) return emptyList()
        val array = JSONArray(index.readText())
        (0 until array.length()).map { i -> array.getJSONObject(i).let { o ->
            Entry(o.getString("id"), o.getString("name"), o.getString("file"), o.getLong("start"), o.getLong("end"), o.getString("zone"), o.optString("uri").takeIf { it.isNotBlank() }, o.optString("sport"))
        } }.onEach { require(it.id.matches(Regex("[0-9a-f]{64}")) && it.file == java.io.File(it.file).name) }
            .sortedByDescending { it.start }
    }
    /** One-time enrichment of older indices; derived JSON supplies sport without decoding samples. */
    fun catalog(): List<Entry> = synchronized(lock) {
        val old = entries()
        val next = old.map { entry ->
            if (entry.sport.isNotBlank()) entry else runCatching {
                val metadata = folder.resolve("${entry.id}.json")
                val sport = if (metadata.isFile) android.util.JsonReader(metadata.reader()).use { reader ->
                    reader.beginObject()
                    var value: String? = null
                    while (reader.hasNext() && value == null) {
                        if (reader.nextName() == "sport") value = reader.nextString() else reader.skipValue()
                    }
                    value
                } else null
                val native = if (sport == null) load(entry.id).also { write(metadata, WorkoutJson.encode(it).toByteArray()) }.sport else sport
                entry.copy(sport = native.ifBlank { "Other" })
            }.getOrDefault(entry)
        }
        if (next != old) saveIndex(next)
        next
    }
    fun load(id: String): Workout {
        val entry = entries().single { it.id == id }
        val bytes = folder.resolve(entry.file).inputStream().use(::readBytes)
        require(Workout.digest(bytes) == entry.id) { "Stored workout checksum changed." }
        val metadata = folder.resolve("${entry.id}.json")
        return (if (metadata.isFile) WorkoutJson.decode(metadata.readText()) else WorkoutRecording.read(bytes, entry.file))
            .copy(name = entry.name).let { it.copy(pumpDisconnected=it.isSwim&&swimPumpDisconnected()) }
    }
    fun swimPumpDisconnected()=context.getSharedPreferences("workout-context",Context.MODE_PRIVATE).getBoolean("swim-disconnected",false)
    fun setSwimPumpDisconnected(value: Boolean) { context.getSharedPreferences("workout-context",Context.MODE_PRIVATE).edit().putBoolean("swim-disconnected",value).apply() }
    fun inWindow(window: ExportWindow, zone: ZoneId): List<Workout> {
        val from = window.start.atStartOfDay(zone).toInstant().toEpochMilli()
        val until = window.end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return entries().filter { it.overlaps(from, until) }.map { load(it.id) }
    }
    fun import(uri: Uri): Pair<Entry, Boolean> {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "Workout.fit"
        val bytes = context.contentResolver.openInputStream(uri)?.use(::readBytes) ?: error("Could not open the FIT file.")
        return import(bytes, name)
    }
    fun import(bytes: ByteArray, originalName: String): Pair<Entry, Boolean> = synchronized(lock) {
        require(bytes.size in 1..FitWorkoutReader.MAX_BYTES) { "FIT must contain 1 byte to 32 MB." }
        // Archive before decoding, including unsupported FITs. A browser suffix says nothing
        // about the native session; only identical bytes are automatically reused.
        ReportFiles.archiveStravaOriginal(context, originalName, bytes)
        if (originalName.endsWith(".gz", true)) {
            val unpacked = StravaArchive.bounded(java.util.zip.GZIPInputStream(bytes.inputStream()), FitWorkoutReader.MAX_BYTES)
            val filename = originalName.dropLast(3)
            return import(StravaArchive.Recording(WorkoutRecording.read(unpacked, filename), unpacked, filename))
        }
        val old = entries()
        val id = Workout.digest(bytes)
        old.firstOrNull { it.id == id }?.let { existing ->
            if (folder.resolve("${existing.id}.json").isFile || !existing.file.endsWith(".fit")) return existing to false
            val filename=FitWorkoutReader.read(bytes,existing.name).fileName(ZoneId.of(existing.zone))
            if(filename==existing.file)return existing to false
            // Upgrade previously arranged names too, preserving the public URI and original bytes.
            write(folder.resolve(filename),bytes)
            val uri=runCatching {
                existing.uri?.let { saved -> Uri.parse(saved).also { target ->
                    require(context.contentResolver.update(target,ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME,filename)
                    },null,null)==1)
                } } ?: publish(filename,bytes)
            }.getOrElse { runCatching { publish(filename,bytes) }.getOrNull() }
            val entry=existing.copy(file=filename,uri=uri?.toString())
            saveIndex(old.map { if(it.id==id)entry else it })
            return entry to false
        }
        val workout = WorkoutRecording.read(bytes, originalName)
        val zone = ZoneId.systemDefault()
        val filename = workout.fileName(zone).removeSuffix(".fit") + "." + originalName.substringAfterLast('.', "fit").lowercase()
        folder.mkdirs()
        write(folder.resolve(filename), bytes)
        write(folder.resolve("${workout.id}.json"), WorkoutJson.encode(workout).toByteArray())
        // MediaStore publishes only after writing. Browser originals remain untouched.
        val uri = runCatching { publish(filename, bytes) }.getOrNull()
        val entry = Entry(workout.id, workout.name, filename, workout.startMillis, workout.endMillis, zone.id, uri?.toString(), workout.sport)
        saveIndex(old+entry)
        entry to true
    }
    /** ZIP imports retain private originals and decoded metadata without publishing hundreds of copies. */
    fun import(recording: StravaArchive.Recording): Pair<Entry, Boolean> = synchronized(lock) {
        val w = recording.workout
        require(w.id == Workout.digest(recording.bytes)) { "Activity checksum mismatch." }
        val old = entries()
        old.firstOrNull { it.id == w.id }?.let { return it to false }
        folder.mkdirs()
        val zone = ZoneId.systemDefault()
        val ext = recording.filename.substringAfterLast('.', "strava").lowercase()
        require(ext in setOf("fit", "gpx", "tcx", "strava"))
        val filename = w.fileName(zone).removeSuffix(".fit") + ".$ext"
        write(folder.resolve(filename), recording.bytes)
        write(folder.resolve("${w.id}.json"), WorkoutJson.encode(w).toByteArray())
        val entry = Entry(w.id, w.name, filename, w.startMillis, w.endMillis, zone.id, null, w.sport)
        saveIndex(old + entry)
        entry to true
    }
    private fun saveIndex(entries: List<Entry>) {
        val array=JSONArray()
        entries.forEach { e->array.put(JSONObject().put("id",e.id).put("name",e.name).put("file",e.file)
            .put("start",e.start).put("end",e.end).put("zone",e.zone).put("uri",e.uri.orEmpty()).put("sport", e.sport)) }
        write(index,array.toString().toByteArray())
        WorkoutUpdates.changed()
    }
    private fun publish(name: String, bytes: ByteArray): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/${ReportFiles.STRAVA}")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Downloads unavailable")
        try {
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Could not save FIT")
            require(context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) == 1)
            return uri
        } catch (e: Exception) { context.contentResolver.delete(uri, null, null); throw e }
    }
    private fun write(file: java.io.File, bytes: ByteArray) {
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try { output.write(bytes); atomic.finishWrite(output) } catch (e: Exception) { atomic.failWrite(output); throw e }
    }
    companion object {
        private val lock = Any()
        fun readBytes(input: java.io.InputStream): ByteArray {
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) return output.toByteArray()
                require(output.size() + count <= FitWorkoutReader.MAX_BYTES) { "FIT exceeds 32 MB." }
                output.write(buffer, 0, count)
            }
        }
    }
}
