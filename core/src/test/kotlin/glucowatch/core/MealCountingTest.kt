package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals

class MealCountingTest {
    private val min = 60_000L
    private val both = MealProfile(InsulinSetup.PUMP, MealSource.PUMP, setOf(MealSource.PHONE_PHOTO, MealSource.PHONE_MANUAL), CountingRule.LARGER)
    private val photo = MealEntry("p1", MealSource.PHONE_PHOTO, 0, 37.0)
    private val pump = MealEntry("c1", MealSource.PUMP, 4 * min, 70.0)

    @Test
    fun `a photo estimate and the pump's entry for the same meal count once, at the larger amount`() {
        val meals = MealCounting.count(listOf(photo, pump), both)
        assertEquals(listOf(70.0), meals.map { it.carbs })
        assertEquals(listOf(photo, pump), meals.single().entries)
        assertEquals("Counted · Larger amount", meals.single().why)
    }

    @Test
    fun `prefer my main log takes the main log's amount even when it is smaller`() {
        val phoneFirst = both.copy(main = MealSource.PHONE_PHOTO, also = setOf(MealSource.PUMP), rule = CountingRule.MAIN_LOG)
        assertEquals(listOf(37.0), MealCounting.count(listOf(photo, pump), phoneFirst).map { it.carbs })
    }

    @Test
    fun `a snack logged on the phone beside a meal stays a meal of its own`() {
        val snack = MealEntry("p2", MealSource.PHONE_MANUAL, 6 * min, 20.0)
        assertEquals(listOf(70.0, 20.0), MealCounting.count(listOf(photo, pump, snack), both).map { it.carbs })
    }

    @Test
    fun `entries the person called separate are two meals`() {
        val meals = MealCounting.count(listOf(photo, pump), both, separate = setOf(setOf("p1", "c1")))
        assertEquals(listOf(37.0, 70.0), meals.map { it.carbs })
    }

    @Test
    fun `entries more than a quarter of an hour apart are two meals`() =
        assertEquals(2, MealCounting.count(listOf(photo, pump.copy(timeMillis = 16 * min)), both).size)

    @Test
    fun `a source the profile leaves out is not read`() {
        val phoneOnly = MealProfile()
        assertEquals(listOf(37.0), MealCounting.count(listOf(photo, pump), phoneOnly).map { it.carbs })
    }

    @Test
    fun `carbs on board come from the counted meals`() =
        assertEquals(70.0, MealCounting.onBoard(MealCounting.count(listOf(photo, pump), both), 0))
}
