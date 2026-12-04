package io.github.antonkulaga.glucowatch.phone

import android.util.AtomicFile
import glucowatch.core.CompressedText
import java.io.File

/** Lossless replacement of derived JSON only. Native originals are never rewritten. */
internal object PrivateHistoryFile {
    const val MAX_BYTES = 64 * 1024 * 1024
    fun exists(base: File) = File(base.path + ".gz").isFile || File(base.path + ".gz.bak").isFile || base.isFile || File(base.path + ".bak").isFile
    fun read(base: File): String? {
        val compressed = File(base.path + ".gz")
        val source = if (compressed.isFile || File(compressed.path + ".bak").isFile) compressed else base.takeIf { it.isFile || File(it.path + ".bak").isFile } ?: return null
        require(source.length() <= MAX_BYTES + 65536) { "Stored history is too large." }
        val bytes = AtomicFile(source).openRead().use { glucowatch.core.StravaArchive.bounded(it, MAX_BYTES + 65536) }
        val text = CompressedText.decode(bytes, MAX_BYTES)
        if (source == base) write(base, text)
        return text
    }
    fun write(base: File, text: String) {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Stored history is too large." }
        base.parentFile?.mkdirs()
        val compressed = CompressedText.encode(text)
        val atomic = AtomicFile(File(base.path + ".gz")); val output = atomic.startWrite()
        try { output.write(compressed); atomic.finishWrite(output) }
        catch (e: Exception) { atomic.failWrite(output); throw e }
        // The atomic gzip is durable and fully lossless before the obsolete derived copy goes.
        if (base.isFile) base.delete()
    }
}
