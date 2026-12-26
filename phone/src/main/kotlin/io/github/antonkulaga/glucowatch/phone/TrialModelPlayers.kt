package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.GlucosePredictor
import glucowatch.core.GlucoseReading
import glucowatch.core.OnnxPredictor
import glucowatch.core.Predictors
import glucowatch.core.Trend
import glucowatch.core.trial.TrialModels
import glucowatch.core.trial.TrialProtocol
import glucowatch.core.trial.TrialRules
import glucowatch.core.trial.TrialReading
import kotlin.math.roundToInt

/**
 * The models that play beside a person in a trial (docs/trial-protocol.md, `x-models`). Run once, when the person locks a
 * glucose guess, on the same readings the guess was drawn on, never in the background. A trial that lists models gets
 * those it can find on this phone: a built-in by its id or name, an imported model when its file's SHA-256 matches. A
 * trial that lists none gets the forecaster the person chose on the Model tab, so they always see how a model did.
 */
internal object TrialModelPlayers {
    /** Who plays on [rules] in [trial], by the name shown in the results; a listed model this phone lacks is left out. */
    fun players(context: Context, trial: TrialProtocol, rules: TrialRules): Map<String, GlucosePredictor> {
        if (rules.track != "glucose") return emptyMap()
        val store = PhoneModelStore(context)
        val listed = trial.models.filter { it.track == rules.track }
        if (listed.isEmpty()) {
            val chosen = PhoneSettingsStore(context).load().predictorId
            val model = if (chosen == OnnxPredictor.ID) store.predictor() else Predictors.byId(chosen)
            return model?.let { mapOf(it.displayName to it) }.orEmpty()
        }
        return listed.mapNotNull { wanted ->
            val model = if (wanted.builtIn) Predictors.all.firstOrNull { it.id.equals(wanted.name, true) || it.displayName.equals(wanted.name, true) }
                else store.predictor()?.takeIf { store.modelFileSha256() == wanted.sha256 }
            model?.let { wanted.name to it }
        }.toMap()
    }

    /**
     * Each player's curve for the guess locked at [lockedMs]: its forecast from [readings] (a copy of the session's) up to the lock,
     * on the guess's grid. A model that makes no forecast, or one too short for the whole guess, is left out. Slow for an
     * imported model: call it off the main thread.
     */
    fun curves(players: Map<String, GlucosePredictor>, rules: TrialRules, readings: List<TrialReading>, lockedMs: Long): Map<String, List<Double>> {
        val history = readings.filter { it.timeMs <= lockedMs }
            .map { GlucoseReading(it.timeMs, it.value.roundToInt(), Trend.None) }
        val last = history.lastOrNull() ?: return emptyMap()
        val minutes = (rules.startInS + rules.horizonS + 59) / 60 + 10
        return players.mapNotNull { (name, model) ->
            val forecast = runCatching { model.predict(history, minutes) }.getOrNull() ?: return@mapNotNull null
            TrialModels.curve(rules, lockedMs, forecast, last.timeMillis to last.mgdl.toDouble())?.let { name to it }
        }.toMap()
    }
}
