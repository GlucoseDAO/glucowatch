package glucowatch.core.food

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MealTimeTest {
    private val ten = 1_798_534_800_000L

    @Test fun twoEntriesOfOneMinuteStayTwo() {
        assertEquals(ten, MealTime.free(ten, emptyList()))
        assertEquals(ten, MealTime.free(ten, listOf(ten + 1, ten - 1)))
        assertEquals(ten + 2, MealTime.free(ten, listOf(ten, ten + 1)))
    }

    @Test fun aMealIsNeverInTheFuture() {
        val minute = ten + 3 * 3_600_000L; val now = minute + 20_000L
        assertTrue(MealTime.possible(ten, now)); assertTrue(MealTime.possible(minute, now)); assertTrue(MealTime.possible(now, now))
        assertFalse(MealTime.possible(minute + 60_000L, now), "the very next minute"); assertFalse(MealTime.possible(0, now))
    }
}
