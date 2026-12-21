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
}
