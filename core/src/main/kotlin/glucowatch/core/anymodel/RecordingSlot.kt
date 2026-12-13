package glucowatch.core.anymodel

/**
 * The one recording a model's screen holds until it is run, with where it came from. A recording can arrive late (a
 * video is decoded in the background while the person starts a live recording), so every start takes a ticket with
 * [begin], and only the latest ticket may [put] its recording: one that finishes after a newer start changes nothing,
 * neither the recording nor its source. Not thread-safe: used from the screen's own thread.
 */
class RecordingSlot<T : Any> {
    var recording: T? = null
        private set
    /** Where [recording] came from, in words for the result ("a video"); empty when nobody said. */
    var source: String = ""
        private set
    private var latest = 0

    /** A recording or an import starts: what was held is dropped, and every earlier ticket is outdated. */
    fun begin(): Int { recording = null; source = ""; return ++latest }

    /** Whether nothing was started or cleared since [ticket] was taken. */
    fun current(ticket: Int): Boolean = ticket == latest

    /** Holds [value] as the recording to run; false, and nothing changed, when [ticket] is outdated. */
    fun put(ticket: Int, value: T, from: String): Boolean {
        if (!current(ticket)) return false
        recording = value; source = from
        return true
    }

    /** Nothing is held, and whatever is still on its way is outdated. */
    fun clear() { recording = null; source = ""; latest++ }
}
