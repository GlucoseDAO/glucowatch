package glucowatch.core

import kotlin.test.*

class ForecastStartTest {
    private val phone = "phone"

    @Test fun aNewPhoneStartsOnKoopmanAndAPickIsKept() {
        assertEquals("koopman", ForecastStart.onPhone(null, true))
        assertEquals("koopman", ForecastStart.onPhone("linear", true), "saved by the app, never picked")
        assertEquals("linear", ForecastStart.onPhone("linear", false), "picked")
        for (automatic in listOf(true, false)) { assertEquals("onnx", ForecastStart.onPhone("onnx", automatic)); assertEquals("koopman", ForecastStart.onPhone("koopman", automatic)) }
    }

    private fun watch(marked: Boolean?, saved: String?, enabled: Boolean, phoneIsSource: Boolean) =
        ForecastStart.onWatch(saved, ForecastStart.picked(marked, saved, enabled), phoneIsSource, phone)

    @Test fun aNewWatchFollowsItsSource() {
        assertEquals(phone, watch(null, null, false, true)); assertEquals("koopman", watch(null, null, false, false))
        // Saved by the app, not picked: it follows when the source changes.
        assertEquals("koopman", watch(false, phone, true, false)); assertEquals(phone, watch(false, "koopman", true, true))
    }

    @Test fun anUpdatedWatchLeavesLinearOnlyWhenItWasNeverShown() {
        assertEquals("koopman", watch(null, "linear", false, false)); assertEquals(phone, watch(null, "linear", false, true))
        assertEquals("linear", watch(null, "linear", true, false)); assertEquals("linear", watch(null, "linear", true, true))
        for (saved in listOf("koopman", "loop", phone)) assertEquals(saved, watch(null, saved, false, true), saved)
    }

    @Test fun aPickSurvivesTurningTheForecastOffAndAnotherSource() {
        for (enabled in listOf(true, false)) for (source in listOf(true, false)) assertEquals("linear", watch(true, "linear", enabled, source))
    }

    @Test fun anUnknownForecastIsNotDrawnAsALine() {
        assertEquals("koopman", Predictors.byId("gone").id); assertEquals("linear", Predictors.byId("linear").id)
        assertNotNull(ForecastStart.needs("koopman")); assertNull(ForecastStart.needs("linear")); assertNull(ForecastStart.needs(phone))
    }
}
