package io.github.antonkulaga.glucowatch.phone

import glucowatch.core.DownloadMeter
import glucowatch.core.HuggingFaceAuth
import glucowatch.core.LargeImportGate
import glucowatch.core.ModelProgress
import glucowatch.core.ResumableDownload
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** Both model importers share the byte limits and the rules for forwarding a Hub token. */
internal object HuggingFaceDownload {
    fun commit(info: String): String = JSONObject(info).optString("sha").also {
        require(it.matches(Regex("[a-fA-F0-9]{40}"))) { "Hugging Face returned no model revision" }
    }

    fun read(start: URL, token: String, limit: Long = PhoneModelRuntime.MAX_BYTES): ByteArray =
        download(start, token, limit) { stream, _ -> readBounded(stream, limit) }

    /** [consume] gets the body and its length as the server stated it, or -1 when it did not. */
    /** A model's graph, of any size: [consume] decides about a large one (see [copyBounded]). */
    fun <T> model(start: URL, token: String, consume: (InputStream, Long) -> T): T = download(start, token, Long.MAX_VALUE, consume)

    fun <T> download(start: URL, token: String, limit: Long = PhoneModelRuntime.MAX_BYTES, consume: (InputStream, Long) -> T): T =
        open(start, token) { connection, status ->
            require(status == 200) { "Hugging Face returned HTTP $status" }
            require(connection.contentLengthLong <= limit) { "Model exceeds the import size limit" }
            val length = connection.contentLengthLong
            connection.inputStream.use { consume(it, length) }
        }

    /**
     * Follows the Hub's redirects to the answer for [start] and hands it to [consume] with its status; the token
     * goes only to huggingface.co. With [from] above 0 only the bytes from there on are asked for. Denied access
     * and a missing file are refused here; every other status is [consume]'s to judge.
     */
    private fun <T> open(start: URL, token: String, from: Long = 0, consume: (HttpURLConnection, Int) -> T): T {
        var url = start
        var redirects = 0
        while (true) {
            require(url.protocol.equals("https", true)) { "Model downloads must use HTTPS" }
            val connection = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000; readTimeout = 90_000
                setRequestProperty("Accept", "application/octet-stream, application/json")
                setRequestProperty("User-Agent", "glucowatch")
                ResumableDownload.range(from)?.let {
                    setRequestProperty("Range", it)
                    // A compressed answer would count other bytes than the file's.
                    setRequestProperty("Accept-Encoding", "identity")
                }
                HuggingFaceAuth.authorization(url.toString(), token)?.let { setRequestProperty("Authorization", it) }
            }
            try {
                val status = connection.responseCode
                if (status in 300..399) {
                    require(++redirects <= 5) { "Too many Hugging Face redirects" }
                    url = URL(url, connection.getHeaderField("Location") ?: error("Missing redirect URL"))
                    continue
                }
                require(status != 401 && status != 403) { "Hugging Face denied access. Check your token and model access." }
                require(status != 404) { "Hugging Face has no such repo, revision or file" }
                return consume(connection, status)
            } finally { connection.disconnect() }
        }
    }

    /**
     * Brings [part] up to the whole file at [start], going on from the bytes it already holds ([ResumableDownload]).
     * [expected] is the file's size as the Hub listed it. [live] is asked before every chunk: false stops the
     * download with [DownloadStopped], and the bytes so far stay for the next call, as they do when the connection
     * fails. [progress] gets the bytes [part] holds.
     */
    fun resume(start: URL, token: String, part: File, expected: Long, live: () -> Boolean, progress: (Long) -> Unit) {
        if (part.length() > expected) part.delete()
        var asked = 0
        while (part.length() < expected) {
            if (!live()) throw DownloadStopped()
            require(++asked <= 2) { "The model download could not be continued" }
            val have = part.length()
            open(start, token, have) { connection, status ->
                val answer = ResumableDownload.answer(status, have, connection.getHeaderField("Content-Range"), connection.contentLengthLong)
                if (answer.step == ResumableDownload.Step.AGAIN) { part.delete(); return@open }
                require(answer.total == null || answer.total == expected) { "The model changed during the download. Try again." }
                var bytes = if (answer.step == ResumableDownload.Step.APPEND) have else 0L
                java.io.FileOutputStream(part, answer.step == ResumableDownload.Step.APPEND).use { output ->
                    connection.inputStream.use { input ->
                        val chunk = ByteArray(16384)
                        while (true) {
                            if (!live()) throw DownloadStopped()
                            val count = input.read(chunk)
                            if (count < 0) break
                            bytes += count
                            require(bytes <= expected) { "The model changed during the download. Try again." }
                            output.write(chunk, 0, count)
                            progress(bytes)
                        }
                    }
                }
                require(bytes == expected) { "The model download ended early" }
            }
        }
        progress(part.length())
    }

    /** The SHA-256 of [file], in lower-case hex. */
    fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream -> val buffer = ByteArray(65536); while (true) { val n = stream.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) } }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun readBounded(stream: InputStream, limit: Long): ByteArray {
        val bytes = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val count = stream.read(chunk)
            if (count < 0) break
            require(bytes.size().toLong() + count <= limit) { "Model exceeds the import size limit" }
            bytes.write(chunk, 0, count)
        }
        return bytes.toByteArray()
    }

    /**
     * Copies a model file to [target], reporting how far it is as [part]; [total] is its size when known. A glucose
     * forecast model has no size limit ([limit] is for callers with one of their own): its [gate] asks the person
     * once per import, counting every graph of the model together, when the size passes
     * [PhoneModelRuntime.ASK_ABOVE_BYTES], and the copy goes on only on a yes. The question comes before the
     * bytes that cross the threshold are written. [more]: another graph of the same model follows this one.
     */
    fun copyBounded(
        stream: InputStream, target: File, part: String, total: Long?, limit: Long = Long.MAX_VALUE,
        gate: LargeImportGate? = null, more: Boolean = false,
        report: (ModelProgress) -> Unit,
    ) {
        val meter = DownloadMeter(part, total, report = report)
        var bytes = 0L
        if (gate != null && !gate.starting(total?.takeIf { it >= 0 }, more)) throw ImportDeclined()
        target.outputStream().use { output ->
            val chunk = ByteArray(8192)
            while (true) {
                val count = stream.read(chunk)
                if (count < 0) break
                bytes += count
                require(bytes <= limit) { "Model exceeds the import size limit" }
                if (gate != null && !gate.reading(bytes)) throw ImportDeclined()
                output.write(chunk, 0, count)
                meter.add(count)
            }
        }
        require(total == null || total < 0 || bytes == total) { "The model download ended early" }
        gate?.finished(bytes)
        meter.done()
    }
}

/** The person said no to a large model; nothing was changed. */
class ImportDeclined : IllegalStateException("Import cancelled. The model you had is unchanged.")

/** A download was stopped by the person or overtaken by a later choice; what it had fetched is kept. */
class DownloadStopped : IllegalStateException("The download was stopped.")
