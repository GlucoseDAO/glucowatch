package glucowatch.core

/**
 * One import's question about its size. A model may come as several graphs (a stream's decode and history), so
 * the gate counts them together and asks [confirm] once, when what is known to come passes [above] bytes: with
 * the size and whether it is the stated total (true) or only the bytes read so far of a file whose size nobody
 * stated (false). With no [confirm] nothing is asked. Used from one thread, the import's own.
 */
class LargeImportGate(private val above: Long, private val confirm: ((bytes: Long, known: Boolean) -> Boolean)?) {
    private var earlier = 0L
    private var asked = false

    /**
     * Before a file is written: [total] is its stated size, or null. With [more] files of the model still to come the
     * size so far is not the model's, and is asked as not known. False means the person said no.
     */
    fun starting(total: Long?, more: Boolean = false): Boolean = total == null || pass(earlier + total, !more)

    /** Before the chunk that brings the current file to [bytes] is written. False means the person said no. */
    fun reading(bytes: Long): Boolean = pass(earlier + bytes, false)

    /** A file is complete at [bytes]; the next one counts on top of it. */
    fun finished(bytes: Long) { earlier += bytes }

    private fun pass(size: Long, known: Boolean): Boolean {
        if (asked || size <= above) return true
        asked = true
        return confirm?.invoke(size, known) ?: true
    }
}
