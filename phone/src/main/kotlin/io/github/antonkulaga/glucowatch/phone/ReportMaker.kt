package io.github.antonkulaga.glucowatch.phone

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin

/**
 * The making of a report's files, outside the screen that asked for it. Android closes a screen that is not looked at when the app's memory
 * fills, and a report of a month fills it: on Livia's phone (2027-01-02) the work ended with the screen and began again from nothing. Now a
 * screen only waits for it, and the next one waits for the same work. One report at a time. It ends with the app's process.
 */
internal object ReportMaker {
    private class Work(val session: String, val job: Deferred<Result<Any?>>)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Work? = null
    private var told: Pair<String, Float>? = null
    private var listener: ((String, Float) -> Unit)? = null

    /** A finished report whose window nobody has closed yet: a screen built anew shows it again. */
    class Saved(val message: String, val files: List<Pair<android.net.Uri, String>>)
    var saved: Saved? = null

    /** Whether the report of [session] is being made, or is ready and not fetched yet. */
    fun holds(session: String?) = session != null && work?.session == session
    val holdsAny get() = work != null
    private val busy get() = work?.job?.isActive == true

    /** How far the work is, for whichever screen is there. */
    fun tell(words: String, share: Float) { told = words to share; listener?.invoke(words, share) }

    /** What [block] gives for [session], begun here or by an earlier screen. A caller that is cancelled leaves the work running. Main thread. */
    @Suppress("UNCHECKED_CAST")
    suspend fun <T> make(session: String, onTell: (String, Float) -> Unit, block: suspend () -> T): Result<T> {
        listener = onTell
        if (holds(session)) told?.let { onTell(it.first, it.second) }
        else {
            // Of another report, whose session is gone: both would write the same files.
            work?.job?.cancelAndJoin()
            told = null; saved = null
            work = Work(session, scope.async {
                // Too little memory is no Exception, and is an answer like the others.
                try { Result.success(block()) } catch (e: Exception) { Result.failure(e) } catch (e: OutOfMemoryError) { Result.failure(e) }
            })
        }
        return work!!.job.await() as Result<T>
    }

    /** The screen has what it waited for: the next request begins anew. */
    fun fetched(session: String) { if (holds(session) && !busy) { work = null; told = null; listener = null } }
}
