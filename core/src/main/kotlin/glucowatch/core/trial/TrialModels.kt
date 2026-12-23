package glucowatch.core.trial

import glucowatch.core.Prediction

/**
 * A model as one more player in a trial (docs/trial-protocol.md, `x-models`): at the moment a person locks a guess,
 * each model's forecast is turned into a curve on the same grid and scored beside the person's. A model runs only
 * then, never in the background.
 */
object TrialModels {
    /**
     * [prediction] as a curve on the grid of a guess locked at [lockedMs]: each moment's value interpolated in a
     * straight line between the forecast's points, the first of them joined to [anchor] (the last reading, time and
     * value) when one is given. Null when the forecast does not reach the grid's last moment or leaves a moment
     * before its first point with no anchor: a model is scored only on a whole curve. Values are held to the
     * track's low and high, as a person's drawing is.
     */
    fun curve(rules: TrialRules, lockedMs: Long, prediction: Prediction, anchor: Pair<Long, Double>? = null): List<Double>? {
        val points = buildList {
            anchor?.let { add(it) }
            prediction.points.filter { it.mgdl.isFinite() }.sortedBy { it.timeMillis }.forEach { add(it.timeMillis to it.mgdl) }
        }.distinctBy { it.first }
        if (points.isEmpty()) return null
        return rules.grid(lockedMs).map { moment ->
            if (moment < points.first().first || moment > points.last().first) return null
            val after = points.indexOfFirst { it.first >= moment }
            val (t1, v1) = points[after]
            val value = if (t1 == moment || after == 0) v1 else {
                val (t0, v0) = points[after - 1]
                v0 + (v1 - v0) * (moment - t0).toDouble() / (t1 - t0)
            }
            value.coerceIn(rules.low.toDouble(), rules.high.toDouble())
        }
    }
}
