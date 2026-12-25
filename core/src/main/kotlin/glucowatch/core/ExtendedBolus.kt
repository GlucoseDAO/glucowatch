package glucowatch.core

/**
 * The part of a dual or square wave bolus that a pump gives over time (issue #54): [Treatment.insulin] is what it gave,
 * evenly over [Treatment.durationMinutes] from its start. The direct part of a dual bolus is a bolus of its own.
 */
val Treatment.isExtended: Boolean get() = isBolus && ((durationMinutes ?: 0.0) > 0 || plan != null)

/** What an extended part that still runs was set to: [units] in [minutes]. */
data class ExtendedPlan(val units: Double, val minutes: Double)

/** Where an extended part stands: [units] given by [until]. [about] marks an amount worked out from the plan, not reported. */
data class ExtendedProgress(val units: Double, val until: Long, val running: Boolean, val about: Boolean) {
    /** "1.2 of 2 U so far", "about 1.4 of 2 U so far", or "2 U extended" once it is over. */
    fun label(plan: ExtendedPlan?): String = when {
        plan == null -> "${formatAmount(units, 1)} U extended"
        running -> "${if (about) "about " else ""}${formatAmount(units, 1)} of ${formatAmount(plan.units, 1)} U so far"
        else -> "${formatAmount(units, 1)} of ${formatAmount(plan.units, 1)} U at the last report"
    }
}

/**
 * How far an extended part is at [now]. Between two reports of the pump a running one is counted on at its planned rate
 * and marked as an estimate. Past its planned end, with no report since, only what was reported is said.
 */
fun Treatment.extendedAt(now: Long): ExtendedProgress {
    val reported = timeMillis + ((durationMinutes ?: 0.0) * 60_000).toLong()
    val set = plan ?: return ExtendedProgress(insulin, reported, false, false)
    val elapsed = (now - timeMillis) / 60_000.0
    if (elapsed >= set.minutes) return ExtendedProgress(insulin, reported, false, false)
    if (now <= reported) return ExtendedProgress(insulin, reported, true, false)
    val units = maxOf(insulin, set.units * elapsed / set.minutes)
    return ExtendedProgress(units, now, true, units - insulin >= 0.05)
}

/** "Extended bolus 2 U in 30 min", with what was given so far while it runs. */
fun Treatment.extendedDescription(now: Long): String {
    val set = plan ?: return "Extended bolus ${formatAmount(insulin)} U in ${formatAmount(durationMinutes ?: 0.0, 0)} min"
    return "Extended bolus ${formatAmount(set.units)} U in ${formatAmount(set.minutes, 0)} min, ${extendedAt(now).label(set)}"
}

object ExtendedBolus {
    /**
     * The doses of one bolus that started at [start]: its direct part, and its extended part over the time that ran.
     * How CareLink sends such a bolus has not been seen on a pump yet, so nothing goes by the bolus type's name, on which
     * other CareLink apps disagree: an amount above 0 and a duration above 0 make a part extended. Without a duration
     * the whole is one dose at [start], as every bolus was before.
     *
     * [effective] is the time it ran, when the pump says it; [upload] is when the pump last reported. Until the
     * [programmed] time is over, an amount below [planned] is what was given so far, and an [effective] time as long as
     * the programmed one only repeats it. After it, such an amount means a bolus cut short. Either way it ran for its
     * share of the time: insulin goes in evenly, so this needs no clock. A pump that reports the plan and nothing given
     * of it yet gives a running part of 0 U, whose
     * amount so far is counted from the plan ([extendedAt]).
     */
    fun parts(start: Long, direct: Double?, extended: Double?, planned: Double?, programmed: Double?, effective: Double?,
        completed: Boolean?, upload: Long?, automatic: Boolean = false): List<Treatment> {
        fun Double?.amount() = this?.takeIf { it.isFinite() && it > 0 } ?: 0.0
        val fast = direct.amount()
        val slow = extended.amount()
        // Some fields of an answer come in milliseconds: no bolus runs longer than a day.
        fun Double?.minutes() = amount().let { if (it > 24 * 60) it / 60_000.0 else it }
        val ran = effective.minutes()
        val whole = programmed.minutes().takeIf { it > 0 } ?: ran
        val goal = planned.amount()
        val elapsed = upload?.let { (it - start) / 60_000.0 }?.takeIf { it > 0 }
        val short = goal > 0 && slow < goal - 0.001
        val running = short && !(completed == true || (completed == null && ran > 0 && ran < whole)) && elapsed != null && elapsed < whole
        if (whole == 0.0 || (slow == 0.0 && !running)) return listOfNotNull(Treatment(start, insulin = fast + slow, automatic = automatic).takeIf { it.insulin > 0 })
        val minutes = when {
            running -> whole * slow / goal
            ran > 0 -> minOf(ran, whole)
            short -> whole * slow / goal
            else -> whole
        }
        return listOfNotNull(Treatment(start, insulin = fast, automatic = automatic).takeIf { fast > 0 },
            Treatment(start, insulin = slow, automatic = automatic, durationMinutes = minutes,
                plan = if (running) ExtendedPlan(goal, whole) else null))
    }

    /** One bolus as the person set it: the places in a list of its parts, what they gave, and what they will give. */
    class Whole(val parts: List<Int>, val given: Double, val planned: Double)

    /** The boluses in [doses] that have an extended part, each with the direct part of the same moment. */
    fun wholes(doses: List<Treatment>): List<Whole> = doses.indices.filter { doses[it].isBolus }
        .groupBy { doses[it].timeMillis to doses[it].automatic }.values.filter { at -> at.any { doses[it].isExtended } }.map { at ->
            Whole(at, at.sumOf { doses[it].insulin }, at.sumOf { doses[it].plan?.units ?: doses[it].insulin })
        }

    /**
     * [sources] without the boluses that another source has split into its parts: one site keeps a dual bolus as a single
     * dose where the pump tells both. The split one says more, so it stays. While it still runs, the other may hold
     * what was given or the whole plan. Any other amount is a dose of its own: one shown twice for a while is better than
     * a real one hidden.
     */
    fun withoutWholeTwins(sources: List<List<Treatment>>): List<List<Treatment>> {
        val split = sources.map { list -> wholes(list).map { list[it.parts.first()] to it } }
        if (split.all { it.isEmpty() }) return sources
        return sources.mapIndexed { i, list ->
            val open = split.filterIndexed { j, _ -> j != i }.flatten().toMutableList()
            val own = split[i].flatMap { it.second.parts }.toSet()
            list.mapIndexedNotNull { place, dose ->
                if (!dose.isBolus || place in own) return@mapIndexedNotNull dose
                val twin = open.filter { (first, whole) ->
                    first.automatic == dose.automatic && kotlin.math.abs(first.timeMillis - dose.timeMillis) <= 2 * 60_000L &&
                        (kotlin.math.abs(whole.given - dose.insulin) < 0.005 || kotlin.math.abs(whole.planned - dose.insulin) < 0.005)
                }.minByOrNull { (first, _) -> kotlin.math.abs(first.timeMillis - dose.timeMillis) } ?: return@mapIndexedNotNull dose
                open -= twin
                dose.copy(insulin = 0.0).takeIf { it.carbs > 0 }
            }
        }
    }
}
