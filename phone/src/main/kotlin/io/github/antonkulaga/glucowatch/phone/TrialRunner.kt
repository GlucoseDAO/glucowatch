package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.DemoData
import glucowatch.core.link.LinkSource
import glucowatch.core.trial.TrialBackends
import glucowatch.core.trial.TrialBackend
import glucowatch.core.trial.TrialEndpoint
import glucowatch.core.trial.TrialFailure
import glucowatch.core.trial.Outgoing
import glucowatch.core.trial.TrialProtocol
import glucowatch.core.trial.TrialReading
import glucowatch.core.trial.TrialRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Feeds a trial session with this phone's data and sends what the session hands back (docs/citizen-trials.md).
 * The session decides what may leave; this class only reads the phone's tracks and talks to the server.
 */
internal class TrialRunner(
    private val context: Context,
    private val backend: (TrialEndpoint) -> TrialBackend = { TrialBackends.open(it) },
) {
    private val store = TrialStore(context)
    private val repository = PhoneRepository(context)

    /** One send at a time: a round and a just-locked guess would otherwise each save the outbox over the other's. */
    private val sending = Mutex()

    /** What happened in one round, in words for the screen. */
    data class Round(val sent: Int, val waiting: Int, val problem: String?)

    /** The latest readings of [track] this phone has, oldest first, from [fromMs] on. */
    suspend fun readings(track: String, fromMs: Long): List<TrialReading> = when (track) {
        GLUCOSE -> repository.refresh(maxAgeMs = 60_000L).readings.filter { it.timeMillis >= fromMs }.map { TrialReading(it.timeMillis, it.mgdl.toDouble()) }
        HEART -> {
            val now = System.currentTimeMillis()
            val samples = if (PhoneSettingsStore(context).load().source == LinkSource.DEMO) DemoData.heartRate(now, 6)
                else runCatching { HeartRateSource(context).samples(fromMs) }.getOrDefault(emptyList())
            samples.filter { it.timeMillis >= fromMs }.map { TrialReading(it.timeMillis, it.bpm.toDouble()) }
        }
        else -> emptyList()
    }

    /**
     * One round for every running trial of this phone: each kind of data is read once and handed to each
     * trial's session, which picks what that trial was promised; the rows go out with whatever waited from
     * earlier rounds. What cannot be sent now stays in that trial's outbox for the next round. A reading
     * never reaches a trial the person did not tick it for, however many trials run.
     */
    suspend fun round(entries: List<TrialEntry>, nowMs: Long = System.currentTimeMillis()): Map<String, Round> = sending.withLock {
        val running = entries.filter { it.running }
        val read = mutableMapOf<String, List<TrialReading>>()
        val result = mutableMapOf<String, Round>()
        for (entry in running) {
            val session = entry.session ?: continue
            if (!entry.acceptsSource(PhoneSettingsStore(context).load().accountKey)) {
                result[entry.id] = Round(0, 0, "This solo trial belongs to your previous data source. Switch back to continue, or create a new solo trial.")
                continue
            }
            val waiting = if (entry.localOnly) mutableListOf() else store.outbox(entry.id).toMutableList()
            var sourceChanged = false
            for (rules in session.trial.tracks) {
                if (session.choices[rules.track]?.share != true) continue
                val latest = read.getOrPut(rules.track) { readings(rules.track, nowMs - HISTORY_MS) }
                if (!entry.acceptsSource(PhoneSettingsStore(context).load().accountKey)) { sourceChanged = true; break }
                // Stop or Leave may have come while the readings were fetched: nothing more is taken then.
                if (!session.running) break
                val out = session.onReadings(rules.track, latest, nowMs)
                if (out.rows.isNotEmpty()) waiting += out
            }
            keep(entry, waiting)
            result[entry.id] = if (sourceChanged) Round(0, 0, "Data source changed while reading. This solo trial was not updated.") else deliver(entry, waiting)
        }
        result
    }

    /** Sends rows a session produced outside a round (a curve that was just locked), behind whatever waits. */
    suspend fun send(entry: TrialEntry, out: Outgoing): Round = sending.withLock {
        val waiting = if (entry.localOnly) emptyList() else store.outbox(entry.id) + out
        keep(entry, waiting)
        deliver(entry, waiting)
    }

    /**
     * Writes the rows that are about to go out, then the session that produced them. Should the app stop
     * between the two, the rows are sent again, which the server takes as the same rows; the other order
     * could lose them.
     */
    private fun keep(entry: TrialEntry, waiting: List<Outgoing>) {
        store.saveOutbox(entry.id, waiting)
        if (store.get(entry.id) != null) store.save(entry)
    }

    private suspend fun deliver(entry: TrialEntry, waiting: List<Outgoing>): Round {
        if (entry.localOnly) return Round(0, 0, null)
        val session = entry.session
        val endpoint = entry.mine
        if (session == null || endpoint == null) return Round(0, waiting.sumOf { it.rows.size }, "This trial has no login on this phone").also { store.saveOutbox(entry.id, waiting) }
        var sent = 0
        var problem: String? = null
        val left = waiting.toMutableList()
        withContext(Dispatchers.IO) {
            val client = try { backend(endpoint) } catch (e: TrialFailure) { problem = e.message; return@withContext }
            while (left.isNotEmpty()) {
                val batch = left.first()
                try {
                    batch.rows.chunked(400).forEach { client.insert(session.trial.id, session.person, batch.track, it) }
                    sent += batch.rows.size
                    left.removeAt(0)
                } catch (e: TrialFailure) {
                    problem = e.message
                    break
                } catch (e: IllegalArgumentException) {
                    left.removeAt(0) // A row the layout refuses can never be sent; dropping it unblocks the rest.
                }
            }
        }
        store.saveOutbox(entry.id, left)
        return Round(sent, left.sumOf { it.rows.size }, problem)
    }

    companion object {
        const val GLUCOSE = "glucose"
        const val HEART = "heart_rate"
        const val HISTORY_MS = 6 * 3_600_000L

        /** The kinds of data this phone can give a trial, with the name the person sees. */
        val available: List<Pair<String, String>> = listOf(GLUCOSE to "Glucose", HEART to "Heart rate")

        /**
         * The rules a trial made on this phone gets for a track. Glucose keeps the usual half hour in
         * five-minute steps. The phone knows heart rate by the minute, so a heart-rate curve covers ten
         * minutes in one-minute steps, judged against a two-minute average, starting a minute after the lock.
         */
        fun rulesFor(track: String, predict: Boolean): TrialRules? = when (track) {
            HEART -> TrialRules(HEART, "beats/min", startInS = 60, horizonS = 600, stepS = 60, smoothS = 120, low = 30, high = 230, predict = predict)
            else -> TrialProtocol.defaultsFor(track, predict)
        }
    }
}
