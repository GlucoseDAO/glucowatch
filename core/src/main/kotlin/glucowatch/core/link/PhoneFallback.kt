package glucowatch.core.link

/**
 * When a watch on the phone link fetches the phone's own Dexcom Share or Nightscout account itself (Livia, 2026-12-21:
 * "yes you can try having share as a fallback, if it works"). It does so only when the person turned it on, the phone
 * has not answered for [AFTER_MS], and the login the watch holds was copied while the phone relayed the same account it
 * relayed last ([LinkSnapshot.upstream]): readings of that account may then join the cached ones, and those of another
 * never do.
 */
object PhoneFallback {
    const val AFTER_MS = 15 * 60_000L

    /**
     * True when the watch should fetch for itself. [copiedUpstream] is the phone's upstream when its login was copied,
     * [lastUpstream] the one of the last good sync, [lastPhoneOkMillis] when that sync was (0: never).
     */
    fun active(enabled: Boolean, copiedUpstream: String, lastUpstream: String, lastPhoneOkMillis: Long, now: Long): Boolean =
        enabled && copiedUpstream.isNotEmpty() && copiedUpstream == lastUpstream &&
            lastPhoneOkMillis > 0 && now - lastPhoneOkMillis >= AFTER_MS

    /**
     * Whether this refresh also asks the phone. While the watch fetches for itself it refreshes on the normal schedule,
     * and the phone is asked only as often as [LinkBackoff] allows, so a phone out of reach costs no more tries than before.
     */
    fun askPhone(active: Boolean, failuresInRow: Int, lastPhoneTryMillis: Long, now: Long): Boolean =
        !active || now - lastPhoneTryMillis >= (LinkBackoff.delayMs(failuresInRow) ?: 0L)
}
