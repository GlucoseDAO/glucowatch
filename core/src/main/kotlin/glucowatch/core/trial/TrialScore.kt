package glucowatch.core.trial

import kotlin.math.abs

/** One reading of the trial's track: when it was taken, in epoch milliseconds, and its value in the track's unit. */
data class TrialReading(val timeMs: Long, val value: Double)

/** One point of a locked curve set against what happened. [truth] is null when no reading came close enough. */
data class ScoredPoint(val timeMs: Long, val guess: Double, val truth: Double?, val error: Double?, val baseError: Double?)

/**
 * A locked curve set against what happened. [error] is the mean absolute error of the guess over the points
 * that have a truth, and [baseError] the same for "no change", a flat line at [base], the last value the
 * person saw. A curve with truth for fewer than half its points is not [scored]: it counts as missing and
 * has no error, so a lost connection never becomes a good or a bad score.
 */
data class CurveScore(val points: List<ScoredPoint>, val base: Double?, val scored: Boolean, val error: Double?, val baseError: Double?) {
    val known: Int get() = points.count { it.truth != null }
}

/** The scoring rules of a trial. `scripts/trial_rules.py` holds the same rules; both run the same examples. */
object TrialScoring {
    /**
     * What really was at [momentMs], from the readings taken after [afterMs]: their mean in the smoothing
     * window around it, or with no smoothing the nearest one within half a step (the earlier of two equally
     * near). Null when no reading is close enough. A reading from before the lock is never the truth.
     */
    fun truthAt(rules: TrialRules, readings: List<TrialReading>, momentMs: Long, afterMs: Long): Double? {
        val half = rules.halfWindowMs
        val near = readings.filter { it.timeMs > afterMs && abs(it.timeMs - momentMs) <= half }
        if (near.isEmpty()) return null
        if (rules.smoothS == 0) return near.minWith(compareBy<TrialReading>({ abs(it.timeMs - momentMs) }, { it.timeMs })).value
        return near.sumOf { it.value } / near.size
    }

    /**
     * What the person saw last when they locked: the mean of the readings in the smoothing window that ends
     * at [lockedMs], or with no smoothing the last reading. This flat line is the "no change" guess.
     */
    fun lastValue(rules: TrialRules, readings: List<TrialReading>, lockedMs: Long): Double? {
        val before = readings.filter { it.timeMs <= lockedMs }
        val last = before.maxWithOrNull(compareBy<TrialReading>({ it.timeMs }, { it.value })) ?: return null
        if (rules.smoothS == 0) return last.value
        val window = before.filter { it.timeMs > lockedMs - rules.smoothS * 1000L }
        return if (window.isEmpty()) last.value else window.sumOf { it.value } / window.size
    }

    /**
     * Sets a curve locked at [lockedMs] against the person's [readings]. [guesses] has one value per grid
     * moment. [base] is the "no change" value: what the person saw when they locked. A caller that kept it
     * at the lock passes it, so a reading that reaches the phone later cannot change what "no change" was;
     * without it, it is read from the readings.
     */
    fun score(rules: TrialRules, lockedMs: Long, guesses: List<Double>, readings: List<TrialReading>,
              base: Double? = lastValue(rules, readings, lockedMs)): CurveScore {
        val moments = rules.grid(lockedMs)
        require(guesses.size == moments.size) { "A curve for this trial has ${moments.size} points, not ${guesses.size}" }
        val flat = base
        val points = moments.mapIndexed { index, moment ->
            val truth = truthAt(rules, readings, moment, lockedMs)
            ScoredPoint(moment, guesses[index], truth, truth?.let { abs(guesses[index] - it) },
                if (truth != null && flat != null) abs(flat - truth) else null)
        }
        val known = points.filter { it.truth != null }
        val enough = known.size * 2 >= points.size
        val paired = known.filter { it.baseError != null }
        return CurveScore(points, flat, enough,
            if (enough) known.sumOf { it.error!! } / known.size else null,
            if (enough && paired.isNotEmpty()) paired.sumOf { it.baseError!! } / paired.size else null)
    }
}
