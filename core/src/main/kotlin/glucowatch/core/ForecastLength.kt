package glucowatch.core

/**
 * How far ahead the phone forecasts. The person picks a length, or leaves it to the model; a model is never
 * asked for more than it supports. Before this, an imported model always ran to its full length, which for
 * the ten-hour KronLSTM meant a ten-hour forecast with no way to see only the next hour.
 */
object ForecastLength {
    /** The person's choice that means "as far as the model goes". */
    const val MODEL = 0

    /** What a built-in predictor (a trend line) is drawn to when the person chose nothing. */
    const val BUILT_IN_DEFAULT = 30

    /** A trend line says little beyond two hours, whatever was picked for a model. */
    const val BUILT_IN_MAX = 120

    /** The lengths offered, in minutes. */
    val choices: List<Int> = listOf(MODEL, 30, 60, 120, 240)

    fun label(minutes: Int): String = when {
        minutes == MODEL -> "As far as the model goes"
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0 -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }

    /**
     * The minutes to forecast: [chosen] by the person ([MODEL] for none), held to what the predictor
     * supports. [modelMinutes] is an imported model's full length, or null for a built-in predictor.
     */
    fun minutes(chosen: Int, modelMinutes: Int?): Int = when {
        modelMinutes == null -> if (chosen <= MODEL) BUILT_IN_DEFAULT else minOf(chosen, BUILT_IN_MAX)
        chosen <= MODEL -> modelMinutes
        else -> minOf(chosen, modelMinutes)
    }
}
