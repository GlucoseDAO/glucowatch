package glucowatch.core.trial

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrialJoinTest {
    private val claims = mutableListOf<String>()
    private val agreements = mutableListOf<Pair<String, Long>>()

    /** [left]: this phone left the trial before, by Leave or by Withdraw and its OK; both forget the trial the same way. */
    private fun enter(left: Boolean, again: Boolean, invited: String?, consent: Boolean = true,
        claim: (String) -> Boolean = { true }, agree: (String, Long) -> Unit = { _, _ -> }) =
        TrialJoin.enter(left, again, invited, consent, 1_000L, { "fresh001" }, { claims += it; claim(it) }, { p, t -> agreements += p to t; agree(p, t) })

    @Test fun `a group invitation to a trial left before is refused before anything is recorded`() {
        val outcome = assertIs<TrialJoin.Refused>(enter(left = true, again = false, invited = null))
        assertTrue(outcome.leftBefore); assertEquals(TrialJoin.LEFT_BEFORE, outcome.message)
        assertTrue(claims.isEmpty() && agreements.isEmpty())
    }

    @Test fun `an individual invitation to a trial left before is refused before the claim and the consent`() {
        val outcome = assertIs<TrialJoin.Refused>(enter(left = true, again = false, invited = "abcd0001"))
        assertTrue(outcome.leftBefore)
        assertTrue(claims.isEmpty() && agreements.isEmpty())
    }

    @Test fun `joining a left trial again by a group invitation takes a new person id`() {
        val outcome = assertIs<TrialJoin.Joined>(enter(left = true, again = true, invited = null))
        assertEquals("fresh001", outcome.person); assertTrue(outcome.again); assertEquals(1_000L, outcome.agreedMs)
        assertTrue(claims.isEmpty()); assertEquals(listOf("fresh001" to 1_000L), agreements)
    }

    @Test fun `joining a left trial again by an individual invitation claims it first, then records a new agreement`() {
        val outcome = assertIs<TrialJoin.Joined>(enter(left = true, again = true, invited = "abcd0001"))
        assertEquals("abcd0001", outcome.person); assertTrue(outcome.again)
        assertEquals(listOf("abcd0001"), claims); assertEquals(listOf("abcd0001" to 1_000L), agreements)
    }

    @Test fun `a trial never left joins at the first tap, by either kind of invitation`() {
        val group = assertIs<TrialJoin.Joined>(enter(left = false, again = false, invited = null))
        assertFalse(group.again); assertEquals("fresh001", group.person)
        val single = assertIs<TrialJoin.Joined>(enter(left = false, again = false, invited = "abcd0001", consent = false))
        assertEquals("abcd0001", single.person); assertNull(single.agreedMs)
    }

    @Test fun `an invitation in use elsewhere writes no consent`() {
        val outcome = assertIs<TrialJoin.Refused>(enter(left = false, again = false, invited = "abcd0001", claim = { false }))
        assertFalse(outcome.leftBefore); assertTrue(agreements.isEmpty())
    }

    @Test fun `a claim or an agreement the server did not take is a refusal with its reason`() {
        val claim = assertIs<TrialJoin.Refused>(enter(left = false, again = false, invited = "abcd0001", claim = { error("no route") }))
        assertEquals("no route", claim.message)
        val agree = assertIs<TrialJoin.Refused>(enter(left = false, again = false, invited = null, agree = { _, _ -> error("HTTP 500") }))
        assertTrue("HTTP 500" in agree.message && "you have not joined" in agree.message)
    }

    @Test fun `a copy read before the phone left is not of the present time, one saved after is`() {
        assertTrue(TrialJoin.presentTime(rev = 3, leftAt = 0))
        assertFalse(TrialJoin.presentTime(rev = 3, leftAt = 4))
        assertFalse(TrialJoin.presentTime(rev = 4, leftAt = 4))
        assertTrue(TrialJoin.presentTime(rev = 5, leftAt = 4))
    }
}
