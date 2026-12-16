package io.github.antonkulaga.glucowatch.phone

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import glucowatch.core.hrv.MorningDebrief
import glucowatch.core.hrv.NightSource
import kotlinx.coroutines.*

/** The morning card opened: the nights against the usual band, and last night window by window (mockup v2). */
class MorningDetailActivity : PhoneScreenActivity(PhoneDestination.HOME) {
    private val scope = MainScope()
    private lateinit var body: LinearLayout

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(4), dp(18), dp(24)) }
        setContentView(ScrollView(this).apply { setBackgroundColor(Brand.BACKGROUND); addView(body) })
        scope.launch {
            val m = runCatching { withContext(Dispatchers.IO) { MorningData.load(this@MorningDetailActivity, PhoneRepository(this@MorningDetailActivity).state()) } }
                .getOrNull()
            if (m == null) { text("No night with data yet.", 16f, Brand.MUTED); return@launch }
            show(m)
        }
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun show(m: Morning) {
        text(if (m.hrv) "Heart rate variability" else "Resting heart rate", 26f, Brand.TEXT).typeface = Typeface.DEFAULT_BOLD
        text(when (m.source) {
            NightSource.HEALTH_CONNECT_HRV -> "RMSSD, one number per night · from Health Connect"
            NightSource.WATCH_BEATS -> "RMSSD, one number per night · from your watch's beat intervals"
            NightSource.SAMSUNG_HRV -> "RMSSD, one number per night · from your Samsung Health export"
            NightSource.SAMSUNG_BEATS -> "RMSSD, one number per night · from the beat intervals in your Samsung Health export"
            NightSource.HEALTH_CONNECT_RESTING -> "One number per night · from Health Connect"
            NightSource.HEART_RATE -> "Lowest 5-minute heart rate, one number per night"
        }, 14f, Brand.MUTED)
        card {
            text("${m.nights.size} ${if (m.nights.size == 1) "night" else "nights"}", 15f, Brand.MUTED, it)
            it.addView(NightBarsView(this).apply { set(m.nights, m.usual) }, LinearLayout.LayoutParams(-1, dp(170)).apply { topMargin = dp(6) })
            m.usual?.let { u -> text(MorningDebrief.usualLine(u, m.unit), 13f, Brand.MUTED, it) }
        }
        m.night?.let { night ->
            card {
                text("Last night, window by window", 15f, Brand.MUTED, it)
                it.addView(NightChartView(this).apply { set(m.from, m.until, m.glucose, night.windows) },
                    LinearLayout.LayoutParams(-1, dp(150)).apply { topMargin = dp(6) })
                val minutes = night.windows.firstOrNull()?.let { w -> (w.end - w.start) / 60_000L } ?: 3
                val skipped = if (night.skipped == 0) "" else " · ${night.skipped} skipped " +
                    if (night.skippedForMovement) "(you moved)" else "(movement or unclear beats)"
                text(if (m.source.ready) "${night.accepted} " + (if (night.accepted == 1) "value" else "values") + " " + m.source.label.replaceFirstChar { it.lowercase() } + skipped
                    else "${night.accepted} calm windows of $minutes min$skipped", 13f, Brand.MUTED, it)
            }
        }
        if (m.hrv) text("Lower than usual often follows short sleep, alcohol, illness coming on, stress, hard training or a night of " +
            "high glucose. One low night means little; several in a row are worth noticing.", 16f, Brand.TEXT).setPadding(0, dp(16), 0, 0)
        text("Not a medical device. Says nothing about a diagnosis.", 14f, Brand.MUTED).setPadding(0, dp(12), 0, 0)
    }

    private fun card(fill: (LinearLayout) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(14), dp(18), dp(14))
        background = GradientDrawable().apply { setColor(Brand.SURFACE); cornerRadius = dp(18).toFloat() }
        fill(this)
    }.also { body.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }) }

    private fun text(value: String, size: Float, color: Int, parent: LinearLayout = body) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color); setPadding(0, dp(4), 0, 0)
    }.also(parent::addView)

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
}
