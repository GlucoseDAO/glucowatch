package glucowatch.core.food

import glucowatch.core.GlucoseUnit
import kotlin.math.abs

/** One glucose reading, as the rules of this file need it. */
data class MealPoint(val timeMillis: Long, val mgdl: Double)

/**
 * What glucose did after one meal (RM28): where it stood when the meal was logged, how high it went and when,
 * and when it was back.
 *
 * These are numbers read off the person's own readings, nothing more: a rise after a meal also holds the
 * insulin taken with it, exercise, and whatever was eaten beside it. The app describes; it does not say why.
 *
 * [watchedMinutes] is how long after the meal the readings were followed for the peak. [whole] says they were
 * followed to the end of the watch. While it is not whole and still [running], the peak may yet grow and the
 * words say "so far"; not whole and not running, the readings stopped early, and the words say where.
 * [cutByMeal] says that the next meal ended the watch before [MealRises.PEAK_WINDOW] did.
 */
data class MealRise(
    val startMgdl: Double,
    val peakMgdl: Double,
    val peakAfterMinutes: Int,
    val backAfterMinutes: Int?,
    val watchedMinutes: Int,
    val whole: Boolean,
    val running: Boolean = false,
    val cutByMeal: Boolean = false,
) {
    val riseMgdl get() = peakMgdl - startMgdl

    /** Below this the readings did not rise: a sensor moves that much by itself. */
    val rose get() = riseMgdl >= MealRises.NO_RISE
}

/** Why a meal has no [MealRise], in the order the rules meet them. */
enum class NoRise { NO_START, TOO_EARLY, NO_READINGS_AFTER }

object MealRises {
    private const val MINUTE = 60_000L

    /** The start is the reading nearest the meal, from this long before it to [START_AFTER] after. */
    const val START_BEFORE = 20 * MINUTE
    const val START_AFTER = 10 * MINUTE

    /** Nothing is said of a meal younger than this. */
    const val EARLIEST = 30 * MINUTE

    /** The peak is looked for this long after the meal, the way back for [BACK_WINDOW]. */
    const val PEAK_WINDOW = 180 * MINUTE
    const val BACK_WINDOW = 360 * MINUTE

    /** Meals logged within this of each other are one sitting: the later one does not end the earlier one's watch. */
    const val ONE_SITTING = 30 * MINUTE

    /** A silence in the readings longer than this ends the watch: what happened in it is not known. */
    const val GAP = 45 * MINUTE

    /** The watch was followed to its end when its last reading is no further than this from it. */
    const val REACHED = 15 * MINUTE

    /** Glucose is back at the start when it is within this of it, in mg/dL (half a mmol/L). */
    const val BACK_WITHIN = 9.0

    /** A rise smaller than this, in mg/dL, is called no rise. */
    const val NO_RISE = 10.0

    /**
     * The rise after the meal logged at [mealTime], or the reason there is none. [otherMeals] are the times of
     * every other meal with carbohydrates; [now] decides whether the watch is still running.
     */
    fun of(mealTime: Long, readings: List<MealPoint>, otherMeals: List<Long>, now: Long): Result {
        // A reading later than now is not this meal's yet: a clock that ran ahead, or made-up data of another day.
        val sorted = readings.filter { it.mgdl.isFinite() && it.timeMillis <= now }.sortedBy { it.timeMillis }
        val start = sorted.filter { it.timeMillis in (mealTime - START_BEFORE)..(mealTime + START_AFTER) }
            .minByOrNull { abs(it.timeMillis - mealTime) } ?: return Result(null, NoRise.NO_START)
        if (now - mealTime < EARLIEST) return Result(null, NoRise.TOO_EARLY)
        val next = otherMeals.filter { it > mealTime + ONE_SITTING }.minOrNull()
        val peakEnd = minOf(mealTime + PEAK_WINDOW, next ?: Long.MAX_VALUE)
        val backEnd = minOf(mealTime + BACK_WINDOW, next ?: Long.MAX_VALUE)
        // The readings after the start, up to the first silence.
        val after = mutableListOf<MealPoint>()
        var last = start.timeMillis
        for (point in sorted) {
            if (point.timeMillis <= start.timeMillis) continue
            if (point.timeMillis > backEnd || point.timeMillis - last > GAP) break
            after += point
            last = point.timeMillis
        }
        val watched = after.filter { it.timeMillis <= peakEnd }
        if (watched.isEmpty() || watched.last().timeMillis - mealTime < EARLIEST) return Result(null, NoRise.NO_READINGS_AFTER)
        // The first of equal highest readings: that is when the top was reached.
        val peak = watched.maxByOrNull { it.mgdl }!!.let { top -> watched.first { it.mgdl == top.mgdl } }
        val high = if (peak.mgdl > start.mgdl) peak else start
        val back = if (high === start) null else after.firstOrNull { it.timeMillis > high.timeMillis && it.mgdl <= start.mgdl + BACK_WITHIN }
        val running = now < peakEnd
        val whole = !running && peakEnd - watched.last().timeMillis <= REACHED
        return Result(MealRise(
            startMgdl = start.mgdl, peakMgdl = high.mgdl,
            peakAfterMinutes = minutes(high.timeMillis - mealTime).coerceAtLeast(0),
            backAfterMinutes = back?.let { minutes(it.timeMillis - mealTime) },
            watchedMinutes = minutes(watched.last().timeMillis - mealTime),
            whole = whole, running = running, cutByMeal = whole && next != null && next < mealTime + PEAK_WINDOW,
        ), null)
    }

    /**
     * The times of everything else eaten with carbohydrates, for [of]: the meals [logged] on this phone and those
     * [carried] by the glucose source or the phone's history (a pump's, Nightscout's), each time once. The meal
     * itself is left out by its time; another record of the same eating, at most [ONE_SITTING] from it, is the
     * same sitting by [of]'s rule and ends nothing.
     */
    fun otherMeals(mealTime: Long, logged: List<Long>, carried: List<Long>): List<Long> =
        (logged + carried).filter { it != mealTime }.distinct().sorted()

    private fun minutes(millis: Long) = ((millis + MINUTE / 2) / MINUTE).toInt()

    data class Result(val rise: MealRise?, val why: NoRise?)

    /** "1 h 20 min", "45 min", "2 h". */
    fun span(minutes: Int): String = when {
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0 -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }

    /** The lines of the meal's page about its rise, in the person's unit. */
    fun words(result: Result, unit: GlucoseUnit): String {
        val rise = result.rise ?: return when (result.why) {
            NoRise.TOO_EARLY -> "The rise after this meal shows here from 30 minutes after it."
            NoRise.NO_START -> "No glucose reading from when this meal was logged, so its rise cannot be told."
            else -> "No glucose readings after this meal, so its rise cannot be told."
        }
        val watched = span(rise.watchedMinutes)
        if (!rise.rose) return when {
            rise.running -> "No rise so far, $watched after the meal."
            !rise.whole -> "No rise in the $watched after the meal; the readings stop there."
            rise.cutByMeal -> "No rise in the $watched before the next meal."
            else -> "No rise in the $watched after the meal."
        }
        val amount = "${unit.formatDelta(rise.riseMgdl)} ${unit.label}"
        val peak = "peak ${span(rise.peakAfterMinutes)} after"
        if (rise.running) return "Up $amount so far, $peak."
        if (!rise.whole) return "Rose $amount, $peak. The readings stop $watched after the meal."
        val back = rise.backAfterMinutes?.let { " Back to start after ${span(it)}." }
            ?: if (rise.cutByMeal) " The next meal came before it was back to start." else " Not back to start in the readings that followed."
        return "Rose $amount, $peak.$back"
    }

    /** "Your last 3 meals named Cake: +55, +61, +49 mg/dL.", newest first; null with none. */
    fun similarWords(name: String, rises: List<Double>, unit: GlucoseUnit): String? = when {
        name.isEmpty() || rises.isEmpty() -> null
        rises.size == 1 -> "Your last meal named $name: ${unit.formatDelta(rises[0])} ${unit.label}."
        else -> "Your last ${rises.size} meals named $name: ${rises.joinToString(", ") { unit.formatDelta(it) }} ${unit.label}."
    }
}

/**
 * The short name a meal goes by on the chart and among similar meals (RM28): the food word of the label a
 * model gave it, so "Half a chocolate cake slice with frosting" is *Cake* and "Bowl of oatmeal with berries" is
 * *Oatmeal*. What comes after "with", "and", "in", "on" or a comma is a side; words for a portion or a size are no
 * food; of what is left the last word is taken, which in an English label is the food and the words before it its
 * kind. It is a rule of thumb for English labels, and a label it cannot read gives its first word.
 */
/** The row of meal pictures under the chart. */
object MealRow {
    /**
     * Where each picture's centre goes. [wanted] are the centres the meals' times ask for, oldest first; every
     * picture is [size] wide and stays between [first] and [last]. Pictures that would lie on one another (two
     * meals a few minutes apart) are moved apart by [size] and [gap], the later to the right, and back to the
     * left where the chart's edge is in the way. With more pictures than the row holds they close up evenly.
     */
    fun centres(wanted: List<Float>, size: Float, gap: Float, first: Float, last: Float): List<Float> {
        if (wanted.isEmpty()) return emptyList()
        val step = if (wanted.size > 1) minOf(size + gap, (last - first).coerceAtLeast(0f) / (wanted.size - 1)) else 0f
        val placed = FloatArray(wanted.size)
        for (i in wanted.indices) placed[i] = maxOf(wanted[i].coerceIn(first, maxOf(first, last)), if (i == 0) first else placed[i - 1] + step)
        for (i in wanted.indices.reversed()) placed[i] = minOf(placed[i], if (i == wanted.lastIndex) maxOf(first, last) else placed[i + 1] - step)
        return placed.toList()
    }

    /** Which of the tappable [boxes] (left, top, right, bottom) a tap at [x], [y] means: the nearest within [slack], the later of two as near. */
    fun tapped(boxes: List<List<Float>>, x: Float, y: Float, slack: Float): Int? {
        fun away(b: List<Float>) = maxOf(b[0] - x, x - b[2], 0f) + maxOf(b[1] - y, y - b[3], 0f)
        fun within(b: List<Float>) = x >= b[0] - slack && x <= b[2] + slack && y >= b[1] - slack && y <= b[3] + slack
        return boxes.indices.filter { within(boxes[it]) }.minWithOrNull(compareBy<Int> { away(boxes[it]) }.thenByDescending { it })
    }
}

object MealName {
    private val sides = setOf("with", "and", "in", "on", "topped", "served", "plus")
    private val fillers = setOf("a", "an", "the", "of", "half", "quarter", "whole", "some", "one", "two", "three", "small", "large", "big",
        "medium", "slice", "slices", "piece", "pieces", "bowl", "plate", "cup", "glass", "portion", "serving", "dish", "meal")

    fun short(label: String): String {
        val words = label.lowercase().split(',', ';', '(', '.').first().split(Regex("[^\\p{L}\\p{Nd}'-]+")).filter(String::isNotEmpty)
        val main = words.takeWhile { it !in sides }
        val food = main.filter { it !in fillers }.lastOrNull() ?: main.lastOrNull() ?: words.firstOrNull() ?: return ""
        return food.replaceFirstChar { it.titlecase() }
    }

    /** Two names are of the same food when they differ only by a plural: Cake and Cakes, Berry and Berries. */
    fun same(a: String, b: String): Boolean = a.isNotEmpty() && stem(a) == stem(b)

    private fun stem(name: String) = name.lowercase().let {
        when {
            it.length > 4 && it.endsWith("ies") -> it.dropLast(3) + "y"
            it.length > 3 && it.endsWith("es") && it[it.length - 3] in "sxzh" -> it.dropLast(2)
            it.length > 3 && it.endsWith("s") && !it.endsWith("ss") -> it.dropLast(1)
            else -> it
        }
    }

    /**
     * The meals like the one named [label] and logged at [time]: earlier meals whose short name is the same,
     * newest first, at most [most]. [meals] are (time, label) of the log.
     */
    fun similar(label: String, time: Long, meals: List<Pair<Long, String>>, most: Int = 3): List<Long> {
        val name = short(label)
        if (name.isEmpty()) return emptyList()
        return meals.filter { (at, other) -> at < time && same(name, short(other)) }.map { it.first }.sortedDescending().take(most)
    }
}
