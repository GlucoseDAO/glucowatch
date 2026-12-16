package glucowatch.core.anymodel

import kotlin.math.roundToInt

/**
 * What a pulse model's page says about one recording, and how a saved recording is read (issue 49). One place, so the
 * wording is checked on the JVM and the phone only lays it out.
 */
object PulseReading {
    /** The most samples a chosen recording may hold before it is refused unread: 24 hours at the models' rate. */
    const val MAX_SAMPLES = 24 * 3600 * AnyManifest.PPG_RATE_HZ

    /**
     * A saved pulse recording: one sample per line at the model's rate, as the makers' fixtures (`raw.csv`) are. A first
     * line that is not a number is a header; with several columns, the first is read. Any other line that is not a
     * finite number refuses the file, since a dropped sample would shift every beat after it.
     */
    fun parse(text: String): DoubleArray {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val values = ArrayList<Double>(lines.size)
        lines.forEachIndexed { i, line ->
            val cell = line.substringBefore(',').substringBefore(';').substringBefore('\t').trim().removeSurrounding("\"")
            val value = cell.toDoubleOrNull()
            if (value == null && i == 0) return@forEachIndexed
            require(value != null && value.isFinite()) { "Line ${i + 1} is not a number" }
            values += value
            require(values.size <= MAX_SAMPLES) { "The recording is longer than 24 hours" }
        }
        require(values.isNotEmpty()) { "The file holds no samples" }
        return values.toDoubleArray()
    }

    /** The windows a recording is cut into, named as a person says them. */
    fun stretch(windowSeconds: Int): String = when (windowSeconds) {
        30 -> "half-minute stretch"
        60 -> "one-minute stretch"
        else -> "$windowSeconds-second stretch"
    }

    /** "from 2 of 3 half-minute stretches", or "from the one half-minute stretch". */
    fun from(accepted: Int, total: Int, windowSeconds: Int): String {
        val one = stretch(windowSeconds)
        return if (total == 1) "from the one $one" else "from $accepted of $total ${one}es"
    }

    /** Said instead of a number when no stretch was steady enough. */
    fun noneUsable(total: Int, windowSeconds: Int): String {
        val one = stretch(windowSeconds)
        val counted = if (total == 1) "The one $one was" else "None of the $total ${one}es was"
        return "$counted steady enough to read. Wear the watch snugly, keep your arm still, and record again."
    }

    /** The answer, rounded as the makers' error allows: whole years for an age, else one decimal. */
    fun value(value: Float, unit: String): String {
        val shown = if (unit == "years") value.roundToInt().toString() else "%.1f".format(java.util.Locale.ROOT, value)
        return if (unit.isBlank()) shown else "$shown $unit"
    }

    /** Below every result: the makers' words when the manifest quotes them, else a pointer to the card, never our own band. */
    fun caveat(manifest: AnyManifest): String = manifest.caveat
        ?: "The model's manifest gives no error for this number. Read its card on the Hub before trusting it."
}
