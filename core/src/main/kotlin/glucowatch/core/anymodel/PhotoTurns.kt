package glucowatch.core.anymodel

/**
 * Whose turn it is on the phone's photo screen, kept apart from the camera so it can be checked on the JVM. Every
 * opening of a camera gets a token; a switch of side, a pause or a loss of the camera ends it, and anything the old
 * opening reports afterwards (a camera opened late, an error, a picture) is stale and only closed. One photo is
 * taken at a time, and a shot that fails or brings no picture hands the shutter back (gluco-astra on 904aafc).
 * Not thread-safe: the screen calls it from its main thread only.
 */
class PhotoTurns {
    enum class State { CLOSED, OPENING, READY, TAKING, SAVING }

    var state = State.CLOSED
        private set
    private var token = 0
    private var shot = 0

    /** A new opening; whatever the one before it reports from now on is stale. */
    fun open(): Int { token++; state = State.OPENING; return token }

    /** The camera is let go (a switch, a pause, a failure): every opening so far is stale. */
    fun close() { token++; state = State.CLOSED }

    fun current(opening: Int) = opening == token

    /** The preview of [opening] runs; false when that opening is stale. */
    fun ready(opening: Int): Boolean {
        if (!current(opening) || state != State.OPENING) return false
        state = State.READY
        return true
    }

    val canTake get() = state == State.READY
    /** Side switching waits only for a shot in progress; an opening still on its way is simply replaced. */
    val canSwitch get() = state != State.TAKING && state != State.SAVING

    /** The number of the shot started, or null when the shutter is not the person's now. */
    fun take(): Int? {
        if (state != State.READY) return null
        state = State.TAKING
        return ++shot
    }

    /** A shot that failed, was aborted or brought no picture in time: true when the shutter is handed back. */
    fun missed(opening: Int, number: Int): Boolean {
        if (!current(opening) || state != State.TAKING || number != shot) return false
        state = State.READY
        return true
    }

    /** The picture of shot [number] arrived: true when it is the one being waited for; it is then being saved. */
    fun arrived(opening: Int, number: Int): Boolean {
        if (!current(opening) || state != State.TAKING || number != shot) return false
        state = State.SAVING
        return true
    }

    /** The saved picture of [opening] may be returned: false when a cancel, pause or loss came during the save. */
    fun saved(opening: Int): Boolean {
        if (!current(opening) || state != State.SAVING) return false
        state = State.CLOSED
        return true
    }
}
