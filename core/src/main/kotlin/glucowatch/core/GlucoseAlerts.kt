package glucowatch.core

data class GlucoseAlertSettings(
    val enabled: Boolean = false, val lowEnabled: Boolean = true, val highEnabled: Boolean = true,
    val lowMgdl: Int = 90, val urgentLowMgdl: Int = 54, val fallMgdlPerMinute: Double = 2.0,
    val highMgdl: Int = 220, val forecastMinutes: Int = 20,
    /** How often a high warning comes again while newer readings stay high. */
    val repeatMinutes: Int = 15,
    /** How often a low warning comes again while newer readings stay low: sooner than a high, a low cannot wait. */
    val lowRepeatMinutes: Int = 5,
    /** At or below this a reading is low whatever its trend, and warns until it is back above (ADA: below 70 matters). */
    val hypoMgdl: Int = 70,
) {
    init {
        require(urgentLowMgdl in 40..70 && lowMgdl in urgentLowMgdl..120)
        require(fallMgdlPerMinute.isFinite() && fallMgdlPerMinute in 0.5..5.0)
        require(highMgdl in 180..350 && forecastMinutes in 5..30 && repeatMinutes in 5..60 && lowRepeatMinutes in 5..60)
        require(hypoMgdl in urgentLowMgdl..80)
    }

    /**
     * How long until a warning of [alert]'s kind and strength may come again for a newer reading: the low interval for every
     * low, gentle or not, and the high interval for a high, twice as long when it is gentle (coming down).
     */
    fun repeatMs(alert: GlucoseAlert): Long =
        if (alert.kind != GlucoseAlertKind.HIGH) lowRepeatMinutes * 60_000L
        else repeatMinutes * 60_000L * (if (alert.strength == GlucoseAlertStrength.GENTLE) 2 else 1)
}

/**
 * How hard a warning presses, from the level and the forecast together (the owner, 2026-12-11: a low that the forecast
 * says stays low is a stronger alarm than a low it says is recovering).
 *
 * - [STRONG]: out of range now and not measurably getting better, or no forecast that covers the look-ahead to say so.
 *   An urgent low, and a low that is still falling, are always strong.
 * - [GENTLE]: out of range now, the last reading already moving back, and a forecast covering at least half the look-ahead
 *   that ends inside the line without passing the other danger on the way (a low that never touches urgent low; a high
 *   that never overshoots into a low).
 * - [EARLY]: in range now, and the forecast crosses the line.
 *
 * Reviewed by a second model (Astra, 2026-12-11), which advised keeping every observed low strong; the owner asked for
 * a gentler warning when the forecast is better, so a low is gentle only when it is already rising and a forecast
 * covering half the look-ahead never touches urgent low and ends above the low line. A single point is no recovery.
 */
enum class GlucoseAlertStrength { STRONG, GENTLE, EARLY }

enum class GlucoseAlertKind { URGENT_LOW, LOW, FALLING_LOW, HIGH }
data class GlucoseAlert(
    val kind: GlucoseAlertKind, val readingTime: Long, val mgdl: Int, val predicted: Boolean,
    val strength: GlucoseAlertStrength = if (predicted) GlucoseAlertStrength.EARLY else GlucoseAlertStrength.STRONG,
) {
    val title get() = when (kind) {
        GlucoseAlertKind.URGENT_LOW -> "Urgent low glucose"
        GlucoseAlertKind.LOW -> if (strength == GlucoseAlertStrength.GENTLE) "Low glucose, rising" else "Low glucose"
        GlucoseAlertKind.FALLING_LOW -> "Glucose falling rapidly near low"
        GlucoseAlertKind.HIGH -> if (predicted) "High glucose predicted" else if (strength == GlucoseAlertStrength.GENTLE) "High glucose, coming down" else "High glucose"
    }
    val message get() = when (kind) {
        GlucoseAlertKind.URGENT_LOW, GlucoseAlertKind.LOW, GlucoseAlertKind.FALLING_LOW -> "Check glucose now and follow your hypo treatment plan. Review active insulin and pump delivery according to your care plan."
        GlucoseAlertKind.HIGH -> "Check glucose, basal rate and insulin on board (IOB). Follow your care plan before changing insulin."
    }
}

/** Only current, plausible observations can alert. Historical imports and demo data never call this. */
object GlucoseAlerts {
    fun evaluate(readings: List<GlucoseReading>, prediction: Prediction?, settings: GlucoseAlertSettings, now: Long): GlucoseAlert? {
        if (!settings.enabled) return null
        val points = readings.filter { it.mgdl in 20..600 && it.timeMillis <= now }.distinctBy { it.timeMillis }.sortedBy { it.timeMillis }
        val latest = points.lastOrNull() ?: return null
        if (now - latest.timeMillis !in 0..GlucoseHistory.FRESH_MS) return null
        val previous = points.dropLast(1).lastOrNull { latest.timeMillis - it.timeMillis in 2 * 60_000L..GlucoseHistory.GAP_MS }
        val slope = previous?.let { (latest.mgdl - it.mgdl) * 60_000.0 / (latest.timeMillis - it.timeMillis) }
        // A saved forecast is valid only when its first point is after this exact latest observation,
        // no more than ten minutes ahead. Old forecasts must not survive a new reading.
        val horizonEnd = latest.timeMillis + settings.forecastMinutes * 60_000L
        val forecast = prediction?.points?.sortedBy { it.timeMillis }?.takeIf {
            it.isNotEmpty() && it.first().timeMillis - latest.timeMillis in 1..10 * 60_000L
        }?.filter { it.mgdl.isFinite() && it.timeMillis > latest.timeMillis && it.timeMillis <= horizonEnd }.orEmpty()
        // Points still ahead of now: what an early warning looks at. Recovery is judged on the whole forecast from the
        // reading on, so a dip that has already passed in time still counts against it.
        val future = forecast.filter { it.timeMillis > now }
        val covers = forecast.size >= 2 && forecast.last().timeMillis >= latest.timeMillis + settings.forecastMinutes * 30_000L
        val kind = when {
            settings.lowEnabled && latest.mgdl <= settings.urgentLowMgdl -> GlucoseAlertKind.URGENT_LOW
            settings.lowEnabled && latest.mgdl <= settings.hypoMgdl -> GlucoseAlertKind.LOW
            settings.lowEnabled && latest.mgdl <= settings.lowMgdl && slope != null && slope <= -settings.fallMgdlPerMinute -> GlucoseAlertKind.FALLING_LOW
            settings.lowEnabled && latest.mgdl <= settings.lowMgdl && slope != null && slope < 0 && future.any { it.mgdl <= settings.urgentLowMgdl } -> GlucoseAlertKind.FALLING_LOW
            settings.highEnabled && latest.mgdl > settings.highMgdl -> GlucoseAlertKind.HIGH
            settings.highEnabled && slope != null && slope > 0 && future.any { it.mgdl > settings.highMgdl } -> GlucoseAlertKind.HIGH
            else -> return null
        }
        val predicted = kind == GlucoseAlertKind.HIGH && latest.mgdl <= settings.highMgdl
        val lowest = forecast.minOfOrNull { it.mgdl }
        val end = forecast.lastOrNull()?.mgdl
        val strength = when {
            predicted -> GlucoseAlertStrength.EARLY
            // A low already rising, forecast back above the low line, never touching urgent low on the way.
            kind == GlucoseAlertKind.LOW && slope != null && slope > 0 && covers && lowest!! > settings.urgentLowMgdl && end!! > settings.hypoMgdl -> GlucoseAlertStrength.GENTLE
            // A high already falling, forecast back under the line, never overshooting into a low.
            kind == GlucoseAlertKind.HIGH && slope != null && slope < 0 && covers && end!! <= settings.highMgdl && lowest!! > settings.hypoMgdl -> GlucoseAlertStrength.GENTLE
            else -> GlucoseAlertStrength.STRONG
        }
        return GlucoseAlert(kind, latest.timeMillis, latest.mgdl, predicted, strength)
    }
}
