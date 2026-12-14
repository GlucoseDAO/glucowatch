package glucowatch.core

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The Iris clock's five-minute places (D40): which reading or forecast point stands in which. A sample belongs to
 * the one place nearest its time; where several fall on a place (a one-minute stream) the one nearest the place's
 * own time is kept, the later one on a tie. A place nothing falls on stays empty.
 */
object IrisPlaces {
    const val STEP_MS = 5 * 60_000L
    const val PAST = 24
    const val AHEAD = 6

    /** Index 0 is two hours before the latest reading, index [PAST] the latest reading itself. */
    fun past(readings: List<GlucoseReading>): List<GlucoseReading?> {
        val result = arrayOfNulls<GlucoseReading>(PAST + 1)
        val latest = readings.lastOrNull() ?: return result.toList()
        val off = LongArray(PAST + 1) { Long.MAX_VALUE }
        for (reading in readings) {
            val back = ((latest.timeMillis - reading.timeMillis).toDouble() / STEP_MS).roundToInt()
            if (back !in 0..PAST) continue
            val miss = abs(latest.timeMillis - back * STEP_MS - reading.timeMillis)
            if (miss <= off[PAST - back]) { off[PAST - back] = miss; result[PAST - back] = reading }
        }
        return result.toList()
    }

    /** Index 0 is five minutes after [latestMillis], index 5 half an hour after it. */
    fun ahead(points: List<PredictedPoint>, latestMillis: Long): List<Double?> {
        val result = arrayOfNulls<Double>(AHEAD)
        val off = LongArray(AHEAD) { Long.MAX_VALUE }
        for (point in points) {
            val step = ((point.timeMillis - latestMillis).toDouble() / STEP_MS).roundToInt()
            if (step !in 1..AHEAD) continue
            val miss = abs(point.timeMillis - latestMillis - step * STEP_MS)
            if (miss <= off[step - 1]) { off[step - 1] = miss; result[step - 1] = point.mgdl }
        }
        return result.toList()
    }
}
