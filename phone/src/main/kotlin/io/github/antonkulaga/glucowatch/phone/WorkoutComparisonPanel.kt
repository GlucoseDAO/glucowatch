package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.Typeface
import android.widget.*
import glucowatch.core.*
import kotlinx.coroutines.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Reuses report calculations and sparse traces; only the current expanded activity is decoded. */
internal class WorkoutComparisonPanel(context: Context, private val scope: CoroutineScope, private val id: String,
    private val date: LocalDate, private val zone: java.time.ZoneId = java.time.ZoneId.systemDefault()) : LinearLayout(context) {
    private val repository = WorkoutComparisonRepository(context)
    private var job: Job? = null
    private var data: WorkoutComparisonData? = null
    private var wholeDay = false
    private var chart: ExerciseChartView? = null
    private var detailOpen = false; private var comparisonOpen = false
    init { orientation = VERTICAL; setBackgroundColor(android.graphics.Color.WHITE); setPadding(dp(10), dp(10), dp(10), dp(12)) }
    fun close() { job?.cancel() }
    fun refresh() {
        job?.cancel()
        if (data?.account != repository.account()) { data = null; removeAllViews(); text("Loading comparison…") }
        job = scope.launch {
            try {
                val result = repository.load(id, date, zone)
                check(result.account == repository.account()) { "Source changed. Refresh the selected day." }
                data = result; render(result)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { removeAllViews(); text("Comparison unavailable: ${e.message}") }
        }
    }
    private fun render(d: WorkoutComparisonData) {
        val viewport = chart?.viewport()
        removeAllViews()
        val c = d.comparison; val w = d.workout; val a = c.analysis
        text("${date.format(DateTimeFormatter.ofPattern("EEEE d MMM yyyy"))} · ${d.zone.id}", muted = true)
        if (w.startMillis == w.endMillis) text("Summary only: no elapsed interval was supplied. Detailed duration comparisons are unavailable.")
        text(if (wholeDay) "Whole-day context" else "During activity", 22f)
        addView(WorkoutSummaryView(context, if (wholeDay) c.day else c.during, d.unit))
        if (c.day.readings.isEmpty() || c.day.pumpEvents == 0) {
            text("Matching glucose or pump history is not loaded for this day. Reuse the files already saved in GlucoPhone/Raw.", 14f)
            addView(Button(context).apply {
                text = "Use saved glucose / pump files"; isAllCaps = false; setTextColor(ReportStyle.INK)
                backgroundTintList = android.content.res.ColorStateList.valueOf(0xffeeeeee.toInt())
                setOnClickListener { scope.launch {
                    try { SavedHealthArchive.recover(context as android.app.Activity, d.zone); refresh() }
                    catch (e: CancellationException) { }
                    catch (e: Exception) { android.app.AlertDialog.Builder(context).setMessage(e.message).setPositiveButton("Close", null).show() }
                } }
            })
        }
        addView(Button(context).apply {
            text = if (wholeDay) "Show activity interval" else "Show whole-day context"; isAllCaps = false; setTextColor(ReportStyle.INK); backgroundTintList = android.content.res.ColorStateList.valueOf(0xffeeeeee.toInt())
            setOnClickListener { wholeDay = !wholeDay; chart = null; render(d) }
        })
        val inspect = text("Tap to inspect · drag to pan · pinch to zoom · double tap to reset", muted = true)
        val p = if (wholeDay) c.day else c.during
        chart = ExerciseChartView(context, w, a, d.glucose, d.rows, p.from, p.until, d.unit, d.zone) { inspect.text = it }.also {
            if (viewport != null) it.restore(viewport)
            addView(it, LayoutParams(-1, -2))
        }
        val details = WorkoutDisclosure(context, "Activity & zones", "Recorded session metrics and source notes.", light = true) { detailOpen = it }
        addView(details, space()); details.setOpen(detailOpen)
        fun metric(value: String) { text(value, parent = details.body) }
        metric("Full session: ${w.distanceM?.let { "%.2f km".format(Locale.US, it / 1000) } ?: "distance unavailable"} · ${(w.endMillis - w.startMillis) / 60_000} min")
        val seconds = w.timerSeconds ?: w.elapsedSeconds ?: (w.endMillis - w.startMillis) / 1000.0
        val speed = w.distanceM?.takeIf { seconds > 0 }?.let { it * 3.6 / seconds }
        val pace = w.distanceM?.takeIf { it > 0 && seconds > 0 }?.let { seconds / it * if (w.isSwim) 100 else 1000 }
        metric("Session mean speed: ${speed?.let { "%.2f km/h".format(Locale.US, it) } ?: "unavailable"}\nRecorded mean pace: ${pace?.let { "${it.toInt() / 60}:${(it.toInt() % 60).toString().padStart(2, '0')}" } ?: "unavailable"} ${if (w.isSwim) "min/100m" else "min/km"}")
        metric("Ascent ${w.ascentM?.toInt() ?: "unavailable"} m · descent ${w.descentM?.toInt() ?: "unavailable"} m")
        if (w.isSwim) metric("Pool ${w.poolLengthM?.toInt() ?: "unavailable"} m · ${w.lengths.count { it.active }} active lengths")
        metric("Heart rate: average ${(a.heartMean ?: w.summaryHeartRateMean)?.toInt() ?: "unavailable"} · maximum ${(a.heartMax ?: w.summaryHeartRateMax)?.toInt() ?: "unavailable"} bpm")
        if (w.samples.isEmpty()) metric("No timestamped observations supplied. Missing traces remain unavailable.")
        if (w.excludedSampleCount > 0) metric("${w.excludedSampleCount} observations outside the native session omitted.")
        if (w.pumpDisconnected) metric("Pump disconnected during swimming: user-reported, with session bounds as approximate timing.")
        val comparisons = WorkoutDisclosure(context, "Before / during / after", "One hour before the native session, this day's activity segment, and one hour after the session.", light = true) { comparisonOpen = it }
        addView(comparisons, space()); comparisons.setOpen(comparisonOpen)
        listOf("Hour before activity" to c.before, "During activity on this day" to c.during, "Hour after activity" to c.after).forEach { (title, period) ->
            text(title, 19f, parent = comparisons.body); summary(period, d.unit, comparisons.body)
        }
        text("Updated from saved history and available live cache. Grey = recorded elevation. Gaps remain blank. GAP uses the same Minetti estimate as the PDF. Basal is calculated from settings × time; recorded doses stay distinct. Missing records do not prove zero insulin or food.", 14f, muted = true)
    }
    private fun summary(p: ExerciseComparison.Period, unit: GlucoseUnit, parent: LinearLayout = this) {
        fun n(v: Double?) = v?.let { "%.1f".format(Locale.US, it) } ?: "unavailable"
        if (p.readings.isEmpty()) text("Glucose unavailable for this interval.", parent = parent)
        else {
            text("Mean ${p.mean?.let { n(unit.convert(it)) }} ${unit.label} · SD ${p.sd?.let { n(unit.convert(it)) } ?: "unavailable"}", parent = parent)
            text("${p.readings.size} readings · observed samples in ${unit.format(70.0)}–${unit.format(180.0)} ${unit.label}: ${n(p.ranges.percent(p.ranges.inRange))}%\nVery low ${n(p.ranges.percent(p.ranges.veryLow))}% · low ${n(p.ranges.percent(p.ranges.low))}% · high ${n(p.ranges.percent(p.ranges.high))}% · very high ${n(p.ranges.percent(p.ranges.veryHigh))}%", parent = parent)
        }
        fun units(v: Double?) = v?.let { "%.2f U".format(Locale.US, it) } ?: "unavailable"
        text("Recorded bolus: ${units(p.bolus)}\nCalculated basal: ${units(p.basal.units)}${if (p.basal.units != null && !p.basal.complete) " (partial coverage)" else ""}\nLogged carbs: ${p.carbs?.let { "%.0f g".format(Locale.US, it) } ?: "unavailable"}", parent = parent)
        if (p.recordedBasal != null) text("Recorded basal: ${units(p.recordedBasal)} · used in the total instead of the rate estimate", parent = parent)
        text("${if (p.recordedBasal != null) "Recorded" else "Calculated"} total insulin: ${units(p.totalInsulin)}", parent = parent)
    }
    private fun text(value: String, size: Float = 16f, muted: Boolean = false, parent: LinearLayout = this) = TextView(context).apply {
        text = value; textSize = size; setTextColor(if (muted) ReportStyle.GREY else ReportStyle.INK)
        if (size > 18) typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(7), 0, dp(7))
    }.also(parent::addView)
    private fun space() = LayoutParams(-1, -2).apply { topMargin = dp(12) }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
}
