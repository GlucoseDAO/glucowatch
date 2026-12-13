package glucowatch.core.food

import glucowatch.core.GlucoseUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MealRiseTest {
    private val minute = 60_000L
    private val meal = 1_000 * minute

    /** Readings every five minutes from 20 minutes before the meal: (minutes after the meal, mg/dL) knots joined by lines. */
    private fun curve(vararg knots: Pair<Int, Double>, step: Int = 5): List<MealPoint> {
        val points = mutableListOf<MealPoint>()
        var at = knots.first().first
        while (at <= knots.last().first) {
            val right = knots.first { it.first >= at }
            val left = knots.last { it.first <= at }
            val value = if (right.first == left.first) left.second else left.second + (right.second - left.second) * (at - left.first) / (right.first - left.first)
            points += MealPoint(meal + at * minute, value)
            at += step
        }
        return points
    }

    private val cake = curve(-20 to 110.0, 0 to 110.0, 80 to 156.0, 160 to 112.0, 400 to 108.0)

    /**
     * gluco-astra, 2026-12-12, on ddd6d74: 100 at the meal, 125 by an hour, 210 at an hour and a half; a second
     * meal an hour after the first cut the rise to +25 only when it was logged on the phone, and a pump's or
     * Nightscout's gave +110.
     */
    @Test
    fun `carbohydrates the source carries end the watch as a meal logged here does`() {
        val readings = curve(-20 to 100.0, 0 to 100.0, 60 to 125.0, 90 to 210.0, 200 to 120.0)
        val now = meal + 400 * minute
        val second = meal + 60 * minute
        assertEquals(110.0, MealRises.of(meal, readings, emptyList(), now).rise!!.riseMgdl, 0.01)
        val local = MealRises.of(meal, readings, MealRises.otherMeals(meal, listOf(meal, second), emptyList()), now).rise!!
        val carried = MealRises.of(meal, readings, MealRises.otherMeals(meal, listOf(meal), listOf(second)), now).rise!!
        assertEquals(25.0, local.riseMgdl, 0.01)
        assertEquals(local, carried)
        assertTrue(carried.cutByMeal)
        // The same eating recorded twice (here, and by the pump eight minutes later) is one sitting: nothing is cut.
        val twice = MealRises.otherMeals(meal, listOf(meal), listOf(meal, meal + 8 * minute, second, second))
        assertEquals(listOf(meal + 8 * minute, second), twice)
        assertEquals(110.0, MealRises.of(meal, readings, listOf(meal + 8 * minute), now).rise!!.riseMgdl, 0.01)
    }

    /** gluco-astra, the same review: a meal 35 minutes old said its peak came 45 minutes after it, from readings ahead of the clock. */
    @Test
    fun `readings later than now are not read`() {
        val readings = curve(-20 to 100.0, 0 to 100.0, 30 to 120.0, 45 to 180.0, 90 to 150.0)
        val rise = MealRises.of(meal, readings, emptyList(), meal + 35 * minute).rise!!
        assertEquals(35, rise.watchedMinutes)
        assertTrue(rise.peakAfterMinutes <= 35)
        assertEquals(140.0, rise.peakMgdl, 0.01)
        assertTrue(rise.running)
    }

    /** gluco-astra, 2026-12-12: two meals five minutes apart were drawn on one another, and a tap on the older opened the newer. */
    @Test
    fun `meal pictures a few minutes apart stand side by side`() {
        // 26 wide, 3 between, centres kept within 13..287.
        fun row(vararg wanted: Float) = MealRow.centres(wanted.toList(), 26f, 3f, 13f, 287f)
        assertEquals(listOf(50f, 150f), row(50f, 150f), "meals far apart stay where their times are")
        assertEquals(listOf(100f, 129f), row(100f, 104f))
        assertEquals(listOf(100f, 129f, 158f, 250f), row(100f, 101f, 102f, 250f))
        // At the chart's right edge the earlier one gives way to the left.
        assertEquals(listOf(258f, 287f), row(283f, 290f))
        assertEquals(listOf(13f, 42f), row(0f, 5f))
        assertEquals(emptyList(), MealRow.centres(emptyList(), 26f, 3f, 13f, 287f))
        // More pictures than the row holds close up evenly inside it.
        val crowded = MealRow.centres(List(20) { 150f }, 26f, 3f, 13f, 287f)
        assertEquals(13f, crowded.first(), 0.01f); assertEquals(287f, crowded.last(), 0.01f)
        assertTrue(crowded.zipWithNext().all { (a, b) -> b > a })
    }

    @Test
    fun `a tap means the meal the finger is on`() {
        val older = listOf(87f, 400f, 113f, 426f)
        val newer = listOf(116f, 400f, 142f, 426f)
        val boxes = listOf(older, newer)
        assertEquals(0, MealRow.tapped(boxes, 100f, 413f, 8f))
        assertEquals(1, MealRow.tapped(boxes, 130f, 413f, 8f))
        // Between the two, as near to both: the later, as before.
        assertEquals(1, MealRow.tapped(boxes, 114.5f, 413f, 8f))
        assertEquals(0, MealRow.tapped(boxes, 80f, 413f, 8f), "within the slack around a picture")
        assertNull(MealRow.tapped(boxes, 60f, 413f, 8f))
        assertNull(MealRow.tapped(boxes, 100f, 300f, 8f))
    }

    @Test
    fun `a finished rise has its height, its peak and its way back`() {
        val rise = MealRises.of(meal, cake, emptyList(), meal + 400 * minute).rise!!
        assertEquals(46.0, rise.riseMgdl, 0.01)
        assertEquals(80, rise.peakAfterMinutes)
        // 156 falls 0.55 a minute; within 9 of 110 is 119, reached 67.3 minutes after the peak, at the 150 reading.
        assertEquals(150, rise.backAfterMinutes)
        assertTrue(rise.whole && !rise.running && !rise.cutByMeal)
        assertEquals("Rose +46 mg/dL, peak 1 h 20 min after. Back to start after 2 h 30 min.", MealRises.words(MealRises.Result(rise, null), GlucoseUnit.MGDL))
        assertEquals("Rose +2.6 mmol/L, peak 1 h 20 min after. Back to start after 2 h 30 min.", MealRises.words(MealRises.Result(rise, null), GlucoseUnit.MMOL))
    }

    @Test
    fun `nothing is said of a meal younger than half an hour`() {
        val result = MealRises.of(meal, cake.filter { it.timeMillis <= meal + 20 * minute }, emptyList(), meal + 20 * minute)
        assertNull(result.rise)
        assertEquals(NoRise.TOO_EARLY, result.why)
        assertTrue("30 minutes" in MealRises.words(result, GlucoseUnit.MGDL))
    }

    @Test
    fun `a rise still running is said as so far`() {
        val now = meal + 50 * minute
        val rise = MealRises.of(meal, cake.filter { it.timeMillis <= now }, emptyList(), now).rise!!
        assertTrue(rise.running && !rise.whole)
        assertEquals(50, rise.peakAfterMinutes)
        assertNull(rise.backAfterMinutes)
        assertEquals("Up +29 mg/dL so far, peak 50 min after.", MealRises.words(MealRises.Result(rise, null), GlucoseUnit.MGDL))
    }

    @Test
    fun `no reading around the meal means no start`() {
        val late = cake.filter { it.timeMillis > meal + 15 * minute }
        assertEquals(NoRise.NO_START, MealRises.of(meal, late, emptyList(), meal + 400 * minute).why)
        assertEquals(NoRise.NO_START, MealRises.of(meal, emptyList(), emptyList(), meal + 400 * minute).why)
    }

    @Test
    fun `the start is the reading nearest the meal, before it or after`() {
        val readings = listOf(MealPoint(meal - 12 * minute, 90.0), MealPoint(meal + 3 * minute, 100.0)) + curve(10 to 105.0, 60 to 140.0, 200 to 100.0)
        assertEquals(100.0, MealRises.of(meal, readings, emptyList(), meal + 400 * minute).rise!!.startMgdl)
    }

    @Test
    fun `readings that stop within half an hour give no rise`() {
        val result = MealRises.of(meal, cake.filter { it.timeMillis <= meal + 25 * minute }, emptyList(), meal + 400 * minute)
        assertEquals(NoRise.NO_READINGS_AFTER, result.why)
    }

    @Test
    fun `a silence ends the watch and the words say where the readings stop`() {
        // The sensor fell silent 60 minutes after the meal and came back two hours later, higher.
        val readings = cake.filter { it.timeMillis <= meal + 60 * minute } + curve(180 to 200.0, 300 to 110.0)
        val rise = MealRises.of(meal, readings, emptyList(), meal + 400 * minute).rise!!
        assertFalse(rise.whole)
        assertFalse(rise.running)
        assertEquals(60, rise.watchedMinutes)
        assertEquals(34.5, rise.riseMgdl, 0.01)
        assertNull(rise.backAfterMinutes)
        assertEquals("Rose +35 mg/dL, peak 1 h after. The readings stop 1 h after the meal.", MealRises.words(MealRises.Result(rise, null), GlucoseUnit.MGDL))
    }

    @Test
    fun `the next meal ends the watch`() {
        val next = meal + 60 * minute
        val rise = MealRises.of(meal, cake, listOf(next, meal - 300 * minute), meal + 400 * minute).rise!!
        assertTrue(rise.cutByMeal && rise.whole)
        assertEquals(60, rise.peakAfterMinutes)
        assertEquals(34.5, rise.riseMgdl, 0.01)
        assertEquals("Rose +35 mg/dL, peak 1 h after. The next meal came before it was back to start.", MealRises.words(MealRises.Result(rise, null), GlucoseUnit.MGDL))
    }

    @Test
    fun `a second helping within half an hour is the same sitting`() {
        val rise = MealRises.of(meal, cake, listOf(meal + 20 * minute), meal + 400 * minute).rise!!
        assertFalse(rise.cutByMeal)
        assertEquals(80, rise.peakAfterMinutes)
    }

    @Test
    fun `a flat or falling line is no rise`() {
        val flat = curve(-20 to 120.0, 0 to 120.0, 90 to 126.0, 200 to 100.0)
        val rise = MealRises.of(meal, flat, emptyList(), meal + 400 * minute).rise!!
        assertFalse(rise.rose)
        assertEquals("No rise in the 3 h after the meal.", MealRises.words(MealRises.Result(rise, null), GlucoseUnit.MGDL))
        val falling = curve(-20 to 150.0, 0 to 150.0, 200 to 90.0)
        val fell = MealRises.of(meal, falling, emptyList(), meal + 400 * minute).rise!!
        assertEquals(0.0, fell.riseMgdl)
        assertEquals(0, fell.peakAfterMinutes)
        assertNull(fell.backAfterMinutes)
    }

    @Test
    fun `a rise that never comes back says so`() {
        val high = curve(-20 to 100.0, 0 to 100.0, 90 to 180.0, 400 to 150.0)
        val rise = MealRises.of(meal, high, emptyList(), meal + 400 * minute).rise!!
        assertNull(rise.backAfterMinutes)
        assertEquals("Rose +80 mg/dL, peak 1 h 30 min after. Not back to start in the readings that followed.", MealRises.words(MealRises.Result(rise, null), GlucoseUnit.MGDL))
    }

    @Test
    fun `the way back is looked for beyond the peak's window`() {
        val slow = curve(-20 to 100.0, 0 to 100.0, 120 to 180.0, 300 to 100.0)
        val rise = MealRises.of(meal, slow, emptyList(), meal + 400 * minute).rise!!
        assertEquals(120, rise.peakAfterMinutes)
        assertEquals(280, rise.backAfterMinutes)
    }

    @Test
    fun `spans read as hours and minutes`() {
        assertEquals("45 min", MealRises.span(45))
        assertEquals("2 h", MealRises.span(120))
        assertEquals("1 h 20 min", MealRises.span(80))
    }

    @Test
    fun `a label's short name is its food word`() {
        assertEquals("Cake", MealName.short("Half a chocolate cake slice with frosting"))
        assertEquals("Cake", MealName.short("Chocolate cake slice"))
        assertEquals("Oatmeal", MealName.short("Bowl of oatmeal with berries"))
        assertEquals("Pasta", MealName.short("Pasta with tomato sauce"))
        assertEquals("Salad", MealName.short("Grilled chicken salad, dressing on the side"))
        assertEquals("Pizza", MealName.short("Two slices of pizza"))
        assertEquals("Rice", MealName.short("rice and beans"))
        assertEquals("", MealName.short(""))
        assertEquals("", MealName.short("  "))
        assertEquals("Slice", MealName.short("A slice"))
        assertEquals("Crème-brûlée", MealName.short("Crème-brûlée"))
    }

    @Test
    fun `similar meals are earlier ones of the same food, newest first, three at most`() {
        val log = listOf(
            10L to "Chocolate cake slice", 20L to "Pasta with pesto", 30L to "Two cakes", 40L to "Cheesecake", 50L to "Carrot cake",
            60L to "Lemon cake with cream", 70L to "", 90L to "Birthday cake",
        )
        assertEquals(listOf(60L, 50L, 30L), MealName.similar("Half a chocolate cake slice", 80L, log))
        assertEquals(emptyList(), MealName.similar("", 80L, log))
        assertEquals(emptyList(), MealName.similar("Soup", 80L, log))
        assertTrue(MealName.same("Berries", "berry"))
        assertFalse(MealName.same("Glass", "Glas"))
    }

    @Test
    fun `similar meals are named with their rises`() {
        assertEquals("Your last 3 meals named Cake: +55, +61, +49 mg/dL.", MealRises.similarWords("Cake", listOf(55.0, 61.0, 49.0), GlucoseUnit.MGDL))
        assertEquals("Your last meal named Cake: +3.1 mmol/L.", MealRises.similarWords("Cake", listOf(55.0), GlucoseUnit.MMOL))
        assertNull(MealRises.similarWords("Cake", emptyList(), GlucoseUnit.MGDL))
        assertNull(MealRises.similarWords("", listOf(10.0), GlucoseUnit.MGDL))
    }
}
