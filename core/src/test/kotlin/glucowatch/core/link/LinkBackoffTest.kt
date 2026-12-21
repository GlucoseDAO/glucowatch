package glucowatch.core.link

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LinkBackoffTest {
    @Test fun noFailureKeepsTheNormalSchedule() = assertNull(LinkBackoff.delayMs(0))

    @Test fun waitsGrowThenStayAtFifteenMinutes() {
        assertEquals(listOf(1L, 2L, 5L, 15L, 15L, 15L), (1..6).map { LinkBackoff.delayMs(it)!! / 60_000L })
    }
}
