package glucowatch.core.link

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhoneFallbackTest {
    private val now = 10 * 3_600_000L
    private val minutes = 60_000L

    @Test fun startsAfterFifteenMinutesWithoutThePhone() {
        assertFalse(PhoneFallback.active(true, "a", "a", now - 14 * minutes, now))
        assertTrue(PhoneFallback.active(true, "a", "a", now - 15 * minutes, now))
    }

    @Test fun neverWhenOffOrNeverSynced() {
        assertFalse(PhoneFallback.active(false, "a", "a", now - 60 * minutes, now))
        assertFalse(PhoneFallback.active(true, "a", "a", 0, now))
    }

    @Test fun neverForALoginOfAnotherAccount() {
        assertFalse(PhoneFallback.active(true, "a", "b", now - 60 * minutes, now))
        assertFalse(PhoneFallback.active(true, "", "", now - 60 * minutes, now))
    }

    @Test fun asksThePhoneOnlyAsOftenAsTheBackoffAllows() {
        assertTrue(PhoneFallback.askPhone(false, 4, now - minutes, now))
        assertFalse(PhoneFallback.askPhone(true, 4, now - 5 * minutes, now))
        assertTrue(PhoneFallback.askPhone(true, 4, now - 15 * minutes, now))
        assertTrue(PhoneFallback.askPhone(true, 0, now, now))
    }
}
