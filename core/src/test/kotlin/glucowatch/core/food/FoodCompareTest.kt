package glucowatch.core.food

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FoodCompareTest {
    private val dino = FoodSource("Food DINOv3")
    private val qwen = FoodSource.online("openrouter.ai", "qwen/qwen4-35b-a3b:free")
    private val kimi = FoodSource.online("openrouter.ai", "moonshotai/kimi")

    private fun three() = FoodComparison(listOf(
        FoodAnswer(dino, carbsG = 27.0, massG = 120.0, counted = true),
        FoodAnswer(qwen, carbsG = 30.0, fatG = 12.0, massG = 110.0, label = "Half a chocolate cake slice", counted = true),
        FoodAnswer(kimi, carbsG = 36.0, fatG = 20.0, label = "Cake", counted = true),
    ))

    /** The mockup's case: three answers, the third unticked. */
    @Test
    fun `the average is over the ticked answers only`() {
        val two = three().tick(2, false)
        assertEquals(28.5, assertNotNull(two.carbs), 1e-9)
        assertEquals("Average of 2", two.title)
        assertEquals(12.0, assertNotNull(two.fat), 1e-9, "fat comes from the one counted answer that gave it")
        assertEquals("Half a chocolate cake slice", two.label)
        assertEquals("Average of 2: Food DINOv3 27 g, qwen4-35b-a3b 30 g. Not counted: kimi 36 g.", two.words())
        assertEquals(31.0, assertNotNull(three().carbs), 1e-9)
    }

    @Test
    fun `nothing ticked gives no average and says so`() {
        val none = three().tick(0, false).tick(1, false).tick(2, false)
        assertNull(none.carbs)
        assertEquals("Tick at least one estimate", none.title)
        assertEquals("Only kimi", none.tick(2, true).title)
    }

    @Test
    fun `an answer without carbohydrates cannot be ticked`() {
        val failed = FoodComparison(listOf(FoodAnswer(dino, carbsG = 27.0, counted = true), FoodAnswer.failed(qwen, "openrouter.ai refused the key")))
        assertFalse(failed.tick(1, true).answers[1].counted)
        assertEquals("Only Food DINOv3: 27 g. Not counted: qwen4-35b-a3b no answer.", failed.words())
    }

    /** A model reads the whole photo; the person ate half of it and typed the weight, which no model is told. */
    @Test
    fun `each answer is scaled from the weight its model saw to the person's weight`() {
        val half = three().copy(ownMass = 60.0)
        assertTrue(half.scaled(half.answers[0]))
        assertTrue(half.scaled(half.answers[1]))
        assertFalse(half.scaled(half.answers[2]), "a model that gave no weight cannot be scaled")
        assertFalse(three().copy(ownMass = 118.0).scaled(half.answers[0]), "a weight within a twentieth of the model's is the same weight")
        assertEquals(13.5, assertNotNull(half.carbs(half.answers[0])), 1e-9)
        assertEquals((13.5 + 30.0 * 60 / 110 + 36.0) / 3, assertNotNull(half.carbs), 1e-9)
        assertEquals(60.0, half.mass)
        assertEquals(115.0, assertNotNull(three().mass), 1e-9, "with no weight typed, the models' own weights are averaged unscaled")
    }

    @Test
    fun `every raw answer comes back as it was kept`() {
        val kept = three().tick(2, false).copy(ownMass = 60.0, used = true)
        val withFailure = kept.copy(answers = kept.answers + FoodAnswer.failed(FoodSource.online("example.org", "x/y"), "example.org answered 500 (\"quoted\")"))
        assertEquals(withFailure, FoodComparison.decode(withFailure.encode()))
        assertNull(FoodComparison.decode(""))
        assertNull(FoodComparison.decode("not json"))
        assertNull(FoodComparison.decode("{\"answers\":[]}"))
    }

    @Test
    fun `a tick after Use average means the average is no longer the one used`() {
        assertFalse(three().copy(used = true).tick(2, false).used)
    }

    @Test
    fun `each model's line says what goes where before anything is sent`() {
        assertEquals("Food DINOv3 reads the first photo on this phone. Nothing is sent.", dino.route(2, words = true))
        assertEquals("Food DINOv3 reads the photo on this phone. Nothing is sent.", dino.route(1, words = false))
        assertEquals("kimi: the 2 photos and your note go to openrouter.ai.", kimi.route(2, words = true))
        assertEquals("kimi: the photo goes to openrouter.ai.", kimi.route(1, words = false))
        assertEquals("kimi: the photo and your note go to openrouter.ai.", kimi.route(1, words = true))
        assertEquals("kimi · online", kimi.title)
        assertEquals("Food DINOv3 · phone", dino.title)
    }

    @Test
    fun `an estimate becomes an answer with its foods as the label`() {
        val answer = FoodAnswer.of(qwen, FoodEstimate(listOf(FoodItem("cake", 110.0)), 110.0, 30.4, null, null, null, "unsure of the frosting"))
        assertEquals("cake 110 g", answer.label)
        assertTrue(answer.counted)
        val empty = FoodAnswer.of(qwen, FoodEstimate(emptyList(), null, null, null, null, null, "no food seen"))
        assertFalse(empty.counted)
        assertEquals("gave no carbohydrates", empty.failure)
        assertEquals("28.5 g", FoodComparison.grams(28.5))
        assertEquals("28 g", FoodComparison.grams(28.04))
    }

    /** gluco-astra, 2026-12-12: kept answers shown at 50 g, applied as 100 g, recomputed as 90 g after a weight change. */
    @Test
    fun `kept answers read at a new weight give one number from the raw answers`() {
        val kept = FoodComparison(listOf(
            FoodAnswer(dino, carbsG = 20.0, massG = 100.0, counted = true),
            FoodAnswer(qwen, carbsG = 80.0, massG = 200.0, counted = true),
        ), used = true)
        assertEquals(50.0, assertNotNull(kept.carbs), 1e-9)
        assertEquals(150.0, assertNotNull(kept.mass), 1e-9)
        // The weight the average itself gave, as the field shows it rounded: nothing changes, the average stays taken.
        assertEquals(kept, kept.at(150.0))
        assertEquals(kept, kept.at(150.4))
        assertEquals(kept, kept.at(null))
        val heavier = kept.at(300.0)
        assertFalse(heavier.used, "an average taken at another weight is not this meal's number")
        assertEquals(90.0, assertNotNull(heavier.carbs), 1e-9)
        assertEquals(300.0, assertNotNull(heavier.mass), 1e-9)
        assertEquals(heavier.copy(used = true), heavier.copy(used = true).at(300.0), "at its own weight a taken average stays taken")
        // The weight deleted again: back to the raw answers.
        assertEquals(50.0, assertNotNull(heavier.at(null).carbs), 1e-9)
    }

    @Test
    fun `an answer is scaled exactly, and marked as scaled only past a twentieth`() {
        val near = FoodComparison(listOf(FoodAnswer(dino, carbsG = 20.0, massG = 100.0, counted = true)), ownMass = 96.0)
        assertEquals(19.2, assertNotNull(near.carbs), 1e-9, "as MealAmounts.estimate scales a single estimate")
        assertFalse(near.scaled(near.answers[0]))
        assertTrue(near.copy(ownMass = 90.0).scaled(near.answers[0]))
    }
}
