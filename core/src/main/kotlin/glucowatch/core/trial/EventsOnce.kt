package glucowatch.core.trial

/**
 * The events "after" questions follow, read once in a round for all the trials of one account. Kept by kind, not by
 * whoever asked first: a trial that asks after workouts gets them even when the trial before it asked only for meals.
 */
class EventsOnce {
    @PublishedApi internal val known = mutableMapOf<String, MutableMap<String, List<Long>>>()

    /** The times of [kinds] for [account]; [read] is called only with the kinds not read yet. A read that fails keeps nothing. */
    inline fun get(account: String, kinds: Set<String>, read: (Set<String>) -> Map<String, List<Long>>): Map<String, List<Long>> {
        val missing = kinds - known[account]?.keys.orEmpty()
        if (missing.isNotEmpty()) {
            val got = read(missing)
            val kept = known.getOrPut(account) { mutableMapOf() }
            missing.forEach { kept[it] = got[it].orEmpty() }
        }
        val kept = known[account].orEmpty()
        return kinds.associateWith { kept[it].orEmpty() }
    }

    /** Forgets what was read for [account]: the account changed during the read, so the times may be either's. */
    fun forget(account: String) { known.remove(account) }
}
