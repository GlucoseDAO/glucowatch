package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.content.ContextWrapper
import glucowatch.core.link.LinkSource
import glucowatch.core.trial.Outgoing
import glucowatch.core.trial.TrialEndpoint
import glucowatch.core.trial.TrialReading
import glucowatch.core.trial.TrialRow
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
                check(outgoing.rows.isEmpty())
                check(runner.send(entry, outgoing).problem == null)
            }
            val reopened = store.get(entry.id)!!
            check(reopened.localOnly && reopened.running && reopened.sourceKey == settings.accountKey)
            check(tracks.all { reopened.session!!.openCurve(it.track) != null })
            for (rules in tracks) {
                val value = session.openCurve(rules.track)!!.guesses.first()
                val truth = rules.grid(locked).map { TrialReading(it, value) }
                check(session.onReadings(rules.track, truth, session.settlesAt(rules, locked) + 1).rows.isEmpty())
            }
            store.save(entry)
            check(store.get(entry.id)!!.session!!.results.size == 2)
            val fakeRows = Outgoing(TrialRunner.GLUCOSE, listOf(TrialRow(locked, mapOf("value" to 123.0))))
            store.saveOutbox(entry.id, listOf(fakeRows))
            check(store.outbox(entry.id).isEmpty())
            check(runner.send(entry, fakeRows).waiting == 0 && backendCalls == 0)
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
            store.saveOutbox(shared.id, listOf(fakeRows))
            check(store.outbox(shared.id) == listOf(fakeRows))
            check(backendCalls == 0)
        } finally {
            preferences.forEach { target.getSharedPreferences(prefix + it, Context.MODE_PRIVATE).edit().clear().commit() }
            check(folder.canonicalFile.parentFile == target.cacheDir.canonicalFile && folder.name.startsWith("solo-trial-test-"))
            folder.deleteRecursively()
        }
    }
}
