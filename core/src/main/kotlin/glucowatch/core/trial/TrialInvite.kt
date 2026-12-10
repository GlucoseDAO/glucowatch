package glucowatch.core.trial

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * How a trial is handed to another person: one string, a link that carries the server, the trial's id and the
 * participants' login for that server. The app shows it as a link, a QR code and a Share button; opening
 * it brings up the Join screen, which reads the trial's rules from the server.
 *
 * Everyone in a trial writes with the same participants' login, so whoever holds the link can write into
 * that trial. That suits a workshop or friends; a login per person is the step after.
 */
data class TrialInvite(val endpoint: TrialEndpoint, val trialId: String, val person: String? = null) {
    /**
     * The link, as `glucowatch://trial?s=...&t=...&u=...&p=...`, each value percent-encoded. A trial on a
     * backend other than IoTDB names it as `&k=...`; a link without `k` is an IoTDB one. An invitation for one
     * person names that person as `&w=...`: its login writes only into that person's branch, so the phone
     * that opens it takes that place in the trial. A link without `w` is a group link, shared by everyone.
     */
    fun link(): String = "$SCHEME://$HOST?s=${enc(endpoint.url)}&t=${enc(trialId)}&u=${enc(endpoint.user)}&p=${enc(endpoint.password)}" +
        (if (person == null) "" else "&w=${enc(person)}") + if (endpoint.kind == TrialBackends.IOTDB) "" else "&k=${enc(endpoint.kind)}"

    override fun toString() = "TrialInvite(kind=${endpoint.kind}, server=${endpoint.url}, trial=$trialId)"

    companion object {
        const val SCHEME = "glucowatch"
        const val HOST = "trial"
        private val ID = Regex("^[0-9a-f]{12,64}$")
        private val PERSON = Regex("^[0-9a-z]{1,32}$")

        private fun enc(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

        /**
         * Reads a link, or the same text pasted with spaces or line breaks around it. Null when it is not a
         * trial link, names no server that starts with http, its id is not a trial id, or its backend is not a name.
         */
        fun parse(text: String): TrialInvite? {
            val link = text.trim()
            val prefix = "$SCHEME://$HOST?"
            if (!link.startsWith(prefix, ignoreCase = true)) return null
            val fields = link.substring(prefix.length).split('&').mapNotNull { part ->
                val at = part.indexOf('=')
                if (at <= 0) null else runCatching { part.substring(0, at) to URLDecoder.decode(part.substring(at + 1), "UTF-8") }.getOrNull()
            }.toMap()
            val server = fields["s"]?.trim()?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) } ?: return null
            val id = fields["t"]?.lowercase()?.takeIf { ID.matches(it) } ?: return null
            val kind = TrialBackends.kind(fields["k"]) ?: return null
            val person = fields["w"]?.also { w -> if (!PERSON.matches(w)) return null }
            return TrialInvite(TrialEndpoint(server, fields["u"].orEmpty(), fields["p"].orEmpty(), kind), id, person)
        }
    }
}
