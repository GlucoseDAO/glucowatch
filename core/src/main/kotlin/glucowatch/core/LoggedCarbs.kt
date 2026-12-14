package glucowatch.core

/**
 * Carbohydrates still on board, worked out from the meals a person logged, for someone with no loop to report it.
 * A plain rule, said on the screen beside the number: each meal's carbohydrates count down in a straight line to
 * nothing over [ABSORB_MINUTES]. It knows nothing of what was eaten (fat, fibre) or of the person, so it is a rough
 * guide and never a loop's estimate; a loop's own value is always shown in its place.
 */
object LoggedCarbs {
    const val ABSORB_MINUTES = 180

    /** How far back a logged meal still means "this person logs meals": after it, nothing is shown, not zero. */
    const val LOGGING_MINUTES = 12 * 60

    /**
     * Grams on board at [now] from [treatments], or null when no carbohydrates were logged in the last
     * [LOGGING_MINUTES]. An entry timed after [now] is not counted.
     */
    fun onBoard(treatments: List<Treatment>, now: Long): Double? {
        val meals = treatments.filter { it.carbs > 0 && it.timeMillis <= now && now - it.timeMillis <= LOGGING_MINUTES * 60_000L }
        if (meals.isEmpty()) return null
        return meals.sumOf { it.carbs * (1 - (now - it.timeMillis) / (ABSORB_MINUTES * 60_000.0)).coerceAtLeast(0.0) }
    }
}
