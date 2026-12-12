package glucowatch.core

import kotlin.math.abs

/**
 * Which point of a forecast the phone's Forecast number shows. People read that number as "where am
 * I heading soon", so it is +30 minutes by default rather than the forecast's last point, which for
 * a ten-hour model can fall while the next two hours rise. A tap moves on to +60, +120 and the end.
 *
 * Times are matched on the points' exact timestamps; minutes are rounded only for the label. Steps that
 * land on the same point (a short forecast, a gap) are offered once.
 */
object ForecastReadout {
    /** The choice that means "the forecast's last point". */
    const val END = 0

    const val DEFAULT = 30

    /** The choices a tap cycles through, in order. */
    val choices: List<Int> = listOf(30, 60, 120, END)

    /** [point] is what the number shows; [minutes] is how far it is from the latest reading. */
    data class Readout(val point: PredictedPoint, val minutes: Int, val end: Boolean) {
        /** "in 30 min", or "in 10 h · end" for the forecast's last point. */
        val label: String get() = "in ${ForecastLength.label(minutes)}" + if (end) " · end" else ""
    }

    /**
     * The point for [choice], counted from [originMillis] (the latest reading). A choice at or past the
     * forecast's last point shows that last point, labelled with its own minutes.
     */
    fun pick(prediction: Prediction?, originMillis: Long, choice: Int): Readout? {
        val points = points(prediction)
        val last = points.lastOrNull() ?: return null
        if (choice == END) return Readout(last, minutesFrom(originMillis, last), end = true)
        val target = originMillis + choice * 60_000L
        if (target >= last.timeMillis) return Readout(last, minutesFrom(originMillis, last), end = false)
        val point = points.minBy { abs(it.timeMillis - target) }
        return Readout(point, minutesFrom(originMillis, point), end = false)
    }

    /**
     * The choices this forecast can tell apart, in cycle order: each step that falls before the last point and
     * picks a point no earlier step picked, then the end. A forecast with one distinct point gives only [END].
     */
    fun available(prediction: Prediction?, originMillis: Long): List<Int> {
        val last = points(prediction).lastOrNull() ?: return listOf(END)
        val seen = mutableSetOf(last.timeMillis)
        val steps = choices.filter { it != END && originMillis + it * 60_000L < last.timeMillis }
            .filter { step -> seen.add(pick(prediction, originMillis, step)!!.point.timeMillis) }
        return steps + END
    }

    /** Whether a tap can show anything else: more than one distinct point to choose from. */
    fun cyclable(prediction: Prediction?, originMillis: Long): Boolean = available(prediction, originMillis).size > 1

    /**
     * The choice after [choice] for this forecast, wrapping round to the first. With nothing to cycle, [choice]
     * is kept as it is, so a remembered +120 survives a short forecast shown in between.
     */
    fun next(prediction: Prediction?, originMillis: Long, choice: Int): Int {
        val options = available(prediction, originMillis)
        if (options.size < 2) return choice
        val at = options.indexOf(choice).takeIf { it >= 0 } ?: options.lastIndex
        return options[(at + 1) % options.size]
    }

    private fun points(prediction: Prediction?): List<PredictedPoint> =
        prediction?.points.orEmpty().let { p -> if (p.zipWithNext().all { (a, b) -> a.timeMillis <= b.timeMillis }) p else p.sortedBy { it.timeMillis } }

    private fun minutesFrom(originMillis: Long, point: PredictedPoint): Int =
        Math.round((point.timeMillis - originMillis) / 60_000.0).toInt().coerceAtLeast(0)
}
