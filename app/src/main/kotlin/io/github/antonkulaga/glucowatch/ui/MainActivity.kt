package io.github.antonkulaga.glucowatch.ui

import io.github.antonkulaga.glucowatch.data.clockTime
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.FrameLayout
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
import io.github.antonkulaga.glucowatch.R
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
    private lateinit var pager: PageScroll

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val screen = resources.displayMetrics.widthPixels
        // Three pages, one screen each, moved by a swipe or the bezel (Livia, 2026-12-23): the glucose, then
        // Refresh, Alarms and Settings, then version, graphs and forecasts. Round screens clip the corners, so
        // text keeps inside the circle. The first page matches the tile: value and change on top, the chart
        // through the middle. No clock, battery or heart rate here: the face has them.
        val side = (screen * 0.09).toInt()
        value = TextView(this).apply {
            textSize = 35f; gravity = Gravity.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
        }
        status = text(12f, Brand.MUTED)
        iob = chip(ChartRenderer.COLOR_INSULIN)
        cob = chip(ChartRenderer.COLOR_CARBS)
        chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            addView(iob); addView(cob, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        }
        chart = ImageView(this).apply { adjustViewBounds = true }
        forecast = text(12f, ChartRenderer.COLOR_FORECAST)
        therapy = text(11f, Brand.TEXT).apply { setLineSpacing(dp(2).toFloat(), 1f) }
        source = text(11f, Brand.MUTED)

        val glucose = page(side, screen, top = 0.05, bottom = 0.05).apply {
            addView(value, wrap(0))
            addView(status, wrap(2))
            // IOB and COB under the change, where the circle is still wide; the bottom keeps only one short line.
            addView(chips, wrap(4))
            // Rim to rim, like the face: the chart ignores the page's side padding.
            addView(chart, wrap(4).apply { marginStart = -side; marginEnd = -side })
            // Narrower than the page: it sits low, where the circle is narrow, and wraps there instead of running off it.
            addView(forecast, across(screen, 0.66, 2))
        }
        val actions = page((screen * 0.12).toInt(), screen, top = 0.08, bottom = 0.08).apply {
            addView(row(
                round("Refresh", R.drawable.ic_refresh, primary = true) { refresh() },
                round("Alarms", R.drawable.ic_bell) { open(AlarmsActivity::class.java) },
                round("Settings", R.drawable.ic_settings) { open(SettingsActivity::class.java) },
            ), wrap(0))
            addView(source, wrap(10))
            addView(therapy, wrap(6))
        }
        val more = page(side, screen, top = 0.06, bottom = 0.06).apply {
            // The version page on its own, not only under Settings (Livia, 2026-12-21: "easier and faster to check").
            // Wide pills, one under another: the round screen keeps their labels whole, as a 2 x 2 grid did not.
            addView(pill("Version and update", R.drawable.ic_info) { open(WatchInfoActivity::class.java) }, across(screen, 0.70, 0))
            addView(pill("Check graphs", R.drawable.ic_chart) { open(HistoryActivity::class.java) }, across(screen, 0.82, 6))
            addView(pill("Prediction history", R.drawable.ic_history) { open(PredictionHistoryActivity::class.java) }, across(screen, 0.82, 6))
            addView(pill("Check prediction", R.drawable.ic_check) { checkPrediction() }, across(screen, 0.70, 6))
        }
        pager = PageScroll(this).apply { addPage(glucose); addPage(actions); addPage(more) }
        val dots = PageDots(this).apply { count = pager.pageCount() }
        pager.onPage = { dots.current = it; dots.contentDescription = "Page ${it + 1} of ${pager.pageCount()}" }
        setContentView(FrameLayout(this).apply {
            addView(pager, FrameLayout.LayoutParams(-1, -1))
            addView(dots, FrameLayout.LayoutParams(-1, -1))
        })
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean =
        if (pager.onRotary(event)) true else super.onGenericMotionEvent(event)

    override fun onResume() {
        super.onResume()
        pager.requestFocus()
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
                // The phone is the source and is paired: its forecast, or the one the person picked, is ready to check.
                store.save(settings.copy(predictionEnabled = true))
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
                if (state.earlier != null) "The forecast for this reading is not here yet. Try again at the next one."
                else "No forecast yet. Check the source and the forecast in Settings."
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
            // Made-up numbers say so beside the number, as on the face and the tiles (D23).
            "DEMO".takeIf { latest != null && (state.settings.demo || state.relayedSource?.startsWith("Demo") == true) },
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
        chart.setImageBitmap(ChartRenderer.render(state, width, (width * 0.34).toInt(), edge = true, appMarks = true))

        val p = state.shown?.points?.lastOrNull()
        val fromLoop = state.settings.predictorId == LoopStatus.MODEL_ID && state.settings.source in GlucoseRepository.LOOP_SOURCES
        val fromPhone = state.settings.predictorId == PhoneLink.MODEL_ID && state.settings.source == DataSource.PHONE
        val minutes = state.forecastMinutes
        forecast.text = when {
            !state.settings.predictionEnabled -> ""
            p == null && fromLoop -> "No fresh loop forecast"
            p == null && fromPhone -> "No fresh phone forecast"
            // Said shorter than on the phone: the second line sits where the round screen is narrow.
            p == null && latest != null && !state.isStale() && glucowatch.core.ForecastStart.needs(state.settings.predictorId) != null ->
                "Forecast needs 1 h of\nreadings, no gaps"
            p == null -> ""
            state.earlier != null -> "${unit.format(p.mgdl)} in $minutes min\nfrom ${clockTime(state.earlierAt)}"
            else -> "${unit.format(p.mgdl)} in $minutes min" + if (fromLoop) "  ·  ${loop?.forecastName ?: "loop"}" else ""
        }
        forecast.visibility = if (forecast.text.isEmpty()) View.GONE else View.VISIBLE

        val bolus = state.treatments.lastManualBolus(now)
        val carbs = state.treatments.lastCarbs(now)
        therapy.text = listOfNotNull(
            loop?.takeIf { it.isStale(now) }?.let { "Loop quiet for ${formatAge(it.ageMinutes(now))}" },
            bolus?.let { "Bolus ${formatAmount(it.insulin)} U${if (it.plan != null) " set, running" else ""}  ·  ${formatAge((now - it.timeMillis) / 60_000)} ago" },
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
                DataSource.NIGHTSCOUT -> "Nightscout"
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

    /** One screen of the pager: a centred column inside the circle. */
    private fun page(side: Int, screen: Int, top: Double = 0.1, bottom: Double = 0.1) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(side, (screen * top).toInt(), side, (screen * bottom).toInt())
        clipToPadding = false  // the chart reaches into the side padding
    }

    private fun row(vararg items: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
        items.forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
    }

    /** A round icon button with its name under it; the whole cell takes the tap. */
    private fun round(label: String, icon: Int, primary: Boolean = false, action: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        contentDescription = label
        isClickable = true
        setOnClickListener { action() }
        val circle = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (primary) 0xFF2E3336.toInt() else Brand.SURFACE) }
        addView(ImageView(this@MainActivity).apply {
            setImageResource(icon)
            imageTintList = android.content.res.ColorStateList.valueOf(Brand.TEXT)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(13), dp(13), dp(13), dp(13))
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x40FFFFFF), circle, null)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isDuplicateParentStateEnabled = true
        }, LinearLayout.LayoutParams(dp(50), dp(50)))
        addView(text(11f, Brand.MUTED).apply { text = label; maxLines = 2 }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
    }

    /** A wide rounded button with its icon on the left, as Wear OS lists its chips. */
    private fun pill(label: String, icon: Int, action: () -> Unit) = TextView(this).apply {
        text = label; textSize = 12f; setTextColor(Brand.TEXT); maxLines = 2
        gravity = Gravity.CENTER_VERTICAL
        contentDescription = label
        minHeight = dp(36)
        setPadding(dp(14), dp(6), dp(14), dp(6))
        compoundDrawablePadding = dp(10)
        setCompoundDrawablesRelative(getDrawable(icon)!!.mutate().apply { setTint(Brand.TEXT); setBounds(0, 0, dp(20), dp(20)) }, null, null, null)
        val shape = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(Brand.SURFACE) }
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x40FFFFFF), shape, null)
        isClickable = true
        setOnClickListener { action() }
    }

    /** [share] of the screen's width, centred: the top and bottom pills are narrower, where the circle is. */
    private fun across(screen: Int, share: Double, top: Int) =
        LinearLayout.LayoutParams((screen * share).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun open(activity: Class<out Activity>) = startActivity(Intent(this, activity))

    private fun text(size: Float, color: Int) = TextView(this).apply {
        textSize = size; gravity = Gravity.CENTER; setTextColor(color)
    }

    /** A rounded pill with a dark fill and the value in [color]. */
    private fun chip(color: Int) = TextView(this).apply {
        textSize = 12f; setTextColor(color); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(dp(9), dp(3), dp(9), dp(3))
        background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(Brand.SURFACE) }
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun wrap(top: Int) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        .apply { topMargin = dp(top) }
}
