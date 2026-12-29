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

    /** Whether a meal can have been eaten at [at]. A picked time is a whole minute, so the current minute has always begun and the next one never has. */
    fun possible(at: Long, now: Long): Boolean = at in 1..now
}
