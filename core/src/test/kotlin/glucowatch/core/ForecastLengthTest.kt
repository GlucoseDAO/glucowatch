package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals

class ForecastLengthTest {
    @Test fun `with no choice a model runs to its full length and a trend line to thirty minutes`() {
        assertEquals(600, ForecastLength.minutes(ForecastLength.MODEL, 600))
        assertEquals(30, ForecastLength.minutes(ForecastLength.MODEL, null))
    }

    @Test fun `one hour can be chosen under a ten-hour model`() {
        assertEquals(60, ForecastLength.minutes(60, 600))
        assertEquals(240, ForecastLength.minutes(240, 600))
    }

    @Test fun `a model is never asked for more than it supports`() {
        assertEquals(120, ForecastLength.minutes(240, 120))
        assertEquals(45, ForecastLength.minutes(60, 45))
    }

    @Test fun `the chosen length outlives a switch to a shorter model and back`() {
        val chosen = 240
        assertEquals(120, ForecastLength.minutes(chosen, 120))
        assertEquals(240, ForecastLength.minutes(chosen, 600))
        assertEquals(120, ForecastLength.minutes(chosen, null))
        assertEquals(240, ForecastLength.minutes(chosen, 600))
    }

    @Test fun `a trend line follows the choice up to two hours`() {
        assertEquals(60, ForecastLength.minutes(60, null))
        assertEquals(120, ForecastLength.minutes(240, null))
    }

    @Test fun `a stored value below zero reads as no choice`() {
        assertEquals(600, ForecastLength.minutes(-5, 600))
        assertEquals(30, ForecastLength.minutes(-5, null))
    }

    @Test fun `every choice has a plain label`() {
        assertEquals(listOf("As far as the model goes", "30 min", "1 h", "2 h", "4 h"), ForecastLength.choices.map(ForecastLength::label))
        assertEquals("1 h 30 min", ForecastLength.label(90))
    }
}
