package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import glucowatch.core.HistoricalCsv

/** Reads only the folder explicitly granted through Android's document picker. */
class ExportDownloadFolder(private val context: Context) {
    data class Csv(val uri: Uri, val size: Long, val modified: Long, val name: String = "") {
        val fingerprint get() = "$uri|$size|$modified"
    }
    private val preferences = context.getSharedPreferences("export-download-folder", Context.MODE_PRIVATE)
    fun tree(): Uri? = preferences.getString("uri", null)?.let(Uri::parse)?.takeIf { uri ->
        context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    }
    /** The app's own folder is allowed, with all that lies in it: no screen needs to ask again. */
    fun whole() = tree()?.let(DocumentsContract::getTreeDocumentId).let { it == ROOT || it == RAW }
    /** An earlier version took a permission for a folder above Raw. Only Raw is read through it, and the person can narrow it. */
    fun above() = tree()?.let(DocumentsContract::getTreeDocumentId)?.let { RAW.startsWith("$it/") } == true
    /** Where reading starts: Raw, or the part of it that is allowed. Null for a permission of any other place, which is not used. */
    private fun start(tree: Uri): String? = DocumentsContract.getTreeDocumentId(tree).let { if (RAW.startsWith("$it/")) RAW else it.takeIf { it == RAW || it.startsWith("$RAW/") } }
    /** Null when [uri] is used from now on, else words for why the folder allowed before stays. */
    fun remember(uri: Uri, flags: Int): String? {
        require(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && DocumentsContract.isTreeUri(uri) &&
            uri.authority == "com.android.externalstorage.documents") { "Choose a folder in device storage." }
        val previous = tree()
        // One permission serves everything, for this one folder and nothing above or below it (Livia, D65). What was allowed before stays.
        val new = DocumentsContract.getTreeDocumentId(uri)
        if (new != RAW) return "You chose ${new.substringAfter(':').ifEmpty { "the whole storage" }.replaceFirst("Download/", "Downloads/")}. The app needs Downloads/GlucoPhone/Raw: open GlucoPhone, then Raw, and tap Use this folder there."
        context.contentResolver.takePersistableUriPermission(uri, flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        preferences.edit().putString("uri", uri.toString()).apply()
        if (previous != null && previous != uri) runCatching {
            context.contentResolver.releasePersistableUriPermission(previous, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return null
    }
    fun csvFiles(since: Long): List<Csv> = files(since, listOf(".csv"), HistoricalCsv.MAX_BYTES.toLong())
    /** Single workouts, packed or not, as Strava, a watch or another app writes them. */
    fun fitFiles(since: Long): List<Csv> = files(since, WORKOUTS.toList(), glucowatch.core.FitWorkoutReader.MAX_BYTES.toLong())
    /** Whole archives, such as the one Strava sends of an account. */
    fun archives(): List<Csv> = files(0, listOf(".zip"), glucowatch.core.StravaArchive.MAX_ARCHIVE_BYTES)
    private fun files(since: Long, extensions: List<String>, maxBytes: Long): List<Csv> =
        walk().filter { file -> extensions.any { file.name.endsWith(it, true) } && file.size in 1..maxBytes && file.modified >= since / 1000 * 1000 }
    /** Every finished file of the folder and the folders in it, whatever it is. */
    fun walk(): List<Csv> {
        val tree = tree() ?: return emptyList()
        val files = mutableListOf<Csv>()
        val pending = java.util.ArrayDeque<Pair<String, Int>>()
        pending.add((start(tree) ?: return emptyList()) to 0)
        var visited = 0
        while (pending.isNotEmpty() && visited++ < 64) {
            val (id, depth) = pending.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
            context.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_FLAGS,
                DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(1).orEmpty()
                if (cursor.getString(5) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    // Include raw provider categories, never feed our generated CSVs back into import.
                    if (depth < 3 && !name.equals("Exports", true) && pending.size < 64)
                        pending.add(cursor.getString(0) to depth + 1)
                    continue
                }
                val size = cursor.getLong(2)
                val modified = cursor.getLong(3)
                if (cursor.getInt(4) and DocumentsContract.Document.FLAG_PARTIAL != 0) continue
                files += Csv(DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)), size, modified, name)
                if (files.size >= 5000) break
            }
            }
        }
        return files.sortedBy { it.modified }
    }
    /** ExternalStorageProvider indexes writes when their descriptor closes. Never trigger a scan
     * here: opening the document to read can itself scan a file that is still being written. */
    fun indexed(file: Csv): Boolean = state(file) == State.READY

    /** [OWN]: this app wrote it, and has read it by then. [NOT_YET]: still being written, or not known to Android yet. */
    enum class State { READY, OWN, NOT_YET }
    fun state(file: Csv): State {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            file.uri.authority != "com.android.externalstorage.documents") return State.NOT_YET
        return runCatching {
            val media = MediaStore.getMediaUri(context, file.uri) ?: return State.NOT_YET
            context.contentResolver.query(media, arrayOf(MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.IS_PENDING,
                MediaStore.MediaColumns.OWNER_PACKAGE_NAME), null, null, null)?.use {
                when {
                    !it.moveToFirst() -> State.NOT_YET
                    it.getString(3) == context.packageName -> State.OWN
                    !it.isNull(0) && it.getLong(0) == file.size && it.getLong(1) == file.modified / 1000 && it.getInt(2) == 0 -> State.READY
                    else -> State.NOT_YET
                }
            } ?: State.NOT_YET
        }.getOrDefault(State.NOT_YET)
    }
    fun read(file: Csv): String = context.contentResolver.openInputStream(file.uri)?.use { stream ->
        require(file.size <= HistoricalCsv.MAX_BYTES) { "CSV exceeds 20 MB." }
        // Its size is known: no growing copies of it are made on the way.
        val bytes = ByteArray(file.size.toInt()); var at = 0
        while (at < bytes.size) { val count = stream.read(bytes, at, bytes.size - at); if (count < 0) break; at += count }
        require(at == bytes.size && stream.read() < 0) { "CSV is still downloading." }
        bytes.toString(Charsets.UTF_8)
    } ?: error("Could not read the shared export folder.")
    companion object {
        val WORKOUTS = arrayOf(".fit", ".fit.gz", ".gpx", ".gpx.gz", ".tcx", ".tcx.gz")
        /** The app's own folder in Downloads, and the part of it that holds what was downloaded. */
        const val ROOT = "primary:Download/GlucoPhone"
        const val RAW = "$ROOT/Raw"
    }
}
