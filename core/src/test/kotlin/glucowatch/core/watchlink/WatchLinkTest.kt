package glucowatch.core.watchlink

import glucowatch.core.DemoData
import glucowatch.core.GlucoseAlertKind
import glucowatch.core.GlucosePalette
import glucowatch.core.GlucoseReading
import glucowatch.core.GlucoseUnit
import glucowatch.core.PredictedPoint
import glucowatch.core.Prediction
import glucowatch.core.Trend
import glucowatch.core.link.LinkSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WatchLinkTest {
    private val base = 1_760_000_000_000L
    private val minutes = 60_000L
    private val reading = Reading(base, 126, Trend.FortyFiveUp)
    private val forecast = Forecast(base, 15, "linear", (5..15 step 5).map { ForecastPoint(base + it * minutes, 126.0 + it) })
    private val alarm = Alarm("a1", GlucoseAlertKind.HIGH, AlarmLevel.WARNING, base, base, false)
    private val model = ModelResult("Change", 12.5, "mg/dL")
    private val snapshot = Snapshot(base, "a", SourceState.OK, reading, forecast = forecast, alarm = alarm, modelResult = model)
    private val capabilities = Capabilities(false, SensorMode.NONE, SensorMode.NONE, MotionMode.NONE, 2048,
        listOf(Screen.APP), listOf(Delivery.PUSH, Delivery.POLL), true, false)

    @Test
    fun `W1 unknown versions and types are ignored and unknown fields are dropped`() {
        val capability = """{"v":1,"type":"capability_request"}"""
        assertEquals(capability, WatchLinkJson.encode(CapabilityRequest))
        val extended = """{"v":1,"type":"capability_request","extra":{"foo":["?",null,3]}}"""
        assertEquals(WatchLinkJson.Result.Decoded(CapabilityRequest), WatchLinkJson.decode(extended))
        assertIs<WatchLinkJson.Result.Ignored>(WatchLinkJson.decode("""{"v":2,"type":null}"""))
        assertIs<WatchLinkJson.Result.Ignored>(WatchLinkJson.decode("""{"v":1,"type":"new_type","sent_ms":null}"""))
        assertIs<WatchLinkJson.Result.Invalid>(WatchLinkJson.decode("""{"v":1.0,"type":"capability_request"}"""))
        assertIs<WatchLinkJson.Result.Invalid>(WatchLinkJson.decode("""{"v":1e0,"type":"capability_request"}"""))
        assertIs<WatchLinkJson.Result.Invalid>(WatchLinkJson.decode("""{"type":"capability_request"}"""))
        assertIs<WatchLinkJson.Result.Invalid>(WatchLinkJson.decode("""{"v":1,"type":"""))
        assertIs<WatchLinkJson.Result.Invalid>(WatchLinkJson.decode("""{"v":1,"type":"capability_request","extra":word}"""))
        assertIs<WatchLinkJson.Result.Invalid>(WatchLinkJson.decode("""{"v":1,"type":"capability_request","extra":"${'\t'}"}"""))
    }

    @Test
    fun `W1 optional fields are omitted and explicit empty acknowledgements round trip`() {
        val bare = Snapshot(base, "a", SourceState.UNAVAILABLE)
        assertEquals("""{"v":1,"type":"snapshot","sent_ms":$base,"source":"a","source_state":"unavailable"}""", WatchLinkJson.encode(bare))
        roundTrip(bare.copy(ackIds = emptyList()))
        roundTrip(bare.copy(source = "source \" with a \\ slash"))
    }

    @Test
    fun `W1 inclusive limits accept valid readings and forecasts`() {
        val lastTime = 253_402_300_799_999L
        roundTrip(snapshot.copy(sentMs = lastTime, reading = reading.copy(mgdl = 600, trend = Trend.RateOutOfRange),
            settings = Settings(GlucoseUnit.MGDL, 20, 600), modelResult = ModelResult("Scale", -1e9, "1"),
            ackIds = (1..8).map { "a$it" }))
        val points = (10..120 step 5).map { ForecastPoint(base + it * minutes, 20.0) }
        val allPoints = points.dropLast(1) + ForecastPoint(base + 119 * minutes, 600.0) + points.last()
        roundTrip(snapshot.copy(reading = reading.copy(mgdl = 20, trend = Trend.None),
            forecast = Forecast(base, 120, "m".repeat(32), allPoints)))
    }

    @Test
    fun `W1 budget uses UTF-8 bytes and the smaller limit`() {
        assertTrue(WatchLinkBudget.fits("é", 2, 20))
        assertFalse(WatchLinkBudget.fits("é", 20, 1))
        assertFalse(WatchLinkBudget.fits("é", 1, 20))
    }

    @Test
    fun `W1 trimming drops far points then model result then forecast`() {
        fun size(message: Snapshot) = WatchLinkJson.encode(message).toByteArray(Charsets.UTF_8).size
        fun trimTo(message: Snapshot) = WatchLinkBudget.trim(snapshot, Int.MAX_VALUE, size(message))
        val two = snapshot.copy(forecast = forecast.copy(points = forecast.points.take(2)))
        val one = snapshot.copy(forecast = forecast.copy(points = forecast.points.take(1)))
        val noModelResult = one.copy(modelResult = null)
        val essential = noModelResult.copy(forecast = null)
        for (candidate in listOf(snapshot, two, one, noModelResult, essential)) {
            assertEquals(candidate, trimTo(candidate))
            roundTrip(candidate)
        }
        assertEquals(reading, essential.reading)
        assertEquals(alarm, essential.alarm)
        assertNull(WatchLinkBudget.trim(snapshot, size(essential) - 1, Int.MAX_VALUE))
    }

    @Test
    fun `W2 send times increase globally and reading times never regress within a source`() {
        val initial = apply(snapshot)
        assertSame(initial, WatchState.apply(initial, snapshot.copy(source = "b"), base))
        val older = snapshot.copy(sentMs = base + 1, reading = reading.copy(tMs = base - 1), forecast = null, alarm = null)
        assertSame(initial, WatchState.apply(initial, older, base + 1))
        assertEquals(older.reading, WatchState.apply(initial, older.copy(source = "b"), base + 1).reading)
        val corrected = snapshot.copy(sentMs = base + 1, reading = reading.copy(mgdl = 130))
        assertEquals(corrected.reading, WatchState.apply(initial, corrected, base + 1).reading)
    }

    @Test
    fun `W3 a reading at exactly ten minutes is fresh`() {
        val state = apply(snapshot)
        assertEquals(0L, state.ageMinutes(base + minutes - 1))
        assertEquals(10L, state.ageMinutes(base + 10 * minutes))
        assertFalse(state.isStale(base + 10 * minutes))
        assertTrue(state.isStale(base + 10 * minutes + 1))
        assertEquals(reading, state.shownReading(base + 11 * minutes))
    }

    @Test
    fun `W3 future timestamps get two minutes of skew and future readings stay hidden`() {
        val futureTime = base + 120_000L
        val futureReading = reading.copy(tMs = futureTime)
        val incoming = snapshot.copy(sentMs = futureTime, reading = futureReading, forecast = null, alarm = null)
        val state = apply(incoming)
        assertTrue(state.isFuture(base))
        assertNull(state.shownReading(base))
        assertNull(state.ageMinutes(base))
        assertFalse(state.isStale(base))
        assertFalse(state.isFuture(futureTime))
        assertEquals(futureReading, state.shownReading(futureTime))
        assertNull(apply(incoming.copy(sentMs = futureTime + 1)).snapshot)
        assertNull(apply(incoming.copy(reading = futureReading.copy(tMs = futureTime + 1))).snapshot)
        assertNull(apply(snapshot.copy(alarm = alarm.copy(tMs = futureTime + 1))).snapshot)
        assertNotNull(apply(snapshot.copy(alarm = alarm.copy(tMs = futureTime))).snapshot)
    }

    @Test
    fun `W4 a readingless error keeps the same source cache and clears forecast and alarm`() {
        val initial = apply(snapshot.copy(settings = Settings(GlucoseUnit.MGDL)))
        val error = Snapshot(base + 1, "a", SourceState.ERROR)
        val cached = WatchState.apply(initial, error, base + 1)
        assertEquals(SourceState.ERROR, cached.snapshot?.sourceState)
        assertEquals(reading, cached.shownReading(base + 1))
        assertNull(cached.snapshot?.forecast)
        assertNull(cached.snapshot?.alarm)
        assertEquals(Settings(), cached.settings)
        val switched = WatchState.apply(cached, error.copy(sentMs = base + 2, source = "b"), base + 2)
        assertNull(switched.shownReading(base + 2))
        assertNull(switched.ageMinutes(base + 2))
    }

    @Test
    fun `W5 each trend code keeps its distinct glyph`() {
        assertEquals(listOf("", "⇈", "↑", "↗", "→", "↘", "↓", "⇊", "?", "-"), (0..9).map(WatchDisplay::trendGlyph))
    }

    @Test
    fun `W6 display uses the selected unit and rounds positive ties up`() {
        assertEquals(Settings(GlucoseUnit.MMOL, 70, 180), WatchState().settings)
        assertEquals("127 mg/dL", WatchDisplay.formatGlucose(126.5, GlucoseUnit.MGDL))
        assertEquals("7.0 mmol/L", WatchDisplay.formatGlucose(126.0, GlucoseUnit.MMOL))
        assertEquals("6.3 mmol/L", WatchDisplay.formatGlucose(WatchDisplay.mmolToMgdl(6.25), GlucoseUnit.MMOL))
        assertEquals(90.08, WatchDisplay.mmolToMgdl(5.0), 0.000001)
    }

    @Test
    fun `W7 colours follow the glucose ramp and stale and forecast marks are grey`() {
        for (value in listOf(20, 45, 70, 160, 173, 280, 600)) {
            assertEquals(GlucosePalette.ramp(value), WatchDisplay.glucoseColor(value))
        }
        assertEquals(GlucosePalette.GREY, WatchDisplay.glucoseColor(126, stale = true))
        assertEquals(GlucosePalette.GREY, WatchDisplay.forecastColor)
    }

    @Test
    fun `W8 forecast follows the exact fresh base and shows strictly future points`() {
        val state = apply(snapshot)
        assertEquals(forecast, state.visibleForecast(base))
        assertEquals(forecast.points.drop(1), state.visibleForecast(base + 5 * minutes)?.points)
        assertEquals(15, state.visibleForecast(base + 10 * minutes)?.horizonMin)
        assertNull(state.visibleForecast(base + 10 * minutes + 1))
        assertNull(state.visibleForecast(base - 1))
        assertNull(apply(snapshot.copy(forecast = forecast.copy(baseMs = base - 1))).visibleForecast(base))
        val new = snapshot.copy(sentMs = base + 1, forecast = null)
        assertNull(WatchState.apply(state, new, base + 1).visibleForecast(base + 1))
    }

    @Test
    fun `W9 alarms require a live current base and issue time`() {
        for (sourceState in listOf(SourceState.DEMO, SourceState.UNAVAILABLE, SourceState.ERROR)) {
            assertNull(apply(snapshot.copy(sourceState = sourceState)).currentAlarm(base))
        }
        val state = apply(snapshot)
        assertEquals(alarm, state.currentAlarm(base + 10 * minutes))
        assertNull(state.currentAlarm(base + 10 * minutes + 1))
        assertNull(state.currentAlarm(base - 1))
        val delayed = apply(snapshot.copy(alarm = alarm.copy(tMs = base + 1)))
        assertNull(delayed.currentAlarm(base))
        assertNotNull(delayed.currentAlarm(base + 1))
        assertNull(apply(snapshot.copy(alarm = alarm.copy(baseMs = base - 1))).currentAlarm(base))
    }

    @Test
    fun `W9 prompting happens once per alarm ID and only for active alarms`() {
        val (prompted, prompt) = apply(snapshot).takeAlarmPrompt(base)
        assertEquals(alarm, prompt)
        val replay = WatchState.apply(prompted, snapshot.copy(sentMs = base + 1), base + 1)
        assertNull(replay.takeAlarmPrompt(base + 1).second)
        val acknowledged = snapshot.copy(alarm = alarm.copy(id = "a2", acknowledged = true))
        assertNull(apply(acknowledged).takeAlarmPrompt(base).second)
        val repeat = snapshot.copy(sentMs = base + 2, alarm = alarm.copy(id = "a3"))
        assertEquals("a3", WatchState.apply(replay, repeat, base + 2).takeAlarmPrompt(base + 2).second?.id)
    }

    @Test
    fun `W10 acknowledgement stays silent and queued until confirmation across sources`() {
        val current = apply(snapshot)
        assertSame(current, current.acknowledgeAlarm(alarm.id, base, alarmAckSupported = false))
        assertSame(current, current.acknowledgeAlarm("other", base, alarmAckSupported = true))
        val queued = current.acknowledgeAlarm(alarm.id, base, alarmAckSupported = true)
        val acknowledgement = AlarmAck(snapshot.source, alarm.id, base)
        assertEquals(listOf(acknowledgement), queued.pendingAcks)
        assertEquals(true, queued.currentAlarm(base)?.acknowledged)
        assertNull(queued.takeAlarmPrompt(base).second)
        assertSame(queued, queued.acknowledgeAlarm(alarm.id, base + 1, alarmAckSupported = true))
        val flagOnly = snapshot.copy(sentMs = base + 1, alarm = alarm.copy(acknowledged = true))
        val flagged = WatchState.apply(queued, flagOnly, base + 1)
        assertEquals(listOf(acknowledgement), flagged.pendingAcks)
        val switch = Snapshot(base + 2, "b", SourceState.UNAVAILABLE)
        val next = WatchState.apply(flagged, switch, base + 2)
        assertEquals(listOf(acknowledgement), next.pendingAcks)
        assertSame(next, WatchState.apply(next, switch.copy(ackIds = listOf(alarm.id)), base + 3))
        val confirmed = WatchState.apply(next, switch.copy(sentMs = base + 3, ackIds = listOf(alarm.id)), base + 3)
        assertTrue(confirmed.pendingAcks.isEmpty())
        val replay = WatchState.apply(confirmed, snapshot.copy(sentMs = base + 4), base + 4)
        assertEquals(true, replay.currentAlarm(base + 4)?.acknowledged)
    }

    @Test
    fun `W11 synthetic offline readings stay labelled demo and cannot alert`() {
        val phone = LinkSnapshot("synthetic", "Demo data", DemoData.readings(base, hours = 1))
        val demo = fromPhone(phone, base)
        val latest = assertNotNull(demo.reading)
        val state = apply(demo.copy(alarm = alarm.copy(tMs = base, baseMs = latest.tMs)))
        assertEquals(SourceState.DEMO, state.snapshot?.sourceState)
        assertNotNull(state.shownReading(base))
        assertNull(state.currentAlarm(base))
        assertNull(state.takeAlarmPrompt(base).second)
    }

    @Test
    fun `W12 capability reports round trip and model results follow snapshot replacement`() {
        roundTrip(Request(0, capabilities))
        val initial = apply(snapshot)
        assertEquals(model, initial.snapshot?.modelResult)
        val next = WatchState.apply(initial, snapshot.copy(sentMs = base + 1, modelResult = null), base + 1)
        assertNull(next.snapshot?.modelResult)
    }

    @Test
    fun `W13 only advertised streams are accepted and retries deduplicate by type and id`() {
        val heart = HeartRate("same", listOf(HeartRateSample(base, 76)))
        val batch = heart.copy(samples = heart.samples + HeartRateSample(base + 1000, 77))
        val beat = BeatIntervals("same", TimeQuality.ESTIMATED, listOf(BeatInterval(base, 802)))
        val button = Button("same", ButtonAction.PRIMARY, base)
        val received = mutableSetOf<WatchEventKey>()
        assertFalse(capabilities.acceptEvent(heart, received::add))
        val advertised = capabilities.copy(heartRate = SensorMode.STREAM, beatIntervals = SensorMode.BATCH, buttons = true)
        assertFalse(advertised.acceptEvent(batch, received::add))
        assertTrue(advertised.acceptEvent(heart, received::add))
        assertFalse(advertised.acceptEvent(heart, received::add))
        assertTrue(advertised.acceptEvent(beat, received::add))
        assertFalse(advertised.acceptEvent(beat, received::add))
        assertTrue(advertised.acceptEvent(button, received::add))
        assertFalse(advertised.acceptEvent(button, received::add))
        assertTrue(advertised.copy(heartRate = SensorMode.BOTH).supports(batch))
    }

    @Test
    fun `W13 a valid sensor batch must also fit both advertised budgets`() {
        val batch = HeartRate("batch", (0..59).map { HeartRateSample(base + it * 1000, 76) })
        val advertised = capabilities.copy(heartRate = SensorMode.BATCH, maxMessageBytes = 256)
        assertTrue(advertised.supports(batch))
        roundTrip(batch)
        val message = WatchLinkJson.encode(batch)
        assertFalse(WatchLinkBudget.fits(message, advertised.maxMessageBytes, 4096))
        assertFalse(WatchLinkBudget.fits(message, 4096, 256))
        assertTrue(WatchLinkBudget.fits(message, 4096, 4096))
    }

    @Test
    fun `phone adapter exports the latest reading and never exports upstream or error text`() {
        val prediction = Prediction("linear", (1..30).map { PredictedPoint(base + it * minutes, 127.0, 120.0, 135.0) })
        val phone = LinkSnapshot("synthetic account identity", "Nightscout",
            listOf(GlucoseReading(base, 126, Trend.FortyFiveUp), GlucoseReading(base - minutes, 125, Trend.Flat)),
            forecast = prediction, error = "synthetic error detail")
        val converted = fromPhone(phone, base + 1, Settings(GlucoseUnit.MGDL))
        assertEquals(reading, converted.reading)
        assertEquals(SourceState.ERROR, converted.sourceState)
        assertEquals(Settings(GlucoseUnit.MGDL), converted.settings)
        assertEquals(64, converted.source.length)
        assertEquals(converted.source, fromPhone(phone, base + 2).source)
        assertNotEquals(converted.source, fromPhone(phone.copy(upstream = "another source"), base + 2).source)
        val encoded = WatchLinkJson.encode(converted)
        assertFalse(phone.upstream in encoded)
        assertFalse("synthetic error detail" in encoded)
        val forecast = assertNotNull(converted.forecast)
        assertEquals(base, forecast.baseMs)
        assertEquals(24, forecast.horizonMin)
        assertEquals(24, forecast.points.size)
        assertEquals(2, fromPhone(phone, base + 1, horizonMin = 2).forecast?.points?.size)
        assertNull(fromPhone(phone, base + 1, horizonMin = 0).forecast)
        assertNull(fromPhone(phone.copy(forecast = prediction.copy(points = prediction.points.drop(10))), base + 1).forecast)
        assertEquals(SourceState.UNAVAILABLE, fromPhone(phone.copy(readings = emptyList(), error = null), base + 1).sourceState)
        roundTrip(converted)
    }

    private fun apply(incoming: Snapshot) = WatchState.apply(WatchState(), incoming, base)

    private fun roundTrip(message: WatchLinkMessage) {
        assertEquals(WatchLinkJson.Result.Decoded(message), WatchLinkJson.decode(WatchLinkJson.encode(message)))
    }
}
