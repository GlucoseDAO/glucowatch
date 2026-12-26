package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.trial.Outgoing
import glucowatch.core.trial.TrialArchive
import glucowatch.core.trial.TrialBackends
import glucowatch.core.trial.TrialEndpoint
import glucowatch.core.trial.TrialProtocol
import glucowatch.core.trial.TrialRules
import glucowatch.core.trial.TrackChoice
import glucowatch.core.trial.TrialRow
import glucowatch.core.trial.TrialSession
import org.json.JSONArray
import org.json.JSONObject

/** An invitation a host made: the person it is for, a name the host gave it, and the string to hand over. */
internal data class TrialInvitation(val person: String, val label: String, val link: String)

/**
 * One trial as this phone knows it. A phone may host a trial ([host] is the login that made it and makes
 * invitations), take part in it ([session], writing with [mine]), or both: a host takes part through an
 * invitation they make for themselves, like everyone else. A solo entry has a [TrialSession.localOnly]
 * session, no server endpoints or invitations, and a source key for account isolation.
 */
internal class TrialEntry(
    val trial: TrialProtocol,
    var host: TrialEndpoint? = null,
    var mine: TrialEndpoint? = null,
    var session: TrialSession? = null,
    val invitations: MutableList<TrialInvitation> = mutableListOf(),
    /**
     * The data source this phone's readings for the trial come from: fixed for a solo trial when it is created; for a
     * shared trial set each time sharing starts. Switching accounts then pauses the trial instead of sending another
     * person's glucose, or demo data, under this one's name.
     */
    var sourceKey: String? = null,
    /** When the person agreed to the trial's consent form on this phone; null when the trial has none or they have not. */
    var consentMs: Long? = null,
    /**
     * How often a running trial goes on with the screen closed, in seconds: readings shared (or streamed), the host's
     * stream read, guesses scored. 0 is only while the Trials screen is open; 300 by default, as a CGM reads every 5 min.
     * Each send carries everything new since the last, so the interval sets freshness and battery, never what is lost.
     */
    var backgroundSeconds: Int = TrialRounds.DEFAULT_SECONDS,
    /**
     * How long the trial runs once started, in seconds; 0 is until the person stops it. Two hours unless they choose
     * otherwise (the maintainer, 2026-12-15: three trials left running for days had drained her phone).
     */
    var lengthS: Int = TrialRounds.DEFAULT_LENGTH_S,
    /** While it runs: when it stops by itself; null until the person stops it, or when it is not running. */
    var endsAtMs: Long? = null,
    /** For a solo trial played from someone else's trial file: that file, so a later version of it finds this one. */
    val file: TrialProtocol? = null,
) {
    /** Called wherever a run starts: the end follows from the length chosen. */
    fun began(nowMs: Long) { endsAtMs = lengthS.takeIf { it > 0 }?.let { nowMs + it * 1000L } }

    val id: String get() = trial.id
    val localOnly: Boolean get() = session?.localOnly == true
    val hosted: Boolean get() = host != null
    val running: Boolean get() = session?.running == true

    /** The store's revision this copy was read at or last saved as; a copy behind the store is never saved over it. */
    var rev: Long = 0L

    /**
     * Whether readings from the source [key] may go into this trial. A follower sends none of its own, and a shared
     * trial this person gives no glucose to (a questionnaire, or heart rate alone) takes nothing from it, so any source.
     */
    fun acceptsSource(key: String): Boolean = session?.follows == true || session?.sharesGlucose == false && !localOnly || sourceKey == null && !localOnly || sourceKey == key

    companion object {
        fun solo(title: String, tracks: List<TrialRules>, sourceKey: String): TrialEntry =
            soloOf(TrialProtocol.parse(TrialProtocol.of(title.trim(), "", "", tracks, TrialProtocol.newNonce()).canonical()), sourceKey)

        /** A solo trial on rules someone else wrote (a trial file): [TrialProtocol.soloCopy], so never the shared trial. */
        fun soloFrom(file: TrialProtocol, sourceKey: String): TrialEntry = soloOf(file.soloCopy(), sourceKey, file)

        private fun soloOf(trial: TrialProtocol, sourceKey: String, file: TrialProtocol? = null): TrialEntry {
            val choices = trial.tracks.associate { it.track to TrackChoice(share = true, predict = it.predict) }
            return TrialEntry(trial, session = TrialSession(trial, TrialSession.newPerson(), choices, localOnly = true), sourceKey = sourceKey, file = file)
        }
    }
}

/**
 * The trials this phone hosts or takes part in, kept in the app's private storage: each with its logins, the
 * person's session and the rows that still wait to be sent. Trials do not share anything with each other:
 * each has its own made-up person id, its own boxes and its own guesses.
 */
internal class TrialStore(private val context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("trials", Context.MODE_PRIVATE)

    /** A random token this phone keeps, to tell its own claim on an invitation from another phone's. */
    val device: String
        get() = prefs.getString("device", null) ?: TrialSession.newDevice().also { prefs.edit().putString("device", it).apply() }

    /** The server a host used last, offered again when they make the next trial. */
    var lastHost: TrialEndpoint?
        get() = prefs.getString("lastHost", null)?.let { runCatching { endpoint(JSONObject(it)) }.getOrNull() }
        set(value) { prefs.edit().putString("lastHost", value?.let(::json)?.toString()).apply() }

    private fun ids(): List<String> = prefs.getString("ids", "").orEmpty().split(',').filter { it.isNotBlank() }

    /** Every trial of this phone, in the order they were added. One whose saved text is unreadable is skipped. */
    fun all(): List<TrialEntry> = ids().mapNotNull(::get)

    // The text and its revision are read together, under the lock saves take: a save between the two would give an old
    // session the new revision, and saveIfCurrent would then write the old state back.
    fun get(id: String): TrialEntry? = synchronized(mutations) { read(id) }

    private fun read(id: String): TrialEntry? = prefs.getString("trial:$id", null)?.let { text ->
        val revision = rev(id)
        runCatching {
            val o = JSONObject(text)
            TrialEntry(TrialProtocol.parse(o.getString("trial")), o.optJSONObject("host")?.let(::endpoint), o.optJSONObject("mine")?.let(::endpoint),
                o.optString("session").takeIf { it.isNotEmpty() }?.let { TrialSession.fromJson(it) },
                o.optJSONArray("invitations")?.let { list ->
                    (0 until list.length()).map { i -> list.getJSONObject(i).let { TrialInvitation(it.getString("person"), it.getString("label"), it.getString("link")) } }.toMutableList()
                } ?: mutableListOf(), o.optString("sourceKey").takeIf { it.isNotEmpty() },
                o.optLong("consentMs", 0L).takeIf { it > 0 },
                o.optInt("backgroundSeconds", TrialRounds.DEFAULT_SECONDS).takeIf { it in TrialRounds.CHOICES } ?: TrialRounds.DEFAULT_SECONDS,
                o.optInt("lengthS", TrialRounds.DEFAULT_LENGTH_S).takeIf { it >= 0 } ?: TrialRounds.DEFAULT_LENGTH_S,
                o.optLong("endsAtMs", 0L).takeIf { it > 0 },
                o.optString("file").takeIf { it.isNotEmpty() }?.let { runCatching { TrialProtocol.parse(it) }.getOrNull() })
                .also {
                    it.rev = revision
                    // Saved before trials had an end (0.1.38 and earlier) and still running: a week from this first read,
                    // kept by whoever saves the trial next. Every reader gives it an end, so none can save it without one.
                    if (!o.has("lengthS") && it.running && it.endsAtMs == null) it.endsAtMs = legacyEnd(id)
                }
        }.getOrNull()
    }

    /** One end for a trial from before ends, however many times it is read before it is next saved. */
    private fun legacyEnd(id: String): Long {
        val kept = prefs.getLong("legacyEnd:$id", 0L)
        if (kept > 0) return kept
        return (System.currentTimeMillis() + TrialRounds.LEGACY_LENGTH_S * 1000L).also { prefs.edit().putLong("legacyEnd:$id", it).apply() }
    }

    /** How many times the trial was saved: a copy read at an older revision is out of date. */
    fun rev(id: String): Long = prefs.getLong("rev:$id", 0L)

    /** Whether this phone left the trial (Leave, Remove, or Withdraw and its OK) and has not joined it again since. */
    fun left(id: String): Boolean = prefs.getBoolean("removed:$id", false)

    /**
     * [again] is the person's own second start in a trial this phone left (issue #37): only then is a left trial saved
     * anew. Every other save of one fails, so no late writer brings a deleted trial back. The new time gets a revision
     * above the one the phone left at, and copies read before that stay inactive ([active]).
     */
    fun save(entry: TrialEntry, again: Boolean = false) = synchronized(mutations) {
        if (left(entry.id)) {
            check(again) { "This trial was deleted" }
            check(prefs.edit().remove("removed:${entry.id}").remove("withdrawn:${entry.id}").commit()) { "Could not start the trial again" }
        }
        val previous = get(entry.id)
        require(previous?.let { it.localOnly == entry.localOnly } != false) { "A saved trial cannot change between solo and shared" }
        require(!entry.localOnly || (entry.host == null && entry.mine == null && entry.invitations.isEmpty())) {
            "A solo trial has no server or invitations"
        }
        val changedPerson = previous?.session?.person != entry.session?.person
        if (changedPerson) previous?.session?.let { old ->
            val tracks = PhoneTracks(context).store
            TrialArchive.keepSession(tracks, old, System.currentTimeMillis())
            legacyOutbox(entry.id).forEach { TrialArchive.keep(tracks, TrialArchive.owner(entry.id, old.person), it, System.currentTimeMillis()) }
        }
        entry.session?.let { TrialArchive.keepSession(PhoneTracks(context).store, it, System.currentTimeMillis()) {
            !prefs.getBoolean("removed:${entry.id}", false)
        } }
        val o = JSONObject().put("trial", entry.trial.canonical())
        entry.sourceKey?.let { o.put("sourceKey", it) }
        entry.file?.let { o.put("file", it.canonical()) }
        entry.consentMs?.let { o.put("consentMs", it) }
        o.put("backgroundSeconds", entry.backgroundSeconds)
        o.put("lengthS", entry.lengthS)
        entry.endsAtMs?.let { o.put("endsAtMs", it) }
        entry.host?.let { o.put("host", json(it)) }
        entry.mine?.let { o.put("mine", json(it)) }
        entry.session?.let { o.put("session", it.toJson()) }
        o.put("invitations", JSONArray().also { list ->
            entry.invitations.forEach { list.put(JSONObject().put("person", it.person).put("label", it.label).put("link", it.link)) }
        })
        val known = ids()
        val next = rev(entry.id) + 1
        val editor = prefs.edit().putString("trial:${entry.id}", o.toString()).putLong("rev:${entry.id}", next)
            .putString("ids", (if (entry.id in known) known else known + entry.id).joinToString(","))
        // A new invitation must never send an earlier person's unsent history under its new login.
        if (changedPerson) editor.remove("pending:${entry.id}").remove("ack:${entry.id}").remove("outbox:${entry.id}")
        check(editor.commit()) { "Could not save trial" }
        entry.rev = next
    }

    /** Forgets a trial on this phone: its logins, session, invitations, its copy in the track store, and what waited. */
    fun remove(id: String) = synchronized(mutations) {
        // The revision moves on and is kept as the one the phone left at: whatever read the trial before is of an earlier time.
        val leftAt = rev(id) + 1
        check(prefs.edit().putBoolean("removed:$id", true).putLong("rev:$id", leftAt).putLong("left:$id", leftAt).commit()) { "Could not record trial deletion" }
        TrialArchive.deleteTrial(PhoneTracks(context).store, id)
        check(prefs.edit().remove("trial:$id").remove("outbox:$id").remove("pending:$id").remove("ack:$id").remove("withdrawn:$id")
            .putString("ids", ids().filter { it != id }.joinToString(",")).commit()) { "Could not finish trial deletion" }
    }

    fun active(id: String): Boolean = prefs.contains("trial:$id") && !prefs.getBoolean("removed:$id", false) && !prefs.getBoolean("withdrawn:$id", false)

    /**
     * Consent withdrawn: from this moment nothing more of the trial is sent, not even rows that waited (a plain Stop
     * still lets those go). The trial stays on the phone until the person confirms its removal.
     */
    fun withdraw(id: String) = synchronized(mutations) {
        check(prefs.edit().putBoolean("withdrawn:$id", true).remove("pending:$id").commit()) { "Could not record the withdrawal" }
    }
    /** Also false for a copy read before the phone left the trial, when it was joined again since, even as the same person. */
    fun active(entry: TrialEntry): Boolean = active(entry.id) && get(entry.id)?.session?.person == entry.session?.person &&
        glucowatch.core.trial.TrialJoin.presentTime(entry.rev, prefs.getLong("left:${entry.id}", 0L))

    /**
     * Saves [entry] only when no one saved the trial since this copy was read: a background round that read the trial
     * before the person pressed Stop, locked a guess or changed the interval must not write the old state back.
     * Returns whether it saved.
     */
    fun saveIfCurrent(entry: TrialEntry): Boolean = synchronized(mutations) {
        if (active(entry) && rev(entry.id) == entry.rev) { save(entry); true } else false
    }

    private fun presentTime(id: String, readAt: Long?) =
        readAt == null || glucowatch.core.trial.TrialJoin.presentTime(readAt, prefs.getLong("left:$id", 0L))

    /** The batches of one trial kept in the track store and not yet acknowledged by its server, oldest first. */
    fun pending(id: String): List<String> = if (get(id)?.localOnly == true) emptyList()
        else prefs.getString("pending:$id", "").orEmpty().split(',').filter { it.isNotBlank() }

    /**
     * [readAt] is the revision of the copy of the trial the caller works from. A copy read before the phone left the
     * trial writes nothing into the queue of a later rejoin, even as the same person: checked here, inside the lock,
     * since a leave and a rejoin can both happen between the caller's own check and this write (#37).
     */
    fun savePending(id: String, batches: List<String>, person: String? = null, readAt: Long? = null) = synchronized(mutations) {
        // A send that finishes after the person left the trial must not bring its batches back.
        if (!active(id) || !presentTime(id, readAt)) return@synchronized
        val entry = get(id) ?: return@synchronized
        if (person != null && entry.session?.person != person) return@synchronized
        if (entry.localOnly) { prefs.edit().remove("pending:$id").apply(); return@synchronized }
        check(prefs.edit().putString("pending:$id", batches.distinct().joinToString(",")).commit()) { "Could not save pending trial batches" }
    }

    fun acknowledged(id: String): Set<String> = prefs.getString("ack:$id", "").orEmpty().split(',').filter { it.isNotBlank() }.toSet()

    /** A crash before this commit replays the batch; its server row keys make that replay idempotent. */
    fun acknowledge(id: String, batch: String, person: String, readAt: Long? = null) = synchronized(mutations) {
        if (!active(id) || !presentTime(id, readAt) || get(id)?.session?.person != person) return@synchronized
        check(prefs.edit().putString("ack:$id", (acknowledged(id) + batch).joinToString(","))
            .putString("pending:$id", pending(id).filter { it != batch }.joinToString(",")).commit()) { "Could not save trial acknowledgement" }
    }

    /** Only after both the durable payload and its pending ids have been saved. */
    fun finishLegacyMigration(id: String) {
        check(prefs.edit().remove("outbox:$id").commit()) { "Could not finish trial queue migration" }
    }

    /** Rows a version before the track store copy kept unsent, oldest first; read only to hand them over. */
    fun legacyOutbox(id: String): List<Outgoing> = if (get(id)?.localOnly == true) emptyList() else run {
        val array = JSONArray(prefs.getString("outbox:$id", "[]"))
        (0 until array.length()).map { i ->
            val item = array.getJSONObject(i)
            val rows = item.getJSONArray("rows")
            Outgoing(item.getString("track"), (0 until rows.length()).map { j ->
                val row = rows.getJSONObject(j)
                val values = row.getJSONObject("v")
                TrialRow(row.getLong("t"), values.keys().asSequence().associateWith { values.getDouble(it) })
            })
        }
    }

    private fun json(e: TrialEndpoint) = JSONObject().put("url", e.url).put("user", e.user).put("password", e.password).put("kind", e.kind)
    private fun endpoint(o: JSONObject) = TrialEndpoint(o.getString("url"), o.optString("user"), o.optString("password"), o.optString("kind").ifEmpty { TrialBackends.IOTDB })

    private companion object { val mutations = Any() }

}
