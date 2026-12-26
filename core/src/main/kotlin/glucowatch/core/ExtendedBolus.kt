package glucowatch.core

/**
 * The part of a dual or square wave bolus that a pump gives over time (issue #54): [Treatment.insulin] is what it gave,
 * evenly over [Treatment.durationMinutes] from its start. The direct part of a dual bolus is a bolus of its own.
 */
val Treatment.isExtended: Boolean get() = isBolus && ((durationMinutes ?: 0.0) > 0 || plan != null)

/** What an extended part that still runs was set to: [units] in [minutes]. */
data class ExtendedPlan(val units: Double, val minutes: Double)

/**
 * Set where the pump did not report how long an extended bolus runs or ran. CareLink does not for a MiniMed 780G, and it
 * gives 0 U for both parts until the bolus is over (a log of December 2026). [Treatment.length] on the direct part says
 * that its amount is the one set, not yet reported as given.
 */
enum class ExtendedLength {
    /** The usual [ExtendedBolus.USUAL_MINUTES], until the pump says that it is over (Livia, 2026-12-26). */
    ASSUMED,
    /** Worked out from the time left on the banner the pump shows while it runs. */
    BANNER,
    /** Its end was seen: one answer said that it runs, and the next, a few minutes later, that it was over. */
    SEEN,
}

/** Where an extended part stands: [units] given by [until]. [about] marks an amount worked out from the plan, not reported. */
data class ExtendedProgress(val units: Double, val until: Long, val running: Boolean, val about: Boolean) {
    /** "1.2 of 2 U so far", "about 1.4 of 2 U so far", or "2 U extended" once it is over. */
    fun label(plan: ExtendedPlan?): String = when {
        plan == null -> "${formatAmount(units, 1)} U extended"
        !running && about -> "about ${formatAmount(units, 1)} U, end not reported"
        running -> "${if (about) "about " else ""}${formatAmount(units, 1)} of ${formatAmount(plan.units, 1)} U so far"
        else -> "${formatAmount(units, 1)} of ${formatAmount(plan.units, 1)} U at the last report"
    }
}

/**
 * How far an extended part is at [now]. Between two reports of the pump a running one is counted on at its planned rate
 * and marked as an estimate. Past its planned end, with no report since, only what was reported is said. A pump that
 * reports no length ([Treatment.length]) reports no amount either while it runs, so there the plan counts to its end.
 */
fun Treatment.extendedAt(now: Long): ExtendedProgress {
    val reported = timeMillis + ((durationMinutes ?: 0.0) * 60_000).toLong()
    val set = plan ?: return ExtendedProgress(insulin, reported, false, false)
    val elapsed = (now - timeMillis) / 60_000.0
    if (length != null) {
        val end = timeMillis + (set.minutes * 60_000).toLong()
        val running = now <= maxOf(end, reported + ExtendedBolus.QUIET_MS)
        return ExtendedProgress(maxOf(insulin, set.units * (elapsed / set.minutes).coerceIn(0.0, 1.0)), if (running) maxOf(now, timeMillis) else end, running, true)
    }
    if (elapsed >= set.minutes) return ExtendedProgress(insulin, reported, false, false)
    if (now <= reported) return ExtendedProgress(insulin, reported, true, false)
    val units = maxOf(insulin, set.units * elapsed / set.minutes)
    return ExtendedProgress(units, now, true, units - insulin >= 0.05)
}

/**
 * An extended part that runs, as what it is thought to have given by [now], where the pump tells nothing until the end:
 * a forecast without it would miss insulin that is already working. Every other dose stays as it is.
 */
fun Treatment.countedAt(now: Long): Treatment {
    if (plan == null || length == null || now <= timeMillis) return this
    val at = extendedAt(now)
    val until = minOf(at.until, timeMillis + (plan.minutes * 60_000).toLong())
    return copy(insulin = at.units, durationMinutes = (until - timeMillis) / 60_000.0, plan = null)
}

/** "Extended bolus 2 U in 30 min", with what was given so far while it runs. */
fun Treatment.extendedDescription(now: Long): String {
    val about = if (length == ExtendedLength.ASSUMED || length == ExtendedLength.SEEN) "about " else ""
    val set = plan ?: return "Extended bolus ${formatAmount(insulin)} U in $about${formatAmount(durationMinutes ?: 0.0, 0)} min"
    return "Extended bolus ${formatAmount(set.units)} U in $about${formatAmount(set.minutes, 0)} min, ${extendedAt(now).label(set)}"
}

object ExtendedBolus {
    /** The length a pump's extended bolus has unless the person changes it; taken when the pump reports none. */
    const val USUAL_MINUTES = 30.0
    /** How long after the last report that it runs a bolus of unreported length is still said to run. */
    const val QUIET_MS = 20 * 60_000L
    /** Between the last report of a bolus running and the first of it over: longer apart, its end was not seen. */
    private const val SEEN_MINUTES = 15.0
    /** No bolus of a 780G can be set to run longer. */
    private const val LONGEST_MINUTES = 8 * 60.0

    /**
     * The doses of one bolus that started at [start]: its direct part, and its extended part over the time that ran.
     * Nothing goes by the bolus type's name, on which other CareLink apps disagree: an extended amount above 0 makes a
     * part extended. Without a duration, as a MiniMed 780G sends it, one not [completed] runs for the time [left] on the
     * pump's banner, else for [USUAL_MINUTES]; its direct part, given at once, counts as set ([programmedDirect]).
     *
     * [effective] is the time it ran, when the pump says it; [upload] is when the pump last reported. Until the
     * [programmed] time is over, an amount below [planned] is what was given so far, and an [effective] time as long as
     * the programmed one only repeats it. After it, such an amount means a bolus cut short. Either way it ran for its
     * share of the time: insulin goes in evenly, so this needs no clock. A pump that reports the plan and nothing given
     * of it yet gives a running part of 0 U, whose
     * amount so far is counted from the plan ([extendedAt]).
     */
    fun parts(start: Long, direct: Double?, extended: Double?, planned: Double?, programmed: Double?, effective: Double?,
        completed: Boolean?, upload: Long?, automatic: Boolean = false, programmedDirect: Double? = null, left: Double? = null): List<Treatment> {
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
        if (whole == 0.0 && goal > 0 && completed == false) {
            // The pump's clock may be some seconds ahead of the upload's: a bolus just begun runs for 0 minutes then.
            val ran0 = elapsed ?: 0.0
            val more = left?.takeIf { it > 0 && it <= LONGEST_MINUTES }
            val set = programmedDirect.amount()
            return listOfNotNull(
                if (fast > 0) Treatment(start, insulin = fast, automatic = automatic)
                    else Treatment(start, insulin = set, automatic = automatic, length = ExtendedLength.ASSUMED).takeIf { set > 0 },
                Treatment(start, insulin = slow, automatic = automatic, durationMinutes = ran0,
                    plan = ExtendedPlan(goal, if (more != null) ran0 + more else maxOf(USUAL_MINUTES, ran0)),
                    length = if (more != null) ExtendedLength.BANNER else ExtendedLength.ASSUMED))
        }
        if (whole == 0.0 && slow > 0) return listOfNotNull(Treatment(start, insulin = fast, automatic = automatic).takeIf { fast > 0 },
            Treatment(start, insulin = slow, automatic = automatic, length = ExtendedLength.ASSUMED,
                durationMinutes = (USUAL_MINUTES * if (short) slow / goal else 1.0).coerceAtMost(elapsed ?: USUAL_MINUTES).coerceAtLeast(1.0)))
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

    /**
     * [fresh], an answer the pump sent at [upload], with what [old], kept from the answers before, knows of the length of
     * extended boluses that are over: the time the banner gave, else the middle between the last report of it running and
     * the first of it over. Once known it is kept, since every later answer lists the bolus without a length again.
     */
    fun seen(old: List<Treatment>, fresh: List<Treatment>, upload: Long?): List<Treatment> = fresh.map { dose ->
        if (dose.length != ExtendedLength.ASSUMED || !dose.isExtended || dose.plan != null) return@map dose
        val before = old.filter { it.isExtended && it.length != null && it.automatic == dose.automatic && kotlin.math.abs(it.timeMillis - dose.timeMillis) <= 60_000L }
        before.firstOrNull { it.plan == null && kotlin.math.abs(it.insulin - dose.insulin) < 0.005 }
            ?.let { return@map dose.copy(durationMinutes = it.durationMinutes, length = it.length) }
        val last = before.firstOrNull { it.plan != null } ?: return@map dose
        val ran = last.durationMinutes ?: 0.0
        val over = upload?.let { (it - dose.timeMillis) / 60_000.0 }?.takeIf { it > ran } ?: return@map dose
        val set = last.plan!!
        when {
            last.length == ExtendedLength.BANNER && dose.insulin >= set.units - 0.001 && over >= set.minutes - 1 ->
                dose.copy(durationMinutes = set.minutes, length = ExtendedLength.BANNER)
            over - ran <= SEEN_MINUTES -> dose.copy(durationMinutes = (ran + over) / 2, length = ExtendedLength.SEEN)
            else -> dose.copy(durationMinutes = maxOf(dose.durationMinutes ?: 0.0, ran).coerceAtLeast(1.0))
        }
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
