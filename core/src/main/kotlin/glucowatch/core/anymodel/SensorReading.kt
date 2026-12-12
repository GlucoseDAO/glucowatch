package glucowatch.core.anymodel

import glucowatch.core.anymodel.AnyManifest.Quality.Grade
import java.util.Locale

/**
 * What Any model says about one sensor or camera recording, and what it keeps of it (issue #42). One place, so the
 * screen's "Not saved" and the store cannot disagree.
 */
object SensorReading {
    /** What is kept of one recording: the line under Earlier, the named numbers, and the samples of its events. */
    data class Kept(val earlier: String?, val values: List<Pair<String, Double>>, val events: List<Int>?)

    /** A model that scores nothing is trusted, as before it could score. */
    fun grade(quality: AnyManifest.Quality?, score: Float?): Grade = quality?.grade(score) ?: Grade.TRUSTED

    /**
     * Null for an uncertain recording: nothing of it is written anywhere. An unclear one keeps only its quality, so
     * its count can never read as a result. A trusted one keeps everything.
     */
    fun keep(quality: AnyManifest.Quality?, score: Float?, event: String, summary: SensorPrep.Summary, events: List<Int>, at: Long): Kept? =
        when (grade(quality, score)) {
            Grade.UNCERTAIN -> null
            Grade.UNCLEAR -> Kept(null, listOfNotNull(score?.takeIf { it.isFinite() }?.let { "quality" to it.toDouble() }), null)
            Grade.TRUSTED -> Kept(
                listOf(at, summary.count, summary.meanIntervalS ?: "", summary.spread ?: "").joinToString(","),
                listOfNotNull(
                    "${event}s" to summary.count.toDouble(),
                    summary.meanIntervalS?.let { "${event}_time_s" to it },
                    summary.meanIntervalS?.takeIf { event == "beat" && it > 0 }?.let { "heart_rate_bpm" to 60.0 / it },
                    summary.spread?.let { "${event}_time_spread" to it },
                    score?.takeIf { it.isFinite() }?.let { "quality" to it.toDouble() }),
                events)
        }

    /**
     * The screen's words. [retry] is how to record again; [from] is the line naming the recording a trusted camera
     * result came from. An uncertain recording with nothing to estimate from (a lone beat has no interval) reads as
     * an unclear one.
     */
    fun text(quality: AnyManifest.Quality?, score: Float?, event: String, summary: SensorPrep.Summary, retry: String, from: String? = null): String {
        val grade = grade(quality, score)
        val about = when {
            grade != Grade.UNCERTAIN -> null
            event == "beat" -> summary.meanIntervalS?.takeIf { it.isFinite() && it > 0 }?.let { "about ${Math.round(60.0 / it)} bpm" }
            summary.count > 0 -> "about ${summary.count} ${if (summary.count == 1) event else event + "s"}"
            else -> null
        }
        return when {
            about != null -> {
                val (got, needed) = apart(score!!, quality!!.min)
                "Uncertain: $about\nQuality: $got of 1 · below the $needed this model needs to count it. Not saved. $retry"
            }
            grade != Grade.TRUSTED ->
                "The recording was not clear enough to count" + (score?.takeIf { it.isFinite() }?.let { " (quality ${fixed(it, 2)})" } ?: "") + ". $retry"
            else -> buildString {
                val lines = summary.lines(event)
                // The heart rate is the answer: it comes first, large; what says how far to trust it comes next.
                append(lines.first())
                score?.takeIf { it.isFinite() }?.let { append("\nQuality: ${fixed(it, 2)} of 1 · clear enough to count" +
                    (quality?.let { q -> " (this model needs ${fixed(q.min, 2)})" } ?: "")) }
                from?.let { append("\n$it") }
                if (lines.size > 1) append("\n\n" + lines.drop(1).joinToString("\n"))
            }
        }
    }

    /** A score under [min] and [min], written with as many decimals as it takes to read differently (0.699 and 0.700). */
    internal fun apart(score: Float, min: Float): Pair<String, String> {
        for (digits in 2..5) {
            val pair = fixed(score, digits) to fixed(min, digits)
            if (pair.first != pair.second) return pair
        }
        // Neighbouring floats tie at any fixed width: their shortest exact forms differ.
        return score.toString() to min.toString()
    }

    private fun fixed(value: Float, digits: Int) = "%.${digits}f".format(Locale.ROOT, value)
}
