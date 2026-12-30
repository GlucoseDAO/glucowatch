package glucowatch.core

/**
 * One stretch with the same basal: [scheduled] is the pump's own pattern in U/h, [delivered] what ran; null is not known.
 * [stopped]: the pump was stopped. [openEnd]: nobody knows when the change ended; [end] is only the longest it can be.
 */
data class BasalSpan(val start: Long, val end: Long, val scheduled: Double?, val delivered: Double?, val stopped: Boolean = false,
    val openEnd: Boolean = false) {
    /** The change is known in kind but not in size: a temporary basal or a suspend whose length or usual rate is missing. */
    val unknown get() = delivered == null || scheduled == null
    /** Units above (or, negative, below) the pattern. */
    val netU get() = if (unknown) 0.0 else (delivered!! - scheduled!!) * (end - start) / 3_600_000.0
}

/**
 * The basal that ran: all of it ([delivered], what the ISF and ICR of the Analysis screen count, decision D58), and what it did beside
 * the pump's own pattern ([changes], decision D52): a temporary basal, a suspend or an automatic loop's own delivery. The
 * pattern stepping from one hour to the next is no change. Nothing after a moment changes what is said about the time
 * before it, so a point worked out live and the same point worked out later agree.
 */
object BasalDelivery {
    private const val DAY = 86_400_000L
    private const val PULSE = 300_000L
    private const val LIVE_GAP = 20 * 60_000L

    /**
     * The pattern's rates in time order, one entry per change. A moment with two different rates is left out. CareLink's live
     * answer gives the pattern's own rate, but the "Basal Rate" of its CSV report is what ran: 0 while the pump is stopped,
     * and the changed rate during a temporary basal. Neither is the pattern.
     */
    fun rates(rows: List<ExportRow>): List<Pair<Long, Double>> {
        val temps = temps(rows).filter { it.row.basalPercent != null || it.row.basalRateUPerH != null }
        val stops = suspends(rows)
        var usual: Double? = null
        // Temporary basals whose changed rate the file gave: its later rates in them are what ran too.
        val ran = HashSet<Temp>()
        return rows.filter { it.kind == ExportRow.KIND_REPORTED_BASAL && it.basalRateUPerH?.let { r -> r.isFinite() && r >= 0 } == true }
            .filterNot { row -> row.basalRateUPerH == 0.0 && stops.any { row.timeMillis >= it.first && row.timeMillis < it.second } }
            .groupBy { it.timeMillis }.toSortedMap()
            .mapNotNull { (time, same) ->
                val before = usual
                val temp = temps.lastOrNull { time >= it.start && time < it.end }
                same.mapNotNull { row ->
                    val rate = row.basalRateUPerH!!
                    if (temp == null || before == null || row.markerType == "BASAL_RATE") return@mapNotNull rate
                    val factor = temp.row.basalFactor
                    val changed = factor?.let { before * it } ?: temp.row.basalRateUPerH!!
                    // The pump's rates have steps of 0.025 U/h. Another rate than the change gives is a step of the pattern.
                    if (kotlin.math.abs(rate - changed) <= .026 && kotlin.math.abs(rate - before) > .026) ran += temp
                    if (temp !in ran) rate
                    else if (factor != null && factor > 0) rate / factor else null
                }.distinct().singleOrNull()?.let { usual = it; time to it }
            }
    }

    private data class Temp(val row: ExportRow, val start: Long, val end: Long)

    /**
     * Temporary basals: the next one, a cancel or a stop of the pump ends one, and it does not come back when delivery goes on
     * (as [endedBy] does for the charts); without a length it can run for a day, by an amount not known.
     */
    private fun temps(rows: List<ExportRow>): List<Temp> {
        val temps = rows.filter { it.kind == ExportRow.KIND_TEMP_BASAL }.sortedBy { it.timeMillis }
        val stops = suspends(rows)
        // Read live, one stop is a row for each answer: only the first is its start.
        val stopped = stops.filter { s -> stops.none { it.first < s.first && it.second >= s.first } }.map { it.first }
        return temps.mapIndexedNotNull { i, t ->
            val next = temps.drop(i + 1).firstOrNull { it.timeMillis > t.timeMillis }?.timeMillis ?: Long.MAX_VALUE
            val stop = stopped.filter { it > t.timeMillis }.minOrNull() ?: Long.MAX_VALUE
            val length = t.durationMin
            if (length != null && length <= 0) null
            else Temp(t, t.timeMillis, minOf(next, stop, t.timeMillis + (length?.let { (it * 60_000).toLong() } ?: DAY)))
        }
    }

    /** The stretches where the basal was not the pattern's, up to [until]. */
    fun changes(rows: List<ExportRow>, until: Long): List<BasalSpan> {
        val rates = rates(rows)
        val times = rates.map { it.first }
        // A reported rate holds until the next one, a day at the longest.
        fun scheduled(t: Long): Double? {
            val i = times.binarySearch(t).let { if (it >= 0) it else -it - 2 }
            return rates.getOrNull(i)?.takeIf { t - it.first <= DAY }?.second
        }
        class Change(val start: Long, val end: Long, val stop: Boolean, val open: Boolean, val rate: (Double?) -> Double?)
        val changes = mutableListOf<Change>()
        temps(rows).forEach { (t, start, end) ->
            changes += Change(start, end, false, t.durationMin == null) { usual ->
                if (t.durationMin == null) null else t.basalFactor.let { share -> if (share == null) t.basalRateUPerH else usual?.let { it * share } }
            }
        }
        val stops = suspends(rows)
        // A suspend comes after them, so that it wins over a temporary basal still set.
        stops.forEach { (start, end, known) -> changes += Change(start, end, true, !known) { if (known) 0.0 else null } }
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
                val stopped = dose == null && change?.stop == true
                val open = dose == null && change?.open == true
                if (last != null && last.end == a && last.scheduled == usual && last.delivered == delivered && last.stopped == stopped && last.openEnd == open) out[out.lastIndex] = last.copy(end = b)
                else out += BasalSpan(a, b, usual, delivered, stopped, open)
            }
        }
        return out
    }

    /**
     * All the basal that ran, without gaps from the first known moment to [until] (decision D58): the pattern where nothing changed it, what
     * ran instead where something did. [BasalSpan.delivered] is null where nobody knows how much it was: before the first reported
     * rate, more than a day after the last one, in a change of unknown size, and after a stop until something shows that the pump gave again.
     */
    fun delivered(rows: List<ExportRow>, until: Long, changes: List<BasalSpan> = changes(rows, until)): List<BasalSpan> {
        val rates = rates(rows)
        val first = listOfNotNull(rates.firstOrNull()?.first, changes.firstOrNull()?.start).minOrNull() ?: return emptyList()
        val silent = silentAfterStop(rows)
        val cuts = (rates.flatMap { listOf(it.first, it.first + DAY + 1) } + changes.flatMap { listOf(it.start, it.end) } + silent.flatMap { listOf(it.first, it.last) } + first + until)
            .filter { it in first..until }.distinct().sorted()
        val out = mutableListOf<BasalSpan>()
        var rate = -1
        var change = 0
        cuts.zipWithNext().forEach { (a, b) ->
            while (rate + 1 < rates.size && rates[rate + 1].first <= a) rate++
            while (change < changes.size && changes[change].end <= a) change++
            val usual = rates.getOrNull(rate)?.takeIf { a - it.first <= DAY }?.second
            val span = (changes.getOrNull(change)?.takeIf { it.start <= a }?.copy(start = a, end = b) ?: BasalSpan(a, b, usual, usual))
                .let { s -> if (silent.any { a >= it.first && a < it.last }) s.copy(delivered = null, stopped = true, openEnd = true) else s }
            val last = out.lastOrNull()
            if (last != null && last.copy(start = a, end = b) == span) out[out.lastIndex] = last.copy(end = b) else out += span
        }
        return out
    }

    /**
     * After the two hours of a stop without a known end: until something shows that the pump gives again. That is its own word, a finished
     * bolus, an automatic dose, or a rate of a file, which tells what ran. A live answer's rate is the pattern's, whether it runs or not.
     */
    private fun silentAfterStop(rows: List<ExportRow>): List<LongRange> {
        val open = suspends(rows).filter { !it.third }
        if (open.isEmpty()) return emptyList()
        val gives = rows.filter { r -> r.isResume || r.source == ExportRow.SOURCE_CARELINK && when (r.kind) {
            ExportRow.KIND_BOLUS -> (r.insulinU ?: 0.0) > 0 && (r.deliveredFastU ?: r.insulinU!!) >= (r.programmedFastU ?: 0.0)
            ExportRow.KIND_BASAL_DELIVERY -> (r.insulinU ?: 0.0) > 0
            ExportRow.KIND_REPORTED_BASAL -> (r.basalRateUPerH ?: 0.0) > 0 && r.markerType != "BASAL_RATE"
            else -> false
        } }.map { it.timeMillis }.sorted()
        return open.mapNotNull { (start, end) ->
            val again = gives.firstOrNull { it > start } ?: Long.MAX_VALUE
            if (again > end) end..again else null
        }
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
