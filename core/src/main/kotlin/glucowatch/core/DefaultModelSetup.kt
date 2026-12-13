package glucowatch.core

import java.util.concurrent.atomic.AtomicInteger

/**
 * Which choice of forecast model is the latest. Everything that changes the choice (the person picks a model,
 * starts or stops a download, removes a model) calls [moved] and gets a ticket; a download that runs for minutes
 * keeps its ticket and may install its model only while the ticket is still [current]. So a download the person
 * stopped, or one overtaken by a later choice, changes nothing however late it finishes. Thread-safe.
 */
class ChoiceClock {
    private val latest = AtomicInteger()

    /** A choice was made: every earlier ticket is outdated. The new ticket is returned. */
    fun moved(): Int = latest.incrementAndGet()

    /** Whether no choice was made since [ticket] was taken. */
    fun current(ticket: Int): Boolean = latest.get() == ticket
}

/**
 * The rules for going on with a file that was partly downloaded: what to ask the server for, and what its answer
 * means. Nothing here opens a connection.
 */
object ResumableDownload {
    enum class Step {
        /** The answer is the rest of the file: write it after the bytes already here. */
        APPEND,
        /** The answer is the whole file: write it from the start. */
        RESTART,
        /** The bytes here are no part of the server's file: drop them and ask again without a range. */
        AGAIN,
    }

    /** [total] is the whole file's size as the answer states it, or null when it does not. */
    data class Answer(val step: Step, val total: Long?)

    private val RANGE = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""")

    /** The `Range` header for a file of which [have] bytes are here, or null to ask for all of it. */
    fun range(have: Long): String? = if (have > 0) "bytes=$have-" else null

    /**
     * What an answer with [status] means for a file of which [have] bytes are here. [contentRange] and
     * [contentLength] are the answer's headers (null and -1 when missing). Throws for an answer that can be
     * neither appended nor restarted from.
     */
    fun answer(status: Int, have: Long, contentRange: String?, contentLength: Long): Answer = when (status) {
        200 -> Answer(Step.RESTART, contentLength.takeIf { it >= 0 })
        206 -> {
            val match = contentRange?.trim()?.let(RANGE::matchEntire)
            val start = match?.groupValues?.get(1)?.toLongOrNull()
            check(have > 0 && start == have) { "The server sent another part of the file than was asked for" }
            Answer(Step.APPEND, match.groupValues[3].toLongOrNull() ?: contentLength.takeIf { it >= 0 }?.let { have + it })
        }
        416 -> { check(have > 0) { "Hugging Face returned HTTP 416" }; Answer(Step.AGAIN, null) }
        else -> error("Hugging Face returned HTTP $status")
    }
}
