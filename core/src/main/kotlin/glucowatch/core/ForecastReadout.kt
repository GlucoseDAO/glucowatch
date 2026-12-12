package glucowatch.core

import kotlin.math.abs

/**
 * Which point of a forecast the phone's Forecast number shows. People read that number as "where am
 * I heading soon", so it is +30 minutes by default rather than the forecast's last point, which for
 * a ten-hour model can fall while the next two hours rise. A tap moves on to +60, +120 and the end.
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
     * The point for [choice], counted from [originMillis] (the latest reading). A choice past the
     * forecast's last point shows that last point, labelled with its own minutes.
     */
    fun pick(prediction: Prediction?, originMillis: Long, choice: Int): Readout? {
        val points = prediction?.points?.sortedBy { it.timeMillis }.orEmpty()
        val last = points.lastOrNull() ?: return null
        val lastMinutes = minutesFrom(originMillis, last)
        if (choice == END || choice >= lastMinutes) return Readout(last, lastMinutes, end = choice == END)
        val target = originMillis + choice * 60_000L
        val point = points.minBy { abs(it.timeMillis - target) }
        return Readout(point, minutesFrom(originMillis, point), end = false)
    }

    /** The choices this forecast can tell apart: steps shorter than the forecast, then the end. */
    fun available(prediction: Prediction?, originMillis: Long): List<Int> {
        val last = prediction?.points?.maxByOrNull { it.timeMillis } ?: return listOf(END)
        val lastMinutes = minutesFrom(originMillis, last)
        return choices.filter { it != END && it < lastMinutes } + END
    }

    /** The choice after [choice] for this forecast, wrapping round to the first. */
    fun next(prediction: Prediction?, originMillis: Long, choice: Int): Int {
        val options = available(prediction, originMillis)
        val at = options.indexOf(choice).takeIf { it >= 0 } ?: options.lastIndex
        return options[(at + 1) % options.size]
    }

    private fun minutesFrom(originMillis: Long, point: PredictedPoint): Int =
        Math.round((point.timeMillis - originMillis) / 60_000.0).toInt().coerceAtLeast(0)
}
