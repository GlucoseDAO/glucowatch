package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.DemoData
import glucowatch.core.link.LinkSource
import glucowatch.core.trial.TrialBackends
import glucowatch.core.trial.TrialFailure
import glucowatch.core.trial.Outgoing
import glucowatch.core.trial.TrialProtocol
import glucowatch.core.trial.TrialReading
import glucowatch.core.trial.TrialRules
import glucowatch.core.trial.TrialSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Feeds a trial session with this phone's data and sends what the session hands back (docs/citizen-trials.md).
 * The session decides what may leave; this class only reads the phone's tracks and talks to the server.
 */
internal class TrialRunner(private val context: Context) {
    private val store = TrialStore(context)
    private val repository = PhoneRepository(context)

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
     * One round: reads every track of the trial, lets the session pick what is new, and sends it together with
     * anything that waited from earlier rounds. What cannot be sent now stays in the outbox for the next round.
     */
    suspend fun round(session: TrialSession, nowMs: Long = System.currentTimeMillis()): Round {
        val waiting = store.outbox().toMutableList()
        for (rules in session.trial.tracks) {
            val latest = readings(rules.track, nowMs - HISTORY_MS)
            val out = session.onReadings(rules.track, latest, nowMs)
            if (out.rows.isNotEmpty()) waiting += out
        }
        store.save(session)
        return deliver(session, waiting)
    }

    /** Sends rows the session produced outside a round (a curve that was just locked), behind whatever waits. */
    suspend fun send(session: TrialSession, out: Outgoing): Round {
        store.save(session)
        return deliver(session, store.outbox() + out)
    }

    private suspend fun deliver(session: TrialSession, waiting: List<Outgoing>): Round {
        val endpoint = store.endpoint ?: return Round(0, waiting.sumOf { it.rows.size }, "No server is set for this trial").also { store.saveOutbox(waiting) }
        var sent = 0
        var problem: String? = null
        val left = waiting.toMutableList()
        withContext(Dispatchers.IO) {
            val client = try { TrialBackends.open(endpoint) } catch (e: TrialFailure) { problem = e.message; return@withContext }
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
        store.saveOutbox(left)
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
