package glucowatch.core

import kotlin.math.abs

/** One forecast point and the reading that landed nearest it, when one did. */
data class ForecastSample(
    val timeMillis: Long,
    val predictedMgdl: Double,
    val actualMgdl: Int?,
)

/** A stored forecast laid against the readings that followed it. */
data class ForecastReview(
    val modelId: String,
    val status: String,
    val samples: List<ForecastSample>,
)

/** Whether a stored forecast ran to its last point or stopped because readings were missing. */
object ForecastReviewer {
    fun review(check: PredictionCheck, readings: List<GlucoseReading>, now: Long): ForecastReview {
        val points = check.prediction.points.sortedBy { it.timeMillis }
        val end = points.lastOrNull()?.timeMillis ?: check.savedAt
        val samples = points.map { point ->
            val near = if(point.timeMillis>now)null else readings.filter {it.timeMillis<=now}.minByOrNull { abs(it.timeMillis - point.timeMillis) }
                ?.takeIf { abs(it.timeMillis - point.timeMillis) <= GlucoseHistory.SAMPLE_MS / 2 }
            ForecastSample(point.timeMillis, point.mgdl, near?.mgdl)
        }
        val dueUntil = minOf(now, end)
        val arrived = readings.filter { it.timeMillis in check.savedAt..dueUntil }
        val first = arrived.minOfOrNull { it.timeMillis }
        val missedStart = first != null && first - check.savedAt > GlucoseHistory.GAP_MS &&
            now - check.savedAt > GlucoseHistory.GAP_MS
        val missing = missedStart || (arrived.isNotEmpty() && GlucoseHistory.gaps(arrived, dueUntil).isNotEmpty())
        val status = when {
            points.isEmpty() -> "No forecast"
            arrived.isEmpty() && now < end -> "Waiting for readings"
            arrived.isEmpty() -> "Interrupted · readings never arrived"
            missing -> "Interrupted · missing readings"
            now < end -> "In progress"
            else -> "Finished"
        }
        return ForecastReview(check.prediction.modelId, status, samples)
    }

    /**
     * The forecast's name beside the chart, from its [title]: the built-in line says that it is the simple one, so
     * it is never taken for an imported model; a model's name stops before its details.
     */
    fun chartName(title: String): String = if (title == "Linear trend") LINEAR_SIMPLE else title.substringBefore(" ·")

    const val LINEAR_SIMPLE = "Linear trend (simple)"

    /** Names stored with a forecast, including older checks that only kept the model id. */
    fun title(modelId: String): String = when (modelId) {
        "linear" -> "Linear trend"
        "koopman" -> "Koopman (EDMD)"
        "onnx" -> "Imported model"
        "phone" -> "Phone app model"
        "loop" -> "Loop forecast"
        else -> modelId
    }
}
