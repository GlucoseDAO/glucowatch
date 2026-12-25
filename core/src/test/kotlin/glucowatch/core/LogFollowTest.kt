package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LogFollowTest {
    private val h = 3_600_000L
    /** Lunch 13:00, its bolus 12:55, breakfast 5:00, yesterday's dinner. */
    private val times = listOf(13 * h, 13 * h - 300_000, 5 * h, -5 * h)

    @Test
    fun `following now shows the latest entry, even one older than the chart`() {
        assertEquals(0, LogFollow.top(times, 9 * h..15 * h, live = true))
        assertEquals(0, LogFollow.top(times, 40 * h..46 * h, live = true))
        assertNull(LogFollow.top(emptyList(), 9 * h..15 * h, live = true))
    }

    @Test
    fun `the chart moved back shows the newest entry of its hours`() {
        assertEquals(2, LogFollow.top(times, 2 * h..8 * h, live = false))
        assertEquals(1, LogFollow.top(times, 7 * h..13 * h - 1, live = false))
        assertEquals(3, LogFollow.top(times, -8 * h..2 * h, live = false))
    }

    @Test
    fun `hours with nothing logged show nothing, not the nearest entry`() {
        assertNull(LogFollow.top(times, 6 * h..12 * h, live = false))
        assertNull(LogFollow.top(times, -20 * h..-14 * h, live = false))
    }
}
