package glucowatch.core.link

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LinkBackoffTest {
    @Test fun noFailureKeepsTheNormalSchedule() = assertNull(LinkBackoff.delayMs(0))

    @Test fun waitsGrowThenStayAtFifteenMinutes() {
        assertEquals(listOf(1L, 2L, 5L, 15L, 15L, 15L), (1..6).map { LinkBackoff.delayMs(it)!! / 60_000L })
    }

    private val now = 1_800_000_000_000L

    @Test fun aReconnectEndsTheWaitAfterFailures() {
        assertEquals(true, LinkBackoff.askOnReconnect(4, now - 60_000, 0, now))
        assertEquals(false, LinkBackoff.askOnReconnect(0, now - 60_000, 0, now), "nothing failed: the normal schedule stands")
    }

    @Test fun theWatchsOwnTryIsNoReconnect() {
        assertEquals(false, LinkBackoff.askOnReconnect(2, Long.MAX_VALUE, 0, now), "a try is running")
        assertEquals(false, LinkBackoff.askOnReconnect(2, now - 1_000, 0, now), "it ended a second ago")
    }

    /** The phone's app is off, its Bluetooth on: each try connects, fails, and Android reports the connection. */
    @Test fun aPhoneThatConnectsWithoutAnsweringIsNotAskedMoreOften() {
        var tries = 0; var used = 0L; var at = now; var failures = 4
        while (at < now + 3 * 3_600_000L) {
            tries++; failures++; val ended = at + 10_000
            if (LinkBackoff.askOnReconnect(failures, ended, used, ended + 500)) { used = ended + 500; at = used } else at += LinkBackoff.delayMs(failures)!!
        }
        assertEquals(12, tries, "four an hour, as before")
    }

    @Test fun aLinkThatComesAndGoesIsUsedAtMostEveryFiveMinutes() {
        var used = 0L
        val asks = (0 until 3600 step 20).count { s -> LinkBackoff.askOnReconnect(3, 0, used, now + s * 1000L).also { if (it) used = now + s * 1000L } }
        assertEquals(12, asks)
    }
}
