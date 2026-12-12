package glucowatch.core.anymodel

import java.util.Locale

/**
 * How long one run of a model on the phone took, said under its result: the input made ready (a photo decoded and
 * cropped, a recording resampled), the model opened from its file, and the run itself. A model is opened for each
 * run and closed after it, so the middle figure is what keeping it open would save.
 */
data class ModelTiming(val prepareMs: Long, val loadMs: Long, val runMs: Long) {
    val line get() = "Input ready in ${seconds(prepareMs)} · model opened in ${seconds(loadMs)} · run took ${seconds(runMs)}"

    companion object {
        /** Two decimals under ten seconds, one above: 0.34 s, 12.5 s. */
        fun seconds(ms: Long): String = maxOf(ms, 0L).let { String.format(Locale.US, if (it < 10_000) "%.2f s" else "%.1f s", it / 1000.0) }
    }
}
