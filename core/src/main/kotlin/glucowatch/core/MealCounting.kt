package glucowatch.core

/**
 * Where a meal's carbohydrates were written down. A person may enter one meal in two places: an estimate from a
 * photo on the phone, and the amount the pump was told so it could dose. [place] says which belong together: the
 * phone's two ways of logging are one place, so two phone entries are always two meals (a meal and a snack).
 */
enum class MealSource(val place: String, val label: String) {
    PHONE_MANUAL("phone", "GlucoPhone · Manual"),
    PHONE_PHOTO("phone", "GlucoPhone · Photo"),
    PUMP("pump", "Pump · CareLink"),
    NIGHTSCOUT("nightscout", "Nightscout / Nocturne"),
    SENSOR_CSV("sensor", "Sensor app · Clarity"),
}

/** One written entry, kept as it was written. [id] is its own in its source, so a person's "separate meals" can name it. */
data class MealEntry(val id: String, val source: MealSource, val timeMillis: Long, val carbs: Double)

/** How a person takes insulin: it suggests where their meals are most likely written, and decides nothing by itself. */
enum class InsulinSetup(val label: String, val usualLog: MealSource) {
    LOOP("Automated loop", MealSource.NIGHTSCOUT),
    PUMP("Pump without a loop", MealSource.PUMP),
    PENS("Insulin pens", MealSource.PHONE_PHOTO),
    OTHER("Other or no insulin", MealSource.PHONE_PHOTO),
}

enum class CountingRule(val label: String) { LARGER("Use the larger amount"), MAIN_LOG("Prefer my main log") }

/**
 * A person's answer, given once in Settings (D41): how they take insulin, the log they use most, any other places
 * they also write carbohydrates, and one rule for a meal written in two places. Without one, only the phone's own
 * log counts, as before.
 */
data class MealProfile(
    val setup: InsulinSetup = InsulinSetup.OTHER,
    val main: MealSource = MealSource.PHONE_PHOTO,
    val also: Set<MealSource> = setOf(MealSource.PHONE_MANUAL),
    val rule: CountingRule = CountingRule.LARGER,
) {
    val sources: Set<MealSource> get() = also + main
}

/** One meal as it is counted: [counted] gives the amount, [entries] are every original, [why] says it in words. */
data class CountedMeal(val timeMillis: Long, val counted: MealEntry, val entries: List<MealEntry>, val why: String) {
    val carbs: Double get() = counted.carbs
}

object MealCounting {
    /** Entries of two places this close together are taken for one meal, unless the person said otherwise. */
    const val SAME_MEAL_MS = 15 * 60_000L

    /**
     * The meals in [entries], each counted once. Only entries of the profile's sources are read. Two entries are one
     * meal when they come from different places, lie within [SAME_MEAL_MS] of the meal's first entry, and the person
     * has not marked them [separate] (pairs of ids). A place gives a meal at most one entry: a second entry from
     * the same place is another meal. Every original stays in the result.
     */
    fun count(entries: List<MealEntry>, profile: MealProfile, separate: Set<Set<String>> = emptySet()): List<CountedMeal> {
        val groups = mutableListOf<MutableList<MealEntry>>()
        for (entry in entries.filter { it.source in profile.sources && it.carbs > 0 }.sortedBy { it.timeMillis }) {
            val group = groups.lastOrNull { open ->
                entry.timeMillis - open.first().timeMillis <= SAME_MEAL_MS &&
                    open.none { it.source.place == entry.source.place } &&
                    open.none { setOf(it.id, entry.id) in separate }
            }
            if (group != null) group += entry else groups += mutableListOf(entry)
        }
        return groups.map { group ->
            val largest = group.maxBy { it.carbs }
            val main = group.firstOrNull { it.source == profile.main }
            val counted = if (profile.rule == CountingRule.MAIN_LOG && main != null) main else largest
            val why = when {
                group.size == 1 -> "One entry"
                profile.rule == CountingRule.MAIN_LOG && main != null -> "Counted · Main log"
                else -> "Counted · Larger amount"
            }
            CountedMeal(group.first().timeMillis, counted, group, why)
        }
    }

    /** Carbohydrates on board from the counted meals, by the plain rule of [LoggedCarbs]. */
    fun onBoard(meals: List<CountedMeal>, now: Long): Double? =
        LoggedCarbs.onBoard(meals.map { Treatment(it.timeMillis, carbs = it.carbs) }, now)
}
