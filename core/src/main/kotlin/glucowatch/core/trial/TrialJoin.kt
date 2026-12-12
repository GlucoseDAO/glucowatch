package glucowatch.core.trial

/**
 * Taking a place in a shared trial, in the order that keeps a refused join free of side effects: first whether this
 * phone left the trial before, then the invitation's claim, then the consent record, and only then a session.
 *
 * A phone that left a trial (Leave, or Withdraw and its OK) holds nothing of it any more. A new invitation to the same
 * trial carries the same trial id, so joining it again is possible only as a deliberate second start: asked without
 * [again], the join is refused before the invitation is claimed and before any agreement is written to the server
 * (issue #37), with [LEFT_BEFORE] for the person to act on.
 */
object TrialJoin {
    const val LEFT_BEFORE = "You left this trial on this phone before. Tap Join once more to take part again from now: " +
        "nothing kept from your earlier time is sent."

    sealed interface Outcome
    /** Nothing was changed on this phone. [leftBefore]: the only obstacle is the earlier leaving, and asking [again] lifts it. */
    data class Refused(val message: String, val leftBefore: Boolean = false) : Outcome
    /** The place is taken as [person]; [agreedMs] is when the agreement was recorded, null for a trial without a form. */
    data class Joined(val person: String, val agreedMs: Long?, val again: Boolean) : Outcome

    /**
     * [invited] is the person an individual invitation is for, null for a group string, where [newPerson] makes the id.
     * [claim] and [agree] talk to the trial's server and may throw; neither is called for a join that is refused first.
     */
    fun enter(
        leftBefore: Boolean, again: Boolean, invited: String?, needsConsent: Boolean, nowMs: Long,
        newPerson: () -> String, claim: (person: String) -> Boolean, agree: (person: String, atMs: Long) -> Unit,
    ): Outcome {
        if (leftBefore && !again) return Refused(LEFT_BEFORE, leftBefore = true)
        if (invited != null) {
            val held = runCatching { claim(invited) }
            if (held.isFailure) return Refused(held.exceptionOrNull()?.message ?: "The invitation could not be claimed")
            if (held.getOrNull() == false) return Refused("This invitation is already in use on another phone. Ask the host for another.")
        }
        val self = invited ?: newPerson()
        // A trial with a consent form records the agreement on its server before anything else is sent; no record, no joining.
        var agreedMs: Long? = null
        if (needsConsent) {
            val recorded = runCatching { agree(self, nowMs) }
            if (recorded.isFailure) return Refused("Your agreement could not be recorded on the trial's server, so you have not joined: ${recorded.exceptionOrNull()?.message}")
            agreedMs = nowMs
        }
        return Joined(self, agreedMs, again = leftBefore)
    }

    /**
     * Whether a copy of a trial read at revision [rev] belongs to the present time in that trial: one read before the
     * phone last left it (at revision [leftAt], 0 when it never left) is an earlier time's, and its background work
     * and queued rows must not act on a later rejoin, even under the same person id.
     */
    fun presentTime(rev: Long, leftAt: Long): Boolean = rev > leftAt
}
