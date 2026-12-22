package glucowatch.core

/**
 * The words of the phone's lock-screen glucose notification. Android puts the reading's time in the notification's
 * header and keeps it current, so the text itself names no age until the reading is stale.
 */
object LockScreenText {
    /** A reading older than this says so instead of showing a forecast. */
    const val STALE_MINUTES = 15

    fun title(reading: GlucoseReading, unit: GlucoseUnit): String =
        listOf(unit.format(reading.mgdl.toDouble()), unit.label, reading.trend.arrow).filter { it.isNotEmpty() }.joinToString(" ")

    /** The second line: the reading's age once it is stale, else the forecast's last point when there is one. */
    fun text(reading: GlucoseReading, forecast: PredictedPoint?, unit: GlucoseUnit, now: Long): String {
        val age = (now - reading.timeMillis) / 60_000L
        if (age > STALE_MINUTES) return "No new reading for $age min"
        forecast ?: return ""
        val minutes = Math.round((forecast.timeMillis - reading.timeMillis) / 60_000.0)
        return "In $minutes min: ${unit.format(forecast.mgdl)}"
    }
}
