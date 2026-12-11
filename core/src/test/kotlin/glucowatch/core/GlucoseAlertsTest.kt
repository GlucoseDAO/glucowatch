package glucowatch.core

import kotlin.test.*

class GlucoseAlertsTest {
    private val now = 1_800_000_000_000L
    private val settings = GlucoseAlertSettings(enabled = true)
    private fun readings(vararg values: Int) = values.mapIndexed { i, v -> GlucoseReading(now - (values.lastIndex - i) * 300_000L, v, Trend.None) }
    private fun alert(vararg v: Int) = GlucoseAlerts.evaluate(readings(*v), null, settings, now)
    @Test fun disabledStaleFutureAndInvalidDataNeverAlert() {
        assertNull(GlucoseAlerts.evaluate(readings(45), null, settings.copy(enabled = false), now))
        assertNull(GlucoseAlerts.evaluate(readings(45), null, settings, now + GlucoseHistory.FRESH_MS + 1))
        assertNull(GlucoseAlerts.evaluate(readings(45).map { it.copy(timeMillis = now + 1000) }, null, settings, now))
        assertNull(alert(0)); assertNull(alert(999))
    }
    @Test fun urgentLowDoesNotRequireForecastOrSlope() {
        assertEquals(GlucoseAlertKind.URGENT_LOW, alert(54)?.kind); assertEquals(GlucoseAlertKind.LOW, alert(55)?.kind); assertNull(alert(71))
    }
    @Test fun rapidFallRequiresBothLowStartingValueAndRecentObservedSlope() {
        assertEquals(GlucoseAlertKind.FALLING_LOW, alert(100, 90)?.kind)
        assertNull(alert(120, 100)); assertNull(alert(91, 90)); assertNull(alert(90, 100)); assertNull(alert(80))
        assertNull(GlucoseAlerts.evaluate(listOf(GlucoseReading(now - 600_000, 110, Trend.None), GlucoseReading(now, 80, Trend.None)), null, settings, now))
    }
    @Test fun highUsesStrict220ThresholdAndIndependentToggle() {
        assertNull(alert(220)); assertEquals(GlucoseAlertKind.HIGH, alert(221)?.kind)
        assertNull(GlucoseAlerts.evaluate(readings(250), null, settings.copy(highEnabled = false), now))
        assertEquals(GlucoseAlertKind.HIGH, GlucoseAlerts.evaluate(readings(250), null, settings.copy(lowEnabled = false), now)?.kind)
    }
    @Test fun freshForecastCanWarnEarlierButOldOrDistantForecastCannot() {
        val forecast = Prediction("test", listOf(PredictedPoint(now + 300_000, 230.0)))
        val result = GlucoseAlerts.evaluate(readings(190, 200), forecast, settings, now)
        assertEquals(GlucoseAlertKind.HIGH, result?.kind); assertEquals(true, result?.predicted)
        assertNull(GlucoseAlerts.evaluate(readings(190, 200), forecast.copy(points = listOf(PredictedPoint(now - 1000, 230.0))), settings, now))
        assertNull(GlucoseAlerts.evaluate(readings(190, 200), forecast.copy(points = listOf(PredictedPoint(now + 3600_000, 230.0))), settings, now))
        assertNull(GlucoseAlerts.evaluate(readings(210, 200), forecast, settings, now))
    }
    @Test fun invalidSettingsAreRejected() {
        assertFailsWith<IllegalArgumentException> { settings.copy(fallMgdlPerMinute = Double.NaN) }
        assertFailsWith<IllegalArgumentException> { settings.copy(lowMgdl = 40) }
        assertFailsWith<IllegalArgumentException> { settings.copy(highMgdl = 100) }
    }
    private fun forecast(vararg values: Double) = Prediction("test", values.mapIndexed { i, v -> PredictedPoint(now + (i + 1) * 300_000L, v) })
    @Test fun aLowThatStaysLowKeepsWarningWhateverItsTrend() {
        assertEquals(GlucoseAlertKind.LOW, alert(65, 65)?.kind); assertEquals(GlucoseAlertStrength.STRONG, alert(65, 65)?.strength)
        assertEquals(GlucoseAlertKind.LOW, alert(60, 65)?.kind)
        assertEquals(GlucoseAlertKind.LOW, alert(70)?.kind); assertNull(alert(71))
        assertFailsWith<IllegalArgumentException> { settings.copy(hypoMgdl = 85) }
    }
    @Test fun levelAndForecastTogetherSetTheStrength() {
        // A low still falling is strong whatever the forecast; a low already rising, forecast back above 70, is gentle.
        assertEquals(GlucoseAlertStrength.STRONG, GlucoseAlerts.evaluate(readings(100, 90), forecast(88.0, 95.0, 104.0), settings, now)?.strength)
        val rising = GlucoseAlerts.evaluate(readings(60, 66), forecast(72.0, 80.0, 90.0), settings, now)
        assertEquals(GlucoseAlertStrength.GENTLE, rising?.strength); assertEquals("Low glucose, rising", rising?.title)
        // No forecast, a single point, or one that dips to urgent low on the way: strong.
        assertEquals(GlucoseAlertStrength.STRONG, alert(60, 66)?.strength)
        assertEquals(GlucoseAlertStrength.STRONG, GlucoseAlerts.evaluate(readings(60, 66), forecast(90.0), settings, now)?.strength)
        assertEquals(GlucoseAlertStrength.STRONG, GlucoseAlerts.evaluate(readings(60, 66), forecast(52.0, 80.0, 90.0), settings, now)?.strength)
        // An urgent low is strong whatever the forecast says.
        assertEquals(GlucoseAlertStrength.STRONG, GlucoseAlerts.evaluate(readings(48, 50), forecast(70.0, 95.0, 110.0), settings, now)?.strength)
        // Highs: rising strong, falling back under the line gentle, but not when the forecast overshoots into a low.
        assertEquals(GlucoseAlertStrength.STRONG, GlucoseAlerts.evaluate(readings(240, 250), forecast(260.0, 270.0), settings, now)?.strength)
        assertEquals(GlucoseAlertStrength.GENTLE, GlucoseAlerts.evaluate(readings(260, 250), forecast(235.0, 210.0), settings, now)?.strength)
        assertEquals(GlucoseAlertStrength.STRONG, GlucoseAlerts.evaluate(readings(260, 250), forecast(150.0, 65.0), settings, now)?.strength)
        assertEquals(GlucoseAlertStrength.EARLY, GlucoseAlerts.evaluate(readings(190, 200), forecast(230.0), settings, now)?.strength)
    }
    @Test fun lowsComeBackEveryFiveMinutesAndGentleHighsWaitTwiceAsLong() {
        val low = GlucoseAlert(GlucoseAlertKind.LOW, now, 65, false)
        assertEquals(5 * 60_000L, settings.repeatMs(low))
        assertEquals(5 * 60_000L, settings.repeatMs(low.copy(strength = GlucoseAlertStrength.GENTLE)))
        val high = GlucoseAlert(GlucoseAlertKind.HIGH, now, 250, false)
        assertEquals(15 * 60_000L, settings.repeatMs(high))
        assertEquals(30 * 60_000L, settings.repeatMs(high.copy(strength = GlucoseAlertStrength.GENTLE)))
        assertFailsWith<IllegalArgumentException> { settings.copy(lowRepeatMinutes = 2) }
    }
}
