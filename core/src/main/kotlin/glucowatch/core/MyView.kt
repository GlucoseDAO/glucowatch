package glucowatch.core

import kotlin.math.abs

/**
 * The tracks a person can stack in the phone's My view (issue #26), in the order of the settings page.
 * Meals and insulin doses share one lane of markers; the model forecast is not a lane but the dashed end of
 * the glucose line.
 */
enum class MyViewTrack(val key: String, val title: String, val subtitle: String) {
    GLUCOSE("glucose", "Glucose", "From your source, in your unit"),
    HEART_RATE("heart", "Heart rate", "Beats per minute"),
    STEPS("steps", "Steps", "Per 15 minutes, from saved history"),
    MEALS("meals", "Meals", "Logged meals and carbs, g"),
    INSULIN("insulin", "Insulin doses", "Boluses, U"),
    FORECAST("forecast", "Model forecast", "Dashed line after the latest reading"),
}

/** One drawn lane. [EVENTS] holds the meals, the insulin doses, or both. */
enum class MyViewLane { GLUCOSE, HEART_RATE, STEPS, EVENTS }

/**
 * What the person chose: the order of every track and which are ticked. Whether the data is the demo is the app's
 * own choice (Connect), never this one's, so demo values are always labelled as Home labels them.
 * Unticked tracks keep their place in [order], so ticking one again puts it back where it was.
 */
data class MyViewChoice(
    val order: List<MyViewTrack> = MyViewTrack.entries,
    val shown: Set<MyViewTrack> = DEFAULT_SHOWN,
) {
    /** The lanes to draw, top to bottom. The events lane sits where the first ticked of meals and insulin is. */
    fun lanes(): List<MyViewLane> = order.filter { it in shown }.mapNotNull {
        when (it) {
            MyViewTrack.GLUCOSE -> MyViewLane.GLUCOSE
            MyViewTrack.HEART_RATE -> MyViewLane.HEART_RATE
            MyViewTrack.STEPS -> MyViewLane.STEPS
            MyViewTrack.MEALS, MyViewTrack.INSULIN -> MyViewLane.EVENTS
            MyViewTrack.FORECAST -> null
        }
    }.distinct()

    /** The events lane's name for what is ticked in it. */
    fun eventsTitle(): String = when {
        MyViewTrack.MEALS in shown && MyViewTrack.INSULIN in shown -> "Meals and insulin"
        MyViewTrack.INSULIN in shown -> "Insulin"
        else -> "Meals"
    }

    /** [order] with the track at [from] moved to [to]; out-of-range indices change nothing. */
    fun moved(from: Int, to: Int): MyViewChoice {
        if (from !in order.indices || to !in order.indices || from == to) return this
        val list = order.toMutableList()
        list.add(to, list.removeAt(from))
        return copy(order = list)
    }

    companion object {
        /** The sketch's defaults: everything but insulin doses. */
        val DEFAULT_SHOWN = MyViewTrack.entries.toSet() - MyViewTrack.INSULIN

        fun encodeOrder(order: List<MyViewTrack>): String = order.joinToString(",") { it.key }

        /** Unknown keys are dropped, repeats kept once, and tracks the text lacks (a newer app) appended in default order. */
        fun decodeOrder(text: String?): List<MyViewTrack> {
            val known = text.orEmpty().split(',').mapNotNull { key -> MyViewTrack.entries.firstOrNull { it.key == key.trim() } }.distinct()
            return known + MyViewTrack.entries.filter { it !in known }
        }

        fun encodeShown(shown: Set<MyViewTrack>): String = MyViewTrack.entries.filter { it in shown }.joinToString(",") { it.key }

        fun decodeShown(text: String?): Set<MyViewTrack> = if (text == null) DEFAULT_SHOWN
            else text.split(',').mapNotNull { key -> MyViewTrack.entries.firstOrNull { it.key == key.trim() } }.toSet()
    }
}

/** Glucose at the cursor: measured, or the model's forecast. */
data class GlucoseAtCursor(val mgdl: Double, val forecast: Boolean)

/** What each lane reads at the cursor; null where a lane has nothing there. */
data class CursorReadout(
    val glucose: GlucoseAtCursor? = null,
    val heart: HeartSample? = null,
    val steps: StepBin? = null,
    val meal: Pair<Long, Double>? = null,
    val dose: Treatment? = null,
)

/**
 * The cursor's rules, one per boundary (issue #26 review):
 * - Glucose: at or before the latest reading it is measured (the nearest reading, if close enough); after it,
 *   only the forecast, and only when the forecast is ticked. One rule at the boundary: the latest reading's own
 *   time is measured, anything later is forecast.
 * - Every other lane is measured or logged up to the clock's "now", however old the latest glucose is; after
 *   now none of them has a value.
 */
object MyViewCursor {
    /** How far from the cursor a meal or a dose still counts as "at" it. */
    const val EVENT_WINDOW_MS = 20 * 60_000L

    fun glucose(readings: List<GlucoseReading>, forecast: Prediction?, showForecast: Boolean, cursor: Long): GlucoseAtCursor? {
        val last = readings.maxByOrNull { it.timeMillis } ?: return null
        if (cursor <= last.timeMillis) return MyViewSeries.glucoseAt(readings, cursor)?.let { GlucoseAtCursor(it.mgdl.toDouble(), false) }
        if (!showForecast) return null
        return MyViewSeries.forecastAt(forecast, cursor)?.let { GlucoseAtCursor(it, true) }
    }

    fun read(choice: MyViewChoice, data: MyViewSeriesData, cursor: Long, now: Long): CursorReadout {
        val past = cursor <= now
        val shown = choice.shown
        return CursorReadout(
            glucose = if (MyViewTrack.GLUCOSE in shown) glucose(data.readings, data.forecast, MyViewTrack.FORECAST in shown, cursor) else null,
            heart = if (past && MyViewTrack.HEART_RATE in shown) MyViewSeries.heartAt(data.heart, cursor) else null,
            steps = if (past && MyViewTrack.STEPS in shown) MyViewSeries.stepsAt(data.steps, cursor) else null,
            meal = if (past && MyViewTrack.MEALS in shown) data.meals.filter { abs(it.first - cursor) <= EVENT_WINDOW_MS }.minByOrNull { abs(it.first - cursor) } else null,
            dose = if (past && MyViewTrack.INSULIN in shown) data.doses.filter { !it.automatic && abs(it.timeMillis - cursor) <= EVENT_WINDOW_MS }
                .minByOrNull { abs(it.timeMillis - cursor) } else null,
        )
    }

    /** The lane whose value leads the screen: the first ticked lane, so glucose when it is ticked first. */
    fun primary(choice: MyViewChoice): MyViewLane? = choice.lanes().firstOrNull()

    /** Where the cursor rests until it is moved: the latest reading when glucose is drawn, else now. */
    fun resting(choice: MyViewChoice, readings: List<GlucoseReading>, now: Long): Long =
        readings.maxOfOrNull { it.timeMillis }?.takeIf { MyViewLane.GLUCOSE in choice.lanes() && it <= now } ?: now
}

/** The series My view reads, with no Android types: what the phone's chart draws. */
data class MyViewSeriesData(
    val readings: List<GlucoseReading> = emptyList(),
    val forecast: Prediction? = null,
    val heart: List<HeartSample> = emptyList(),
    val steps: List<StepBin> = emptyList(),
    /** Meals as time and carbs in grams (0 when a meal has a photo but no carbs). */
    val meals: List<Pair<Long, Double>> = emptyList(),
    /** Bolus doses; basal settings are not drawn. */
    val doses: List<Treatment> = emptyList(),
)

/** Steps counted over [startMillis] until [endMillis]. */
data class StepInterval(val startMillis: Long, val endMillis: Long, val count: Double)

/** The steps in one bin of the steps lane, starting at [startMillis]. */
data class StepBin(val startMillis: Long, val count: Int)

/** Lookups at the cursor, and the steps lane's bins. Pure, so the phone's drawing code stays thin. */
object MyViewSeries {
    const val BIN_MS = 15 * 60_000L

    /** The reading nearest [time], if one lies within [toleranceMs]: a cursor in a gap shows no value. */
    fun glucoseAt(readings: List<GlucoseReading>, time: Long, toleranceMs: Long = 7 * 60_000L): GlucoseReading? =
        readings.minByOrNull { abs(it.timeMillis - time) }?.takeIf { abs(it.timeMillis - time) <= toleranceMs }

    fun heartAt(samples: List<HeartSample>, time: Long, toleranceMs: Long = 5 * 60_000L): HeartSample? =
        samples.minByOrNull { abs(it.timeMillis - time) }?.takeIf { abs(it.timeMillis - time) <= toleranceMs }

    /** The forecast between its points, linearly; null before its first point or after its last. */
    fun forecastAt(prediction: Prediction?, time: Long): Double? {
        val points = prediction?.points?.sortedBy { it.timeMillis } ?: return null
        if (points.isEmpty() || time < points.first().timeMillis || time > points.last().timeMillis) return null
        val after = points.indexOfFirst { it.timeMillis >= time }
        val b = points[after]
        if (after == 0 || b.timeMillis == time) return b.mgdl
        val a = points[after - 1]
        return a.mgdl + (b.mgdl - a.mgdl) * (time - a.timeMillis).toDouble() / (b.timeMillis - a.timeMillis)
    }

    /** The bin that holds [time], if any. */
    fun stepsAt(bins: List<StepBin>, time: Long): StepBin? = bins.firstOrNull { time >= it.startMillis && time < it.startMillis + BIN_MS }

    /**
     * Step intervals summed into bins aligned to [binMs] from [from] until [until]; an interval that spans bins is
     * shared by its time in each. Empty bins are left out, so no steps at all means an empty list.
     */
    fun stepBins(intervals: List<StepInterval>, from: Long, until: Long, binMs: Long = BIN_MS): List<StepBin> {
        val first = from - Math.floorMod(from, binMs)
        val sums = sortedMapOf<Long, Double>()
        intervals.filter { it.count > 0 && it.endMillis >= it.startMillis }.forEach { interval ->
            val length = (interval.endMillis - interval.startMillis).coerceAtLeast(1)
            var bin = interval.startMillis - Math.floorMod(interval.startMillis, binMs)
            while (bin < maxOf(interval.endMillis, interval.startMillis + 1)) {
                val overlap = minOf(bin + binMs, interval.startMillis + length) - maxOf(bin, interval.startMillis)
                if (overlap > 0 && bin >= first && bin < until) sums[bin] = (sums[bin] ?: 0.0) + interval.count * overlap / length
                bin += binMs
            }
        }
        return sums.map { (start, count) -> StepBin(start, Math.round(count).toInt()) }.filter { it.count > 0 }
    }
}
