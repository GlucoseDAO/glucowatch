package glucowatch.core

/**
 * The part of a dual or square wave bolus that a pump gives over time (issue #54): [Treatment.insulin] is what it gave,
 * evenly over [Treatment.durationMinutes] from its start. The direct part of a dual bolus is a bolus of its own.
 */
val Treatment.isExtended: Boolean get() = isBolus && (durationMinutes ?: 0.0) > 0

/** What an extended part that still runs was set to: [units] in [minutes]. */
data class ExtendedPlan(val units: Double, val minutes: Double)

object ExtendedBolus {
    /**
     * The doses of one bolus that started at [start]: its direct part, and its extended part over the time that ran.
     * How CareLink sends such a bolus has not been seen on a pump yet, so nothing goes by the bolus type's name, on which
     * other CareLink apps disagree: an amount above 0 and a duration above 0 make a part extended. Without a duration
     * the whole is one dose at [start], as every bolus was before.
     *
     * [effective] is the time it ran, when the pump says it; [upload] is when the pump last reported. Until the
     * [programmed] time is over, an amount below [planned] is what was given up to the upload. After it, such an
     * amount means a bolus cut short, which ran for its share of the time.
     */
    fun parts(start: Long, direct: Double?, extended: Double?, planned: Double?, programmed: Double?, effective: Double?,
        completed: Boolean?, upload: Long?, automatic: Boolean = false): List<Treatment> {
        fun Double?.amount() = this?.takeIf { it.isFinite() && it > 0 } ?: 0.0
        val fast = direct.amount()
        val slow = extended.amount()
        val ran = effective.amount()
        val whole = programmed.amount().takeIf { it > 0 } ?: ran
        if (slow == 0.0 || whole == 0.0) return listOfNotNull(Treatment(start, insulin = fast + slow, automatic = automatic).takeIf { it.insulin > 0 })
        val goal = planned.amount()
        val elapsed = upload?.let { (it - start) / 60_000.0 }?.takeIf { it > 0 }
        val short = goal > 0 && slow < goal - 0.001
        val running = short && completed != true && ran == 0.0 && elapsed != null && elapsed < whole
        val minutes = when {
            ran > 0 -> minOf(ran, whole)
            running -> elapsed!!
            short -> whole * slow / goal
            else -> whole
        }
        return listOfNotNull(Treatment(start, insulin = fast, automatic = automatic).takeIf { fast > 0 },
            Treatment(start, insulin = slow, automatic = automatic, durationMinutes = minutes,
                plan = if (running) ExtendedPlan(goal, whole) else null))
    }
}
