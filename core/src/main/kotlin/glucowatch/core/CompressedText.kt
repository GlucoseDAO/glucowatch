package glucowatch.core

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Lossless local storage with bounded expansion and compatibility with earlier plain UTF-8. */
object CompressedText {
    fun encode(text: String): ByteArray = ByteArrayOutputStream().also { out ->
        GZIPOutputStream(out).use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }.toByteArray()
    fun decode(bytes: ByteArray, maximum: Int): String {
        require(maximum > 0)
        val compressed = bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
        val input = if (compressed) GZIPInputStream(bytes.inputStream()) else bytes.inputStream()
        return input.use { stream ->
            val out = ByteArrayOutputStream(); val buffer = ByteArray(8192)
            while (true) {
                val count = stream.read(buffer); if (count < 0) break
                require(out.size().toLong() + count <= maximum) { "Stored history exceeds its expansion limit." }
                out.write(buffer, 0, count)
            }
            out.toString("UTF-8") // without one more copy of a long day
        }
    }
}
