package glucowatch.core.link

/**
 * How far one request of the watch to its phone came, and after how many seconds, for the refresh log's last field.
 * "GlucoPhone did not answer" is said both when no Bluetooth connection came about (a phone out of reach) and when one
 * did and the answer never came (a phone too slow, or an answer lost); Livia's log of 26 Dec 2026 had six failures that
 * could be either.
 */
class LinkTiming(private val clock: () -> Long) {
    private val began = clock()
    private var connected: Long? = null
    private var answered: Long? = null
    private var ended: Long? = null

    fun connected() { connected = clock() }
    fun answered() { answered = clock() }
    fun ended() { ended = clock() }

    /** "connected 2 s; answered 9 s", "connected 12 s; no answer 45 s" or "not connected 45 s", each counted from the start. */
    override fun toString(): String {
        fun Long.seconds() = "${(this - began) / 1000} s"
        val end = ended ?: clock()
        val up = connected ?: return "not connected ${end.seconds()}"
        return "connected ${up.seconds()}; " + (answered?.let { "answered ${it.seconds()}" } ?: "no answer ${end.seconds()}")
    }
}
