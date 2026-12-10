package glucowatch.core.watchlink

import glucowatch.core.GlucoseAlert
import glucowatch.core.GlucoseAlertKind
import glucowatch.core.GlucoseReading
import glucowatch.core.PredictedPoint
import glucowatch.core.Prediction
import glucowatch.core.Trend
import glucowatch.core.link.LinkSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhoneWatchSessionTest {
    private val base = 1_760_000_000_000L
    private val minute = 60_000L
    private val capabilities = Capabilities(false, SensorMode.STREAM, SensorMode.NONE, MotionMode.NONE, 2048,
        listOf(Screen.APP), listOf(Delivery.PUSH, Delivery.POLL), true, true)
    private val asked = PhoneWatchSession.receive(PhoneWatchState(), Request(30, capabilities)).state

    private fun phone(readingMs: Long = base, mgdl: Int = 126, upstream: String = "one", label: String = "Dexcom Share", error: String? = null) =
        LinkSnapshot(upstream, label, listOf(GlucoseReading(readingMs, mgdl, Trend.Flat)),
            forecast = Prediction("linear", (5..60 step 5).map { PredictedPoint(readingMs + it * minute, mgdl + it.toDouble()) }), error = error)

    private fun high(readingMs: Long = base) = GlucoseAlert(GlucoseAlertKind.HIGH, readingMs, 260, false)

    @Test
    fun `a request stores the capabilities and asks for a snapshot`() {
        val incoming = PhoneWatchSession.receive(PhoneWatchState(), """{"v":1,"type":"request","horizon_min":30,"capabilities":{"raw_ppg":false,"heart_rate":"none","beat_intervals":"none","motion":"none","max_message_bytes":2048,"screens":["app"],"delivery":["push"],"alarm_ack":true,"buttons":false}}""")
        assertTrue(incoming.reply)
        assertEquals(30, incoming.state.request?.horizonMin)
        assertEquals(2048, incoming.state.request?.capabilities?.maxMessageBytes)
    }

    @Test
    fun `send times rise strictly even when the phone clock goes back`() {
        val first = PhoneWatchSession.snapshot(asked, phone(), base + minute)
        val second = PhoneWatchSession.snapshot(first.state, phone(mgdl = 130), base)
        assertEquals(base + minute, first.snapshot?.sentMs)
        assertEquals(base + minute + 1, second.snapshot?.sentMs)
    }

    @Test
    fun `an unchanged state is sent once, and again only when forced`() {
        val first = PhoneWatchSession.snapshot(asked, phone(), base + minute)
        assertNotNull(first.snapshot)
        assertNull(PhoneWatchSession.snapshot(first.state, phone(), base + 2 * minute).snapshot)
        val forced = PhoneWatchSession.snapshot(first.state, phone(), base + 2 * minute, force = true)
        assertEquals(base + 2 * minute, forced.snapshot?.sentMs)
    }

    @Test
    fun `the forecast follows the horizon the watch asked for and a watch can take it`() {
        val sent = PhoneWatchSession.snapshot(asked, phone(), base + minute).snapshot!!
        assertEquals(30, sent.forecast?.horizonMin)
        assertEquals(6, sent.forecast?.points?.size)
        val watch = WatchState.apply(WatchState(), sent, base + minute)
        assertEquals(126, watch.shownReading(base + minute)?.mgdl)
        // What goes over the wire decodes to the same message.
        assertEquals(WatchLinkJson.Result.Decoded(sent), WatchLinkJson.decode(WatchLinkJson.encode(sent)))
    }

    @Test
    fun `before a watch said what it takes only the smallest message is sent`() {
        val sent = PhoneWatchSession.snapshot(PhoneWatchState(), phone(), base + minute).snapshot
        if (sent != null) {
            assertTrue(WatchLinkJson.encode(sent).toByteArray().size <= PhoneWatchSession.UNKNOWN_WATCH_BYTES)
            assertNull(sent.forecast?.points?.getOrNull(1))
        }
    }

    @Test
    fun `an alarm keeps its ID through an episode, and takes a new one on a repeat or a new kind`() {
        val one = PhoneWatchSession.snapshot(asked, phone(mgdl = 260), base + minute, alert = high())
        assertEquals("a1", one.snapshot?.alarm?.id)
        assertEquals(AlarmLevel.WARNING, one.snapshot?.alarm?.level)
        val later = base + 5 * minute
        val two = PhoneWatchSession.snapshot(one.state, phone(later, 265), later + 1000, alert = high(later))
        assertEquals("a1", two.snapshot?.alarm?.id)
        assertEquals(later, two.snapshot?.alarm?.baseMs)
        assertEquals(later + 1000, two.snapshot?.alarm?.tMs)
        val repeat = base + 20 * minute
        val three = PhoneWatchSession.snapshot(two.state, phone(repeat, 270), repeat, alert = high(repeat))
        assertEquals("a2", three.snapshot?.alarm?.id)
        val low = GlucoseAlert(GlucoseAlertKind.URGENT_LOW, repeat + 5 * minute, 50, false)
        val four = PhoneWatchSession.snapshot(three.state, phone(repeat + 5 * minute, 50), repeat + 5 * minute, alert = low)
        assertEquals("a3", four.snapshot?.alarm?.id)
        assertEquals(AlarmLevel.URGENT, four.snapshot?.alarm?.level)
        // The alarm ends: the next snapshot carries none, and a later one starts a new ID.
        val calm = PhoneWatchSession.snapshot(four.state, phone(repeat + 10 * minute, 100), repeat + 10 * minute)
        assertNotNull(calm.snapshot)
        assertNull(calm.snapshot?.alarm)
        assertNull(calm.state.issued)
    }

    @Test
    fun `no alarm goes out for demo data, a source error or another reading`() {
        assertNull(PhoneWatchSession.snapshot(asked, phone(label = "Demo data"), base + minute, alert = high()).snapshot?.alarm)
        assertNull(PhoneWatchSession.snapshot(asked, phone(error = "No connection"), base + minute, alert = high()).snapshot?.alarm)
        assertNull(PhoneWatchSession.snapshot(asked, phone(), base + minute, alert = high(base - 5 * minute)).snapshot?.alarm)
    }

    @Test
    fun `an acknowledgement is echoed, counted once, and marks the alarm`() {
        val one = PhoneWatchSession.snapshot(asked, phone(mgdl = 260), base + minute, alert = high())
        val source = one.snapshot!!.source
        val ack = AlarmAck(source, "a1", base + 2 * minute)
        val first = PhoneWatchSession.receive(one.state, ack)
        assertEquals(AckedAlarm(source, "a1"), first.acknowledged)
        assertTrue(first.reply)
        val retry = PhoneWatchSession.receive(first.state, ack)
        assertNull(retry.acknowledged)
        assertTrue(retry.reply)
        val confirmed = PhoneWatchSession.snapshot(retry.state, phone(mgdl = 260), base + 3 * minute, alert = high()).snapshot!!
        assertEquals(listOf("a1"), confirmed.ackIds)
        assertTrue(confirmed.alarm!!.acknowledged)
        // The watch drops its pending acknowledgement on that snapshot.
        var watch = WatchState.apply(WatchState(), one.snapshot!!, base + minute)
        watch = watch.acknowledgeAlarm("a1", base + 2 * minute, alarmAckSupported = true)
        assertEquals(1, watch.pendingAcks.size)
        watch = WatchState.apply(watch, confirmed, base + 3 * minute)
        assertTrue(watch.pendingAcks.isEmpty())
    }

    @Test
    fun `a watch that did not advertise acknowledgements or a stream is not heard on them`() {
        val quiet = PhoneWatchSession.receive(PhoneWatchState(), Request(0, capabilities.copy(alarmAck = false, heartRate = SensorMode.NONE))).state
        assertEquals(Incoming(quiet), PhoneWatchSession.receive(quiet, AlarmAck("s", "a1", base)))
        assertEquals(Incoming(quiet), PhoneWatchSession.receive(quiet, HeartRate("h1", listOf(HeartRateSample(base, 70)))))
        // And nothing is heard before any request.
        assertEquals(Incoming(PhoneWatchState()), PhoneWatchSession.receive(PhoneWatchState(), Button("p1", ButtonAction.REFRESH, base)))
    }

    @Test
    fun `a packet is handed on once per ID and type, and a refresh press asks for a snapshot`() {
        val beat = HeartRate("h1", listOf(HeartRateSample(base, 70)))
        val first = PhoneWatchSession.receive(asked, beat)
        assertEquals(beat, first.event)
        assertFalse(first.reply)
        assertNull(PhoneWatchSession.receive(first.state, beat).event)
        // The same ID under another type is another packet.
        val press = PhoneWatchSession.receive(first.state, Button("h1", ButtonAction.REFRESH, base))
        assertNotNull(press.event)
        assertTrue(press.reply)
    }

    @Test
    fun `invalid text and messages only a phone sends change nothing`() {
        assertEquals(Incoming(asked), PhoneWatchSession.receive(asked, "{"))
        assertEquals(Incoming(asked), PhoneWatchSession.receive(asked, """{"v":1,"type":"capability_request"}"""))
        assertEquals(Incoming(asked), PhoneWatchSession.receive(asked, """{"v":2,"type":"request"}"""))
    }

    @Test
    fun `the state survives being written and read, except the last snapshot`() {
        var state = PhoneWatchSession.snapshot(asked, phone(mgdl = 260), base + minute, alert = high()).state
        state = PhoneWatchSession.receive(state, AlarmAck("s", "a1", base + 2 * minute)).state
        state = PhoneWatchSession.receive(state, HeartRate("h1", listOf(HeartRateSample(base, 70)))).state
        assertEquals(state.copy(lastSent = null), PhoneWatchSession.decode(PhoneWatchSession.encode(state)))
        assertEquals(PhoneWatchState(), PhoneWatchSession.decode("not a state"))
        // After a restart the same state goes out once more, with a later send time.
        val again = PhoneWatchSession.snapshot(PhoneWatchSession.decode(PhoneWatchSession.encode(state)), phone(mgdl = 260), base + minute, alert = high())
        assertEquals(base + minute + 1, again.snapshot?.sentMs)
    }
}
