package glucowatch.core.hrv

/**
 * Night samples kept only from recorded sleep: on a night ([nights], each a from–until span) that has a sleep session,
 * a sample outside every session is dropped (a quiet 21:00 on the sofa is not sleep). A night with no sleep recorded
 * keeps its samples as before, the quiet-window rules alone deciding.
 */
object Asleep {
    fun <T> keep(samples: List<T>, time: (T) -> Long, sleeps: List<Pair<Long, Long>>, nights: List<Pair<Long, Long>>): List<T> {
        val slept = nights.associateWith { (from, until) -> sleeps.filter { (a, b) -> b > from && a < until } }
        return samples.filter { s ->
            val t = time(s)
            val night = nights.firstOrNull { (from, until) -> t in from until until } ?: return@filter true
            val inside = slept.getValue(night)
            inside.isEmpty() || inside.any { (a, b) -> t in a until b }
        }
    }
}
