package glucowatch.core

import kotlin.math.abs

/**
 * Meals and insulin the person logged in the app itself, joined to what the glucose source reported, for a
 * forecast. Before this, a meal logged on the phone was drawn on the chart but never given to the model, so a
 * carb-aware model (KronLSTM) changed its forecast only when the same meal also arrived from Nightscout.
 *
 * A logged entry the source already has is left out, so a meal entered in both places is not counted twice: a
 * logged meal is the same as a source meal within [SAME_MS], and a logged dose the same as a source bolus within it.
 */
object LoggedTreatments {
    const val SAME_MS = 15 * 60_000L

    fun merge(source: List<Treatment>, logged: List<Treatment>): List<Treatment> {
        val added = logged.mapNotNull { entry ->
            val carbs = entry.carbs.takeIf { it > 0 && source.none { s -> s.carbs > 0 && near(s, entry) } } ?: 0.0
            val insulin = entry.insulin.takeIf { it > 0 && source.none { s -> s.isBolus && near(s, entry) } } ?: 0.0
            if (carbs == 0.0 && insulin == 0.0) null else entry.copy(carbs = carbs, insulin = insulin)
        }
        return if (added.isEmpty()) source else (source + added).sortedBy { it.timeMillis }
    }

    private fun near(a: Treatment, b: Treatment) = abs(a.timeMillis - b.timeMillis) <= SAME_MS
}
