package glucowatch.core

import kotlin.math.abs
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Conditional observed-response points, recomputed as CGM arrives. These are not therapy
 * settings. All insulin that ran counts, boluses and basal alike, and the values set in the pump are never used (decision D58): they
 * are what the result is compared with. What the body makes on its own is therefore inside the result, which comes out lower
 * than settings that rest on a basal covering it. The 10/75/360-minute triangular action is an approximation.
 * See https://loopkit.github.io/loopdocs/operation/algorithm/prediction/ for the balance model.
 */
object InsulinResponse {
    const val HOUR = 3_600_000L
    data class Estimate(val time: Long, val isf: Double? = null, val icr: Double? = null, val count: Int = 1,
        val windowStart: Long = time, val effectiveU: Double = 0.0, val glucoseChange: Double = 0.0,
        val carbsG: Double? = null, val method: String = "response", val provisional: Boolean = true,
        /** The part of [effectiveU] that came from the basal. */
        val effectiveBasalU: Double = 0.0,
        /** Basal units above and below the pump's own pattern in this window and the 6 h before it, to show that it changed. */
        val basalAboveU: Double = 0.0, val basalBelowU: Double = 0.0) {
        val basalNetU get() = basalAboveU - basalBelowU
        val basalChanged get() = basalAboveU >= .05 || basalBelowU >= .05
        val minutes get() = (time - windowStart) / 60_000
    }
    data class Appearance(val time: Long, val mealTime: Long, val loggedG: Double, val apparentG: Double,
        val effectiveU: Double, val glucoseChange: Double, val baselineIsf: Double, val baselineIcr: Double)
    /** Why a dose or a meal gave no point. */
    enum class Reason(val text: String) {
        TOO_RECENT("too recent: a correction needs 90 min, a meal 3 h"),
        NO_START("no sensor reading at the dose or meal"),
        HISTORY("no sensor history for the 6 h before"),
        GAP("gaps in the sensor readings"),
        FOOD("another meal within 6 h"),
        EXERCISE("exercise within 6 h"),
        DISCONNECTED("pump disconnected"),
        UNCONFIRMED("a bolus not confirmed as delivered"),
        BASAL("the basal that ran is not known for all of it"),
        NO_ISF("no ISF from a correction in the two weeks before, and glucose did not come back to its start"),
        NO_MATCH("glucose did not move the way the insulin alone would explain")
    }
    /** One dose without food ([food] false) or one meal, and why it gave no point; null when it gave one. */
    data class Window(val time: Long, val food: Boolean, val reason: Reason?)
    data class Result(val estimates: List<Estimate>, val appearance: List<Appearance>, val excluded: Int,
        val noPointsReason: String? = null, val windows: List<Window> = emptyList(), val basalChanges: List<BasalSpan> = emptyList()) {
        fun exportRows() = estimates.map { e -> ExportRow(e.time, "response_model",
            if (e.isf != null) "isf_response_estimate" else "icr_response_estimate",
            value = e.isf ?: e.icr, valueUnit = if (e.isf != null) "mg/dL/U" else "g/U",
            detail = buildJsonObject {
                put("window_start_millis", e.windowStart); put("observed_at_millis", e.time)
                put("model_effective_insulin_u", e.effectiveU); put("glucose_change_mgdl", e.glucoseChange)
                e.carbsG?.let { put("logged_carbs_g", it) }; put("method", e.method); put("provisional", e.provisional)
                put("model_effective_basal_u", e.effectiveBasalU)
                put("basal_above_pattern_u", e.basalAboveU); put("basal_below_pattern_u", e.basalBelowU)
                put("assumptions", "Triangular 6h insulin action; all delivered insulin counted, boluses and basal; pump settings not used; logged meals complete; not a dose recommendation")
            }.toString()) } + appearance.map { a -> ExportRow(a.time, "response_model", "apparent_carb_absorption",
            value = a.apparentG, valueUnit = "g", detail = buildJsonObject {
                put("meal_time_millis", a.mealTime); put("logged_carbs_g", a.loggedG); put("model_effective_insulin_u", a.effectiveU)
                put("glucose_change_mgdl", a.glucoseChange); put("baseline_isf_mgdl_per_u", a.baselineIsf); put("baseline_icr_g_per_u", a.baselineIcr)
                put("method", "ICE * ICR / ISF; triangular 6h action model; pump basal pattern neutral, basal above or below it counted as insulin; apparent appearance, not measured absorption")
            }.toString()) }
    }
    fun effect(minutes: Double): Double {
        val t = minutes - 10; val peak = 65.0; val duration = 350.0
        return when { t <= 0 -> 0.0; t >= duration -> 1.0; t <= peak -> t*t/(peak*duration)
            else -> 1 - (duration-t)*(duration-t)/((duration-peak)*duration) }
    }
    private fun <T> between(items: List<T>, from: Long, until: Long, time: (T)->Long): List<T> {
        fun bound(target: Long, inclusive: Boolean): Int {
            var lo=0; var hi=items.size
            while(lo<hi) { val mid=(lo+hi)/2; val t=time(items[mid]); if(t<target || inclusive&&t==target) lo=mid+1 else hi=mid }
            return lo
        }
        return items.subList(bound(from,false),bound(until,true))
    }
    fun analyse(rows: List<ExportRow>, readings: List<GlucoseReading>, nowMillis: Long = Long.MAX_VALUE): Result {
        val glucose = readings.filter { it.timeMillis <= nowMillis }.distinctBy { it.timeMillis }.sortedBy { it.timeMillis }
        if (glucose.isEmpty()) return Result(emptyList(), emptyList(), 0, "Waiting for sensor readings.")
        val cutoff = minOf(nowMillis, glucose.last().timeMillis)
        val events = rows.filter { it.timeMillis <= cutoff }
        val records = BolusLedger.records(events)
        val nativeDeliveries = events.filter { it.kind == ExportRow.KIND_BOLUS && it.insulinU != null }
            .groupBy { it.bolusId to BolusLedger.extended(it) }
        fun confirmedAt(r: ExportRow): Long = if (r.bolusId == null) r.timeMillis else
            nativeDeliveries[r.bolusId to BolusLedger.extended(r)].orEmpty()
                .filter { it.timeMillis - r.timeMillis in 0..43_200_000L }.minOfOrNull { it.timeMillis } ?: r.timeMillis
        data class Pulse(val time: Long, val units: Double, val knownAt: Long)
        val pulses = records.filter { it.insulinU != null && it.insulinU > 0 }.flatMap { r ->
            if (BolusLedger.extended(r) && r.durationMin != null && r.durationMin > 0) {
                val n = kotlin.math.ceil(r.durationMin/5).toInt().coerceIn(1,288)
                (0 until n).map { i -> Pulse(r.timeMillis + ((i+.5)*r.durationMin*60_000/n).toLong(), r.insulinU!!/n, confirmedAt(r)) }
            } else listOf(Pulse(r.timeMillis, r.insulinU!!, confirmedAt(r)))
        }.sortedBy { it.time }
        // Decision D52: a basal change does not drop a window. Decision D58: all the basal that ran is insulin like any other.
        val basalChanges = BasalDelivery.changes(events, cutoff)
        fun pieces(s: BasalSpan, units: Double): List<Pulse> {
            val n = kotlin.math.ceil((s.end - s.start) / 300_000.0).toInt().coerceAtLeast(1)
            return (0 until n).map { i -> val at = s.start + ((i + .5) * (s.end - s.start) / n).toLong(); Pulse(at, units / n, at) }
        }
        val beside = basalChanges.filter { !it.unknown }.flatMap { pieces(it, it.netU) }.sortedBy { it.time }
        val ran = BasalDelivery.delivered(events, cutoff, basalChanges)
        val basal = ran.filter { (it.delivered ?: 0.0) > 0 }.flatMap { pieces(it, it.delivered!! * (it.end - it.start) / HOUR) }
        // Where the known basal has a hole: before its first moment, after its last, and wherever a span does not say how much ran.
        val holes = ran.filter { it.delivered == null }
        fun basalKnown(a: Long, b: Long) = ran.isNotEmpty() && ran.first().start <= a && ran.last().end >= b && holes.none { it.start < b && it.end > a }
        val meals = ReportMeal.read(events)
        val confounds = events.filter { it.kind in setOf("workout_start", "pump_disconnected") }
        val settings = events.filter { (it.pumpIsfMgdlPerU ?: 0.0)>0 || (it.pumpIcrGPerU ?: 0.0)>0 }.sortedBy { it.timeMillis }
        val exercise = confounds.filter { it.kind == "workout_start" }.map { row ->
            row.timeMillis to (row.durationMin?.let { row.timeMillis + (it*60_000).toLong() } ?: (row.timeMillis + InsulinAnalytics.DAY))
        }
        val windows = mutableListOf<Window>()
        val estimates = mutableListOf<Estimate>(); val appearances = mutableListOf<Appearance>(); var excluded = 0
        fun nearest(t: Long) = between(glucose,t-450_000,t+450_000) { it.timeMillis }.minByOrNull { abs(it.timeMillis-t) }
        fun effective(a: Long, b: Long, vararg lists: List<Pulse>) = lists.sumOf { list -> between(list,a-6*HOUR+1,b-1) { it.time }.filter { it.knownAt <= b }
            .sumOf { it.units*(effect((b-it.time)/60_000.0)-effect((a-it.time)/60_000.0)) } }
        /** Adds what the basal did in the window and the 6 h before it. */
        fun Estimate.withBasal(): Estimate {
            val near = between(beside,windowStart-6*HOUR+1,time-1) { it.time }
            return copy(effectiveBasalU = effective(windowStart,time,basal),
                basalAboveU = near.sumOf { it.units.coerceAtLeast(0.0) }, basalBelowU = near.sumOf { (-it.units).coerceAtLeast(0.0) })
        }
        fun problem(a: Long, b: Long): Reason? {
            if (glucose.first().timeMillis > a-6*HOUR+450_000) return Reason.HISTORY
            if (WorkoutAnnotations.disconnected(confounds.filter { it.timeMillis <= b }, a-6*HOUR, b)) return Reason.DISCONNECTED
            if (exercise.any { (start, end) -> start <= b && end >= a-6*HOUR }) return Reason.EXERCISE
            if (between(records,a-6*HOUR,b) { it.timeMillis }.any { it.insulinU == null || confirmedAt(it) > b }) return Reason.UNCONFIRMED
            if (!basalKnown(a-6*HOUR, b)) return Reason.BASAL
            val samples = between(glucose,a,b) { it.timeMillis }
            return Reason.GAP.takeIf { samples.size < ((b-a)/300_000.0+1)*.8 || samples.zipWithNext().any { it.second.timeMillis-it.first.timeMillis > 900_000 } }
        }
        fun clear(a: Long, b: Long) = problem(a,b) == null
        /** Notes what became of one dose or meal: the first thing that stood in the way, when nothing came of it. */
        fun close(a: Long, food: Boolean, gave: Boolean, first: Reason?, shortest: Long) {
            windows += Window(a, food, if (gave) null else first ?: if (cutoff < a+shortest) Reason.TOO_RECENT else Reason.GAP)
        }
        // Each point ends at a real CGM timestamp; no future CGM, delivery or setting is used.
        records.filter { it.insulinU != null && it.insulinU > 0 }.forEach { dose ->
            val a = dose.timeMillis
            // A dose with food is that meal's: it is no correction that failed.
            val withFood = meals.any { it.timeMillis in (a-HOUR/2)..(a+HOUR/2) }
            val before = nearest(a) ?: run { if (!withFood) windows += Window(a, false, Reason.NO_START); return@forEach }
            val had = estimates.size; var first: Reason? = null
            between(glucose,a+90*60_000,a+4*HOUR) { it.timeMillis }.forEach observation@ { after ->
                val b = after.timeMillis
                val problem = if (meals.any { it.timeMillis in (a-6*HOUR)..b }) Reason.FOOD else problem(a,b)
                if (problem != null) { if (first == null) first = problem; return@observation }
                val used = effective(a,b,pulses,basal); val delta = (after.mgdl-before.mgdl).toDouble(); val ratio = -delta/used
                if (!(used > .25 && ratio in 5.0..400.0)) { if (first == null) first = Reason.NO_MATCH } else estimates += Estimate(b, isf=ratio, windowStart=a,
                    effectiveU=used, glucoseChange=delta, method="isolated_correction_response", provisional=b-a<4*HOUR).withBasal()
            }
            if (!withFood) close(a, false, estimates.size > had, first, 90*60_000L)
        }
        meals.forEach { meal ->
            val a = meal.timeMillis; val before = nearest(a) ?: run { windows += Window(a, true, Reason.NO_START); return@forEach }
            var first: Reason? = null
            val nativeIsf = between(settings,a-InsulinAnalytics.DAY,a) { it.timeMillis }.lastOrNull { (it.pumpIsfMgdlPerU ?: 0.0)>0 }?.pumpIsfMgdlPerU
            // Only one the readings gave: the pump's own would put the settings into the result they are compared with (D58).
            val isf = estimates.filter { it.isf != null && it.time <= a && it.time >= a-14*InsulinAnalytics.DAY }
                .maxByOrNull { it.time }?.isf
            val priorCount = estimates.size
            between(glucose,a+3*HOUR,a+6*HOUR) { it.timeMillis }.forEach observation@ { after ->
                val b = after.timeMillis
                val problem = if (meals.any { it != meal && it.timeMillis in (a-6*HOUR)..b }) Reason.FOOD else problem(a,b)
                if (problem != null) { if (first == null) first = problem; return@observation }
                val used = effective(a,b,pulses,basal); val delta = (after.mgdl-before.mgdl).toDouble()
                val denominator = if (isf != null && isf > 0) used+delta/isf else if (abs(delta)<=15) used else { if (first == null) first = Reason.NO_ISF; return@observation }
                val ratio = meal.grams/denominator
                if (!(used > .25 && denominator > 0 && ratio in 1.0..200.0)) { if (first == null) first = Reason.NO_MATCH } else estimates += Estimate(b, icr=ratio, windowStart=a,
                    effectiveU=used, glucoseChange=delta, carbsG=meal.grams,
                    method=if (isf != null) "meal_balance_observed_isf" else "meal_return_to_baseline",
                    provisional=b-a<6*HOUR).withBasal()
            }
            if (estimates.size == priorCount) excluded++
            close(a, true, estimates.size > priorCount, first, 3*HOUR)
            // Appearance is separate: it reads a meal with the pump's own settings, and those rest on a basal pattern that keeps
            // glucose level. So here, and only here, the basal counts by what it did beside the pattern.
            val nativeIcr = between(settings,a-InsulinAnalytics.DAY,a) { it.timeMillis }.lastOrNull { (it.pumpIcrGPerU ?: 0.0)>0 }?.pumpIcrGPerU
            if (nativeIsf != null && nativeIsf > 0 && nativeIcr != null && nativeIcr > 0) for (m in 15..240 step 15) {
                val end = a+m*60_000L
                val point = nearest(end)?.takeIf { it.timeMillis <= cutoff && it.timeMillis >= end-450_000 } ?: continue
                if (end > cutoff || !clear(a,point.timeMillis) || meals.any { it!=meal && it.timeMillis in (a-6*HOUR)..point.timeMillis }) continue
                val consumed = effective(a,point.timeMillis,pulses,beside); val delta = (point.mgdl-before.mgdl).toDouble()
                appearances += Appearance(point.timeMillis,a,meal.grams,nativeIcr*(delta/nativeIsf+consumed),consumed,delta,nativeIsf,nativeIcr)
            }
        }
        val points = estimates.distinctBy { Triple(it.time,it.isf!=null,it.windowStart) }.sortedBy { it.time }
        val reason = if (points.isNotEmpty()) null else if (records.none { (it.insulinU ?: 0.0)>0 }) "Waiting for confirmed pump boluses."
            else "Waiting for an eligible response window: correction 90 min, meal 3 h, with CGM coverage and no overlapping meals or exercise."
        return Result(points, appearances, excluded, reason, windows.sortedBy { it.time }, basalChanges)
    }
}
