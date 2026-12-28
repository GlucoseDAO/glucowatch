package glucowatch.core.link

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * What the phone does around one answer to a watch, off the watch's request: the fetch, then the phone's own warnings on what it
 * brought. Each kind has a worker of its own, so a warning whose forecast is slow never keeps the next request's fetch waiting.
 */
class WatchWork(private val hold: () -> Hold) {
    /** Keeps the phone awake. Taken when the work is queued, so the phone does not sleep first, and renewed when it starts. */
    interface Hold { fun renew(); fun release() }

    class Round(val fetch: Future<*>, private val answered: CountDownLatch) {
        /** The answer is ready: the warnings may use the model now. */
        fun answered() = answered.countDown()
    }

    private val fetches = worker("phone-link-refresh")
    private val warnings = worker("phone-link-warnings")
    private val forecasts = worker("phone-link-forecast")

    fun start(fetch: () -> Unit, warn: () -> Unit): Round {
        val answered = CountDownLatch(1)
        val fetching = kept(fetches) { fetch() }
        kept(warnings) { held ->
            answered.await(WatchAnswer.FORECAST_UNTIL_MS, TimeUnit.MILLISECONDS)
            // A fetch that failed has said so in the state; the warnings still look at what the phone holds.
            runCatching { fetching.get() }
            held.renew()
            warn()
        }
        return Round(fetching, answered)
    }

    /**
     * The forecast for an answer, on a worker of its own and with the phone kept awake. It runs to its end when the answer has gone
     * without it, so the next answer has it. One that waited until it was no longer [wanted] (a newer reading, another
     * source) is not begun: a slow model would never catch up. Null then.
     */
    fun <T> forecast(wanted: () -> Boolean, make: () -> T?): Future<T?> = kept(forecasts) { if (wanted()) make() else null }

    private fun <T> kept(on: java.util.concurrent.ExecutorService, work: (Hold) -> T): Future<T> {
        val held = hold()
        return on.submit(java.util.concurrent.Callable { held.renew(); try { work(held) } finally { held.release() } })
    }

    private fun worker(name: String) = Executors.newSingleThreadExecutor { Thread(it, name).apply { isDaemon = true } }
}
