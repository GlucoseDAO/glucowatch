package glucowatch.core.food

import glucowatch.core.food.MealAmounts.Nutrient.CARBS
import glucowatch.core.food.MealAmounts.Nutrient.FAT
import glucowatch.core.food.MealAmounts.Nutrient.KCAL
import glucowatch.core.food.MealAmounts.Nutrient.PROTEIN
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MealAmountsTest {
    private fun MealAmounts.near(nutrient: MealAmounts.Nutrient, expected: Double) =
        assertEquals(expected, assertNotNull(total(nutrient), "$nutrient has no total"), 1e-9, "$nutrient")

    /** Typing a weight digit by digit, as the field reports it. */
    private fun MealAmounts.typeWeight(text: String) {
        typeMass(null)
        for (end in 1..text.length) typeMass(text.take(end).toDouble())
        settle()
    }

    /** gluco-astra's case: 150 g typed, 300 g with 18 g fat estimated, then estimated again with the fat left out. */
    @Test
    fun `a total an estimate leaves out is not scaled a second time`() {
        val meal = MealAmounts()
        meal.typeWeight("150")
        assertEquals(true, meal.estimate(300.0, 60.0, 18.0, null, null, own = 150.0))
        meal.near(CARBS, 30.0); meal.near(FAT, 9.0)
        meal.estimate(300.0, 64.0, null, null, null, own = 150.0)
        meal.near(CARBS, 32.0); meal.near(FAT, 9.0)
        // A nutrient typed by hand and left out by the model stays too.
        meal.typeTotal(PROTEIN, 7.0)
        meal.estimate(300.0, 60.0, null, null, null, own = 150.0)
        meal.near(PROTEIN, 7.0); meal.near(FAT, 9.0)
        assertEquals(150.0, meal.mass)
        // A later weight still carries every total.
        meal.typeMass(300.0)
        meal.near(CARBS, 60.0); meal.near(FAT, 18.0); meal.near(PROTEIN, 14.0)
    }

    @Test
    fun `an estimate with no typed weight takes the model's weight and scales nothing`() {
        val meal = MealAmounts()
        assertEquals(false, meal.estimate(300.0, 60.0, 18.0, null, null, own = null))
        meal.near(CARBS, 60.0)
        assertEquals(300.0, meal.mass)
        meal.estimate(250.0, 50.0, null, null, null, own = null)
        meal.near(FAT, 18.0)
        assertEquals(250.0, meal.mass)
        assertEquals(false, meal.estimate(null, 40.0, null, null, null, own = 150.0), "no weight seen: nothing to scale from")
        meal.near(CARBS, 40.0)
    }

    /** The case of issue #40: a juice bottle with no label on the photo. */
    @Test
    fun `a typed total is scaled by a later weight like an estimated one`() {
        val meal = MealAmounts()
        meal.set(mass = 500.0, carbs = 110.0, fat = 2.0, protein = 4.0, kcal = 480.0)
        meal.typeWeight("1000")
        meal.near(CARBS, 220.0); meal.near(FAT, 4.0); meal.near(PROTEIN, 8.0); meal.near(KCAL, 960.0)
        // The label says half of that.
        meal.typeTotal(CARBS, 110.0)
        // A third of the bottle is drunk.
        meal.typeWeight("333")
        meal.near(CARBS, 110.0 * 333 / 1000)
        meal.near(FAT, 4.0 * 333 / 1000)
        meal.near(KCAL, 960.0 * 333 / 1000)
    }

    @Test
    fun `a weight typed digit by digit ends where one step would`() {
        val meal = MealAmounts()
        meal.set(300.0, 60.0, null, null, null)
        meal.typeWeight("150")
        meal.near(CARBS, 30.0)
        assertNull(meal.total(FAT))
    }

    @Test
    fun `an empty or zero weight is no weight and the next weight still scales`() {
        val meal = MealAmounts()
        meal.set(200.0, 40.0, 10.0, null, null)
        meal.typeMass(null)
        meal.near(CARBS, 40.0)
        assertNull(meal.mass)
        assertEquals(20.0, meal.per100(CARBS)!!, 1e-9)
        meal.typeMass(0.0)
        meal.near(CARBS, 40.0)
        assertNull(meal.mass)
        meal.typeMass(100.0)
        meal.near(CARBS, 20.0); meal.near(FAT, 5.0)
    }

    /** gluco-astra on 7234c8f: 500 g and 55 g, the weight backspaced through 50 and 5 to nothing, saved 0.6 g. */
    @Test
    fun `a weight deleted digit by digit leaves the totals of the last whole weight`() {
        val meal = MealAmounts()
        meal.set(500.0, 55.0, 5.0, null, 300.0)
        meal.typeMass(50.0); meal.near(CARBS, 5.5)
        meal.typeMass(5.0); meal.near(CARBS, 0.55)
        meal.typeMass(null)
        meal.near(CARBS, 55.0); meal.near(FAT, 5.0); meal.near(KCAL, 300.0)
        meal.settle()
        meal.near(CARBS, 55.0)
        assertNull(meal.mass)
        // The same through a zero, and after a weight that was left whole in between.
        meal.typeWeight("250")
        meal.near(CARBS, 27.5)
        meal.typeMass(25.0); meal.typeMass(2.0); meal.typeMass(0.0)
        meal.near(CARBS, 27.5); meal.near(KCAL, 150.0)
        assertNull(meal.mass)
        // A weight typed after the field was emptied scales from the amounts per gram, as before.
        meal.typeMass(1.0); meal.typeMass(10.0); meal.typeMass(100.0)
        meal.near(CARBS, 11.0)
    }

    @Test
    fun `a value per 100 g keeps its precision through a save and a correction`() {
        val meal = MealAmounts()
        meal.typeWeight("100")
        meal.typePer100(CARBS, 10.8)
        meal.near(CARBS, 10.8)
        // Saved as the kept total, opened again for a correction.
        val again = MealAmounts()
        again.set(meal.mass, meal.total(CARBS), null, null, null)
        again.typeWeight("1000")
        again.near(CARBS, 108.0)
    }

    @Test
    fun `a total typed with no weight waits for the first whole weight`() {
        val meal = MealAmounts()
        meal.typeTotal(CARBS, 45.0)
        assertNull(meal.per100(CARBS))
        // "3", "30", "300" must not scale the 45 a hundredfold.
        meal.typeWeight("300")
        meal.near(CARBS, 45.0)
        assertEquals(15.0, meal.per100(CARBS)!!, 1e-9)
        meal.typeWeight("100")
        meal.near(CARBS, 15.0)
    }

    @Test
    fun `per 100 g gives the total and the total gives per 100 g`() {
        val meal = MealAmounts()
        meal.set(250.0, 50.0, null, null, null)
        assertEquals(20.0, meal.per100(CARBS)!!, 1e-9)
        meal.typePer100(CARBS, 10.6)
        meal.near(CARBS, 26.5)
        meal.typeTotal(CARBS, 30.0)
        assertEquals(12.0, meal.per100(CARBS)!!, 1e-9)
        meal.typePer100(FAT, 0.4)
        meal.near(FAT, 1.0)
        meal.near(CARBS, 30.0)
    }

    @Test
    fun `per 100 g typed before the weight follows the weight when it comes`() {
        val meal = MealAmounts()
        meal.typePer100(CARBS, 11.0)
        assertNull(meal.total(CARBS))
        assertEquals(11.0, meal.per100(CARBS)!!, 1e-9)
        meal.typeWeight("330")
        meal.near(CARBS, 36.3)
        meal.typeWeight("110")
        meal.near(CARBS, 12.1)
        assertEquals(11.0, meal.per100(CARBS)!!, 1e-9)
    }

    @Test
    fun `per 100 g of one nutrient leaves a waiting total of another untied until the weight is whole`() {
        val meal = MealAmounts()
        meal.typeTotal(FAT, 9.0)
        meal.typePer100(CARBS, 10.0)
        meal.typeWeight("200")
        meal.near(CARBS, 20.0)
        meal.near(FAT, 9.0)
        meal.typeWeight("100")
        meal.near(FAT, 4.5)
    }

    @Test
    fun `a cleared field forgets the nutrient and a cleared per 100 g keeps the total`() {
        val meal = MealAmounts()
        meal.set(100.0, 20.0, 5.0, 3.0, 150.0)
        meal.typeTotal(FAT, null)
        assertNull(meal.total(FAT)); assertNull(meal.per100(FAT))
        meal.typeWeight("200")
        assertNull(meal.total(FAT))
        meal.typePer100(CARBS, null)
        meal.near(CARBS, 40.0)
        assertEquals(20.0, meal.per100(CARBS)!!, 1e-9)
    }

    @Test
    fun `a new estimate ties every total to its own weight`() {
        val meal = MealAmounts()
        meal.set(400.0, 80.0, null, null, null)
        meal.typePer100(CARBS, 5.0)
        meal.near(CARBS, 20.0)
        // Estimate again: the new reading replaces the typed ratio.
        meal.set(300.0, 60.0, 9.0, null, 330.0)
        assertEquals(20.0, meal.per100(CARBS)!!, 1e-9)
        meal.typeWeight("150")
        meal.near(CARBS, 30.0); meal.near(FAT, 4.5); meal.near(KCAL, 165.0)
        // An estimate with no weight keeps the weight in the field.
        meal.set(null, 45.0, null, null, null)
        assertEquals(150.0, meal.mass)
        assertEquals(30.0, meal.per100(CARBS)!!, 1e-9)
    }

    @Test
    fun `numbers that are no amounts are not taken`() {
        val meal = MealAmounts()
        meal.set(Double.NaN, -1.0, Double.POSITIVE_INFINITY, 3.0, null)
        assertNull(meal.mass); assertNull(meal.total(CARBS)); assertNull(meal.total(FAT))
        meal.near(PROTEIN, 3.0)
        meal.typeTotal(CARBS, -5.0)
        assertNull(meal.total(CARBS))
        meal.typePer100(CARBS, Double.NaN)
        assertNull(meal.per100(CARBS))
    }

    /** gluco-astra's case on #40: 12 g per 100 g, a first weight of 300 g, then backspace to nothing in the same field. */
    @Test
    fun `a first weight deleted before it was whole takes the label's total with it`() {
        val meal = MealAmounts()
        meal.typeTotal(FAT, 4.0)
        meal.typePer100(CARBS, 12.0)
        for (text in listOf("3", "30", "300")) meal.typeMass(text.toDouble())
        meal.near(CARBS, 36.0)
        meal.typeMass(30.0); meal.typeMass(3.0); meal.typeMass(null)
        assertNull(meal.total(CARBS))
        assertEquals(12.0, meal.per100(CARBS)!!, 1e-9)
        // A total typed by itself stays.
        meal.near(FAT, 4.0)
        // The next weight gives the label's total again.
        meal.typeWeight("200")
        meal.near(CARBS, 24.0)
    }
}
