package glucowatch.core.link

import glucowatch.core.GlucoseReading
import glucowatch.core.PredictedPoint
import glucowatch.core.Prediction

/**
 * The phone's last finished forecast, sent while the one for the latest reading is still being made (D54: "we can display a prediction
 * one value old", Livia, 2026-12-28). A watch draws it from its own start and never gives it to an alarm or an accuracy check.
 *
 * It travels as an ordinary forecast whose first point is the reading it was made from ([carry]); every other forecast starts after the
 * latest reading. A watch app before 0.1.50 takes only a forecast that starts after its latest reading, so it leaves this one out and
 * cannot take it for a current one, however unevenly the readings came.
 */
object EarlierForecast {
    /** Two readings five minutes apart, one of them late; a longer gap leaves too much unknown. */
    const val GAP_MS = 10 * 60_000L

    fun carry(made: Prediction, origin: GlucoseReading): Prediction =
        made.copy(points = listOf(PredictedPoint(origin.timeMillis, origin.mgdl.toDouble())) + made.points.filter { it.timeMillis > origin.timeMillis })

    /** The time an earlier forecast was made from; null for a current one, which starts after [latest]. */
    fun origin(forecast: Prediction, latest: GlucoseReading): Long? = forecast.points.firstOrNull()?.timeMillis?.takeIf { it <= latest.timeMillis }

    /** Whether a forecast made from the reading at [origin], when that was [mgdl], may still be drawn: it is the latest reading or the one before, unchanged. */
    fun drawable(origin: Long, mgdl: Int, readings: List<GlucoseReading>): Boolean {
        val latest = readings.lastOrNull() ?: return false
        val from = readings.takeLast(2).firstOrNull { it.timeMillis == origin } ?: return false
        return from.mgdl == mgdl && latest.timeMillis - origin <= GAP_MS
    }
}

/** A phone forecast as the watch keeps it: with the reading it was made from, and whether it only stands in for a current one. */
data class HeldForecast(val prediction: Prediction, val origin: Long, val mgdl: Int, val replaced: Boolean) {
    /** For alarms and accuracy checks: made from the latest reading, and with the phone's latest doses and meals. */
    fun current(readings: List<GlucoseReading>): Prediction? =
        prediction.takeIf { !replaced && readings.lastOrNull()?.let { it.timeMillis == origin && it.mgdl == mgdl } == true }

    /** For the eye alone: made from the reading before, or from the latest one with older doses. Null when there is a current one. */
    fun earlier(readings: List<GlucoseReading>): Prediction? =
        prediction.takeIf { current(readings) == null && EarlierForecast.drawable(origin, mgdl, readings) }

    val label get() = "$origin/$mgdl/$replaced"

    companion object {
        /** What [snapshot] brought, or null for nothing usable. */
        fun of(snapshot: LinkSnapshot): HeldForecast? {
            val forecast = snapshot.forecast ?: return null
            val latest = snapshot.readings.maxByOrNull { it.timeMillis } ?: return null
            val origin = EarlierForecast.origin(forecast, latest)
            val from = if (origin == null) latest else snapshot.readings.firstOrNull { it.timeMillis == origin } ?: return null
            val points = forecast.points.filter { it.timeMillis > from.timeMillis }.ifEmpty { return null }
            return HeldForecast(forecast.copy(points = points), from.timeMillis, from.mgdl, origin != null)
        }

        fun read(prediction: Prediction?, label: String): HeldForecast? = runCatching {
            val (origin, mgdl, replaced) = label.split('/')
            HeldForecast(prediction!!, origin.toLong(), mgdl.toInt(), replaced.toBooleanStrict())
        }.getOrNull()

        /**
         * What the watch keeps after an answer of the phone, from what it [held] for this account and what [came]. Only a current forecast in that very
         * answer is current. One kept from before is drawn at most: the answer without a new one may be the first after a dose or a meal
         * on the same reading (gluco-astra, 2026-12-28).
         */
        fun keep(held: HeldForecast?, came: HeldForecast?): HeldForecast? = when {
            came != null && !came.replaced -> came
            came == null || held != null && held.origin > came.origin -> held?.copy(replaced = true)
            else -> came
        }
    }
}
