package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals

class LockScreenTextTest {
    private val at = 1_000_000_000_000L
    private val reading = GlucoseReading(at, 130, Trend.FortyFiveUp)

    @Test fun titleHasValueUnitAndArrow() {
        assertEquals("7.2 mmol/L ↗", LockScreenText.title(reading, GlucoseUnit.MMOL))
        assertEquals("130 mg/dL ↗", LockScreenText.title(reading, GlucoseUnit.MGDL))
        assertEquals("130 mg/dL", LockScreenText.title(reading.copy(trend = Trend.None), GlucoseUnit.MGDL))
    }

    @Test fun freshReadingShowsTheForecast() {
        val point = PredictedPoint(at + 30 * 60_000L, 146.0)
        assertEquals("In 30 min: 8.1", LockScreenText.text(reading, point, GlucoseUnit.MMOL, at + 3 * 60_000L))
        assertEquals("", LockScreenText.text(reading, null, GlucoseUnit.MMOL, at + 3 * 60_000L))
    }

    @Test fun staleReadingSaysHowOld() {
        val point = PredictedPoint(at + 30 * 60_000L, 146.0)
        assertEquals("No new reading for 16 min", LockScreenText.text(reading, point, GlucoseUnit.MMOL, at + 16 * 60_000L))
    }
}
