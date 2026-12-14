package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import glucowatch.core.GlucosePalette
import glucowatch.core.GlucoseUnit
import glucowatch.core.trial.OpenCurve
import glucowatch.core.trial.TrialReading
import glucowatch.core.trial.TrialRules
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The chart a guess is drawn on: the person's own line up to now, and beyond it one column per moment of the
 * trial's grid. A finger dragged across the columns leaves the guess; each column snaps to the grid. While a
 * locked curve waits, it stays where it was drawn and the real line grows over it.
 *
 * Colours follow the app's rule: the real line is white, a guess is the forecast grey and dashed, "no
 * change" is a thin grey line. Noisy tracks are drawn as the smoothed line their truth is read from.
 */
internal class TrialCurveView(context: Context) : View(context) {
    private var rules: TrialRules? = null
    private var readings: List<TrialReading> = emptyList()
    private var nowMs = 0L
    private var open: OpenCurve? = null
    private var grid = LongArray(0)
    private var drawn = arrayOfNulls<Double>(0)
    private var lastColumn = -1

    /** Called whenever the drawing changes; true once every column has a value. */
    var onDrawn: (Boolean) -> Unit = {}

    /**
     * The guess, one value per column, or null while nothing is drawn. A column left empty takes the straight line
     * between its drawn neighbours, or the nearest drawn value at either end (Livia: Lock did nothing while the
     * curve stopped short of the last column).
     */
    val guesses: List<Double>? get() {
        val known = drawn.indices.filter { drawn[it] != null }
        if (known.isEmpty()) return null
        return drawn.indices.map { i ->
            drawn[i] ?: run {
                val before = known.lastOrNull { it < i }; val after = known.firstOrNull { it > i }
                when {
                    before == null -> drawn[after!!]!!
                    after == null -> drawn[before]!!
                    else -> (drawn[before]!! + (drawn[after]!! - drawn[before]!!) * (i - before) / (after - before)).roundToInt().toDouble()
                }
            }
        }
    }

    /** An insulin dose or a meal at a moment, shown along the bottom of the chart as sugar-sugar did. */
    data class Mark(val timeMs: Long, val text: String)

    /** Doses and meals near the chart's window (Livia: the trial chart showed no insulin or food). */
    var marks: List<Mark> = emptyList()
        set(value) { field = value; invalidate() }

    /** What is drawn so far, kept by the page across a rebuild of the screen. */
    val draft: List<Double?> get() = drawn.toList()

    /** Puts back a drawing kept from before the page was rebuilt, when the columns are still the same. */
    fun restore(values: List<Double?>) {
        if (open != null || values.size != drawn.size || values.all { it == null }) return
        drawn = values.toTypedArray(); invalidate(); post { onDrawn(true) }
    }

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Brand.TEXT; style = Paint.Style.STROKE; strokeWidth = dp(2.5f); strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val raw = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Brand.MUTED; style = Paint.Style.FILL; alpha = 110 }
    private val guess = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Brand.FORECAST; style = Paint.Style.STROKE; strokeWidth = dp(2.5f); pathEffect = DashPathEffect(floatArrayOf(dp(7f), dp(5f)), 0f) }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Brand.FORECAST; style = Paint.Style.FILL }
    private val thin = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Brand.MUTED; style = Paint.Style.STROKE; strokeWidth = dp(1f); alpha = 90 }
    private val dashed = Paint(thin).apply { pathEffect = DashPathEffect(floatArrayOf(dp(3f), dp(4f)), 0f); alpha = 160 }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Brand.MUTED; textSize = dp(11f) }
    // Glucose as on the main chart (GlucoseChartView): the target band, white dashes at its edges, readings in the
    // glucose colour code. The guess stays the forecast grey and dashed, so it never reads as a measurement.
    private val band = Paint().apply { color = GlucoseChartView.BAND; style = Paint.Style.FILL }
    private val target = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GlucoseChartView.TARGET_LINE; style = Paint.Style.STROKE; strokeWidth = dp(1f); pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(4f)), 0f) }
    private val segment = Paint(line)

    /** The person's glucose unit for the axis labels; values stay in mg/dL, as the trial stores them. */
    var unit: GlucoseUnit = GlucoseUnit.MGDL
        set(value) { field = value; invalidate() }

    private fun glucose(rules: TrialRules) = rules.track == "glucose"
    private val clock = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

    /**
     * Shows [readings] of a track up to [nowMs]. With [open] set, that locked curve is drawn at its own
     * moments and nothing can be drawn; without it the columns start from now and wait for a finger.
     */
    /**
     * False for a trial that is not running: its chart ends at the last kept reading, a moment in the past, so that
     * moment carries its clock time instead of "now" and nothing can be drawn from it. Scrolling back still works.
     */
    var live: Boolean = true
        set(value) { if (field != value) { field = value; if (!value) { drawn = arrayOfNulls(drawn.size); lastColumn = -1 }; invalidate() } }

    fun show(rules: TrialRules, readings: List<TrialReading>, nowMs: Long, open: OpenCurve?) {
        val newGrid = rules.grid(open?.lockedMs ?: nowMs)
        // A drawing in progress is kept while the clock moves on; it is dropped only when the columns change shape.
        if (this.rules != rules || drawn.size != newGrid.size || (open != null) != (this.open != null)) {
            drawn = arrayOfNulls(newGrid.size)
            lastColumn = -1
            post { onDrawn(false) }
        }
        this.rules = rules; this.readings = readings; this.nowMs = nowMs; this.open = open; grid = newGrid
        contentDescription = if (open != null) "Your locked guess for ${rules.track} and the real line so far"
            else if (!live && readings.isEmpty()) "Chart of ${rules.track}. No readings yet."
            else if (!live) "Chart of ${rules.track}, stopped. It ends at the last reading kept, ${clock.format(Instant.ofEpochMilli(nowMs))}. Drag sideways for earlier readings."
            else "Chart of ${rules.track}. Drag across the right part to draw your guess."
        invalidate()
    }

    /** Wipes the drawing so the person can start again. */
    fun clear() { drawn = arrayOfNulls(grid.size); lastColumn = -1; onDrawn(false); invalidate() }

    // ---- geometry ----

    private val left get() = dp(40f)
    private val right get() = width - dp(10f)
    private val top get() = dp(10f)
    private val bottom get() = height - dp(22f)
    private var fromMs = 0L
    private var untilMs = 1L
    private var low = 0.0
    private var high = 1.0

    private fun x(timeMs: Long) = left + (right - left) * (timeMs - fromMs).toFloat() / (untilMs - fromMs).coerceAtLeast(1)
    private fun y(value: Double) = (bottom - (bottom - top) * ((value - low) / (high - low))).toFloat()
    private fun valueAt(py: Float) = low + (high - low) * ((bottom - py) / (bottom - top)).coerceIn(0f, 1f)

    /** The line the truth is read from: the readings themselves, or their mean over the track's smoothing window. */
    private fun smoothed(rules: TrialRules): List<TrialReading> {
        if (rules.smoothS == 0 || readings.size < 2) return readings
        val half = rules.smoothS * 500L
        var first = 0
        var last = 0
        var sum = 0.0
        return readings.map { point ->
            while (last < readings.size && readings[last].timeMs <= point.timeMs + half) sum += readings[last++].value
            while (readings[first].timeMs < point.timeMs - half) sum -= readings[first++].value
            TrialReading(point.timeMs, sum / (last - first))
        }
    }

    private fun frame(rules: TrialRules, shown: List<TrialReading>) {
        val ends = grid.lastOrNull() ?: nowMs
        val span = (rules.startInS + rules.horizonS) * 1000L
        // The last three hours before now (as sugar-sugar showed), or the guess's own span if that is longer;
        // a sideways drag on the past ([panMs]) moves the whole window back, up to a day.
        fromMs = (open?.lockedMs ?: nowMs) - maxOf(span, PAST_MS) - panMs
        untilMs = maxOf(ends, nowMs) + rules.stepS * 500L - panMs
        val visible = shown.filter { it.timeMs >= fromMs }.map { it.value } + (open?.guesses ?: drawn.filterNotNull())
        val least = visible.minOrNull() ?: (rules.low + (rules.high - rules.low) * 0.3)
        val most = visible.maxOrNull() ?: least
        // Room above and below the line, so a guess can go where the line has not been yet.
        val room = maxOf((most - least) * 0.6, (rules.high - rules.low) * 0.12)
        low = maxOf(rules.low.toDouble(), floor((least - room) / 10) * 10)
        high = minOf(rules.high.toDouble(), ceil((most + room) / 10) * 10)
        if (high - low < 20) high = low + 20
    }

    override fun onDraw(canvas: Canvas) {
        val rules = rules ?: return
        val shown = smoothed(rules)
        frame(rules, shown)
        val isGlucose = glucose(rules)
        if (isGlucose) {
            val bandTop = y(minOf(high, Brand.TARGET_HIGH.toDouble())); val bandBottom = y(maxOf(low, Brand.TARGET_LOW.toDouble()))
            if (bandBottom > bandTop) canvas.drawRect(left, bandTop, right, bandBottom, band)
            listOf(Brand.TARGET_LOW, Brand.TARGET_HIGH).map { it.toDouble() }.filter { it > low && it < high }
                .forEach { canvas.drawLine(left, y(it), right, y(it), target) }
        }
        for (i in 0..3) {
            val value = low + (high - low) * i / 3
            canvas.drawLine(left, y(value), right, y(value), thin)
            val text = if (isGlucose) unit.format(value) else value.roundToInt().toString()
            canvas.drawText(text, dp(4f), y(value) + dp(4f), label)
        }
        // The columns a guess snaps to, and the moment the curve starts from.
        grid.forEach { canvas.drawLine(x(it), bottom, x(it), bottom + dp(4f), thin) }
        val nowX = x(nowMs)
        canvas.drawLine(nowX, top, nowX, bottom, dashed)
        // "now" sits left of its line and the guess's end time right of it, so a short guess never prints one over the other.
        val nowText = if (live) "now" else clock.format(Instant.ofEpochMilli(nowMs))
        canvas.drawText(nowText, nowX - label.measureText(nowText) - dp(3f), height - dp(6f), label)
        if (live || open != null) grid.lastOrNull()?.let {
            val end = clock.format(Instant.ofEpochMilli(it))
            val at = (x(it) - label.measureText(end) / 2).coerceAtLeast(nowX + dp(3f)).coerceAtMost(width - label.measureText(end) - dp(1f))
            canvas.drawText(end, at, height - dp(6f), label)
        }
        canvas.drawText(clock.format(Instant.ofEpochMilli(fromMs)), left, height - dp(6f), label)

        if (rules.smoothS > 0) readings.filter { it.timeMs >= fromMs }.forEach { canvas.drawCircle(x(it.timeMs), y(it.value), dp(1.6f), raw) }
        val path = Path()
        var started = false
        var previous: TrialReading? = null
        for (point in shown) {
            if (point.timeMs < fromMs) continue
            // A hole in the readings is drawn as a hole, never bridged.
            val gap = started && point.timeMs - previous!!.timeMs > maxOf(3 * rules.stepS * 1000L, 12 * 60_000L)
            if (isGlucose) {
                // Each stretch in the colour of its level, as on Home.
                if (started && !gap) {
                    segment.color = GlucosePalette.ramp(((previous!!.value + point.value) / 2).roundToInt())
                    canvas.drawLine(x(previous.timeMs), y(previous.value), x(point.timeMs), y(point.value), segment)
                } else canvas.drawCircle(x(point.timeMs), y(point.value), dp(1.4f), segment.also { it.color = GlucosePalette.ramp(point.value.roundToInt()) })
            } else if (!started || gap) path.moveTo(x(point.timeMs), y(point.value)) else path.lineTo(x(point.timeMs), y(point.value))
            started = true; previous = point
        }
        if (!isGlucose) canvas.drawPath(path, line)

        // Doses and meals: a short tick on the axis and the amount above it, alternating height so neighbours stay readable.
        marks.filter { it.timeMs in fromMs..untilMs }.sortedBy { it.timeMs }.forEachIndexed { i, mark ->
            val mx = x(mark.timeMs)
            canvas.drawLine(mx, bottom, mx, bottom - dp(8f), line)
            canvas.drawText(mark.text, mx - dp(10f), bottom - dp(if (i % 2 == 0) 11f else 23f), label)
        }

        val values: List<Double?> = open?.guesses ?: drawn.toList()
        val anchor = open?.lockedMs ?: nowMs
        shown.lastOrNull { it.timeMs <= anchor }?.let { flat ->
            // "No change": what the guess has to beat.
            if (grid.isNotEmpty()) canvas.drawLine(x(anchor), y(flat.value), x(grid.last()), y(flat.value), thin)
        }
        val curve = Path()
        var begun = false
        values.forEachIndexed { index, value ->
            if (value == null) { begun = false; return@forEachIndexed }
            val px = x(grid[index]); val py = y(value)
            if (begun) curve.lineTo(px, py) else curve.moveTo(px, py)
            begun = true
            canvas.drawCircle(px, py, dp(3.2f), dot)
        }
        canvas.drawPath(curve, guess)
        if (panMs > 0) canvas.drawText(if (live) "Earlier readings · drag to the left to come back to now" else "Earlier readings · drag to the left to come back", left + dp(6f), top + dp(16f), label)
        else if (live && open == null && values.all { it == null } && grid.isNotEmpty()) {
            // A short guess leaves a narrow strip: the hint moves left so it is never cut at the edge.
            val hint = "Draw your guess here"
            canvas.drawText(hint, (x(grid.first()) + dp(6f)).coerceAtMost(width - label.measureText(hint) - dp(2f)), top + dp(16f), label)
        }
    }

    // ---- drawing with a finger ----

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val rules = rules ?: return false
        // A touch that starts on the past, or on a locked chart, stays a scroll for its whole length; only one that
        // starts ahead of now draws.
        if (event.actionMasked == MotionEvent.ACTION_DOWN)
            onPast = event.x < (if (grid.isEmpty()) right else firstColumnEdge()) || open != null || !live
        if (onPast) return pan(event)
        if (open != null || grid.isEmpty() || panMs > 0) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true); lastColumn = -1; place(rules, event.x, event.y)
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.historySize) place(rules, event.getHistoricalX(i), event.getHistoricalY(i))
                place(rules, event.x, event.y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { parent?.requestDisallowInterceptTouchEvent(false); lastColumn = -1 }
            else -> return false
        }
        return true
    }

    /**
     * A touch on the past: a sideways drag scrolls the window back in time (right = earlier); an upward or
     * downward one is left to the page, so the page still scrolls under a finger that lands on the chart.
     */
    private fun pan(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; lastX = event.x; panning = false; return true }
            MotionEvent.ACTION_MOVE -> {
                if (!panning) {
                    val dx = abs(event.x - downX); val dy = abs(event.y - downY)
                    if (dy > dp(8f) && dy > dx) return false
                    if (dx < dp(8f)) return true
                    panning = true; parent?.requestDisallowInterceptTouchEvent(true)
                }
                val msPerPx = (untilMs - fromMs).toFloat() / (right - left).coerceAtLeast(1f)
                panMs = (panMs + ((event.x - lastX) * msPerPx).toLong()).coerceIn(0L, MAX_PAN_MS)
                lastX = event.x
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { panning = false; parent?.requestDisallowInterceptTouchEvent(false) }
        }
        return true
    }

    private var panMs = 0L
    private var panning = false
    private var onPast = false
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f

    /** Where the drawable part begins: half a column before the first point of the curve. */
    private fun firstColumnEdge() = x(grid.first()) - (x(grid.last()) - x(grid.first())) / (2f * (grid.size - 1).coerceAtLeast(1))

    private fun place(rules: TrialRules, px: Float, py: Float) {
        val column = grid.indices.minByOrNull { abs(x(grid[it]) - px) } ?: return
        if (px < firstColumnEdge()) return
        val value = valueAt(py).coerceIn(rules.low.toDouble(), rules.high.toDouble()).roundToInt().toDouble()
        val before = lastColumn
        if (before >= 0 && before != column && drawn[before] != null) {
            // A fast drag skips columns; the ones in between take the straight line between the two touched.
            val start = drawn[before]!!
            val step = if (column > before) 1 else -1
            var i = before + step
            while (i != column) { drawn[i] = (start + (value - start) * (i - before) / (column - before)).roundToInt().toDouble(); i += step }
        }
        drawn[column] = value
        lastColumn = column
        onDrawn(drawn.any { it != null })
        invalidate()
    }

    companion object {
        /** How much of the past the chart shows at first. */
        const val PAST_MS = 3 * 3_600_000L
        /** How far back a drag can go: the phone hands a trial a day of readings. */
        const val MAX_PAN_MS = 21 * 3_600_000L
    }
}
