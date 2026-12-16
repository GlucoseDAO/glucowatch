package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.net.Uri
import glucowatch.core.samsung.SamsungHealthExport
import java.io.InputStream
import java.util.concurrent.CancellationException
import java.util.zip.ZipInputStream

/**
 * The zip from Samsung Health's "Download personal data", read on the phone as a stream and kept as body rows
 * (heart rate, steps, HRV, a night's beat intervals, sleep sessions, workouts) of the source "samsung_health".
 * Each signal and month is one member: the same export imported again writes nothing, and another adds its rows
 * to the months kept, an older one included, and takes none away (D19). Nothing is uploaded; the zip is read from a
 * private copy in the app's cache, removed after.
 */
internal object SamsungHealthImport {
    class Outcome(val lines: List<String>, val written: Int, val unchanged: Int, val notes: List<String>)

    /** A zip Samsung Health wrote: by its name, else by its first entry, the `samsunghealth_` folder. */
    fun looksLikeExport(context: Context, uri: Uri): Boolean {
        val name = runCatching { context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null } }.getOrNull().orEmpty()
        if (name.startsWith("samsunghealth", true)) return true
        return runCatching { context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).nextEntry?.name?.trimStart('/')?.startsWith("samsunghealth_", true) } }.getOrNull() == true
    }

    /**
     * The picked zip is copied into the app's cache first and read as a file: a stream cannot open every zip
     * Samsung Health writes (its 2026-12 export stores entries with a trailing size record). The copy goes after.
     */
    fun run(context: Context, uri: Uri, cancelled: () -> Boolean, progress: (String) -> Unit): Outcome {
        val copy = java.io.File.createTempFile("samsung-export", ".zip", context.cacheDir)
        try {
            progress("Copying the Samsung Health export…")
            (context.contentResolver.openInputStream(uri) ?: error("Could not open the zip.")).use { input ->
                copy.outputStream().use { input.copyTo(it, 1 shl 16) }
            }
            return run(context, copy, cancelled, progress)
        } finally {
            copy.delete()
        }
    }

    fun run(context: Context, file: java.io.File, cancelled: () -> Boolean, progress: (String) -> Unit): Outcome =
        save(context, SamsungHealthExport.read(file, cancelled, progress), cancelled, progress)

    fun run(context: Context, open: () -> InputStream, cancelled: () -> Boolean, progress: (String) -> Unit): Outcome {
        progress("Reading the Samsung Health export…")
        val export = open().use { SamsungHealthExport.read(it.buffered(1 shl 16), cancelled, progress) }
        return save(context, export, cancelled, progress)
    }

    private fun save(context: Context, export: SamsungHealthExport, cancelled: () -> Boolean, progress: (String) -> Unit): Outcome {
        require(!export.isEmpty) { "This export has no heart rate, steps, sleep or workouts to import." }
        val imports = glucowatch.core.store.TrackImports(PhoneTracks(context).store)
        val arrived = System.currentTimeMillis()
        var written = 0; var unchanged = 0
        export.members(arrived).forEach { member ->
            if (cancelled()) throw CancellationException("Import cancelled")
            progress("Saving ${label(member.signal)}: ${member.id.substringAfter(member.signal + "-")}")
            if (SamsungHealthExport.keep(imports, PhoneTracks.BODY, member)) written++ else unchanged++
        }
        return Outcome(export.summary(), written, unchanged, export.notes)
    }

    /** The person's words for the summary. */
    fun message(outcome: Outcome): String = buildString {
        append("Imported from Samsung Health:\n")
        outcome.lines.forEach { append("• ").append(it).append('\n') }
        append(if (outcome.written == 0) "Everything was already saved from this export." else
            "${outcome.written} months saved${if (outcome.unchanged > 0) ", ${outcome.unchanged} already saved" else ""}.")
        if (outcome.notes.isNotEmpty()) append("\n").append(outcome.notes.joinToString("\n"))
    }

    private fun label(signal: String) = when (signal) {
        "heartrate" -> "heart rate"; "hrv_rmssd", "hrv_sdnn" -> "heart rate variability"; "beat_interval" -> "beat intervals"
        "steps" -> "steps"; "sleep_stage" -> "sleep"; "exercise" -> "workouts"; else -> signal
    }
}
