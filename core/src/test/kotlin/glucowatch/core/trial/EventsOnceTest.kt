package glucowatch.core.trial

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EventsOnceTest {
    private val t0 = 1_800_000_000_000L
    private val min = 60_000L
    private val phone = mapOf(TrialTask.MEAL to listOf(t0 + min), TrialTask.WORKOUT to listOf(t0 + 2 * min), TrialTask.BOLUS to listOf(t0 + 3 * min))

    private fun trial(after: String) = TrialSession(TrialProtocol.parse("""{"title":"$after","x-tracks":[{"track":"glucose","horizon_s":1800}],"x-tasks":[
        {"id":"felt","kind":"question","prompt":"p","answer":"scale","min":1,"max":5,"when":"after","after":"$after","delay_s":0}]}"""),
        "a1", mapOf("glucose" to TrackChoice(share = true, predict = false))).apply { start(t0) }

    /** Two trials on one account in one round: the second one's events were lost when it asked for another kind. */
    @Test fun `each trial of a round gets its own kind of event, whichever comes first`() {
        val kinds = listOf(TrialTask.MEAL, TrialTask.WORKOUT)
        for (order in listOf(kinds, kinds.reversed())) {
            val now = t0 + 10 * min
            val events = EventsOnce()
            val reads = mutableListOf<Set<String>>()
            for (kind in order) {
                val s = trial(kind)
                events.get("mine", setOf(kind)) { reads += it; phone.filterKeys(it::contains) }.forEach { (k, times) -> s.noteEvents(k, times, now) }
                assertEquals(phone[kind], s.events(kind), "$kind in $order")
                assertEquals(listOf("felt"), s.due(now).map { it.task.id }, "$kind in $order")
                assertEquals(Completion(1, 0, 0), s.completion(now), "$kind in $order")
            }
            assertEquals(order.map { setOf(it) }, reads)
        }
    }

    @Test fun `a kind is read once an account, and only the missing ones are asked for`() {
        val events = EventsOnce()
        val reads = mutableListOf<Set<String>>()
        fun get(account: String, vararg kinds: String) = events.get(account, kinds.toSet()) { reads += it; phone.filterKeys(it::contains) }
        get("mine", TrialTask.MEAL)
        assertEquals(phone.filterKeys { it != TrialTask.WORKOUT }, get("mine", TrialTask.MEAL, TrialTask.BOLUS))
        assertEquals(phone.filterKeys { it == TrialTask.MEAL }, get("mine", TrialTask.MEAL))
        get("other", TrialTask.MEAL)
        assertEquals(listOf(setOf(TrialTask.MEAL), setOf(TrialTask.BOLUS), setOf(TrialTask.MEAL)), reads)
    }

    @Test fun `a failed read and a forgotten account are read again`() {
        val events = EventsOnce()
        val meals = setOf(TrialTask.MEAL)
        assertFailsWith<IllegalStateException> { events.get("mine", meals) { error("offline") } }
        assertEquals(listOf(1L), events.get("mine", meals) { mapOf(TrialTask.MEAL to listOf(1L)) }[TrialTask.MEAL])
        events.forget("mine")
        assertEquals(listOf(2L), events.get("mine", meals) { mapOf(TrialTask.MEAL to listOf(2L)) }[TrialTask.MEAL])
    }
}
