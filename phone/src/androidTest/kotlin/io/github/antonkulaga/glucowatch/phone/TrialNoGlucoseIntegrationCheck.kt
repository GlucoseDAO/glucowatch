package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.content.ContextWrapper
import glucowatch.core.link.LinkSource
import glucowatch.core.store.Span
import glucowatch.core.store.TrackRow
import glucowatch.core.trial.TrackChoice
import glucowatch.core.trial.TrialBackend
import glucowatch.core.trial.TrialEndpoint
import glucowatch.core.trial.TrialProtocol
import glucowatch.core.trial.TrialReading
import glucowatch.core.trial.TrialRow
import glucowatch.core.trial.TrialSession
import glucowatch.core.trial.TrialStanding
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.UUID

/**
 * A shared trial on a phone with no glucose source (issue #58), on the real store with synthetic heart rate and a
 * backend that only remembers: heart rate goes, glucose that was ticked still pauses the trial, and an account
 * connected later does not stop a trial that takes no glucose from it.
 */
internal object TrialNoGlucoseIntegrationCheck {
    private class Remembers : TrialBackend {
        val sent = mutableListOf<Pair<String, TrialRow>>()
        override fun reachable() = true
        override fun register(trial: TrialProtocol, nowMs: Long) = Unit
        override fun protocol(trialId: String): TrialProtocol? = null
        override fun insert(trialId: String, person: String, track: String, rows: List<TrialRow>) { rows.forEach { sent += track to it } }
        override fun readings(trialId: String, person: String, track: String, fromMs: Long): List<TrialReading> = emptyList()
        override fun standings(trialId: String, track: String): List<TrialStanding> = emptyList()
        override fun participants(trialId: String): Set<String> = emptySet()
        override fun invite(trial: TrialProtocol, person: String, password: String): TrialEndpoint = error("No invitation is made here")
        override fun claim(trialId: String, person: String, device: String, nowMs: Long) = true
    }

    fun verify(target: Context) = runBlocking {
        val folder = File(target.cacheDir, "trial-no-glucose-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val prefix = "no-glucose-test-${UUID.randomUUID()}-"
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
            val settings = PhoneSettingsStore(isolated)
            val nothing = settings.load().copy(source = LinkSource.DEMO, demoChosen = false)
            settings.save(nothing)
            check(!settings.load().connected && !settings.load().demo)

            val now = System.currentTimeMillis()
            val start = now - 10 * 60_000L
            // A watch's heart rate as Health Connect gives it, a value a minute: 71, 72, … 80.
            val rows = (1..10).map { TrackRow(start + it * 60_000L - 30_000L, now, 70.0 + it, recordId = "synthetic:$it") }
            PhoneTracks(isolated).heartRecords(sequenceOf(PhoneTracks.HeartRecord("health_connect:synthetic", "synthetic", rows, listOf(Span(start, now)))))

            val store = TrialStore(isolated)
            val backend = Remembers()
            val runner = TrialRunner(isolated, backend = { backend })
            val endpoint = TrialEndpoint("https://example.invalid", "synthetic", "synthetic")
            fun joined(title: String, glucose: Boolean): TrialEntry {
                val tracks = TrialRunner.available.map { (track, _) -> TrialRunner.rulesFor(track, false)!! }
                val trial = TrialEntry.solo(title, tracks, "synthetic").trial
                val choices = mapOf(TrialRunner.GLUCOSE to TrackChoice(glucose, false), TrialRunner.HEART to TrackChoice(share = true, predict = false))
                return TrialEntry(trial, mine = endpoint, session = TrialSession(trial, TrialSession.newPerson(), choices)).also { it.session!!.start(start); store.save(it) }
            }

            // Heart rate alone, no source: it goes, and nothing else does.
            val pulse = joined("Synthetic pulse trial", glucose = false)
            val first = runner.round(listOf(pulse)).getValue(pulse.id)
            check(first.problem == null) { "Heart rate without a source did not go: ${first.problem}" }
            check(backend.sent.isNotEmpty() && backend.sent.all { it.first == TrialRunner.HEART }) { "Sent: ${backend.sent.map { it.first }.toSet()}" }
            check(backend.sent.mapNotNull { it.second.values["value"] }.all { it in 71.0..80.0 }) { "Not this phone's heart rate" }
            check(pulse.sourceKey == null) { "A trial that takes no glucose was tied to a source" }

            // Glucose ticked, no source: paused, nothing sent.
            backend.sent.clear()
            val both = joined("Synthetic glucose trial", glucose = true)
            check(runner.round(listOf(both)).getValue(both.id).problem.orEmpty().startsWith("Paused")) { "Glucose without a source was not paused" }
            check(backend.sent.isEmpty())

            // An account connected later does not pause the heart-rate trial. No round is played: it would call that account.
            check(pulse.acceptsSource("share:ous:synthetic") && joined("Synthetic pinned trial", glucose = true).apply { sourceKey = "other" }.let { !it.acceptsSource("share:ous:synthetic") })
        } finally {
            preferences.forEach { target.deleteSharedPreferences(prefix + it) }
            folder.deleteRecursively()
        }
    }
}
