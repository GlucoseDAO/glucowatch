package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LoggedCarbsTest {
    private val min = 60_000L
    private val now = 1_000 * min

    @Test
    fun `a meal just logged is all on board`() =
        assertEquals(70.0, LoggedCarbs.onBoard(listOf(Treatment(now, carbs = 70.0)), now))

    @Test
    fun `half is left at half the absorption time and nothing after it`() {
        assertEquals(35.0, LoggedCarbs.onBoard(listOf(Treatment(now - 90 * min, carbs = 70.0)), now))
        assertEquals(0.0, LoggedCarbs.onBoard(listOf(Treatment(now - 200 * min, carbs = 70.0)), now))
    }

    @Test
    fun `meals add up`() =
        assertEquals(70.0 + 15.0, LoggedCarbs.onBoard(listOf(Treatment(now - 90 * min, carbs = 30.0), Treatment(now, carbs = 70.0)), now))

    @Test
    fun `nothing logged for half a day shows nothing, not zero`() {
        assertNull(LoggedCarbs.onBoard(emptyList(), now))
        assertNull(LoggedCarbs.onBoard(listOf(Treatment(now - 13 * 60 * min, carbs = 70.0)), now))
        assertNull(LoggedCarbs.onBoard(listOf(Treatment(now - 10 * min, insulin = 2.0)), now))
    }

    @Test
    fun `a meal timed in the future is not counted yet`() =
        assertNull(LoggedCarbs.onBoard(listOf(Treatment(now + 5 * min, carbs = 70.0)), now))
}
