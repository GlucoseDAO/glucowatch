package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import glucowatch.core.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

/** One canonical activity index, lossless compressed derived data and verified native originals. */
class WorkoutStore(private val context: Context) {
    data class Entry(override val id: String, val name: String, val file: String, override val start: Long,
        override val end: Long, val zone: String, val uri: String?, override val sport: String = "",
        val digest: String = id, val aliases: Set<String> = emptySet(), val fingerprint: String? = null,
        val sourceKey: String? = null, val indexed: Boolean = false, val quality: Int = 0) : WorkoutCalendar.Entry {
        fun overlaps(start: Long, endExclusive: Long) = this.start < endExclusive && end > start
    }
    private val folder = context.filesDir.resolve("workouts/strava")
    private val index get() = folder.resolve("index.json")
    private fun metadata(id: String) = folder.resolve("$id.json")
    fun entries(): List<Entry> = synchronized(lock) {
        if (!index.isFile && !java.io.File(index.path + ".bak").isFile) return emptyList()
        val array = JSONArray(AtomicFile(index).openRead().bufferedReader().use { it.readText() })
        (0 until array.length()).map { i -> array.getJSONObject(i).let { o ->
            val id = o.getString("id"); val a = o.optJSONArray("aliases") ?: JSONArray()
            Entry(id, o.getString("name"), o.getString("file"), o.getLong("start"), o.getLong("end"),
                o.getString("zone"), o.optString("uri").takeIf { it.isNotBlank() }, o.optString("sport"),
                o.optString("digest").ifBlank { id }, (0 until a.length()).map { a.getString(it) }.toSet(),
                o.optString("fingerprint").takeIf { it.isNotBlank() }, o.optString("sourceKey").takeIf { it.isNotBlank() },
                o.optBoolean("indexed"), o.optInt("quality"))
        } }.onEach { entry ->
            require((entry.aliases + entry.id + entry.digest).all { it.matches(Regex("[0-9a-f]{64}")) } && entry.file == java.io.File(entry.file).name)
        }.sortedByDescending { it.start }
    }
    private fun read(entry: Entry): Workout {
        val bytes = folder.resolve(entry.file).inputStream().use(::readBytes)
        require(Workout.digest(bytes) == entry.digest) { "Stored activity checksum changed." }
        val stored = PrivateHistoryFile.read(metadata(entry.id))?.let(WorkoutJson::decode)
            ?: WorkoutRecording.read(bytes, entry.file).also { PrivateHistoryFile.write(metadata(entry.id), WorkoutJson.encode(it.copy(id = entry.id))) }
        return stored.copy(id = entry.id, name = entry.name).let { it.copy(pumpDisconnected = it.isSwim && swimPumpDisconnected()) }
    }
    fun load(id: String): Workout = synchronized(lock) { read(entries().single { it.id == id || id in it.aliases }) }
    private fun enrich(entry: Entry, w: Workout) = entry.copy(sport = w.sport.ifBlank { "Other" },
        fingerprint = WorkoutIdentity.fingerprint(w), sourceKey = WorkoutIdentity.sourceKey(w), indexed = true,
        quality = w.samples.sumOf { 1 + (if (it.heartRate != null) 1 else 0) + (if (it.distanceM != null) 1 else 0) +
            (if (it.elevationM != null) 1 else 0) + (if (it.speedMps != null) 1 else 0) } + w.lengths.size)
    private fun same(a: Entry, b: Entry) = a.id == b.id || a.id in b.aliases || b.id in a.aliases ||
        a.sourceKey != null && a.sourceKey == b.sourceKey || a.fingerprint != null && a.fingerprint == b.fingerprint
    private fun merge(a: Entry, b: Entry): Entry {
        val chosen = if (b.quality > a.quality) b else a
        if (chosen.id != a.id) {
            val w = read(chosen).copy(id = a.id, name = a.name)
            PrivateHistoryFile.write(metadata(a.id), WorkoutJson.encode(w))
        }
        return chosen.copy(id = a.id, name = a.name, aliases = (a.aliases + b.aliases + b.id + a.id) - a.id,
            sourceKey = a.sourceKey ?: b.sourceKey, fingerprint = chosen.fingerprint ?: a.fingerprint ?: b.fingerprint)
    }
    /** Upgrade legacy indices once, then use their small metadata for future filtering/imports. */
    fun catalog(progress: (Int, Int) -> Unit = { _, _ -> }): List<Entry> = synchronized(lock) {
        val old = entries(); val result = mutableListOf<Entry>()
        old.forEachIndexed { index, saved ->
            progress(index, old.size)
            val entry = if (saved.indexed && saved.sport.isNotBlank()) saved else runCatching { enrich(saved, read(saved)) }.getOrDefault(saved)
            val at = result.indexOfFirst { same(it, entry) }
            if (at < 0) result += entry else result[at] = merge(result[at], entry)
        }
        if (result != old) saveIndex(result)
        progress(old.size, old.size); result
    }
    fun swimPumpDisconnected() = context.getSharedPreferences("workout-context", Context.MODE_PRIVATE).getBoolean("swim-disconnected", false)
    fun setSwimPumpDisconnected(value: Boolean) {
        context.getSharedPreferences("workout-context", Context.MODE_PRIVATE).edit().putBoolean("swim-disconnected", value).apply(); WorkoutUpdates.changed()
    }
    fun inWindow(window: ExportWindow, zone: ZoneId): List<Workout> {
        val from = window.start.atStartOfDay(zone).toInstant().toEpochMilli()
        val until = window.end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return catalog().filter { it.overlaps(from, until) }.map { load(it.id) }
    }
    fun import(uri: Uri): Pair<Entry, Boolean> {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "Workout.fit"
        val bytes = context.contentResolver.openInputStream(uri)?.use(::readBytes) ?: error("Could not open activity.")
        return import(bytes, name)
    }
    fun import(bytes: ByteArray, originalName: String): Pair<Entry, Boolean> {
        require(bytes.size in 1..FitWorkoutReader.MAX_BYTES) { "Activity must contain 1 byte to 32 MB." }
        ReportFiles.archiveStravaOriginal(context, originalName, bytes)
        val unpacked = if (originalName.endsWith(".gz", true)) StravaArchive.bounded(java.util.zip.GZIPInputStream(bytes.inputStream()), FitWorkoutReader.MAX_BYTES) else bytes
        val name = originalName.removeSuffix(".gz")
        return save(StravaArchive.Recording(WorkoutRecording.read(unpacked, name), unpacked, name), true)
    }
    fun import(recording: StravaArchive.Recording): Pair<Entry, Boolean> = save(recording, false)
    private fun save(recording: StravaArchive.Recording, publicCopy: Boolean): Pair<Entry, Boolean> = synchronized(lock) {
        val nativeId = Workout.digest(recording.bytes)
        require(recording.workout.id == nativeId) { "Activity checksum mismatch." }
        val sourceId = recording.workout.sourceActivityId ?: recording.filename.substringAfterLast('/').substringBefore('.').takeIf { it.matches(Regex("[0-9]{5,24}")) }
        val w = recording.workout.copy(sourceActivityId = sourceId)
        var old = entries()
        old.firstOrNull { it.id == nativeId || nativeId in it.aliases }?.let {
            var saved = it
            if (saved.sourceKey == null && sourceId != null) {
                val stored = read(saved).copy(sourceActivityId = sourceId)
                PrivateHistoryFile.write(metadata(saved.id), WorkoutJson.encode(stored))
                saved = enrich(saved, stored)
            }
            if (publicCopy) saved = ensurePublicCopy(saved)
            if(saved!=it)saveIndex(old.map { entry->if(entry.id==it.id)saved else entry })
            return saved to false
        }
        // Decode only old candidates sharing exact native bounds; do not compare unrelated years.
        old = old.map { if (!it.indexed && it.start == w.startMillis && it.end == w.endMillis) runCatching { enrich(it, read(it)) }.getOrDefault(it) else it }
        val zone = ZoneId.systemDefault()
        val ext = recording.filename.substringAfterLast('.', "strava").lowercase()
        require(ext in setOf("fit", "gpx", "tcx", "strava"))
        val filename = w.fileName(zone).removeSuffix(".fit") + ".$ext"
        val candidate = enrich(Entry(nativeId, w.name, filename, w.startMillis, w.endMillis, zone.id, null, w.sport), w)
        val existing = old.firstOrNull { same(it, candidate) }
        if (existing != null && existing.quality >= candidate.quality) {
            var combined = existing.copy(aliases = existing.aliases + nativeId, sourceKey = existing.sourceKey ?: candidate.sourceKey)
            if (publicCopy) combined = ensurePublicCopy(combined)
            saveIndex(old.map { if (it.id == existing.id) combined else it }); return combined to false
        }
        folder.mkdirs(); write(folder.resolve(filename), recording.bytes)
        val canonicalId = existing?.id ?: nativeId
        PrivateHistoryFile.write(metadata(canonicalId), WorkoutJson.encode(w.copy(id = canonicalId, name = existing?.name ?: w.name)))
        val uri = if (publicCopy) runCatching { ReportFiles.publishRecording(context, filename, recording.bytes).toString() }.getOrNull() else null
        val entry = candidate.copy(id = canonicalId, name = existing?.name ?: w.name, uri = uri ?: existing?.uri,
            aliases = existing?.let { (it.aliases + nativeId + it.id) - canonicalId }.orEmpty())
        saveIndex(old.filterNot { it.id == canonicalId } + entry)
        PhoneTracks(context).indexWorkout(entry,w.copy(id=canonicalId,name=entry.name))
        entry to (existing == null)
    }
    private fun ensurePublicCopy(entry: Entry): Entry {
        val readable=entry.uri?.let { runCatching {context.contentResolver.openFileDescriptor(Uri.parse(it),"r")?.use {true}==true}.getOrDefault(false) }?:false
        if(readable)return entry
        val bytes=folder.resolve(entry.file).inputStream().use(::readBytes)
        require(Workout.digest(bytes)==entry.digest){"Stored activity checksum changed."}
        return entry.copy(uri=ReportFiles.publishRecording(context,entry.file,bytes).toString())
    }
    fun organize(progress: (Int, Int) -> Unit = { _, _ -> }): Int = synchronized(lock) {
        val old=catalog(progress)
        val next=old.mapIndexed { i,e->progress(i,old.size);ensurePublicCopy(e) }
        if(next!=old)saveIndex(next)
        next.size
    }
    private fun saveIndex(entries: List<Entry>) {
        val array = JSONArray()
        entries.forEach { e -> array.put(JSONObject().put("id", e.id).put("name", e.name).put("file", e.file)
            .put("start", e.start).put("end", e.end).put("zone", e.zone).put("uri", e.uri.orEmpty()).put("sport", e.sport)
            .put("digest", e.digest).put("aliases", JSONArray(e.aliases.sorted())).put("fingerprint", e.fingerprint)
            .put("sourceKey", e.sourceKey).put("indexed", e.indexed).put("quality", e.quality)) }
        write(index, array.toString().toByteArray()); WorkoutUpdates.changed()
    }
    private fun write(file: java.io.File, bytes: ByteArray) {
        file.parentFile?.mkdirs(); val atomic = AtomicFile(file); val output = atomic.startWrite()
        try { output.write(bytes); atomic.finishWrite(output) } catch (e: Exception) { atomic.failWrite(output); throw e }
    }
    companion object {
        private val lock = Any()
        fun readBytes(input: java.io.InputStream): ByteArray = StravaArchive.bounded(input, FitWorkoutReader.MAX_BYTES)
    }
}
