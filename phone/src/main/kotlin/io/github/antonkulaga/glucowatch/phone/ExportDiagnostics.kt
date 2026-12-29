package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.util.Log
import glucowatch.core.CrashText
import glucowatch.core.ExportPortal
import glucowatch.core.FetchLogText
import org.json.JSONObject
import java.io.File

/**
 * What an export did, step by step: no file names, addresses, account details, readings or an error's own words.
 * A step is written before it runs, so when Android ends the app the last line says where (Livia, 2026-12-28: an export
 * gave nothing and its screen went away). Share logs sends it. Debug builds also keep the journal the scripts read.
 */
internal object ExportDiagnostics {
    const val FILE = "export-log.txt"
    private const val MAX_BYTES = 128 * 1024
    private const val KEEP_MS = 7 * 86_400_000L
    private var previous: String? = null
    private var previousAt = 0L

    /** Kept beside the refresh logs, a week and 128 KB at most. */
    private fun file(context: Context) = File(PhoneFetchLog.folder(context), FILE)

    @Synchronized
    fun event(context: Context, event: String, portal: ExportPortal? = null, bytes: Long? = null,
              fileKey: String? = null, stage: String? = null, error: Throwable? = null) {
        runCatching {
            val data = JSONObject().put("event", event)
            portal?.let { data.put("portal", it.name) }
            bytes?.let { data.put("bytes", it) }
            // The caller passes an opaque document fingerprint; never retain the original.
            fileKey?.let { data.put("fileKey", it.hashCode().toUInt().toString(16)) }
            stage?.let { data.put("stage", it) }
            error?.let { data.put("errorType", it.javaClass.simpleName) }
            val signature = data.toString()
            val now = android.os.SystemClock.elapsedRealtime()
            if (signature == previous && now - previousAt < 5_000) return
            previous = signature; previousAt = now
            keep(context, event, listOfNotNull(portal?.name?.lowercase(), stage, bytes?.let { "${it shr 10} KB" }), error)
            if (!BuildConfig.DEBUG) return
            data.put("time", System.currentTimeMillis())
            val line = data.toString()
            Log.i("GlucoExport", line)
            val file = context.filesDir.resolve("export-diagnostics.jsonl")
            if (file.length() >= MAX_BYTES) file.writeText("")
            file.appendText(line + "\n")
        }
    }

    private fun keep(context: Context, event: String, more: List<String>, error: Throwable?) {
        val heap = Runtime.getRuntime()
        val file = file(context)
        if (file.length() >= MAX_BYTES) file.writeText(file.readText().takeLast(MAX_BYTES / 2).substringAfter('\n'))
        file.appendText("${FetchLogText.format(System.currentTimeMillis())} ${event.replace('_', ' ')}${if (more.isEmpty()) "" else more.joinToString(", ", ": ")}" +
            " (memory ${(heap.totalMemory() - heap.freeMemory()) shr 20} of ${heap.maxMemory() shr 20} MB)\n" +
            (error?.let { CrashText.of(it) + "\n" } ?: ""))
    }

    /** The last week's exports for Share logs; null when there was none. */
    fun text(context: Context, now: Long = System.currentTimeMillis()): String? {
        val since = FetchLogText.format(now - KEEP_MS)
        // An error's lines carry no time: they go with the line above them.
        return file(context).takeIf { it.isFile }?.readLines()?.dropWhile { !it.startsWith("20") || it < since }
            ?.takeIf { it.isNotEmpty() }?.joinToString("\n", "GlucoPhone ${BuildConfig.VERSION_NAME}. Each step is written before it starts.\n", "\n")
    }
}
