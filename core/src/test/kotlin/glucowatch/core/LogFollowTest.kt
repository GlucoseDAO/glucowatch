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
    fun `the list scrolled by hand takes the chart to its top row, sliding to the next older one`() {
        assertNull(LogFollow.scrolledTo(times, 0, 0f))
        assertNull(LogFollow.scrolledTo(emptyList(), 2, 0.5f))
        assertEquals(13 * h - 150_000, LogFollow.scrolledTo(times, 0, 0.5f))
        assertEquals(5 * h, LogFollow.scrolledTo(times, 2, 0f))
        assertEquals(0L, LogFollow.scrolledTo(times, 2, 0.5f))
        assertEquals(-5 * h, LogFollow.scrolledTo(times, 3, 0.7f))
        assertEquals(-5 * h, LogFollow.scrolledTo(times, 9, 0f))
    }

    @Test
    fun `hours with nothing logged show nothing, not the nearest entry`() {
        assertNull(LogFollow.top(times, 6 * h..12 * h, live = false))
        assertNull(LogFollow.top(times, -20 * h..-14 * h, live = false))
    }

    @Test
    fun `a refresh keeps the entry the person scrolled to`() {
        assertEquals(3, LogFollow.kept(times, listOf(14 * h) + times, 2), "a new entry above moves the rest one down")
        assertEquals(0, LogFollow.kept(times, listOf(14 * h) + times, 0), "at the top the new entry shows")
        assertEquals(2, LogFollow.kept(times, times.filter { it != 5 * h }, 2), "a removed one gives its place to the next older")
        assertEquals(1, LogFollow.kept(times, times.take(2), 3), "and the last stands in when nothing older is left")
        val pair = listOf(6 * h, 5 * h, 5 * h, h)
        assertEquals(3, LogFollow.kept(pair, listOf(7 * h) + pair, 2), "the second of two at one time stays the second")
        assertEquals(0, LogFollow.kept(emptyList(), times, 0))
    }

    @Test
    fun `an entry logged here and reported by the source is one, and automatic boluses are left out`() {
        val lunch = Treatment(13 * h, insulin = 4.5, carbs = 45.0)
        val logged = listOf(Treatment(13 * h + 5 * 60_000, carbs = 45.0))
        assertEquals(listOf(lunch.copy(carbs = 0.0)), LogFollow.reported(listOf(lunch), logged), "its bolus is only in the pump")
        assertEquals(emptyList(), LogFollow.reported(listOf(lunch), logged + Treatment(13 * h, insulin = 4.5)))
        assertEquals(listOf(lunch), LogFollow.reported(listOf(lunch), listOf(Treatment(13 * h, carbs = 12.0))), "another amount is another meal")
        assertEquals(listOf(lunch), LogFollow.reported(listOf(lunch), listOf(Treatment(12 * h, carbs = 45.0))))
        val twice = listOf(Treatment(12 * h, insulin = 2.0), Treatment(12 * h + 12 * 60_000, insulin = 2.0))
        assertEquals(twice.drop(1), LogFollow.reported(twice, listOf(Treatment(12 * h + 60_000, insulin = 2.0))), "one logged dose hides one, not both")
        assertEquals(twice.take(1), LogFollow.reported(twice, listOf(Treatment(12 * h + 11 * 60_000, insulin = 2.0))), "and it is the nearest")
        val small = listOf(Treatment(h, insulin = 0.2))
        assertEquals(small, LogFollow.reported(small, listOf(Treatment(h, insulin = 0.1))))
        assertEquals(emptyList(), LogFollow.reported(listOf(Treatment(h, insulin = 0.3, automatic = true),
            Treatment(h, insulin = 0.05, insulinKind = InsulinKind.BASAL)), emptyList()))
    }
}
