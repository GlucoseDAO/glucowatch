package glucowatch.core

import kotlin.math.abs

/**
 * A temporary basal as an interval (issue #41): set at [start] to run until [plannedEnd], and ended at [actualEnd]
 * when a cancel, a newer temporary basal or a pump suspend came first. Exactly one of [rate], in U/h, and [factor],
 * the share of the scheduled rate (1.3 for a pump's 130 %), is set. It is a setting: what the pump delivered needs
 * its own evidence.
 */
data class TempBasal(val start: Long, val plannedEnd: Long, val actualEnd: Long? = null, val rate: Double? = null, val factor: Double? = null) {
    val end: Long get() = actualEnd ?: plannedEnd
    fun runningAt(at: Long): Boolean = at >= start && at < end

    /** U/h. A percentage stays unknown without the rate scheduled at that time; it is never guessed. */
    fun unitsPerHour(scheduled: Double?): Double? = rate ?: scheduled?.takeIf { it.isFinite() && it >= 0 }?.let { it * factor!! }

    /** "1.25 U/h", "130%", or "130% · 1.3 U/h" when the scheduled rate is known. */
    fun setting(scheduled: Double? = null): String = rate?.let { "${formatAmount(it)} U/h" }
        ?: ("${formatAmount(factor!! * 100)}%" + (unitsPerHour(scheduled)?.let { " · ${formatAmount(it)} U/h" } ?: ""))
}

/**
 * A temporary basal as a chart marks it (Livia, 2026-12-27): from [start] to the end it really had, with [change] 1 above
 * the pattern's rate, -1 below it, 0 the same, null when the pattern's rate is not known, and never guessed.
 */
data class BasalSector(val start: Long, val end: Long, val change: Int?, val stopped: Boolean, val label: String)

/** The temporary basals to mark, oldest first; [profiles] and the rates the pump reported tell a U/h setting's direction. */
fun List<Treatment>.basalSectors(profiles: List<BasalProfile>): List<BasalSector> {
    val reported = filter { it.isBasal && it.durationMinutes == null && it.basalRate != null && it.insulin == 0.0 }.sortedBy { it.timeMillis }
    return tempBasals().filter { it.end > it.start }.map { temp ->
        val usual = profiles.lastOrNull { it.effective <= temp.start }?.rate(temp.start)?.toDouble()
            ?: reported.lastOrNull { it.timeMillis <= temp.start && temp.start - it.timeMillis <= 86_400_000L }?.basalRate
        val share = temp.factor ?: usual?.takeIf { it > 0 }?.let { temp.rate!! / it }
        val stopped = temp.factor == 0.0 || temp.rate == 0.0
        val change = if (stopped) -1 else share?.let { if (it > 1.005) 1 else if (it < .995) -1 else 0 }
        val amount = temp.rate?.let { "${formatAmount(it)} U/h" } ?: "${formatAmount(temp.factor!! * 100, 0)} %"
        BasalSector(temp.start, temp.end, change, stopped, listOfNotNull(when (change) { 1 -> "▲"; -1 -> "▼"; else -> null }, amount).joinToString(" "))
    }
}

/** A basal event that sets or ends a temporary basal: it has a duration, and a zero one only ends. */
val Treatment.endsTemp: Boolean get() = isBasal && durationMinutes != null
val Treatment.startsTemp: Boolean get() = endsTemp && durationMinutes!! > 0 && (basalRate != null || basalPercent != null)

/**
 * The temporary basals of a treatment list, oldest first, each with the end it really had: a later temporary basal
 * or an event of zero duration (a cancel, or a suspend that [endedBy] turned into one) inside its planned time ends
 * it there.
 */
fun List<Treatment>.tempBasals(): List<TempBasal> {
    val out = ArrayList<TempBasal>()
    for (t in filter { it.endsTemp }.sortedBy { it.timeMillis }) {
        out.lastOrNull()?.takeIf { t.timeMillis > it.start && t.timeMillis < it.end }?.let { out[out.lastIndex] = it.copy(actualEnd = t.timeMillis) }
        if (!t.startsTemp) continue
        val factor = t.basalPercent?.let { if (t.percentOfProfile) it / 100 else 1 + it / 100 }
        out += TempBasal(t.timeMillis, t.timeMillis + (t.durationMinutes!! * 60_000.0).toLong(),
            rate = t.basalRate, factor = factor.takeIf { t.basalRate == null })
    }
    return out
}

/**
 * What is said about basal now when a temporary basal still runs, whatever pulse or reported rate came after it:
 * "Temp basal on · 130% · 1.3 U/h · 18m left". Null when none runs. [scheduled] is the rate scheduled now, if known.
 */
fun List<Treatment>.basalNow(now: Long, scheduled: Double?): String? {
    val temp = filter { it.timeMillis <= now }.tempBasals().lastOrNull()?.takeIf { it.runningAt(now) } ?: return null
    val leftMs = temp.end - now
    return "Temp basal on · ${temp.setting(scheduled)} · ${if (leftMs < 60_000) "<1m" else formatAge(leftMs / 60_000)} left"
}

/**
 * A pump suspend ends a temporary basal that was running: the first of [suspends] inside each one is added as an
 * event of zero duration, the form a cancel already has. A suspend with nothing running adds nothing, and a second
 * call with the same times adds nothing more.
 */
fun List<Treatment>.endedBy(suspends: Collection<Long>): List<Treatment> {
    if (suspends.isEmpty()) return this
    val cancels = tempBasals().mapNotNull { temp -> suspends.filter { it > temp.start && it < temp.end }.minOrNull() }
        .map { Treatment(it, insulinKind = InsulinKind.BASAL, durationMinutes = 0.0) }
    return if (cancels.isEmpty()) this else (this + cancels).sortedBy { it.timeMillis }
}

/**
 * A source that answers with its whole last day replaces that day on each sync. A temporary basal the source showed
 * only while it ran (CareLink's `tempBasal` object, with no marker in the history) would vanish with the next
 * answer, so it is carried over.
 */
object TempBasals {
    /** One record of a temporary basal: its setting, its start and its planned length. */
    data class Key(val start: Long, val minutes: Double, val rate: Double?, val percent: Double?, val ofProfile: Boolean) {
        val end get() = start + (minutes * 60_000.0).toLong()

        /**
         * The same temporary basal read twice: the same setting, and the same start, or the same planned end with
         * nothing in [ends] (a cancel, a suspend) between the two starts. One that was stopped and one set after the
         * stop are two, even when they were planned to end together.
         */
        fun same(other: Key, ends: Collection<Long>): Boolean {
            if (rate != other.rate || percent != other.percent || ofProfile != other.ofProfile) return false
            // A stop between the two starts comes first: seconds apart or not, the second was set anew.
            val first = minOf(start, other.start); val second = maxOf(start, other.start)
            if (ends.any { it > first && it <= second }) return false
            return abs(start - other.start) <= START_SLACK_MS || abs(end - other.end) <= END_SLACK_MS
        }
    }

    const val START_SLACK_MS = 60_000L
    const val END_SLACK_MS = 120_000L

    /**
     * [fresh] with the temporary basals of [old] it lacks, each kept once. Of two records of one temporary basal the
     * earliest start stays (a running one read with only its remaining time starts "now" at every fetch), and at
     * the same start the [richer] one (a marker with its raw fields, over a snapshot). [key] is null for a record
     * that sets no temporary basal; such records of [fresh] pass through, those of [old] do not.
     */
    fun <T> carry(old: List<T>, fresh: List<T>, key: (T) -> Key?, ends: Collection<Long> = emptyList(), richer: (T) -> Boolean = { false }): List<T> {
        val kept = ArrayList<T>()
        for (record in (old + fresh).filter { key(it) != null }.sortedBy { key(it)!!.start }) {
            val k = key(record)!!
            val twin = kept.indexOfFirst { key(it)!!.same(k, ends) }
            if (twin < 0) kept += record
            else if (abs(key(kept[twin])!!.start - k.start) <= START_SLACK_MS && richer(record) && !richer(kept[twin])) kept[twin] = record
        }
        return fresh.filter { key(it) == null } + kept
    }

    /**
     * The treatments of the day a source replaced (issue #41): [fresh], with the temporary basals and their ends
     * that [old] knew and [fresh] no longer shows, and each temporary basal ended by a suspend that ran into it.
     */
    fun replaceDay(old: List<Treatment>, fresh: List<Treatment>, suspends: Collection<Long>): List<Treatment> {
        fun stops(list: List<Treatment>) = list.filter { it.endsTemp && !it.startsTemp }
        val known = stops(fresh).map { it.timeMillis }.toSet()
        val stopped = stops(old).filter { it.timeMillis !in known }
        val ends = (stops(old) + stops(fresh)).map { it.timeMillis } + suspends
        return (carry(old, fresh, ::key, ends) + stopped).sortedBy { it.timeMillis }.endedBy(suspends)
    }

    /**
     * The end of a temporary basal that [treatments] have running at [none], when the source said by then that none
     * runs: a cancel CareLink shows no event for. Null when nothing was running, it had just begun, or its planned
     * end is as near as the reading is exact.
     */
    fun endedEarly(treatments: List<Treatment>, none: Long): Treatment? {
        val running = treatments.filter { it.timeMillis <= none }.tempBasals().lastOrNull()?.takeIf { it.runningAt(none) } ?: return null
        if (none - running.start <= START_SLACK_MS || running.end - none <= END_SLACK_MS) return null
        return Treatment(none, insulinKind = InsulinKind.BASAL, durationMinutes = 0.0)
    }

    /** The same for export rows: a temporary basal, its cancel and a suspend stay once the source stops showing them. */
    fun replaceDay(old: List<ExportRow>, fresh: List<ExportRow>): List<ExportRow> {
        fun stop(row: ExportRow) = row.isSuspend || (row.kind == ExportRow.KIND_TEMP_BASAL && key(row) == null)
        val known = fresh.filter(::stop).map { it.identity() }.toSet()
        val stopped = old.filter { stop(it) && it.identity() !in known }
        val ends = (old + fresh).filter(::stop).map { it.timeMillis }
        // When delivery went on is told once, by the answer after the stop.
        val resumed = old.filter { it.isResume && it.identity() !in fresh.filter(ExportRow::isResume).map(ExportRow::identity) }
        return carry(old, fresh, ::key, ends) { it.detail != null } + stopped + resumed
    }

    /**
     * Each temporary basal with what a chart writes on it: "130%" with no schedule, "130% · 1.3 U/h" with one, and
     * "150% · 1.2 to 1.5 U/h", the lowest and the highest, when the scheduled rate changed while it ran.
     */
    fun List<Treatment>.bars(profiles: List<BasalProfile>): List<Pair<TempBasal, String>> = tempBasals().map { temp ->
        fun scheduled(at: Long) = profiles.lastOrNull { it.effective <= at }?.rate(at)?.toDouble()
        // The rate at the start and at every change of the schedule inside the interval, a new profile included.
        val changes = profiles.flatMap { listOf(it.effective) + it.boundaries(temp.start, temp.end) }.filter { it > temp.start && it < temp.end }
        val rates = (listOf(temp.start) + changes).map { temp.unitsPerHour(scheduled(it)) }
        temp to if (temp.rate != null || rates.any { it == null } || rates.distinct().size == 1) temp.setting(scheduled(temp.start))
            else "${formatAmount(temp.factor!! * 100)}% · ${formatAmount(rates.minOf { it!! })} to ${formatAmount(rates.maxOf { it!! })} U/h"
    }

    /** [basalSectors], for a caller that names it through this object. */
    fun List<Treatment>.sectors(profiles: List<BasalProfile> = emptyList()): List<BasalSector> = basalSectors(profiles)

    /** [endedBy], for a caller that names it through this object. */
    fun List<Treatment>.ended(suspends: Collection<Long>): List<Treatment> = endedBy(suspends)

    fun key(t: Treatment): Key? = if (!t.startsTemp) null else Key(t.timeMillis, t.durationMinutes!!, t.basalRate, t.basalPercent, t.percentOfProfile)

    fun key(row: ExportRow): Key? {
        val minutes = row.durationMin?.takeIf { it > 0 } ?: return null
        if (row.kind != ExportRow.KIND_TEMP_BASAL || (row.basalRateUPerH == null && row.basalPercent == null)) return null
        return Key(row.timeMillis, minutes, row.basalRateUPerH, row.basalPercent, row.percentOfProfile == true)
    }
}
