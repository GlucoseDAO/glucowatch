package io.github.antonkulaga.glucowatch.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import glucowatch.alerts.AlarmModel
import glucowatch.alerts.AlarmModelFix
import glucowatch.alerts.PredictiveAlarmsPanel
import glucowatch.core.ForecastReviewer
import glucowatch.core.LoopStatus
import glucowatch.core.Predictors
import glucowatch.core.link.PhoneLink
import io.github.antonkulaga.glucowatch.data.DataSource
import io.github.antonkulaga.glucowatch.data.GlucoseRepository
import io.github.antonkulaga.glucowatch.data.SettingsStore
import io.github.antonkulaga.glucowatch.BuildConfig

/** The watch uses a scrollable destination, matching its existing Settings navigation. */
class AlarmsActivity : Activity() {
    private lateinit var panel: PredictiveAlarmsPanel
    private lateinit var scroll: ScrollView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        panel = PredictiveAlarmsPanel(this, ::selectedModel,
            { startActivity(Intent(this, GlucoseAlertsActivity::class.java)) },
            { pattern -> startActivity(Intent(this, AlarmCustomizationActivity::class.java)
                .putExtra(glucowatch.alerts.AlarmDeliveryActivity.EXTRA_PATTERN, pattern?.key)) }, "watch", onChanged = {
                if(glucowatch.alerts.PredictiveAlarmPreferences(this).requested)io.github.antonkulaga.glucowatch.data.RefreshReceiver.kick(this)
            })
        val side = (resources.displayMetrics.widthPixels * .12).toInt()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(side, dp(28), side, dp(70))
            addView(Button(this@AlarmsActivity).apply {
                text = "Back"; gravity = Gravity.CENTER; Brand.style(this, primary = false)
                minHeight = dp(32); minimumHeight = dp(32); setPadding(0, 0, 0, 0)
                setOnClickListener { finish() }
            }, LinearLayout.LayoutParams(-1, dp(32)))
            addView(panel)
        }
        scroll = ScrollView(this).apply { addView(body); isVerticalScrollBarEnabled = false; attachRotary() }
        setContentView(scroll)
    }

    private fun selectedModel(): AlarmModel {
        val settings = SettingsStore(this).load()
        val id = settings.predictorId.takeIf { settings.predictionEnabled }?.takeIf { selected ->
            Predictors.all.any { it.id == selected } ||
                selected == PhoneLink.MODEL_ID && settings.source == DataSource.PHONE ||
                selected == LoopStatus.MODEL_ID && GlucoseRepository.hasLoopForecast(settings) ||
                selected == "onnx" && BuildConfig.DEBUG && filesDir.resolve("debug-model/model.onnx").isFile
        }
        val name = when (id) {
            // Off is the default of a fresh install, and a model is chosen all the same (issue 59).
            null -> if (settings.predictionEnabled) "The chosen forecast is not available" else "Forecast is off"
            PhoneLink.MODEL_ID -> GlucoseRepository(this).state().prediction?.modelId?.let(ForecastReviewer::title) ?: "Selected phone model"
            LoopStatus.MODEL_ID -> "Nightscout loop forecast"
            else -> ForecastReviewer.title(id)
        }
        // Settings opens at the forecast with "Show forecast" already ticked, and saves it on the way back.
        val fix = if (id != null) null else AlarmModelFix(
            if (settings.predictionEnabled) "These alarms need a forecast. Choose another one."
            else "These alarms need a forecast. Turn it on, then come back here.",
            if (settings.predictionEnabled) "Choose a forecast" else "Turn on the forecast",
        ) { startActivity(Intent(this, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_FORECAST, true)) }
        return AlarmModel(id, name, settings.unit, fix)
    }

    override fun onResume() { super.onResume(); panel.refresh(); scroll.requestFocus() }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
