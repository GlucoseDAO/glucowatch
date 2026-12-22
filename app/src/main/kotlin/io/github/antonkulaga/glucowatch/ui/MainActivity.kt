package io.github.antonkulaga.glucowatch.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import glucowatch.core.LoopStatus
import glucowatch.core.PredictionChecks
import glucowatch.core.Region
import glucowatch.core.formatAge
import glucowatch.core.formatAmount
import glucowatch.core.lastCarbs
import glucowatch.core.lastDelta
import glucowatch.core.lastManualBolus
import glucowatch.core.activeTempBasal
import glucowatch.core.lastBasal
import glucowatch.core.link.PhoneLink
import io.github.antonkulaga.glucowatch.chart.ChartRenderer
import io.github.antonkulaga.glucowatch.data.DataSource
import io.github.antonkulaga.glucowatch.data.GlucoseRepository
import io.github.antonkulaga.glucowatch.data.GlucoseState
import io.github.antonkulaga.glucowatch.data.PhonePairingStore
import io.github.antonkulaga.glucowatch.data.SettingsStore
import io.github.antonkulaga.glucowatch.data.RefreshReceiver
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/** Current value, full chart and status; tapping any complication opens this screen. */
class MainActivity : Activity() {
    private val scope = MainScope()

    /** Check prediction sent the user to Settings to turn the forecast on; check again on return. */
    private var checkOnReturn = false
    private lateinit var value: TextView
    private lateinit var status: TextView
    private lateinit var chips: LinearLayout
    private lateinit var iob: TextView
    private lateinit var cob: TextView
    private lateinit var chart: ImageView
    private lateinit var forecast: TextView
    private lateinit var therapy: TextView
    private lateinit var source: TextView
    private lateinit var scroll: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val screen = resources.displayMetrics.widthPixels
        // Round screens clip the corners: keep text inside the circle while it scrolls past. The
        // first screen matches the tile: value and change on top, the chart through the middle.
        val side = (screen * 0.09).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(side, (screen * 0.08).toInt(), side, (screen * 0.3).toInt())
            clipToPadding = false  // the chart reaches into the side padding
        }
        value = TextView(this).apply {
            textSize = 38f; gravity = Gravity.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
        }
        status = text(13f, Brand.MUTED)
        iob = chip(ChartRenderer.COLOR_INSULIN)
        cob = chip(ChartRenderer.COLOR_CARBS)
        chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            addView(iob); addView(cob, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        }
        chart = ImageView(this).apply { adjustViewBounds = true }
        forecast = text(13f, ChartRenderer.COLOR_FORECAST)
        therapy = text(13f, Brand.TEXT).apply { setLineSpacing(dp(3).toFloat(), 1f) }
        source = text(11f, Brand.MUTED)
        val refresh = Button(this).apply {
            text = "Refresh"; setOnClickListener { refresh() }
            Brand.style(this, primary = true)
        }
        val check = Button(this).apply {
            text = "Check prediction"
            setOnClickListener { checkPrediction() }
            Brand.style(this, primary = false)
        }
        val history = Button(this).apply {
            text = "Prediction history"
            setOnClickListener { startActivity(Intent(this@MainActivity, PredictionHistoryActivity::class.java)) }
            Brand.style(this, primary = false)
        }
        val graphs = Button(this).apply {
            text = "Check graphs"
            setOnClickListener { startActivity(Intent(this@MainActivity, HistoryActivity::class.java)) }
            Brand.style(this, primary = false)
        }
        val settings = Button(this).apply {
            text = "Settings"
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
            Brand.style(this, primary = false)
        }
        column.addView(value, wrap(0))
        column.addView(status, wrap(2))
        // Rim to rim, like the face: the chart ignores the column's side padding.
        column.addView(chart, wrap(6).apply { marginStart = -side; marginEnd = -side })
        column.addView(forecast, wrap(4))
        column.addView(chips, wrap(8))
        column.addView(therapy, wrap(8))
        column.addView(source, wrap(8))
        column.addView(Button(this).apply {
            text = "Alarms"; Brand.style(this, primary = false)
            setOnClickListener { startActivity(Intent(this@MainActivity, AlarmsActivity::class.java)) }
        }, wrap(10))
        // The version page on its own, not only under Settings (Livia, 2026-12-21: "easier and faster to check").
        column.addView(Button(this).apply {
            text = "Version"; Brand.style(this, primary = false)
            setOnClickListener { startActivity(Intent(this@MainActivity, WatchInfoActivity::class.java)) }
        }, wrap(6))
        column.addView(refresh, wrap(14))
        column.addView(check, wrap(6))
        column.addView(history, wrap(6))
        column.addView(graphs, wrap(6))
        column.addView(settings, wrap(6))
        scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(column); attachRotary() }
        setContentView(scroll)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean =
        if (scroll.onRotaryScroll(event)) true else super.onGenericMotionEvent(event)

    override fun onResume() {
        super.onResume()
        scroll.requestFocus()
        show(GlucoseRepository(this).state())
        askBatteryOnce()
        if (checkOnReturn) {
            checkOnReturn = false
            if (SettingsStore(this).load().predictionEnabled) return checkPrediction()
        }
        refresh()
    }

    /**
     * Once, on the phone link: Android's own question to let GlucoWatch run in the background without battery limits.
     * A watch app opened rarely is held back by Wear OS, and its 5-minute fetches can then wait for hours (Livia,
     * 2026-12-21: the watch 6 h behind the phone). The answer is the system's and stays; asked again only if refused
     * and the person opens Settings › Battery themselves.
     */
    private fun askBatteryOnce() {
        val prefs = getSharedPreferences("asked", MODE_PRIVATE)
        if (prefs.getBoolean("battery", false) || SettingsStore(this).load().source != DataSource.PHONE) return
        val power = getSystemService(android.os.PowerManager::class.java)
        if (power.isIgnoringBatteryOptimizations(packageName)) return
        prefs.edit().putBoolean("battery", true).apply()
        runCatching {
            startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName")))
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun refresh() {
        source.text = "Refreshing…"
        scope.launch { show(RefreshReceiver.refreshNow(applicationContext)) }
    }

    /**
     * Keep the model's whole forecast. The face only draws the next [Settings.horizonMinutes],
     * so a 2-hour phone model is stored past the part visible on the face.
     */
    private fun checkPrediction() {
        val store = SettingsStore(this)
        val settings = store.load()
        if (!settings.predictionEnabled) {
            if (settings.source == DataSource.PHONE && PhonePairingStore(this).load() != null) {
                // The phone is the source and is paired: its model is the forecast to check, so turn it on.
                store.save(settings.copy(predictionEnabled = true, predictorId = PhoneLink.MODEL_ID))
            } else {
                // Which forecast to use is the user's choice here; open it ready, and check once they come back.
                checkOnReturn = true
                startActivity(Intent(this, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_FORECAST, true))
                return
            }
        }
        source.text = "Storing forecast…"
        scope.launch {
            val state = RefreshReceiver.refreshNow(applicationContext)
            show(state)
            val prediction = state.prediction
            val message = if (prediction == null || prediction.points.isEmpty()) {
                "No forecast yet. Check the source and the forecast in Settings."
            } else {
                PredictionChecks.record(File(filesDir, PredictionChecks.FILE_NAME), prediction)
                "Stored this forecast, ${state.forecastMinutes} min."
            }
            source.text = message
            // The line above is small and easy to miss; without this the tap looked as if it did nothing.
            android.widget.Toast.makeText(this@MainActivity, message, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun show(state: GlucoseState) {
        val unit = state.settings.unit
        val latest = state.latest
        val now = System.currentTimeMillis()
        if (latest == null) {
            value.text = "---"
            value.setTextColor(Color.WHITE)
        } else {
            value.text = "${unit.format(latest.mgdl.toDouble())} ${latest.trend.arrow}"
            value.setTextColor(if (state.isStale()) Brand.MUTED else ChartRenderer.colorFor(latest.mgdl.toDouble(), state))
        }
        status.text = listOfNotNull(
            state.readings.lastDelta()?.let { "${unit.formatDelta(it)} ${unit.label}" },
            state.ageMinutes()?.let { if (it < 1) "now" else "${formatAge(it)} ago" },
        ).joinToString("  ·  ")

        val loop = state.loop
        val fresh = state.freshLoop(now)
        iob.text = fresh?.iob?.let { "${formatAmount(it, 1)} U  IOB" }.orEmpty()
        cob.text = fresh?.cob?.let { "${formatAmount(it, 0)} g  COB" }.orEmpty()
        iob.visibility = if (iob.text.isEmpty()) View.GONE else View.VISIBLE
        cob.visibility = if (cob.text.isEmpty()) View.GONE else View.VISIBLE
        chips.visibility = if (fresh == null) View.GONE else View.VISIBLE

        val width = resources.displayMetrics.widthPixels
        chart.setImageBitmap(ChartRenderer.render(state, width, (width * 0.38).toInt(), edge = true))

        val p = state.prediction?.points?.lastOrNull()
        val fromLoop = state.settings.predictorId == LoopStatus.MODEL_ID && state.settings.source in GlucoseRepository.LOOP_SOURCES
        val fromPhone = state.settings.predictorId == PhoneLink.MODEL_ID && state.settings.source == DataSource.PHONE
        val minutes = state.forecastMinutes
        forecast.text = when {
            !state.settings.predictionEnabled -> ""
            p == null && fromLoop -> "No fresh loop forecast"
            p == null && fromPhone -> "No fresh phone forecast"
            p == null -> ""
            else -> "${unit.format(p.mgdl)} in $minutes min" + if (fromLoop) "  ·  ${loop?.forecastName ?: "loop"}" else ""
        }
        forecast.visibility = if (forecast.text.isEmpty()) View.GONE else View.VISIBLE

        val bolus = state.treatments.lastManualBolus(now)
        val carbs = state.treatments.lastCarbs(now)
        therapy.text = listOfNotNull(
            loop?.takeIf { it.isStale(now) }?.let { "Loop quiet for ${formatAge(it.ageMinutes(now))}" },
            bolus?.let { "Bolus ${formatAmount(it.insulin)} U  ·  ${formatAge((now - it.timeMillis) / 60_000)} ago" },
            state.treatments.activeTempBasal(now)?.let { it.activeTempLabel(now) }
                ?: state.treatments.lastBasal(now)?.let { "${it.basalDescription()}  ·  ${formatAge((now - it.timeMillis) / 60_000)} ago" },
            carbs?.let { "Carbs ${formatAmount(it.carbs, 0)} g  ·  ${formatAge((now - it.timeMillis) / 60_000)} ago" },
        ).joinToString("\n")
        therapy.visibility = if (therapy.text.isEmpty()) View.GONE else View.VISIBLE

        val region = if (state.settings.region == Region.OUS) "EU" else state.settings.region.name
        source.text = listOfNotNull(
            when (state.settings.source) {
                DataSource.DEMO -> if (state.settings.demo) "DEMO · made-up numbers, not anyone's glucose"
                    else "Not connected. Choose your source in Settings, or pair the phone app."
                DataSource.SHARE -> "Dexcom Share · $region"
                DataSource.NIGHTSCOUT -> "Nightscout · API ${state.settings.nightscoutApi.name.lowercase()}"
                DataSource.CARELINK -> "CareLink"
                // When the watch last heard from the phone, so a stalled link shows at a glance (Livia, 2026-12-21).
                DataSource.PHONE -> "Phone app" + state.relayedSource?.let { " · $it" }.orEmpty() + "\n" + phoneSync(state)
            } + state.settings.extras.joinToString("") { " + " + if (it == DataSource.CARELINK) "CareLink" else it.label },
            state.lastError?.let { "⚠ $it" },
        ).joinToString("\n")
        source.setTextColor(if (state.lastError != null) ChartRenderer.COLOR_HIGH else Brand.MUTED)
    }

    /** "Synced 23:41" after a good sync with the phone, else how many tries in a row it did not answer. */
    private fun phoneSync(state: GlucoseState): String {
        if (state.lastFetchMillis <= 0) return "Not synced yet"
        val at = java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(
            java.time.Instant.ofEpochMilli(state.lastFetchMillis).atZone(java.time.ZoneId.systemDefault()))
        if (state.fetchedWithoutPhone > 0) return "Phone away · from ${state.withoutPhoneFrom} " + java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(
            java.time.Instant.ofEpochMilli(state.fetchedWithoutPhone).atZone(java.time.ZoneId.systemDefault()))
        if (state.linkFailures > 0) return "Phone not answering · ${state.linkFailures} tries, last $at"
        // A watch not yet paired also records a try: "Synced" only when the phone answered (its own source's
        // trouble, "Phone: …", is still an answer).
        return if (state.lastError == null || state.lastError.startsWith("Phone:")) "Synced $at" else "Not synced"
    }

    private fun text(size: Float, color: Int) = TextView(this).apply {
        textSize = size; gravity = Gravity.CENTER; setTextColor(color)
    }

    /** A rounded pill with a dark fill and the value in [color]. */
    private fun chip(color: Int) = TextView(this).apply {
        textSize = 13f; setTextColor(color); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(Brand.SURFACE) }
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun wrap(top: Int) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        .apply { topMargin = dp(top) }
}
