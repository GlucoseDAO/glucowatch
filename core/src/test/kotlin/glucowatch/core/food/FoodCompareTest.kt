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
        // The weight in the field is the average's own, not the person's: the dialog passes none, and nothing changes.
        assertFalse(kept.ownWeight(150.0))
        assertFalse(kept.ownWeight(150.4), "as the field shows it rounded")
        assertEquals(kept, kept.at(null))
        val heavier = kept.at(300.0)
        assertFalse(heavier.used, "an average taken at another weight is not this meal's number")
        assertEquals(90.0, assertNotNull(heavier.carbs), 1e-9)
        assertEquals(300.0, assertNotNull(heavier.mass), 1e-9)
        assertEquals(heavier.copy(used = true), heavier.copy(used = true).at(300.0), "at its own weight a taken average stays taken")
        // The weight deleted again: back to the raw answers.
        assertEquals(50.0, assertNotNull(heavier.at(null).carbs), 1e-9)
    }

    /**
     * gluco-astra, 2026-12-12: saved as 50 g at 150 g with no weight typed, reopened, the second answer unticked:
     * 20 g on screen, Use entered 30 g, the kept answer said 20 g. The saved weight was taken for the person's.
     */
    @Test
    fun `a reopened average with an answer unticked is one number on screen, in the meal and in what is kept`() {
        val saved = FoodComparison(listOf(
            FoodAnswer(dino, carbsG = 20.0, massG = 100.0, counted = true),
            FoodAnswer(qwen, carbsG = 80.0, massG = 200.0, counted = true),
        ), used = true)
        val savedMass = assertNotNull(saved.mass)
        assertEquals(150.0, savedMass, 1e-9)
        // The meal is reopened: what was encoded comes back, and the saved weight is the average's, not the person's.
        val reopened = assertNotNull(FoodComparison.decode(saved.encode()))
        assertFalse(reopened.ownWeight(savedMass))
        val own = savedMass.takeIf { reopened.ownWeight(it) }
        val unticked = reopened.at(own).tick(1, false)
        val shown = assertNotNull(unticked.carbs)
        assertEquals(20.0, shown, 1e-9)
        // Use: the meal dialog takes the average through MealAmounts.estimate, with the person's weight when there is one.
        val meal = MealAmounts().apply { set(savedMass, 50.0, null, null, null) }
        meal.estimate(unticked.mass, unticked.carbs, unticked.fat, unticked.protein, unticked.kcal, own)
        assertEquals(shown, assertNotNull(meal.total(MealAmounts.Nutrient.CARBS)), 1e-9, "Use enters what the screen showed")
        assertEquals(100.0, assertNotNull(meal.mass), 1e-9, "and the weight that number belongs to")
        // Saved and read once more at the meal's weight: still the same number.
        val kept = assertNotNull(FoodComparison.decode(unticked.taken().encode()))
        assertFalse(kept.ownWeight(meal.mass))
        assertEquals(shown, assertNotNull(kept.at(meal.mass.takeIf { kept.ownWeight(it) }).carbs), 1e-9)
    }

    /**
     * gluco-astra, 2026-12-12, on ddd6d74: 50 g at 150 g saved from the average; reopened, the second answer
     * unticked and ticked again, back without Use, saved; reopened and the second unticked: 20 g on screen, Use
     * put 30 g in the meal. The ticks had ended `used`, and with it the knowledge that 150 g was the answers'.
     */
    @Test
    fun `ticks without Use do not make the average's weight the person's`() {
        val two = FoodComparison(listOf(
            FoodAnswer(dino, carbsG = 20.0, massG = 100.0, counted = true),
            FoodAnswer(qwen, carbsG = 80.0, massG = 200.0, counted = true),
        ))
        val meal = MealAmounts()
        fun use(comparison: FoodComparison, own: Double?): FoodComparison {
            meal.estimate(comparison.mass, comparison.carbs, comparison.fat, comparison.protein, comparison.kcal, own)
            return comparison.taken()
        }
        fun reopen(kept: FoodComparison) = assertNotNull(FoodComparison.decode(kept.encode()))
        fun own(kept: FoodComparison) = meal.mass?.takeIf { kept.ownWeight(it) }

        var kept = reopen(use(two, null))
        assertEquals(50.0, assertNotNull(meal.total(MealAmounts.Nutrient.CARBS)), 1e-9)
        assertEquals(150.0, assertNotNull(meal.mass), 1e-9)
        // Correct, compare, untick the second and tick it again, back without Use, Save meal.
        kept = reopen(kept.at(own(kept)).tick(1, false).tick(1, true))
        assertFalse(kept.used)
        assertFalse(kept.ownWeight(meal.mass), "150 g is still the weight the answers gave")
        // Correct again, compare, untick the second: the screen, Use and what is kept say one number.
        val unticked = kept.at(own(kept)).tick(1, false)
        val shown = assertNotNull(unticked.carbs)
        assertEquals(20.0, shown, 1e-9)
        kept = reopen(use(unticked, own(kept)))
        assertEquals(shown, assertNotNull(meal.total(MealAmounts.Nutrient.CARBS)), 1e-9, "Use enters what the screen showed")
        assertEquals(100.0, assertNotNull(meal.mass), 1e-9)
        assertEquals(shown, assertNotNull(kept.at(own(kept)).carbs), 1e-9)
        assertFalse(kept.ownWeight(meal.mass))
    }

    /** The same fault from its other side: a weight the person typed that happens to be the answers' own. */
    @Test
    fun `the person's weight is carried even when it is the weight the answers give`() {
        val two = FoodComparison(listOf(
            FoodAnswer(dino, carbsG = 20.0, massG = 100.0, counted = true),
            FoodAnswer(qwen, carbsG = 80.0, massG = 200.0, counted = true),
        ))
        // 100 g typed with only the first answer ticked: its own weight, so nothing is scaled yet.
        val first = two.tick(1, false).at(100.0)
        assertEquals(100.0, first.ownMass)
        assertEquals(20.0, assertNotNull(first.carbs), 1e-9)
        // The second ticked again: both are read at the person's 100 g, and Use enters that number unscaled.
        val both = first.tick(1, true)
        val shown = assertNotNull(both.carbs)
        assertEquals((20.0 + 40.0) / 2, shown, 1e-9)
        val meal = MealAmounts().apply { set(100.0, 20.0, null, null, null) }
        meal.estimate(both.mass, both.carbs, both.fat, both.protein, both.kcal, 100.0)
        assertEquals(shown, assertNotNull(meal.total(MealAmounts.Nutrient.CARBS)), 1e-9)
        assertEquals(100.0, assertNotNull(meal.mass), 1e-9)
        val taken = both.taken()
        assertNull(taken.given, "the weight is the person's, not the answers'")
        assertTrue(assertNotNull(FoodComparison.decode(taken.encode())).ownWeight(100.0))
        // A comparison kept before the given weight was written still says whose the weight is.
        assertFalse(two.copy(used = true).ownWeight(150.0))
        assertEquals(150.0, two.taken().given)
        assertEquals(two.taken(), FoodComparison.decode(two.taken().encode()))
    }

    /**
     * gluco-astra, 2026-12-12, on 8466039: 50 g at 150 g saved from the average, Ask again with the same
     * answers, back without Use, saved, reopened, the second unticked: 30 g, the 150 g taken for typed.
     */
    @Test
    fun `asking again does not make the average's weight the person's`() {
        val answers = listOf(
            FoodAnswer(dino, carbsG = 20.0, massG = 100.0, counted = true),
            FoodAnswer(qwen, carbsG = 80.0, massG = 200.0, counted = true),
        )
        val saved = assertNotNull(FoodComparison.decode(FoodComparison(answers).taken().encode()))
        val again = assertNotNull(FoodComparison.decode(saved.at(null).asked(answers).encode()))
        assertFalse(again.used)
        assertFalse(again.ownWeight(150.0))
        assertEquals(20.0, assertNotNull(again.at(null).tick(1, false).carbs), 1e-9)
        // A weight the person typed stays theirs through the asking.
        assertEquals(300.0, FoodComparison(answers).at(300.0).asked(answers).ownMass)
        // A row kept before the given weight was written: said once at reading, so a tick does not lose it.
        val old = assertNotNull(FoodComparison.decode("""{"v":1,"used":true,"answers":[
            {"name":"A","host":"","model":"","carbs_g":20,"mass_g":100,"counted":true},
            {"name":"B","host":"","model":"","carbs_g":80,"mass_g":200,"counted":true}]}"""))
        assertEquals(150.0, old.given)
        assertFalse(old.tick(1, false).tick(1, true).ownWeight(150.0))
        assertFalse(old.tick(1, false).ownWeight(150.0))
    }

    @Test
    fun `a saved weight is the person's own unless a taken average gave it`() {
        val two = FoodComparison(listOf(
            FoodAnswer(dino, carbsG = 20.0, massG = 100.0, counted = true),
            FoodAnswer(qwen, carbsG = 80.0, massG = 200.0, counted = true),
        ))
        assertTrue(two.ownWeight(150.0), "the average was not taken: the weight came from elsewhere")
        assertFalse(two.copy(used = true).ownWeight(150.0))
        assertFalse(two.copy(used = true).ownWeight(150.4), "as the field shows it rounded")
        // An average of 167.5 g stands in the field as 168 g: still the average's weight, and nothing is scaled.
        val half = FoodComparison(listOf(
            FoodAnswer(dino, carbsG = 26.0, massG = 150.0, counted = true),
            FoodAnswer(qwen, carbsG = 45.0, massG = 185.0, counted = true),
        ), used = true)
        assertFalse(half.ownWeight(168.0))
        assertFalse(half.ownWeight(167.0))
        assertEquals(half, half.at(168.0.takeIf { half.ownWeight(it) }))
        assertTrue(half.ownWeight(169.0))
        assertTrue(two.copy(used = true).ownWeight(300.0), "another weight than the average's was typed")
        assertTrue(two.copy(used = true, ownMass = 300.0).ownWeight(300.0))
        assertFalse(two.copy(used = true).ownWeight(null))
        assertFalse(two.ownWeight(0.0))
        // Answers without a weight give none: a saved weight is then the person's.
        assertTrue(FoodComparison(listOf(FoodAnswer(kimi, carbsG = 36.0, counted = true)), used = true).ownWeight(120.0))
    }

    /** gluco-astra, 2026-12-12: two phone models both named Model were both answered by the first. */
    @Test
    fun `a phone source is told by its place, not by a name two models may share`() {
        val sources = listOf(FoodSource("Model"), FoodSource("Model"), qwen, FoodSource("Other"))
        assertEquals(listOf(0, 1, null, 2), sources.indices.map { FoodSource.phonePlace(sources, it) })
        assertNull(FoodSource.phonePlace(sources, 9))
    }

    @Test
    fun `an answer is scaled exactly, and marked as scaled only past a twentieth`() {
        val near = FoodComparison(listOf(FoodAnswer(dino, carbsG = 20.0, massG = 100.0, counted = true)), ownMass = 96.0)
        assertEquals(19.2, assertNotNull(near.carbs), 1e-9, "as MealAmounts.estimate scales a single estimate")
        assertFalse(near.scaled(near.answers[0]))
        assertTrue(near.copy(ownMass = 90.0).scaled(near.answers[0]))
    }
}
