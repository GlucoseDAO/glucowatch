package glucowatch.core.link

/**
 * How long a watch waits before asking its phone again after failed tries in a row. Each try that finds no phone keeps
 * the watch's Bluetooth busy, so a phone that is out of reach or asleep is asked less and less often: 1, 2, 5, then
 * every 15 minutes, until a try succeeds (Livia, 2026-12-21: a watch on the phone link lost 58 % in 12 hours).
 */
object LinkBackoff {
    private val STEPS_MS = longArrayOf(60_000L, 2 * 60_000L, 5 * 60_000L, 15 * 60_000L)

    /** The wait after [failuresInRow] failed tries; null when the last try succeeded and the normal schedule applies. */
    fun delayMs(failuresInRow: Int): Long? =
        if (failuresInRow <= 0) null else STEPS_MS[minOf(failuresInRow, STEPS_MS.size) - 1]

    /** After a reconnect was used for a try, the next one is not used for this long: a link that comes and goes costs no more than the normal schedule. */
    const val RECONNECT_REST_MS = 5 * 60_000L

    /** A try's own connection is reported by Android too, sometimes just after the try ended. */
    const val OWN_CONNECTION_MS = 5_000L

    /**
     * Whether Bluetooth coming back to the phone ends the wait at once, instead of up to 15 minutes later (Livia's watch, 2026-12-30).
     * Only while a wait after failures runs, and only for a connection the watch's own try did not make: a phone whose app
     * does not answer connects at each try, and would otherwise be asked without end. [tryingUntil] is when the last try
     * ended, or [Long.MAX_VALUE] while one runs; [lastUsed] is when a reconnect last led to a try.
     */
    fun askOnReconnect(failuresInRow: Int, tryingUntil: Long, lastUsed: Long, now: Long): Boolean =
        failuresInRow > 0 && tryingUntil <= now - OWN_CONNECTION_MS && now - lastUsed >= RECONNECT_REST_MS
}
