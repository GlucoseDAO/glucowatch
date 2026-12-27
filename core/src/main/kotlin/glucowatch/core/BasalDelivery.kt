package glucowatch.core

/** One stretch with the same basal: [scheduled] is the pump's own pattern in U/h, [delivered] what ran; null is not known. */
data class BasalSpan(val start: Long, val end: Long, val scheduled: Double?, val delivered: Double?) {
    /** The change is known in kind but not in size: a temporary basal or a suspend whose length or usual rate is missing. */
    val unknown get() = delivered == null || scheduled == null
    /** Units above (or, negative, below) the pattern. */
    val netU get() = if (unknown) 0.0 else (delivered!! - scheduled!!) * (end - start) / 3_600_000.0
}

/**
 * What the basal did beside the pump's own pattern (decision D52). The pattern itself is no extra insulin, also where it
 * steps from one hour to the next: it covers what the body needs without food. Only a temporary basal, a suspend or an
 * automatic loop's own delivery adds to it or takes from it. Nothing after a moment changes what is said about the time
 * before it, so a point worked out live and the same point worked out later agree.
 */
object BasalDelivery {
    private const val DAY = 86_400_000L
    private const val PULSE = 300_000L
    private const val LIVE_GAP = 20 * 60_000L

    /** The pattern's rates in time order, one entry per change. A moment with two different rates is left out. */
    fun rates(rows: List<ExportRow>): List<Pair<Long, Double>> = rows
        .filter { it.kind == ExportRow.KIND_REPORTED_BASAL && it.basalRateUPerH?.let { r -> r.isFinite() && r >= 0 } == true }
        .groupBy { it.timeMillis }.toSortedMap()
        .mapNotNull { (time, same) -> same.map { it.basalRateUPerH!! }.distinct().singleOrNull()?.let { time to it } }

    /** The stretches where the basal was not the pattern's, up to [until]. */
    fun changes(rows: List<ExportRow>, until: Long): List<BasalSpan> {
        val rates = rates(rows)
        val times = rates.map { it.first }
        // A reported rate holds until the next one, a day at the longest.
        fun scheduled(t: Long): Double? {
            val i = times.binarySearch(t).let { if (it >= 0) it else -it - 2 }
            return rates.getOrNull(i)?.takeIf { t - it.first <= DAY }?.second
        }
        val temps = rows.filter { it.kind == ExportRow.KIND_TEMP_BASAL }.sortedBy { it.timeMillis }
        class Change(val start: Long, val end: Long, val rate: (Double?) -> Double?)
        val changes = mutableListOf<Change>()
        temps.forEachIndexed { i, t ->
            // The next temporary basal or cancel ends it; without a length it can run for a day, by an amount not known.
            val next = temps.drop(i + 1).firstOrNull { it.timeMillis > t.timeMillis }?.timeMillis ?: Long.MAX_VALUE
            val length = t.durationMin
            if (length != null && length <= 0) return@forEachIndexed
            val end = minOf(next, t.timeMillis + (length?.let { (it * 60_000).toLong() } ?: DAY))
            changes += Change(t.timeMillis, end) { usual ->
                if (length == null) null else t.basalPercent?.let { p -> usual?.let { it * p / 100 } } ?: t.basalRateUPerH?.takeIf { t.basalPercent == null }
            }
        }
        val stops = suspends(rows)
        // A suspend comes after them, so that it wins over a temporary basal still set.
        stops.forEach { (start, end, known) -> changes += Change(start, end) { if (known) 0.0 else null } }
        val pulses = rows.filter { it.kind == ExportRow.KIND_BASAL_DELIVERY && it.source == ExportRow.SOURCE_CARELINK && it.insulinU != null }
            .distinctBy { it.timeMillis }.sortedBy { it.timeMillis }
        // An automatic loop gives its basal in small doses, each for the few minutes before it.
        val automatic = pulses.mapIndexed { i, p ->
            val since = pulses.getOrNull(i - 1)?.timeMillis?.takeIf { p.timeMillis - it <= 3 * PULSE } ?: (p.timeMillis - PULSE)
            Triple(since, p.timeMillis, p.insulinU!!)
        }
        val out = mutableListOf<BasalSpan>()
        val edges = (changes.flatMap { listOf(it.start, it.end) } + automatic.flatMap { listOf(it.first, it.second) }).distinct().sorted()
        val cuts = (edges + times.filter { t -> changes.any { t > it.start && t < it.end } } + until).filter { it <= until }.distinct().sorted()
        var pulse = 0
        cuts.zipWithNext().forEach { (a, b) ->
            while (pulse < automatic.size && automatic[pulse].second <= a) pulse++
            val dose = automatic.getOrNull(pulse)?.takeIf { it.first <= a && it.second >= b }
            val usual = scheduled(a)
            val change = changes.lastOrNull { it.start <= a && it.end >= b }
            val delivered = when {
                dose != null -> dose.third / ((dose.second - dose.first) / 3_600_000.0)
                change != null -> change.rate(usual)
                else -> return@forEach
            }
            if (delivered == null || usual == null || kotlin.math.abs(delivered - usual) > 1e-6) {
                val last = out.lastOrNull()
                if (last != null && last.end == a && last.scheduled == usual && last.delivered == delivered) out[out.lastIndex] = last.copy(end = b)
                else out += BasalSpan(a, b, usual, delivered)
            }
        }
        return out
    }

    /**
     * Stops as start, end and whether that end is known. Where nothing says when delivery went on, two hours are marked as
     * not known: the longest a pump's own low-glucose suspend lasts.
     */
    private fun suspends(rows: List<ExportRow>): List<Triple<Long, Long, Boolean>> {
        val states = rows.filter { it.isSuspend || it.isResume }.sortedBy { it.timeMillis }
        return states.filter { it.isSuspend }.flatMap { stop ->
            val at = stop.timeMillis
            val length = stop.durationMin?.takeIf { it > 0 }
            val live = stop.markerType == ExportRow.PUMP_STATE
            val next = states.firstOrNull { it.timeMillis > at && (it.isResume || live && it.markerType == ExportRow.PUMP_STATE) }?.timeMillis
            val open = Triple(at, minOf(next ?: Long.MAX_VALUE, at + 2 * 3_600_000L), false)
            when {
                length != null -> listOf(Triple(at, at + (length * 60_000).toLong(), true))
                // Read live, it holds from one answer to the next; over a longer silence nobody knows when it went on.
                live -> listOf(if (next != null && next - at <= LIVE_GAP) Triple(at, next, true) else open)
                stop.detail?.contains("\"Suspend\"") == true && next != null && next - at <= DAY -> listOf(Triple(at, next, true))
                else -> listOf(open)
            }
        }
    }
}
