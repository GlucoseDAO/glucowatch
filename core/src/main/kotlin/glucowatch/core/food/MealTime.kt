package glucowatch.core.food

/** When a meal was eaten, for one logged later (Livia, 2026-12-29: eaten at 10, entered at 13). */
object MealTime {
    /**
     * [wanted], or the first millisecond after it that no entry in [taken] has: the log knows an entry by its time, and a
     * meal and a dose both set to 10:00 must stay two entries.
     */
    fun free(wanted: Long, taken: Collection<Long>): Long {
        val used = taken.toSet()
        var at = wanted
        while (at in used) at++
        return at
    }

    /** Whether a meal can have been eaten at [at]. A minute is allowed for a clock that shows whole minutes only. */
    fun possible(at: Long, now: Long): Boolean = at in 1..now + 60_000L

    /** [picked], a time in whole minutes, with a time in the current minute meaning now: a meal just eaten is not in the future. */
    fun settled(picked: Long, now: Long): Long = minOf(picked, now)
}
