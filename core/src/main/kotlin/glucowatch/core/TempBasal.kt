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
    /** What makes two records the same temporary basal: the setting, and the same start or the same planned end. */
    data class Key(val start: Long, val minutes: Double, val rate: Double?, val percent: Double?, val ofProfile: Boolean) {
        val end get() = start + (minutes * 60_000.0).toLong()
        fun same(other: Key) = rate == other.rate && percent == other.percent && ofProfile == other.ofProfile &&
            (abs(start - other.start) <= START_SLACK_MS || abs(end - other.end) <= END_SLACK_MS)
    }

    const val START_SLACK_MS = 60_000L
    const val END_SLACK_MS = 120_000L

    /**
     * [fresh] with the temporary basals of [old] it lacks. One that [fresh] reports with a later start and the same
     * end (a running temporary basal read with only its remaining time starts "now" at every fetch) keeps the
     * earliest start seen. [key] is null for a record that sets no temporary basal.
     */
    fun <T> carry(old: List<T>, fresh: List<T>, key: (T) -> Key?): List<T> {
        val result = fresh.toMutableList()
        for (record in old) {
            val k = key(record) ?: continue
            val twin = result.indexOfFirst { key(it)?.same(k) == true }
            if (twin < 0) result += record
            else if (k.start < key(result[twin])!!.start - START_SLACK_MS) result[twin] = record
        }
        return result
    }

    /** [endedBy], for a caller that names it through this object. */
    fun List<Treatment>.ended(suspends: Collection<Long>): List<Treatment> = endedBy(suspends)

    fun key(t: Treatment): Key? = if (!t.startsTemp) null else Key(t.timeMillis, t.durationMinutes!!, t.basalRate, t.basalPercent, t.percentOfProfile)

    fun key(row: ExportRow): Key? {
        val minutes = row.durationMin?.takeIf { it > 0 } ?: return null
        if (row.kind != ExportRow.KIND_TEMP_BASAL || (row.basalRateUPerH == null && row.basalPercent == null)) return null
        return Key(row.timeMillis, minutes, row.basalRateUPerH, row.basalPercent, row.percentOfProfile == true)
    }
}
