package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.content.ContextWrapper
import glucowatch.core.trial.Outgoing
import glucowatch.core.trial.TrackChoice
import glucowatch.core.trial.TrialEndpoint
import glucowatch.core.trial.TrialRow
import glucowatch.core.trial.TrialSession
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.UUID

/**
 * Leaving a shared trial and joining it again (issue #37), on the real store with synthetic data and a backend that
 * must never open: after Leave and after Withdraw a plain save stays refused, the person's own second start gets a
 * session of its own, and a copy of the trial read before leaving neither saves nor sends, even as the same person.
 */
internal object TrialRejoinIntegrationCheck {
    fun verify(target: Context) = runBlocking {
        val folder = File(target.cacheDir, "trial-rejoin-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val prefix = "rejoin-test-${UUID.randomUUID()}-"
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
            val tracks = TrialRunner.available.map { (track, _) -> TrialRunner.rulesFor(track, true)!! }
            val choices = tracks.associate { it.track to TrackChoice(share = true, predict = false) }
            val endpoint = TrialEndpoint("https://example.invalid", "synthetic", "synthetic")
            val trial = TrialEntry.solo("Synthetic rejoin trial", tracks, "synthetic-key").trial
            val store = TrialStore(isolated)
            var backendCalls = 0
            val runner = TrialRunner(isolated, backend = { backendCalls++; error("An earlier time in the trial opened a server backend") })
            val rows = Outgoing(TrialRunner.GLUCOSE, listOf(TrialRow(System.currentTimeMillis(), mapOf("value" to 123.0))))
            fun joined(person: String) = TrialEntry(trial, mine = endpoint, session = TrialSession(trial, person, choices))

            // An individual invitation: the same person id before and after.
            val first = joined("abcd0001").also { it.session!!.start(System.currentTimeMillis()); store.save(it) }
            store.savePending(trial.id, listOf("earlier-batch"))
            val earlier = store.get(trial.id)!!
            check(store.active(earlier) && !store.left(trial.id))

            // Leave.
            store.remove(trial.id)
            check(store.left(trial.id) && !store.active(earlier) && store.get(trial.id) == null)
            check(runCatching { store.save(joined("abcd0001")) }.isFailure) { "A left trial was saved without the person's second start" }
            check(store.left(trial.id)) { "A refused save lifted the leaving" }

            // The person's own second start, as the same person.
            val second = joined("abcd0001").also { it.session!!.start(System.currentTimeMillis()) }
            store.save(second, again = true)
            check(!store.left(trial.id) && store.active(second) && store.get(trial.id)!!.session!!.person == "abcd0001")
            check(store.pending(trial.id).isEmpty()) { "Rows queued before leaving waited in the new time" }
            check(!store.active(earlier) && !store.active(first)) { "A copy read before leaving is active after the rejoin" }
            check(!store.saveIfCurrent(earlier)) { "A copy read before leaving was saved over the new time" }
            check(runner.send(earlier, rows).let { it.sent == 0 && it.waiting == 0 } && backendCalls == 0) { "A copy read before leaving sent rows" }
            check(store.pending(trial.id).isEmpty())
            check(store.rev(trial.id) == second.rev)
            // A send of the earlier time that finishes only now, as the same person, writes nothing into the new queue.
            store.savePending(trial.id, listOf("earlier-batch"), "abcd0001", earlier.rev)
            check(store.pending(trial.id).isEmpty()) { "An earlier time's send left its batch id in the new queue" }
            store.acknowledge(trial.id, "earlier-batch", "abcd0001", earlier.rev)
            check(store.acknowledged(trial.id).isEmpty()) { "An earlier time's send acknowledged a batch in the new time" }
            // The present time's own writes still go in.
            store.savePending(trial.id, listOf("new-batch"), "abcd0001", second.rev)
            check(store.pending(trial.id) == listOf("new-batch"))
            store.acknowledge(trial.id, "new-batch", "abcd0001", second.rev)
            check(store.pending(trial.id).isEmpty() && store.acknowledged(trial.id) == setOf("new-batch"))

            // Withdraw, then its OK; joined again through a group string, as a new person.
            val beforeWithdrawal = store.get(trial.id)!!
            store.withdraw(trial.id)
            check(!store.active(beforeWithdrawal))
            store.remove(trial.id)
            check(store.left(trial.id))
            check(runCatching { store.save(joined("ffff0002")) }.isFailure) { "A withdrawn trial was saved without the person's second start" }
            val third = joined("ffff0002").also { it.session!!.start(System.currentTimeMillis()) }
            store.save(third, again = true)
            check(store.active(third) && !store.active(beforeWithdrawal) && !store.active(second) && !store.active(earlier))
            check(runner.send(beforeWithdrawal, rows).let { it.sent == 0 && it.waiting == 0 } && backendCalls == 0)
            check(store.get(trial.id)!!.session!!.person == "ffff0002")

            // A trial this phone never left joins as before, and "again" is not needed.
            val other = TrialEntry.solo("Synthetic other trial", tracks, "synthetic-key").trial
            val plain = TrialEntry(other, mine = endpoint, session = TrialSession(other, "abcd0003", choices))
            store.save(plain)
            check(store.active(plain) && !store.left(other.id))
        } finally {
            preferences.forEach { target.deleteSharedPreferences(prefix + it) }
            folder.deleteRecursively()
        }
    }
}
