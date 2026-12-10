package glucowatch.core.watchlink

import glucowatch.core.Prediction
import glucowatch.core.link.LinkCrypto
import glucowatch.core.link.LinkSnapshot

/**
 * Adapt today's phone reply without sharing its account identity or error text. The adapter supplies
 * a per-watch increasing [sentMs] and may supply the requested horizon (zero disables forecasts).
 * If the horizon is omitted, use the last included forecast point, rounded up to a whole minute.
 */
fun fromPhone(
    phone: LinkSnapshot,
    sentMs: Long,
    settings: Settings? = null,
    horizonMin: Int? = null,
): Snapshot {
    require(sentMs in 1..MAX_TIME_MS) { "sentMs must be a valid watch link time" }
    require(horizonMin == null || horizonMin in 0..MAX_HORIZON_MIN) { "horizonMin must be from 0 to 120" }
    require(settings == null ||
        (settings.lowMgdl in GLUCOSE_RANGE && settings.highMgdl in GLUCOSE_RANGE && settings.lowMgdl < settings.highMgdl)
    ) { "Settings require increasing targets between 20 and 600 mg/dL" }

    val reading = phone.readings.maxByOrNull { it.timeMillis }
        ?.takeIf { it.timeMillis in 1..MAX_TIME_MS && it.mgdl in GLUCOSE_RANGE }
        ?.let { Reading(it.timeMillis, it.mgdl, it.trend) }
    val source = LinkCrypto.sha256(phone.upstream.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    val sourceState = when {
        phone.sourceLabel.substringBefore(" + ") == "Demo data" -> SourceState.DEMO
        !phone.error.isNullOrBlank() -> SourceState.ERROR
        reading == null -> SourceState.UNAVAILABLE
        else -> SourceState.OK
    }
    return Snapshot(
        sentMs = sentMs,
        source = source,
        sourceState = sourceState,
        reading = reading,
        settings = settings,
        forecast = reading?.let { phone.forecast?.toForecast(it.tMs, horizonMin) },
    )
}

private fun Prediction.toForecast(baseMs: Long, horizonMin: Int?): Forecast? {
    if (horizonMin == 0 || !modelId.isWatchLinkText(32)) return null
    // PhoneRepository makes this prediction from the latest reading in the same reply.
    // Keep its nearest points and preserve their order and values.
    val endMs = minOf(MAX_TIME_MS, baseMs + (horizonMin ?: MAX_HORIZON_MIN) * MINUTE_MS)
    val included = points.takeWhile { it.timeMillis <= endMs }.take(MAX_FORECAST_POINTS)
    val first = included.firstOrNull() ?: return null
    if (first.timeMillis <= baseMs || first.timeMillis - baseMs > 10 * MINUTE_MS) return null
    if (included.zipWithNext().any { (a, b) -> a.timeMillis >= b.timeMillis }) return null
    if (included.any { it.mgdl !in 20.0..600.0 }) return null
    val actualHorizon = horizonMin ?: ((included.last().timeMillis - baseMs + MINUTE_MS - 1) / MINUTE_MS).toInt()
    return Forecast(baseMs, actualHorizon, modelId, included.map { ForecastPoint(it.timeMillis, it.mgdl) })
}
