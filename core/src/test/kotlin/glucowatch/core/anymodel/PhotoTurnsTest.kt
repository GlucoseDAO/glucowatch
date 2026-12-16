package glucowatch.core.anymodel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoTurnsTest {
    @Test fun `a switch before the preview makes the first opening stale`() {
        val turns = PhotoTurns()
        val rear = turns.open()
        assertTrue(turns.canSwitch)
        turns.close()
        val front = turns.open()
        assertFalse(turns.ready(rear), "the late rear camera is only closed")
        assertFalse(turns.current(rear), "a late rear error is ignored")
        assertTrue(turns.ready(front))
        assertTrue(turns.canTake)
    }

    @Test fun `a pause during an opening leaves nothing to take with`() {
        val turns = PhotoTurns()
        val opening = turns.open()
        turns.close()
        assertFalse(turns.ready(opening))
        assertEquals(PhotoTurns.State.CLOSED, turns.state)
        assertNull(turns.take())
    }

    @Test fun `a lost camera takes the shutter away`() {
        val turns = PhotoTurns()
        val opening = turns.open(); turns.ready(opening)
        turns.close() // disconnected
        assertFalse(turns.canTake)
        assertNull(turns.take())
    }

    @Test fun `a shot without a picture hands the shutter back once`() {
        val turns = PhotoTurns()
        val opening = turns.open(); turns.ready(opening)
        val shot = turns.take()!!
        assertFalse(turns.canSwitch)
        assertNull(turns.take(), "one shot at a time")
        assertTrue(turns.missed(opening, shot))
        assertFalse(turns.missed(opening, shot), "the failure and the timeout do not both count")
        assertTrue(turns.canTake && turns.canSwitch)
        val again = turns.take()!!
        assertFalse(turns.arrived(opening, shot), "the first shot's late picture is not this one")
        assertTrue(turns.arrived(opening, again))
        assertFalse(turns.missed(opening, again), "a timeout after the picture changes nothing")
        assertFalse(turns.canSwitch, "no switch while the picture is saved")
        assertTrue(turns.saved(opening))
    }

    @Test fun `a picture of a retired opening is never returned`() {
        val turns = PhotoTurns()
        val first = turns.open(); turns.ready(first)
        val a = turns.take()!!
        // A times out: the screen retires the opening and opens again for the retry.
        assertTrue(turns.missed(first, a)); turns.close()
        val second = turns.open(); turns.ready(second)
        val b = turns.take()!!
        assertFalse(turns.arrived(first, b), "A's late picture comes through the old reader")
        assertTrue(turns.arrived(second, b))
    }

    @Test fun `a cancel during the save discards the picture`() {
        val turns = PhotoTurns()
        val opening = turns.open(); turns.ready(opening)
        assertTrue(turns.arrived(opening, turns.take()!!))
        turns.close()
        assertFalse(turns.saved(opening))
    }
}
