package glucowatch.core.link

import glucowatch.core.Prediction

/**
 * When the phone answers a watch from what it holds, and how long it may wait otherwise. The watch gives up after 45 s. In
 * Livia's logs of 27 Dec 2026 it did so in 139 of 366 tries, half of them within 21 s of a new reading that the phone already
 * had: the answer stood behind a fetch from another source and the forecast for the phone's own warnings.
 */
object WatchAnswer {
    /** A reading younger than this is the newest there is: the next one is not due yet. */
    const val CURRENT_MS = 270_000L
    /** Counted from the watch's connection. A fetch not done by then goes on, for the next answer. */
    const val FETCH_UNTIL_MS = 15_000L
    /** A forecast not made by then is left out, rather than the reading with it. */
    const val FORECAST_UNTIL_MS = 25_000L
    /**
     * With an earlier forecast to send ([continued]), the wait for the new one. With its screen off Livia's phone took 19 to over 25 s
     * for a forecast (28 Dec 2026), so each reading came that late and mostly without one. The new forecast is still made, for the next answer.
     */
    const val FORECAST_BRIEFLY_MS = 3_000L
    /** An earlier forecast stands in for this long after the reading it was made from: two readings. */
    const val EARLIER_MS = 11 * 60_000L

    /** What is left of a forecast made from the reading at [origin], after the [latest] one: a watch takes only one that starts there. Null when too old. */
    fun continued(forecast: Prediction, origin: Long, latest: Long): Prediction? {
        if (latest - origin !in 0..EARLIER_MS) return null
        return forecast.copy(points = forecast.points.filter { it.timeMillis > latest }).takeIf { it.points.isNotEmpty() }
    }

    fun fromHeld(latestMillis: Long?, now: Long) = latestMillis != null && now - latestMillis in -60_000L until CURRENT_MS

    /**
     * An answer built from one state of the phone. When [stamp] (the source in use and the clearing of its cache) changed while
     * [build] ran, as it can during a slow forecast, that answer is thrown away and built again from the new state, without a
     * forecast ([build]'s second argument), so nothing of the old account is sent.
     */
    fun <S, R> consistent(stamp: () -> Any?, read: () -> S, build: (S, Boolean) -> R): R {
        repeat(3) { attempt ->
            val before = stamp()
            val made = build(read(), attempt == 0)
            if (stamp() == before) return made
        }
        error("The phone's source changed while the watch was being answered")
    }

    /** For the phone's refresh log: "request read 0 s; answer ready 3 s, from held readings". */
    fun steps(connected: Long, read: Long, ready: Long, held: Boolean, fetched: Boolean, forecast: Boolean, earlierMinutes: Long? = null) =
        "request read ${(read - connected) / 1000} s; answer ready ${(ready - connected) / 1000} s" +
            (if (held) "; from held readings" else if (fetched) "; after a fetch" else "; the fetch was not done") +
            if (forecast) "" else if (earlierMinutes != null) "; with the forecast from $earlierMinutes min before" else "; the forecast was not done"
}
