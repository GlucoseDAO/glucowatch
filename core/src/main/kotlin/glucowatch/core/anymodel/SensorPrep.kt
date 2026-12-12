package glucowatch.core.anymodel

import kotlin.math.sqrt

/** Turns a recording of the phone's sensors into a model's input, and a model's per-sample score into events. */
object SensorPrep {
    /** One reading of a three-axis sensor, as Android gives it: its time in nanoseconds and x, y, z. */
    data class Sample(val timeNs: Long, val x: Float, val y: Float, val z: Float)

    /**
     * The recording on one clock of [SensorPrep]'s rate: every listed sensor is interpolated linearly at the same
     * instants, from the latest first reading of any sensor to the earliest last one, so no channel is extrapolated.
     * Returns `[C * T]` in channel-major order (the `[1, C, T]` tensor) and T.
     */
    fun resample(recording: Map<String, List<Sample>>, input: AnyManifest.SensorsInput): Pair<FloatArray, Int> {
        val series = input.sensors.associateWith { sensor ->
            val samples = recording[sensor].orEmpty().sortedBy { it.timeNs }.distinctBy { it.timeNs }
            require(samples.size >= 2) { "No $sensor readings were recorded" }
            samples
        }
        val start = series.values.maxOf { it.first().timeNs }
        val end = series.values.minOf { it.last().timeNs }
        val stepNs = 1_000_000_000.0 / input.rateHz
        // A thousandth of a step of slack: frames stamped in whole nanoseconds (33 333 333 ns at 30 Hz) fall a fraction
        // short of the exact clock, and 300 frames must still give 300 samples, not 299.
        val count = if (end <= start) 0 else ((end - start) / stepNs + 1e-3).toInt() + 1
        val seconds = count / input.rateHz.toDouble()
        require(seconds >= input.minSeconds) {
            "The recording is ${"%.1f".format(java.util.Locale.ROOT, seconds)} s; this model needs at least ${input.minSeconds} s"
        }
        val length = minOf(count, input.maxSeconds * input.rateHz)
        val out = FloatArray(input.channels.size * length)
        input.channels.forEachIndexed { channel, name ->
            val samples = series.getValue(name.substringBefore('.'))
            val axis = name.substringAfter('.')
            var j = 0
            for (i in 0 until length) {
                val t = start + i * stepNs
                while (j < samples.size - 2 && samples[j + 1].timeNs <= t) j++
                val a = samples[j]
                val b = samples[j + 1]
                val share = ((t - a.timeNs) / (b.timeNs - a.timeNs)).coerceIn(0.0, 1.0).toFloat()
                out[channel * length + i] = a.axis(axis) + share * (b.axis(axis) - a.axis(axis))
            }
        }
        return out to length
    }

    private fun Sample.axis(name: String) = when (name) { "x" -> x; "y" -> y; else -> z }

    /**
     * The samples where an event is: local maxima above [AnyManifest.EventsOutput.threshold], and of two closer than
     * [AnyManifest.EventsOutput.minGapSamples] the higher kept (the rule of scipy's `find_peaks` with `height` and
     * `distance`). Sorted by sample.
     */
    fun events(score: FloatArray, output: AnyManifest.EventsOutput): List<Int> {
        val peaks = (1 until score.size - 1).filter { i ->
            score[i].isFinite() && score[i] > output.threshold && score[i] > score[i - 1] && score[i] >= score[i + 1]
        }
        val kept = BooleanArray(peaks.size) { true }
        peaks.indices.sortedByDescending { score[peaks[it]] }.forEach { k ->
            if (!kept[k]) return@forEach
            var j = k - 1
            while (j >= 0 && peaks[k] - peaks[j] < output.minGapSamples) kept[j--] = false
            j = k + 1
            while (j < peaks.size && peaks[j] - peaks[k] < output.minGapSamples) kept[j++] = false
        }
        return peaks.filterIndexed { k, _ -> kept[k] }
    }

    /** What a person reads about one recording: how many events, the mean time between them and its spread. */
    data class Summary(val count: Int, val meanIntervalS: Double?, val spread: Double?) {
        fun lines(event: String): List<String> = listOfNotNull(
            // A beat's mean interval is the heart rate, the number a person looks for first.
            if (event == "beat") meanIntervalS?.let { "Heart rate: ${"%.0f".format(java.util.Locale.ROOT, 60.0 / it)} bpm" } else null,
            "$count ${if (count == 1) event else event + "s"}",
            meanIntervalS?.let { "Mean $event time: ${"%.2f".format(java.util.Locale.ROOT, it)} s" },
            spread?.let { "Spread of $event time: ${"%.1f".format(java.util.Locale.ROOT, it * 100)} % (lower is more even)" },
        )
    }

    fun summary(events: List<Int>, rateHz: Int): Summary {
        val intervals = events.zipWithNext { a, b -> (b - a).toDouble() / rateHz }
        if (intervals.isEmpty()) return Summary(events.size, null, null)
        val mean = intervals.average()
        val spread = if (intervals.size < 2) null
            else sqrt(intervals.sumOf { (it - mean) * (it - mean) } / (intervals.size - 1)) / mean
        return Summary(events.size, mean, spread)
    }
}
