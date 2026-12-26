package glucowatch.core

import kotlin.math.abs

/**
 * Insulin or carbs logged in Nightscout (Careportal, AAPS, Trio, iAPS, Loop, xDrip+).
 * Basal delivery is distinct from boluses, even when a pump calls a basal pulse a bolus.
 * [insulin] is a delivered/logged dose in U, never a rate. Temp basal settings retain their
 * rate and duration; they are not converted into an assumed delivered dose. A bolus with a duration is the
 * extended part of a dual or square wave bolus ([isExtended]).
 */
data class Treatment(
    val timeMillis: Long,
    val insulin: Double = 0.0,
    val carbs: Double = 0.0,
    val automatic: Boolean = false,
    val insulinKind: InsulinKind = InsulinKind.BOLUS,
    val basalRate: Double? = null,
    /**
     * Nightscout percentage adjustment: 0 means unchanged, -100 means suspended.
     * When [percentOfProfile] is set, this is the pump's own percent of the scheduled basal
     * (100 means unchanged), which is how MiniMed reports a temporary basal.
     */
    val basalPercent: Double? = null,
    val durationMinutes: Double? = null,
    val percentOfProfile: Boolean = false,
    /** What an extended bolus that still runs was set to; null for everything else. */
    val plan: ExtendedPlan? = null,
    /** Set when the pump did not report how long an extended bolus runs or ran; null when it did, and for everything else. */
    val length: ExtendedLength? = null,
) {
    val isBasal get() = insulinKind == InsulinKind.BASAL
    /** A dose, or an extended one ([plan]) of which nothing was reported as given yet. */
    val isBolus get() = !isBasal && (insulin > 0 || plan != null)

    fun basalValue(): String = when {
        durationMinutes == 0.0 -> "ended"
        basalRate != null -> "${formatAmount(basalRate)} U/h"
        basalPercent != null -> if (percentOfProfile) "${formatAmount(basalPercent)}%"
            else "${if (basalPercent > 0) "+" else ""}${formatAmount(basalPercent)}%"
        else -> "${formatAmount(insulin)} U"
    }

    /** Still running: a temp with a rate or a percent whose duration has not finished. */
    fun tempRunningAt(now: Long): Boolean {
        val minutes = durationMinutes ?: return false
        if (minutes <= 0 || (basalRate == null && basalPercent == null)) return false
        return now < timeMillis + (minutes * 60_000.0).toLong()
    }

    /** "Temp basal on · 130% · 18m left", or the same with U/h when the pump was set in units. */
    fun activeTempLabel(now: Long): String {
        val end = timeMillis + (durationMinutes!! * 60_000.0).toLong()
        val leftMs = (end - now).coerceAtLeast(0)
        val left = if (leftMs < 60_000) "<1m" else formatAge(leftMs / 60_000)
        return "Temp basal on · ${basalValue()} · $left left"
    }

    /** Explicit units prevent a pump rate being read as a dose. A zero duration ends a temp. */
    fun basalDescription(): String = (when {
        durationMinutes != null -> "Temp basal "
        basalRate != null -> "Reported basal "
        else -> "Basal "
    }) + basalValue() +
        (durationMinutes?.takeIf { it > 0 }?.let { " for ${formatAmount(it)} min" } ?: "")
}

enum class InsulinKind { BOLUS, BASAL }

/** Insulin units or carb grams for display: 3.6, 12, 0.25 → "3.6", "12", "0.25". */
fun formatAmount(value: Double, decimals: Int = 2): String =
    java.math.BigDecimal(value).setScale(decimals, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

/** 35 min → "35m", 206 min → "3h 26m", like the watch face's own counters, for labels rebuilt on every refresh. */
fun formatAge(minutes: Long): String {
    val m = minutes.coerceAtLeast(0)
    return when {
        m < 60 -> "${m}m"
        m < 24 * 60 -> "${m / 60}h" + if (m % 60 > 0) " ${m % 60}m" else ""
        else -> "${m / (24 * 60)}d" + if (m / 60 % 24 > 0) " ${m / 60 % 24}h" else ""
    }
}

/**
 * Treatments of several sources in one list, oldest first. Matching boluses/carbs within two
 * minutes are kept once. Basal events require an exact timestamp so nearby delivered pulses
 * are never collapsed. A bolus that one source has in its direct and extended part replaces the same bolus as one dose
 * in another. Kinds, automation, rates and durations must agree. The first list wins.
 */
fun mergeTreatments(sources: List<List<Treatment>>): List<Treatment> {
    val kept = mutableListOf<Treatment>()
    for (t in ExtendedBolus.withoutWholeTwins(sources).flatten()) {
        val twin = kept.any {
            it.insulinKind == t.insulinKind && it.automatic == t.automatic &&
                it.basalRate == t.basalRate && it.basalPercent == t.basalPercent && it.durationMinutes == t.durationMinutes &&
                it.percentOfProfile == t.percentOfProfile &&
                abs(it.timeMillis - t.timeMillis) <= (if (t.isBasal) 0L else 2 * 60_000L) &&
                abs(it.insulin - t.insulin) < 0.005 && abs(it.carbs - t.carbs) < 0.5
        }
        if (!twin) kept += t
    }
    return kept.sortedBy { it.timeMillis }
}

/**
 * The last bolus the person gave. The direct and the extended part of one bolus count as one, with what they gave so far.
 * Where the pump reports nothing until the end, the amount is what was set, and [Treatment.plan] stays while it runs.
 */
fun List<Treatment>.lastManualBolus(now: Long = System.currentTimeMillis()): Treatment? {
    val last = lastOrNull { it.isBolus && !it.automatic && it.timeMillis <= now } ?: return null
    val parts = filter { it.isBolus && !it.automatic && it.timeMillis == last.timeMillis }
    if (parts.none { it.isExtended }) return last
    val open = parts.firstOrNull { it.plan != null && it.length != null }
        ?: return last.copy(insulin = parts.sumOf { it.insulin }, durationMinutes = null, plan = null, length = null)
    return last.copy(insulin = parts.sumOf { it.plan?.units ?: it.insulin }, durationMinutes = null, plan = open.plan.takeIf { open.extendedAt(now).running }, length = null)
}

fun List<Treatment>.lastBasal(now: Long = System.currentTimeMillis()): Treatment? =
    lastOrNull { it.isBasal && it.timeMillis <= now }

/**
 * The temporary basal still in force at [now]. A later temp replaces an earlier one.
 * A later event with duration 0 cancels it. A reported rate or a delivered pulse, which
 * have no duration, does not.
 */
fun List<Treatment>.activeTempBasal(now: Long = System.currentTimeMillis()): Treatment? {
    val last = lastOrNull { it.isBasal && it.durationMinutes != null && it.timeMillis <= now } ?: return null
    return last.takeIf { it.tempRunningAt(now) }
}

fun List<Treatment>.lastCarbs(now: Long = System.currentTimeMillis()): Treatment? =
    lastOrNull { it.carbs > 0 && it.timeMillis <= now }

/**
 * What a closed loop (AAPS, Trio, iAPS, OpenAPS, Loop) last reported to Nightscout.
 * [timeMillis] is when the loop computed [iob] and [cob]. [forecast] is the loop's own
 * prediction in mg/dL, one point every 5 minutes, and [forecastName] says which curve it is
 * (`COB`, `UAM`, `IOB`, `ZT` from oref, `Loop` from Loop).
 *
 * A value carried over from an older report ([mergedOnto]) keeps the time it was reported at ([iobMillis], [cobMillis],
 * [eventualMillis]), so a run of partial reports cannot keep it alive past its own [STALE_MINUTES] (issue #46).
 */
data class LoopStatus(
    val timeMillis: Long,
    val iob: Double? = null,
    val cob: Double? = null,
    val eventualMgdl: Double? = null,
    val forecast: List<PredictedPoint> = emptyList(),
    val forecastName: String? = null,
    val iobMillis: Long = timeMillis,
    val cobMillis: Long = timeMillis,
    val eventualMillis: Long = timeMillis,
) {
    fun ageMinutes(now: Long = System.currentTimeMillis()) = (now - timeMillis) / 60_000

    /** What may be shown as current at [now]: null once the loop is quiet, and without each value too old by its own time. */
    fun fresh(now: Long = System.currentTimeMillis()): LoopStatus? = if (isStale(now)) null else copy(
        iob = iob.takeIf { young(iobMillis, now) },
        cob = cob.takeIf { young(cobMillis, now) },
        eventualMgdl = eventualMgdl.takeIf { young(eventualMillis, now) },
    )

    /** Nightscout stops showing a loop's IOB and COB after 30 minutes; so does the watch. */
    fun isStale(now: Long = System.currentTimeMillis()) = now - timeMillis > STALE_MINUTES * 60_000L

    /**
     * The forecast as a [Prediction] from the latest reading up to [horizonMinutes], or null if it is too old.
     * Loops start their curve at the current glucose, so points within 2.5 minutes of the reading are dropped.
     */
    fun prediction(lastReadingMillis: Long, horizonMinutes: Int, now: Long = System.currentTimeMillis()): Prediction? {
        val start = forecast.firstOrNull()?.timeMillis ?: return null
        if (now - start > FORECAST_STALE_MINUTES * 60_000L) return null
        val end = lastReadingMillis + horizonMinutes * 60_000L + 150_000L
        val points = forecast.filter { it.timeMillis in (lastReadingMillis + 150_000L)..end }
        return if (points.isEmpty()) null else Prediction(MODEL_ID, points)
    }

    /**
     * Of each value the one reported last wins, by its own time: a report that lacks a value (iAPS splits each cycle in
     * two) keeps the older one with its time, and a value carried in a newer report yields to a fresher one of another
     * source. One already [STALE_MINUTES] behind the newer report is not carried.
     */
    fun mergedOnto(older: LoopStatus?): LoopStatus {
        if (older == null || older.timeMillis > timeMillis) return older?.mergedOnto(this) ?: this
        fun latest(mine: Double?, mineAt: Long, theirs: Double?, theirsAt: Long): Pair<Double?, Long> = when {
            theirs == null || !young(theirsAt, timeMillis) || (mine != null && mineAt >= theirsAt) -> mine to mineAt
            else -> theirs to theirsAt
        }
        val (iob, iobAt) = latest(iob, iobMillis, older.iob, older.iobMillis)
        val (cob, cobAt) = latest(cob, cobMillis, older.cob, older.cobMillis)
        val (eventual, eventualAt) = latest(eventualMgdl, eventualMillis, older.eventualMgdl, older.eventualMillis)
        val keepOld = young(older.timeMillis, timeMillis)
        return copy(
            iob = iob, iobMillis = iobAt, cob = cob, cobMillis = cobAt, eventualMgdl = eventual, eventualMillis = eventualAt,
            forecast = forecast.ifEmpty { if (keepOld) older.forecast else emptyList() },
            forecastName = if (forecast.isNotEmpty()) forecastName else older.forecastName.takeIf { keepOld },
        )
    }

    companion object {
        const val STALE_MINUTES = 30
        const val FORECAST_STALE_MINUTES = 15
        private fun young(reported: Long, at: Long) = at - reported <= STALE_MINUTES * 60_000L

        /** [Prediction.modelId] of a forecast taken from the loop; also the setting that selects it. */
        const val MODEL_ID = "loop"
    }
}
