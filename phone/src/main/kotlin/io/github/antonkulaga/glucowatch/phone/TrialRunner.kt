package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.DemoData
import glucowatch.core.link.LinkSource
import glucowatch.core.LoggedTreatments
import glucowatch.core.Treatment
import glucowatch.core.trial.EventsOnce
import glucowatch.core.trial.TrialArchive
import glucowatch.core.trial.TrialBackends
import glucowatch.core.trial.TrialBackend
import glucowatch.core.trial.TrialEndpoint
import glucowatch.core.trial.TrialFailure
import glucowatch.core.trial.Outgoing
import glucowatch.core.trial.TrialProtocol
import glucowatch.core.trial.TrialReading
import glucowatch.core.trial.TrialRules
import glucowatch.core.trial.TrialTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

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
    private val tracks = PhoneTracks(context)

    /** One send at a time: a round and a just-locked guess would otherwise each save the outbox over the other's. */
    private val sending = sendLocks.computeIfAbsent(context.filesDir.absolutePath) { Mutex() }

    /** What happened in one round, in words for the screen. */
    /** [ended]: the trial's time was up, and this round was its last: it took what there was up to that time and stopped it. */
    /** [kept] is false when the copy sent from was behind the store: nothing of it was saved or sent. */
    data class Round(val sent: Int, val waiting: Int, val problem: String?, val ended: Boolean = false, val kept: Boolean = true)

    /** The latest readings of [track] this phone has, oldest first, from [fromMs] on. */
    suspend fun readings(track: String, fromMs: Long): List<TrialReading> = when (track) {
        GLUCOSE -> repository.refresh(maxAgeMs = 60_000L, trigger = "trial").readings.filter { it.timeMillis >= fromMs }.map { TrialReading(it.timeMillis, it.mgdl.toDouble()) }
        HEART -> {
            val now = System.currentTimeMillis()
            // Demo heart rate only when demo data was chosen (D23); otherwise only what Health Connect or the paired watch
            // measured: an imported history (a Samsung Health export, a workout file) is never sent.
            val samples = if (PhoneSettingsStore(context).load().demo) DemoData.heartRate(now, 6)
                else runCatching { HeartRateSource(context).samples(fromMs, live = true) }.getOrDefault(emptyList())
            samples.filter { it.timeMillis >= fromMs }.map { TrialReading(it.timeMillis, it.bpm.toDouble()) }
        }
        else -> emptyList()
    }

    /**
     * The times of the events "after" questions follow, by kind, from a day back: carbs logged (a meal), an insulin
     * dose the person gave (a loop's automatic doses are not theirs), and a workout's end. Meals and doses are the data
     * source's and those logged on this phone, one logged in both counted once, as the forecast counts them.
     */
    suspend fun events(kinds: Set<String>, nowMs: Long): Map<String, List<Long>> {
        val from = nowMs - HISTORY_MS
        val treatments = if (kinds.any { it == TrialTask.MEAL || it == TrialTask.BOLUS }) {
            val source = repository.refresh(maxAgeMs = 60_000L).treatments
            val logged = withContext(Dispatchers.IO) { FoodLog(context).all() }
                .map { Treatment(it.timeMillis, insulin = it.insulin, carbs = it.carbs, insulinKind = it.insulinKind) }
            LoggedTreatments.forForecast(source, logged, null, nowMs, false).treatments.filter { it.timeMillis in from..nowMs }
        } else emptyList()
        return buildMap {
            if (TrialTask.MEAL in kinds) put(TrialTask.MEAL, treatments.filter { it.carbs > 0 }.map { it.timeMillis })
            if (TrialTask.BOLUS in kinds) put(TrialTask.BOLUS, treatments.filter { it.isBolus && !it.automatic }.map { it.timeMillis })
            if (TrialTask.WORKOUT in kinds) put(TrialTask.WORKOUT,
                withContext(Dispatchers.IO) { runCatching { WorkoutStore(context).entries() }.getOrDefault(emptyList()) }.map { it.end }.filter { it in from..nowMs })
        }
    }

    /**
     * One round for every running trial of this phone: each kind of data is read once and handed to each
     * trial's session, which picks what that trial was promised; the rows go out with whatever waited from
     * earlier rounds. What cannot be sent now stays in that trial's outbox for the next round. A reading
     * never reaches a trial the person did not tick it for, however many trials run.
     */
    suspend fun round(entries: List<TrialEntry>, nowMs: Long = System.currentTimeMillis()): Map<String, Round> = sending.withLock {
        val running = entries.filter { it.running }
        // Readings read once per round for every trial, by the source they came from and the track: a trial pinned to
        // another account never gets them.
        val read = mutableMapOf<Pair<String, String>, List<TrialReading>>()
        val result = mutableMapOf<String, Round>()
        val eventsRead = EventsOnce()
        for (entry in running) {
            val session = entry.session ?: continue
            // A copy behind the store (the screen's, after a background round; a background round's, after Stop on the
            // screen) is not played on: the caller reloads it. The screen reloads on its next round.
            if (!store.active(entry) || store.rev(entry.id) != entry.rev) { result[entry.id] = Round(0, 0, null); continue }
            val settings = PhoneSettingsStore(context).load()
            val publishes = !entry.localOnly && !session.follows
            // Made-up numbers never leave the phone in a release build (D23); nor does anything with no source connected.
            // A questionnaire shares no readings, so its answers go whatever the phone is connected to. A trial this person
            // gives only heart rate to needs no glucose source (#58), but demo data makes heart rate up too.
            if (publishes && !entry.trial.questionsOnly) {
                val paused = when {
                    settings.demo && !BuildConfig.DEBUG -> "Paused: this phone shows demo data, which is never shared."
                    session.sharesGlucose && !settings.connected -> "Paused: connect your own glucose source to share it. Demo data is never shared."
                    else -> null
                }
                if (paused != null) { result[entry.id] = Round(0, 0, paused); continue }
            }
            // A shared trial from before sources were pinned takes the one it is sharing now.
            if (publishes && session.sharesGlucose && entry.sourceKey == null) { entry.sourceKey = settings.accountKey; store.saveIfCurrent(entry) }
            if (!entry.acceptsSource(settings.accountKey)) {
                result[entry.id] = Round(0, 0, if (entry.localOnly) "This solo trial belongs to your previous data source. Switch back to continue, or create a new solo trial."
                    else "Paused: your data source changed since you started sharing. Switch back, or stop and start again to share the new one.")
                continue
            }
            // Migrate the available cache before onReadings trims it to the chart window.
            withContext(Dispatchers.IO) { TrialArchive.keepSession(tracks.store, session, nowMs) { store.active(entry) } }
            // A trial whose time is up plays its last round as of that time: readings up to it are taken and guesses
            // due by it are scored, nothing later is collected, and then it stops. Without this a guess due before the
            // end was dropped whenever the next round came after it.
            val cut = entry.endsAtMs?.takeIf { it <= nowMs }
            val at = cut ?: nowMs
            val fresh = mutableListOf<Outgoing>()
            var sourceChanged = false
            var problem: String? = null
            for (rules in session.trial.tracks) {
                if (session.choices[rules.track]?.share != true) continue
                // A follower of a streamed trial guesses the host's readings, read back from the trial's server.
                val latest = if (session.follows) {
                    val endpoint = entry.mine
                    if (endpoint == null) { problem = "This trial has no login on this phone"; break }
                    try {
                        // The first read loads the day; later ones only what is new, with a quarter hour of overlap for late
                        // readings, and the whole window of a guess still open, which a host sending hourly fills late.
                        // The session keeps what it has, so nothing already shown is dropped.
                        val newest = session.readings(rules.track).lastOrNull()?.timeMs?.let { it - FOLLOW_OVERLAP_MS }
                        val guessed = session.openCurve(rules.track)?.lockedMs?.let { it - FOLLOW_OVERLAP_MS }
                        val since = maxOf(nowMs - HISTORY_MS, listOfNotNull(newest, guessed).minOrNull() ?: (nowMs - HISTORY_MS))
                        withContext(Dispatchers.IO) { backend(endpoint).readings(session.trial.id, session.trial.subject, rules.track, since) }
                    } catch (e: TrialFailure) {
                        // Nothing is scored on a failed read: a guess waits for the host's readings rather than count as unscored.
                        problem = "The host's readings could not be read: ${e.message}"; null
                    }
                } else {
                    val key = PhoneSettingsStore(context).load().accountKey
                    if (!entry.acceptsSource(key)) { sourceChanged = true; break }
                    val got = read.getOrPut(key to rules.track) { readings(rules.track, nowMs - HISTORY_MS) }
                    // The account switched while they were read: they may be either account's, so no trial gets them.
                    // Demo data has the key of a phone with no source yet, so choosing it meanwhile is asked apart.
                    val after = PhoneSettingsStore(context).load()
                    if (after.accountKey != key || after.demo != settings.demo) { read.remove(key to rules.track); sourceChanged = true; break }
                    got
                }
                if (latest == null) continue
                if (!entry.acceptsSource(PhoneSettingsStore(context).load().accountKey)) { sourceChanged = true; break }
                // Stop or Leave may have come while the readings were fetched, here or on the screen: nothing more is taken then.
                if (!session.running || store.rev(entry.id) != entry.rev) break
                val out = session.onReadings(rules.track, latest, at)
                if (out.rows.isNotEmpty()) fresh += out
            }
            if (store.rev(entry.id) != entry.rev) { result[entry.id] = Round(0, 0, null); continue }
            // Events the trial's "after" questions follow: this phone's own meals, insulin doses and workouts, read for the
            // account the trial belongs to. A follower of a streamed trial is asked after its own guesses only.
            val kinds = session.trial.tasks.filter { it.`when` == TrialTask.AFTER && it.after != TrialTask.GUESS }.map { it.after }.toSet()
            if (kinds.isNotEmpty() && !sourceChanged && session.running && !session.follows) {
                val key = PhoneSettingsStore(context).load().accountKey
                if (entry.acceptsSource(key)) {
                    val got = runCatching { eventsRead.get(key, kinds) { events(it, nowMs) } }.getOrNull()
                    // The account switched while they were read: no trial gets them, this one or a later one.
                    if (PhoneSettingsStore(context).load().accountKey != key) eventsRead.forget(key)
                    else got?.forEach { (kind, times) -> session.noteEvents(kind, times, at) }
                }
            }
            val ended = cut != null && session.running
            if (ended) { session.stop(cut!!); entry.endsAtMs = null }
            keep(entry, fresh, at)
            result[entry.id] = (if (sourceChanged) Round(0, 0, "Data source changed while reading. This trial was not updated.")
                else deliver(entry).let { if (problem != null && it.problem == null) it.copy(problem = problem) else it }).copy(ended = ended)
        }
        result
    }

    /** Sends rows a session produced outside a round (a curve that was just locked), behind whatever waits. */
    suspend fun send(entry: TrialEntry, out: Outgoing): Round = sending.withLock {
        if (keep(entry, listOf(out), System.currentTimeMillis())) deliver(entry)
        else Round(0, 0, "Not saved: this trial was updated in the background at the same moment. Try again.", kept = false)
    }

    /**
     * Sends every batch this phone kept for the trial again, acknowledged or not: the way back after the
     * server lost data. The server takes rows it already has as the same rows.
     */
    suspend fun resendAll(entry: TrialEntry): Round = sending.withLock {
        val session = entry.session ?: return@withLock Round(0, 0, "You do not take part in this trial on this phone")
        if (entry.localOnly) return@withLock Round(0, 0, null)
        val all = withContext(Dispatchers.IO) { TrialArchive.ids(tracks.store, TrialArchive.owner(entry.id, session.person)) }
        store.savePending(entry.id, all + store.pending(entry.id), session.person, entry.rev)
        deliver(entry)
    }

    /**
     * Writes the new rows into the track store, then their ids into the trial's pending list, then the session
     * that produced them. Should the app stop between these, the rows are kept or sent again, which the server
     * takes as the same rows; the other order could lose them. A solo trial keeps its rows and sends nothing.
     */
    private suspend fun keep(entry: TrialEntry, fresh: List<Outgoing>, nowMs: Long): Boolean {
        if (!store.active(entry) || store.rev(entry.id) != entry.rev) return false
        val session = entry.session
        if (session != null) withContext(Dispatchers.IO) {
            val owner = TrialArchive.owner(entry.id, session.person)
            // Rows an earlier version kept as JSON move into the store first, ahead of the new ones.
            val legacy = if (entry.localOnly) emptyList() else store.legacyOutbox(entry.id)
            (legacy + fresh).filter { it.rows.isNotEmpty() }.forEach { TrialArchive.keep(tracks.store, owner, it, nowMs) { store.active(entry) } }
            if (!entry.localOnly) {
                // Recover a payload written just before a crash, even if its pending-list write never ran.
                val acknowledged = store.acknowledged(entry.id)
                val unacknowledged = TrialArchive.ids(tracks.store, owner).filter { it !in acknowledged }
                store.savePending(entry.id, store.pending(entry.id) + unacknowledged, session.person, entry.rev)
                store.finishLegacyMigration(entry.id)
            }
        }
        return store.saveIfCurrent(entry)
    }

    /** Waits for a round or send in progress to finish: the screen reloads its trials after it. */
    suspend fun idle() = sending.withLock { }

    private suspend fun deliver(entry: TrialEntry): Round {
        if (entry.localOnly || !store.active(entry)) return Round(0, 0, null)
        val session = entry.session
        val endpoint = entry.mine
        val pending = store.pending(entry.id)
        if (session == null || endpoint == null) return Round(0, pending.size, "This trial has no login on this phone")
        val owner = TrialArchive.owner(entry.id, session.person)
        var sent = 0
        var waiting = 0
        var problem: String? = null
        val left = pending.toMutableList()
        withContext(Dispatchers.IO) {
            val batches = TrialArchive.readBatches(tracks.store, owner, left)
            waiting = left.sumOf { id -> batches[id]?.rows?.size ?: 0 }
            val client = try { backend(endpoint) } catch (e: TrialFailure) { problem = e.message; return@withContext }
            // What the server will not take (a server set up before a series existed) waits, and holds up nothing else:
            // the rest of its track is not tried again this round, the other tracks go on.
            val refused = mutableSetOf<String>()
            var next = 0
            while (next < left.size) {
                if (!store.active(entry)) break
                val batch = batches[left[next]]
                if (batch == null) { left.removeAt(next); continue } // nothing usable was kept for it
                if (batch.track in refused) { next++; continue }
                try {
                    // Checked before every chunk: a withdrawal or removal while a batch goes out stops it there.
                    for (chunk in batch.rows.chunked(400)) {
                        if (!store.active(entry)) break
                        client.insert(session.trial.id, session.person, batch.track, chunk)
                    }
                    if (!store.active(entry)) break
                    sent += batch.rows.size
                    store.acknowledge(entry.id, left[next], session.person, entry.rev)
                    left.removeAt(next)
                } catch (e: TrialFailure) {
                    problem = problem ?: e.message
                    if (!e.refused) break
                    refused += batch.track; next++
                } catch (e: IllegalArgumentException) {
                    // A row the layout refuses can never be sent: it leaves the queue but stays kept on the phone.
                    store.acknowledge(entry.id, left.removeAt(next), session.person, entry.rev)
                }
            }
            waiting = left.sumOf { id -> batches[id]?.rows?.size ?: 0 }
        }
        store.savePending(entry.id, left, session.person, entry.rev)
        return Round(sent, waiting, problem)
    }

    companion object {
        private val sendLocks = ConcurrentHashMap<String, Mutex>()
        const val GLUCOSE = "glucose"
        const val HEART = "heart_rate"
        // A day: the chart shows the last three hours and scrolls back through the rest.
        const val HISTORY_MS = 24 * 3_600_000L
        /** How far back a participant re-reads the host's stream after the first load, for readings that arrive late. */
        const val FOLLOW_OVERLAP_MS = 15 * 60_000L

        /** The kinds of data this phone can give a trial, with the name the person sees. */
        val available: List<Pair<String, String>> = listOf(GLUCOSE to "Glucose", HEART to "Heart rate")

        /**
         * The rules a trial made on this phone gets for a track. Glucose keeps the usual half hour in
         * five-minute steps. The phone knows heart rate by the minute, so a heart-rate curve covers ten
         * minutes in one-minute steps, judged against a two-minute average, starting a minute after the lock.
         */
        fun rulesFor(track: String, predict: Boolean, horizonS: Int = DEFAULT_HORIZON_S): TrialRules? = when (track) {
            // Heart rate as glucose: a point every five minutes, each judged against a five-minute average.
            HEART -> TrialRules(HEART, "beats/min", startInS = 0, horizonS = horizonS, stepS = 300, smoothS = 300, low = 30, high = 230, predict = predict)
            else -> TrialProtocol.defaultsFor(track, predict)?.copy(horizonS = horizonS)
        }

        /** How far ahead a trial made on this phone guesses unless the person picks another length: one hour. */
        const val DEFAULT_HORIZON_S = 3600

        /** The lengths offered, in minutes; any other whole number of five-minute steps up to a day can be typed. */
        val LENGTHS = listOf(15, 30, 60, 120, 240)
    }
}
