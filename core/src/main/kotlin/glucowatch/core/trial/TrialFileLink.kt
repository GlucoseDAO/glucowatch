package glucowatch.core.trial

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * A whole trial file as one link, `glucowatch://trial-file?f=...`, for a QR code or a chat: [f] is the file's canonical
 * text, deflated (raw, no header) and base64url without padding. A camera app that reads the code opens the app at
 * the trial-file page; the link carries no server and no login, only the rules, so it is never an invitation.
 */
object TrialFileLink {
    const val SCHEME = "glucowatch"
    const val HOST = "trial-file"
    /** A file whose link would not fit a readable QR code is refused; Send and Save still carry it. */
    const val MAX_LINK = 2000
    /** The largest text a link may inflate to, so a crafted link cannot fill memory. */
    private const val MAX_TEXT = 256 * 1024

    /** The link for [trial], or null when it is too long for a QR code a phone camera reads well. */
    fun link(trial: TrialProtocol): String? {
        val text = trial.canonical().toByteArray(Charsets.UTF_8)
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        deflater.setInput(text); deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!deflater.finished()) out.write(buf, 0, deflater.deflate(buf))
        deflater.end()
        val link = "$SCHEME://$HOST?f=" + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
        return link.takeIf { it.length <= MAX_LINK }
    }

    /**
     * The trial a link holds, or null when [text] is not a trial-file link at all. A link that is one but does not
     * hold a valid trial throws [BadTrial] with the reason.
     */
    fun parse(text: String): TrialProtocol? {
        val link = text.trim()
        val prefix = "$SCHEME://$HOST?"
        if (!link.startsWith(prefix, ignoreCase = true)) return null
        val f = link.substring(prefix.length).split('&').firstOrNull { it.startsWith("f=") }?.substring(2)
            ?: throw BadTrial("This trial link holds no trial")
        val packed = try { Base64.getUrlDecoder().decode(f.trimEnd('=')) } catch (e: IllegalArgumentException) { throw BadTrial("This trial link is damaged") }
        val inflater = Inflater(true)
        inflater.setInput(packed)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        try {
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) throw BadTrial("This trial link is cut short")
                out.write(buf, 0, n)
                if (out.size() > MAX_TEXT) throw BadTrial("This trial link is too large")
            }
        } catch (e: java.util.zip.DataFormatException) { throw BadTrial("This trial link is damaged") }
        finally { inflater.end() }
        return TrialProtocol.parse(out.toString(Charsets.UTF_8.name()))
    }
}
