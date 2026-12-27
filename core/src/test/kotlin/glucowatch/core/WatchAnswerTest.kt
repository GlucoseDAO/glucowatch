package glucowatch.core

import glucowatch.core.link.WatchAnswer
import kotlin.test.*

class WatchAnswerTest {
    @Test fun aCurrentReadingIsSentAtOnceAndAnOldOneIsNot() {
        val now = 1_000_000_000L
        assertTrue(WatchAnswer.fromHeld(now - 20_000, now)); assertTrue(WatchAnswer.fromHeld(now - 240_000, now))
        assertFalse(WatchAnswer.fromHeld(now - 300_000, now)); assertFalse(WatchAnswer.fromHeld(null, now))
        assertFalse(WatchAnswer.fromHeld(now + 600_000, now))
    }
    @Test fun everyWaitEndsWellBeforeTheWatchGivesUp() {
        assertTrue(WatchAnswer.FETCH_UNTIL_MS < WatchAnswer.FORECAST_UNTIL_MS); assertTrue(WatchAnswer.FORECAST_UNTIL_MS <= 30_000)
    }
    @Test fun theLogSaysWhereTheTimeWent() {
        assertEquals("request read 1 s; answer ready 3 s; from held readings", WatchAnswer.steps(0, 1_200, 3_900, true, false, true))
        val slow = WatchAnswer.steps(0, 0, 25_000, false, false, false)
        assertEquals("request read 0 s; answer ready 25 s; the fetch was not done; the forecast was not done", slow)
        assertFalse(',' in slow)
    }
}
