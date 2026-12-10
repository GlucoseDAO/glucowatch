package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.content.ContextWrapper
import glucowatch.core.link.LinkSource
import glucowatch.core.trial.Outgoing
import glucowatch.core.trial.TrialEndpoint
import glucowatch.core.trial.TrialReading
import glucowatch.core.trial.TrialRow
import glucowatch.core.trial.TrialArchive
import glucowatch.core.trial.TrialBackend
import glucowatch.core.trial.TrialBackends
import glucowatch.core.trial.TrialFailure
import glucowatch.core.trial.TrialSession
import glucowatch.core.trial.TrackChoice
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.UUID

/** Native storage and runner checks on synthetic data, with an isolated account and a backend that must never open. */
internal object SoloTrialIntegrationCheck {
    fun verify(target: Context) = runBlocking {
        val folder = File(target.cacheDir, "solo-trial-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val prefix = "solo-test-${UUID.randomUUID()}-"
        val preferences = mutableSetOf<String>()
        val isolated = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = folder
            override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
                preferences += name
                return super.getSharedPreferences(prefix + name, mode)
            }
        }
        try {
            val settingsStore = PhoneSettingsStore(isolated)
            val settings = settingsStore.load().copy(source = LinkSource.DEMO, username = "synthetic-solo", password = "", alsoFrom = emptySet())
            settingsStore.save(settings)
            val tracks = TrialRunner.available.map { (track, _) -> TrialRunner.rulesFor(track, true)!! }
            val entry = TrialEntry.solo("Synthetic solo trial", tracks, settings.accountKey)
            val store = TrialStore(isolated)
            store.save(entry)
            check(entry.localOnly && !entry.hosted && entry.mine == null && entry.invitations.isEmpty())
            check(TrialEntry.solo("Synthetic solo trial", tracks, settings.accountKey).id != entry.id)
            check(runCatching { TrialEntry.solo("", tracks, settings.accountKey) }.isFailure)
            check(runCatching { TrialEntry.solo("Empty", emptyList(), settings.accountKey) }.isFailure)
            var backendCalls = 0
            val runner = TrialRunner(isolated, backend = { backendCalls++; error("A solo trial opened a server backend") })
            val session = entry.session!!
            session.start(System.currentTimeMillis())
            store.save(entry)
            val round = runner.round(listOf(entry)).getValue(entry.id)
            check(round.problem == null && round.sent == 0 && round.waiting == 0)
            check(tracks.all { session.readings(it.track).isNotEmpty() })
            val locked = System.currentTimeMillis()
            for (rules in tracks) {
                val value = session.readings(rules.track).last().value
                val outgoing = session.lock(rules.track, List(rules.points) { value }, locked)
                check(outgoing.rows.isNotEmpty()) { "A solo curve must produce local archival rows" }
                check(runner.send(entry, outgoing).problem == null)
            }
            val reopened = store.get(entry.id)!!
            check(reopened.localOnly && reopened.running && reopened.sourceKey == settings.accountKey)
            check(tracks.all { reopened.session!!.openCurve(it.track) != null })
            for (rules in tracks) {
                val value = session.openCurve(rules.track)!!.guesses.first()
                val truth = rules.grid(locked).map { TrialReading(it, value) }
                val scored = session.onReadings(rules.track, truth, session.settlesAt(rules, locked) + 1)
                check(scored.rows.isNotEmpty())
                check(runner.send(entry, scored).waiting == 0)
            }
            store.save(entry)
            check(store.get(entry.id)!!.session!!.results.size == 2)
            val fakeRows = Outgoing(TrialRunner.GLUCOSE, listOf(TrialRow(locked, mapOf("value" to 123.0))))
            store.savePending(entry.id, listOf("must-not-be-sent"))
            check(store.pending(entry.id).isEmpty())
            check(runner.send(entry, fakeRows).waiting == 0 && backendCalls == 0)
            val owner = TrialArchive.owner(entry.id, session.person)
            check(TrialArchive.ids(PhoneTracks(isolated).store, owner).isNotEmpty())
            check(runner.resendAll(entry).sent == 0 && backendCalls == 0)
            val before = session.readings(TrialRunner.GLUCOSE)
            settingsStore.save(settings.copy(source = LinkSource.SHARE, username = "another-synthetic-account", password = ""))
            check(runner.round(listOf(entry)).getValue(entry.id).problem != null)
            check(session.readings(TrialRunner.GLUCOSE) == before && backendCalls == 0)
            settingsStore.save(settings)
            val endpoint = TrialEndpoint("https://example.invalid", "synthetic", "synthetic")
            entry.mine = endpoint
            check(runCatching { store.save(entry) }.isFailure)
            entry.mine = null
            check(runCatching { store.save(TrialEntry(entry.trial, host = endpoint)) }.isFailure)
            val shared = TrialEntry(TrialEntry.solo("Synthetic shared compatibility", tracks, settings.accountKey).trial, host = endpoint)
            store.save(shared)
            check(!store.get(shared.id)!!.localOnly && store.get(shared.id)!!.host == endpoint)
            store.savePending(shared.id, listOf("synthetic-batch"))
            check(store.pending(shared.id) == listOf("synthetic-batch"))
            store.remove(entry.id)
            check(PhoneTracks(isolated).store.refresh().segments.none { it.spec.owner == owner })
            check(runCatching { store.save(entry) }.isFailure) { "A late save resurrected a deleted trial" }
            check(runner.send(entry, fakeRows).waiting == 0)
            check(backendCalls == 0)

            // Upgrade an old JSON queue, fail offline, restart, and recover an archive-only crash window.
            shared.session = TrialSession(shared.trial, "queue-test", tracks.associate { it.track to TrackChoice(false, false) })
            shared.mine = endpoint
            shared.session!!.start(locked)
            store.save(shared)
            store.savePending(shared.id, emptyList())
            val oldRows = (0 until 1_002).map { TrialRow(locked - 90*86_400_000L + it*60_000L, mapOf("value" to 110.0)) }
            val legacy = JSONArray().put(JSONObject().put("track", TrialRunner.GLUCOSE).put("rows", JSONArray().also { a ->
                oldRows.forEach { row -> a.put(JSONObject().put("t", row.timeMs).put("v", JSONObject(row.values))) }
            })).toString()
            val trialPrefs = isolated.getSharedPreferences("trials", 0)
            check(trialPrefs.edit().putString("outbox:${shared.id}", legacy).commit())
            check(store.legacyOutbox(shared.id).single().rows.size == 1_002)
            check(trialPrefs.contains("outbox:${shared.id}")) { "Reading the migration queue deleted it" }
            val offline = TrialRunner(isolated, backend = { throw TrialFailure("Synthetic offline") })
            check(offline.round(listOf(shared)).getValue(shared.id).problem != null)
            check(!trialPrefs.contains("outbox:${shared.id}"))
            check(TrialStore(isolated).pending(shared.id).isNotEmpty())
            val queueOwner = TrialArchive.owner(shared.id, shared.session!!.person)
            val orphan = Outgoing(TrialRunner.GLUCOSE, listOf(TrialRow(locked - 1_000L, mapOf("value" to 125.0))))
            TrialArchive.keep(PhoneTracks(isolated).store, queueOwner, orphan, locked)
            check(TrialArchive.id(orphan) !in store.pending(shared.id))
            var inserted = 0
            val online = TrialRunner(isolated, backend = { object : TrialBackend by TrialBackends.open(it) {
                override fun insert(trialId: String, person: String, track: String, rows: List<TrialRow>) { inserted += rows.size }
            } })
            check(online.round(listOf(TrialStore(isolated).get(shared.id)!!)).getValue(shared.id).sent == 1_003)
            check(inserted == 1_003 && store.pending(shared.id).isEmpty()) { "A queue migration or crash recovery lost rows" }
            check(TrialArchive.ids(PhoneTracks(isolated).store, queueOwner).size == 2) { "Acknowledgement deleted the durable archive" }
            online.round(listOf(store.get(shared.id)!!))
            check(inserted == 1_003) { "Acknowledged batches were unnecessarily queued again" }
            check(online.resendAll(store.get(shared.id)!!).sent == 1_003)
            val rejoined = store.get(shared.id)!!
            rejoined.session = TrialSession(rejoined.trial, "new-invitation", tracks.associate { it.track to TrackChoice(false, false) })
            rejoined.session!!.start(locked)
            store.save(rejoined)
            check(online.send(shared, fakeRows).sent == 0) { "A late round overwrote a newly joined invitation" }
            check(store.get(shared.id)!!.session!!.person == "new-invitation")
            check(online.round(listOf(rejoined)).getValue(shared.id).sent == 0) { "Earlier participant data was sent by the new invitation" }
            check(inserted == 2_006)
            store.remove(shared.id)
            check(PhoneTracks(isolated).store.refresh().segments.none { it.spec.owner == queueOwner })
        } finally {
            preferences.forEach { target.getSharedPreferences(prefix + it, Context.MODE_PRIVATE).edit().clear().commit() }
            check(folder.canonicalFile.parentFile == target.cacheDir.canonicalFile && folder.name.startsWith("solo-trial-test-"))
            folder.deleteRecursively()
        }
    }
}
