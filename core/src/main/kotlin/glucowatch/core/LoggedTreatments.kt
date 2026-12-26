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
/** What a forecast is given of the day's treatments: [treatments] as history, [plan] as announced meals. */
data class ForecastLog(val treatments: List<Treatment>, val plan: List<ForecastAnnouncement>)

object LoggedTreatments {
    const val SAME_MS = 15 * 60_000L

    fun merge(source: List<Treatment>, logged: List<Treatment>): List<Treatment> {
        val added = added(source, logged)
        return if (added.isEmpty()) source else (source + added).sortedBy { it.timeMillis }
    }

    /**
     * [merge] for a forecast made at [now] from the reading at [origin]. A model reads history only up to its
     * latest reading, so an event since then (a meal logged "now", between two readings) would wait up to five
     * minutes for the next one. Its carbohydrates go to the model as an announced meal at their own time when the
     * model takes announced meals ([announceCarbs]), which is how such a model was trained to meet a meal that has
     * not yet shown in the glucose. Otherwise they count at the latest reading, at most five minutes early. A
     * given dose always counts at the latest reading: it was delivered, and an announced bolus means a planned one.
     *
     * The source's own events since the reading go the same way, so a meal that arrives from the source while its
     * logged copy waits is counted once and not dropped with the copy. A source entry timed after [now] is not an
     * event yet: it hides no logged entry and the model does not read it. An announcement is known from the
     * event's own time ([ForecastAnnouncement.knownAt]); the caller gives the predictor [now] as the time the
     * forecast is made.
     */
    fun forForecast(source: List<Treatment>, logged: List<Treatment>, origin: Long?, now: Long, announceCarbs: Boolean): ForecastLog {
        // A bolus of which the pump has reported nothing yet must not hide the logged one: the forecast counts given units.
        val added = added(source.filter { it.timeMillis <= now && !(it.isBolus && it.insulin <= 0 && it.carbs <= 0) }, logged)
        val all = if (added.isEmpty()) source else (source + added).sortedBy { it.timeMillis }
        if (origin == null) return ForecastLog(all, emptyList())
        val plan = mutableListOf<ForecastAnnouncement>()
        var moved = false
        val routed = all.mapNotNull { entry ->
            val since = entry.timeMillis in (origin + 1)..now && (entry.durationMinutes == null || entry.isExtended) && (entry.carbs > 0 || entry.isBolus)
            if (!since) return@mapNotNull entry
            moved = true
            val announced = announceCarbs && entry.carbs > 0
            if (announced) plan += ForecastAnnouncement(entry.timeMillis, entry.timeMillis, carbs = entry.carbs.toFloat())
            // Of an extended bolus that began after the reading, what went in by now moves; the rest is still to come.
            val length = entry.durationMinutes?.takeIf { it > 0 }
            if (entry.isExtended) return@mapNotNull entry.copy(timeMillis = origin, durationMinutes = null, plan = null, length = null,
                insulin = entry.insulin * (if (length == null) 1.0 else ((now - entry.timeMillis) / (length * 60_000)).coerceIn(0.0, 1.0))).takeIf { it.isBolus }
            entry.copy(timeMillis = origin, carbs = if (announced) 0.0 else entry.carbs).takeIf { it.carbs > 0 || it.isBolus }
        }
        return ForecastLog(if (moved) routed.sortedBy { it.timeMillis } else all, plan)
    }

    private fun added(source: List<Treatment>, logged: List<Treatment>) = logged.mapNotNull { entry ->
        val carbs = entry.carbs.takeIf { it > 0 && source.none { s -> s.carbs > 0 && near(s, entry) } } ?: 0.0
        val insulin = entry.insulin.takeIf { it > 0 && source.none { s -> s.isBolus && near(s, entry) } } ?: 0.0
        if (carbs == 0.0 && insulin == 0.0) null else entry.copy(carbs = carbs, insulin = insulin)
    }

    private fun near(a: Treatment, b: Treatment) = abs(a.timeMillis - b.timeMillis) <= SAME_MS
}
