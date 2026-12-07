package glucowatch.core

import kotlin.test.*

class PredictiveRulesTest {
    private val now = 1_800_000_000_000L
    private val reading = GlucoseReading(now, 140, Trend.Flat)
    private fun forecast(vararg values: Double) = Prediction("chosen model", values.mapIndexed { i,v -> PredictedPoint(now+(i+1)*300_000L,v) })
    @Test fun onlyCompleteEnabledRulesCanTriggerAndOnlyWithinTheirWindow() {
        val rule=PredictiveRule(PredictiveKind.LOW,windowMinutes=10,threshold=100.0)
        assertTrue(rule.complete)
        assertFalse(rule.copy(windowMinutes=null).complete)
        assertNull(PredictiveRules.evaluate(reading,forecast(130.0,120.0,80.0),listOf(rule),now).firstOrNull())
        assertEquals(now+600_000, PredictiveRules.evaluate(reading,forecast(120.0,90.0),listOf(rule),now).single().eventAt)
        assertTrue(PredictiveRules.evaluate(reading,forecast(80.0),listOf(rule.copy(enabled=false)),now).isEmpty())
    }
    @Test fun staleFutureMissingAndExpiredForecastsDoNotTrigger() {
        val rule=PredictiveRule(PredictiveKind.HIGH,windowMinutes=30,threshold=180.0)
        assertTrue(PredictiveRules.evaluate(reading.copy(timeMillis=now-660_000),forecast(220.0),listOf(rule),now).isEmpty())
        assertTrue(PredictiveRules.evaluate(reading.copy(timeMillis=now+180_000),forecast(220.0),listOf(rule),now).isEmpty())
        assertTrue(PredictiveRules.evaluate(reading,null,listOf(rule),now).isEmpty())
        assertTrue(PredictiveRules.evaluate(reading,forecast(220.0),listOf(rule),now+360_000).isEmpty())
    }
    @Test fun rapidChangesUseACompletePeriodAndRespectTheirStartingLimit() {
        val fall=PredictiveRule(PredictiveKind.FALL,windowMinutes=20,change=30.0,periodMinutes=10)
        assertEquals(now+600_000,PredictiveRules.evaluate(reading,forecast(120.0,100.0,90.0),listOf(fall),now).single().eventAt)
        assertTrue(PredictiveRules.evaluate(reading,forecast(120.0,100.0),listOf(fall.copy(limitStart=true,threshold=120.0)),now).isEmpty())
        assertFalse(fall.copy(periodMinutes=30).complete)
        assertFalse(fall.copy(limitStart=true).complete)
        assertTrue(PredictiveRules.evaluate(reading,forecast(120.0),listOf(fall),now).isEmpty())
        val rise=fall.copy(kind=PredictiveKind.RISE)
        assertEquals(PredictiveKind.RISE,PredictiveRules.evaluate(reading,forecast(160.0,180.0),listOf(rise),now).single().kind)
    }
    @Test fun gapsAndNonFiniteModelOutputsAreNotInventedIntoRapidChanges() {
        val rule=PredictiveRule(PredictiveKind.FALL,windowMinutes=30,change=30.0,periodMinutes=10)
        val sparse=Prediction("chosen",listOf(PredictedPoint(now+1_800_000,60.0)))
        assertTrue(PredictiveRules.evaluate(reading,sparse,listOf(rule),now).isEmpty())
        assertTrue(PredictiveRules.evaluate(reading,forecast(Double.NaN,Double.POSITIVE_INFINITY),listOf(rule),now).isEmpty())
    }
}
