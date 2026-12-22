package glucowatch.core

/** Whether the device's alarm volume is too low for an alert to be heard; the alarm screens warn below [LOW_PERCENT]. */
object AlarmVolume {
    const val LOW_PERCENT = 50

    fun percent(level: Int, max: Int): Int = if (max <= 0) 100 else (level.coerceIn(0, max) * 100 + max / 2) / max

    fun tooLow(percent: Int): Boolean = percent < LOW_PERCENT
}
