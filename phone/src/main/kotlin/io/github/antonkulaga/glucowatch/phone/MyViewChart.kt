package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import glucowatch.core.CursorReadout
import glucowatch.core.GlucosePalette
import glucowatch.core.GlucoseUnit
import glucowatch.core.HeartSample
import glucowatch.core.MyViewChoice
import glucowatch.core.MyViewCursor
import glucowatch.core.MyViewLane
import glucowatch.core.MyViewSeries
import glucowatch.core.MyViewSeriesData
import glucowatch.core.MyViewTrack
import glucowatch.core.formatAmount
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** Everything My view draws, already read from the app's source (the demo only when the app is on demo). */
data class MyViewData(val series: MyViewSeriesData = MyViewSeriesData(), val unit: GlucoseUnit = GlucoseUnit.MGDL)

/**
 * My view's lanes (issue #26): every ticked track stacked on one shared time axis, glucose tallest, with one
 * cursor through all of them. A tap or a sideways drag moves the cursor; an up-and-down drag is left to the
 * page, so the screen still scrolls. The time axis stays on screen: when the chart's bottom is scrolled out of
 * view, the labels ride along the bottom of what is visible. Plain Canvas, like [GlucoseChartView].
 */
class MyViewChart(context: Context) : View(context) {
    var choice = MyViewChoice()
        set(value) { field = value; requestLayout(); invalidate() }
    var data = MyViewData()
        set(value) { field = value; requestLayout(); invalidate() }
    var startMillis = 0L
    var endMillis = 1L
    /** The clock's now: the boundary for every lane but glucose, whose boundary is its latest reading. */
    var nowMillis = 0L
    var cursor = 0L
        set(value) { field = value.coerceIn(startMillis, endMillis); invalidate(); onCursor(field) }
    var onCursor: (Long) -> Unit = {}
    /** Told when the person moves the cursor (a tap or a drag), not when the screen puts it back on now. */
    var onMoved: () -> Unit = {}

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private val clock = SimpleDateFormat("HH:mm", Locale.getDefault())

    // Sizes follow Home: lane names as its row labels (15 sp, bold here as card titles are), small labels as its
    // hints (12 sp), cards as its card() (20 dp corners, 14 dp padding).
    private val headerText get() = sp(14f)
    private val smallText get() = sp(11f)
    private val headerHeight get() = maxOf(dp(30f), headerText * 2.1f)
    private val gap get() = dp(8f)
    private val axisHeight get() = maxOf(dp(22f), smallText * 2f)
    private val pad get() = dp(14f)
    private val corner get() = dp(20f)

    /** Big font scales shrink the plots, not the text, so the stack stays about one screen tall. */
    private val plotScale get() = (1f / resources.configuration.fontScale).coerceIn(0.7f, 1f)

    private val series get() = data.series

    fun readout(): CursorReadout = MyViewCursor.read(choice, series, cursor, nowMillis, since = startMillis)

    private fun inRange(t: Long) = t in startMillis..endMillis

    private fun hasData(lane: MyViewLane): Boolean = when (lane) {
        MyViewLane.GLUCOSE -> series.readings.any { inRange(it.timeMillis) } ||
            MyViewTrack.FORECAST in choice.shown && series.forecast?.points?.any { inRange(it.timeMillis) } == true
        MyViewLane.HEART_RATE -> series.heart.any { inRange(it.timeMillis) }
        MyViewLane.STEPS -> series.steps.any { inRange(it.startMillis) }
        MyViewLane.EVENTS -> visibleMeals().isNotEmpty() || visibleDoses().isNotEmpty()
    }

    private fun visibleMeals() = if (MyViewTrack.MEALS in choice.shown) series.meals.filter { inRange(it.first) } else emptyList()
    private fun visibleDoses() = if (MyViewTrack.INSULIN in choice.shown) series.doses.filter { inRange(it.timeMillis) } else emptyList()

    private fun plotHeight(lane: MyViewLane): Float = if (!hasData(lane)) maxOf(dp(24f), smallText * 2f) else when (lane) {
        MyViewLane.GLUCOSE -> dp(150f) * plotScale
        MyViewLane.HEART_RATE -> dp(64f) * plotScale
        MyViewLane.STEPS -> dp(54f) * plotScale
        // Insulin labels hang under their ticks at the top, meal labels beside their dots at the bottom.
        MyViewLane.EVENTS -> maxOf(dp(52f), smallText * 4.4f)
    }

    private fun cardHeight(lane: MyViewLane) = headerHeight + plotHeight(lane) + dp(10f) +
        // The last card keeps an empty band at its foot as tall as the pinned axis, which may lie over it.
        (if (lane == choice.lanes().lastOrNull()) axisHeight else 0f)

    private fun totalHeight(): Float {
        val lanes = choice.lanes()
        if (lanes.isEmpty()) return dp(90f)
        return lanes.sumOf { (cardHeight(it) + gap).toDouble() }.toFloat() + axisHeight
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), totalHeight().toInt())
    }

    private fun x(time: Long): Float {
        val left = pad; val right = width - pad
        return left + (right - left) * (time - startMillis).toFloat() / (endMillis - startMillis).coerceAtLeast(1)
    }

    private fun time(x: Float): Long {
        val left = pad; val right = width - pad
        return startMillis + ((x - left) / (right - left) * (endMillis - startMillis)).toLong()
    }

    // The axis follows the page's scrolling.
    private val scrolled = ViewTreeObserver.OnScrollChangedListener { invalidate() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); viewTreeObserver.addOnScrollChangedListener(scrolled) }
    override fun onDetachedFromWindow() { viewTreeObserver.removeOnScrollChangedListener(scrolled); super.onDetachedFromWindow() }
    private val visible = Rect()

    override fun onDraw(canvas: Canvas) {
        val lanes = choice.lanes()
        if (lanes.isEmpty()) {
            text.color = Brand.MUTED; text.textSize = sp(13f); text.typeface = Typeface.DEFAULT
            text.textAlign = Paint.Align.CENTER
            canvas.drawText("No tracks ticked. Open Edit tracks to choose some.", width / 2f, dp(45f), text)
            text.textAlign = Paint.Align.LEFT
            return
        }
        val readout = readout()
        var top = 0f
        var glucosePlot: RectF? = null
        // The cursor passes through every plot but not the lane headers, so it never crosses a header's value.
        val cursorSpans = mutableListOf<Pair<Float, Float>>()
        for (lane in lanes) {
            val card = RectF(0f, top, width.toFloat(), top + cardHeight(lane))
            fill.color = Brand.SURFACE; fill.style = Paint.Style.FILL
            canvas.drawRoundRect(card, corner, corner, fill)
            val plot = RectF(pad, card.top + headerHeight, width - pad, card.top + headerHeight + plotHeight(lane))
            drawHeader(canvas, lane, card, readout)
            if (!hasData(lane)) {
                text.color = Brand.MUTED; text.textSize = sp(12f); text.typeface = Typeface.DEFAULT
                canvas.drawText("No data in this range", pad, plot.centerY() + smallText / 3f, text)
            } else {
                drawGrid(canvas, plot)
                when (lane) {
                    MyViewLane.GLUCOSE -> { drawGlucose(canvas, plot); glucosePlot = plot }
                    MyViewLane.HEART_RATE -> drawHeart(canvas, plot)
                    MyViewLane.STEPS -> drawSteps(canvas, plot)
                    MyViewLane.EVENTS -> drawEvents(canvas, plot)
                }
            }
            if (hasData(lane)) cursorSpans += plot.top to plot.bottom + dp(6f)
            top = card.bottom + gap
        }
        val cx = x(cursor)
        line.color = GlucosePalette.withAlpha(Brand.TEXT, 210); line.strokeWidth = dp(1.5f)
        line.pathEffect = DashPathEffect(floatArrayOf(dp(5f), dp(4f)), 0f)
        cursorSpans.forEach { (from, to) -> canvas.drawLine(cx, from, cx, to, line) }
        line.pathEffect = null
        glucosePlot?.let { plot -> readout.glucose?.takeIf { it.heldFrom == null }?.let {
            fill.color = if (it.forecast) Brand.FORECAST else Brand.glucoseColor(it.mgdl.toInt())
            canvas.drawCircle(cx, yGlucose(plot, it.mgdl), dp(4.5f), fill)
        } }
        drawAxis(canvas, top)
    }

    private fun laneColor(lane: MyViewLane) = when (lane) {
        MyViewLane.GLUCOSE -> Brand.GREEN
        MyViewLane.HEART_RATE -> Brand.HEART
        MyViewLane.STEPS -> Brand.MUTED
        MyViewLane.EVENTS -> if (MyViewTrack.MEALS in choice.shown) Brand.CARBS else Brand.INSULIN
    }

    fun laneTitle(lane: MyViewLane) = when (lane) {
        MyViewLane.GLUCOSE -> "Glucose"
        MyViewLane.HEART_RATE -> "Heart rate"
        MyViewLane.STEPS -> "Steps"
        MyViewLane.EVENTS -> choice.eventsTitle()
    }

    private fun drawHeader(canvas: Canvas, lane: MyViewLane, card: RectF, readout: CursorReadout) {
        val baseline = card.top + headerHeight / 2f + headerText / 3f + dp(2f)
        fill.color = laneColor(lane)
        canvas.drawCircle(card.left + pad + dp(4f), baseline - headerText / 3f, dp(4f), fill)
        text.textSize = headerText; text.typeface = Typeface.DEFAULT_BOLD; text.color = Brand.TEXT
        val title = laneTitle(lane)
        canvas.drawText(title, card.left + pad + dp(14f), baseline, text)
        val (value, color) = value(lane, readout)
        text.color = color; text.textAlign = Paint.Align.RIGHT
        // A long value gives way to the title rather than running over it.
        val room = card.width() - pad * 2 - dp(14f) - text.measureText(title) - dp(16f)
        var shown = value
        while (shown.length > 3 && text.measureText(shown) > room) shown = shown.dropLast(2).trimEnd() + "…"
        canvas.drawText(shown, card.right - pad, baseline, text)
        text.textAlign = Paint.Align.LEFT
    }

    /** A lane's text at the cursor and its colour; "—" where the lane has nothing there. */
    fun value(lane: MyViewLane, readout: CursorReadout = readout()): Pair<String, Int> {
        val none = "—" to Brand.MUTED
        val unit = data.unit
        return when (lane) {
            MyViewLane.GLUCOSE -> readout.glucose?.let {
                val heldFrom = it.heldFrom
                (unit.format(it.mgdl) + " " + unit.label + when {
                    it.forecast -> " forecast"
                    heldFrom == null -> ""
                    else -> " · " + heldLabel(heldFrom)
                }) to (if (it.forecast) Brand.FORECAST else Brand.glucoseColor(it.mgdl.toInt()))
            } ?: none
            MyViewLane.HEART_RATE -> readout.heart?.let {
                val held = cursor - it.timeMillis >= 2 * 60_000L
                "${it.bpm} bpm" + (if (held) " · " + heldLabel(it.timeMillis) else "") to Brand.HEART
            } ?: none
            MyViewLane.STEPS -> {
                val total = series.steps.filter { inRange(it.startMillis) }.sumOf { it.count }
                if (total == 0) none
                else "${readout.steps?.count?.let(::grouped) ?: "—"} · ${grouped(total)} in ${rangeLabel()}" to Brand.TEXT
            }
            MyViewLane.EVENTS -> {
                val parts = listOfNotNull(readout.meal?.let { if (it.second > 0) "Meal ${it.second.toInt()} g" else "Meal" },
                    readout.dose?.let { "Bolus ${formatAmount(it.insulin, 1)} U" })
                if (parts.isEmpty()) none else parts.joinToString(" · ") to (if (readout.meal != null) Brand.CARBS else Brand.INSULIN)
            }
        }
    }

    /**
     * When a value held over from [measured] was taken: its age at the clock's now while the cursor rests there,
     * else its clock time, since an age counted from the cursor would grow as the cursor moves (#44 review).
     */
    private fun heldLabel(measured: Long): String {
        if (abs(cursor - nowMillis) >= 60_000L) return "measured ${clock.format(Date(measured))}"
        val age = ((nowMillis - measured) / 60_000L).coerceAtLeast(0)
        return if (age == 0L) "just now" else "${glucowatch.core.formatAge(age)} ago"
    }

    private fun rangeLabel(): String {
        val hours = Math.round((nowMillis - startMillis) / 3_600_000.0)
        return "${hours}h"
    }

    private fun grouped(n: Int) = String.format(Locale.getDefault(), "%,d", n)

    private fun drawGrid(canvas: Canvas, plot: RectF) {
        line.color = GlucosePalette.withAlpha(Brand.MUTED, 40); line.strokeWidth = dp(1f)
        ticks().forEach { t -> canvas.drawLine(x(t), plot.top, x(t), plot.bottom, line) }
    }

    private fun tickStep(): Long {
        val hours = (endMillis - startMillis) / 3_600_000.0
        return when { hours <= 7.5 -> 1; hours <= 14 -> 2; else -> 4 } * 3_600_000L
    }

    private fun ticks(): List<Long> {
        val step = tickStep()
        val offset = java.util.TimeZone.getDefault().getOffset(startMillis).toLong()
        var t = startMillis + offset
        t = t - Math.floorMod(t, step) + step - offset
        return generateSequence(t) { it + step }.takeWhile { it <= endMillis }.toList()
    }

    private fun drawAxis(canvas: Canvas, bottomOfLanes: Float) {
        // Pinned: when the chart's own bottom is below the visible part, the labels sit at the visible bottom,
        // on a black strip, so the times stay readable while the lanes scroll under them.
        var y = bottomOfLanes
        if (getLocalVisibleRect(visible) && visible.bottom < bottomOfLanes + axisHeight && visible.bottom > axisHeight) {
            y = visible.bottom - axisHeight
            fill.color = Brand.BACKGROUND
            canvas.drawRect(0f, y, width.toFloat(), y + axisHeight, fill)
        }
        text.color = Brand.MUTED; text.textSize = smallText; text.typeface = Typeface.DEFAULT
        text.textAlign = Paint.Align.CENTER
        val baseline = y + smallText * 1.3f
        ticks().forEach { t ->
            val label = clock.format(Date(t))
            val half = text.measureText(label) / 2
            canvas.drawText(label, x(t).coerceIn(half, width - half), baseline, text)
        }
        text.textAlign = Paint.Align.LEFT
    }

    private var lowMgdl = 40.0
    private var highMgdl = 250.0
    private fun yGlucose(plot: RectF, mgdl: Double) =
        plot.bottom - (plot.height() * ((mgdl - lowMgdl) / (highMgdl - lowMgdl))).toFloat().coerceIn(0f, plot.height())

    private fun drawGlucose(canvas: Canvas, plot: RectF) {
        val shown = series.readings.filter { inRange(it.timeMillis) }
        val last = series.readings.maxByOrNull { it.timeMillis }
        val forecast = series.forecast?.points?.filter {
            MyViewTrack.FORECAST in choice.shown && inRange(it.timeMillis) && last != null && it.timeMillis > last.timeMillis
        }.orEmpty()
        val values = shown.map { it.mgdl.toDouble() } + forecast.map { it.mgdl }
        lowMgdl = minOf(55.0, values.minOrNull() ?: 55.0) - 5
        highMgdl = maxOf(220.0, values.maxOrNull() ?: 220.0) + 10
        // The target range, shaded, as on Home.
        fill.color = GlucosePalette.withAlpha(Brand.GREEN, 34)
        canvas.drawRect(plot.left, yGlucose(plot, Brand.TARGET_HIGH.toDouble()), plot.right, yGlucose(plot, Brand.TARGET_LOW.toDouble()), fill)
        // Each stretch between two readings takes the colour of where it sits; a gap breaks the line.
        line.strokeWidth = dp(2.5f)
        shown.zipWithNext().forEach { (a, b) ->
            if (b.timeMillis - a.timeMillis > 15 * 60_000L) return@forEach
            line.color = Brand.glucoseColor((a.mgdl + b.mgdl) / 2)
            canvas.drawLine(x(a.timeMillis), yGlucose(plot, a.mgdl.toDouble()), x(b.timeMillis), yGlucose(plot, b.mgdl.toDouble()), line)
        }
        if (shown.size == 1) { fill.color = Brand.glucoseColor(shown[0].mgdl); canvas.drawCircle(x(shown[0].timeMillis), yGlucose(plot, shown[0].mgdl.toDouble()), dp(2.5f), fill) }
        // The model's forecast: a dashed grey extension from the latest reading.
        if (forecast.isNotEmpty() && last != null) {
            path.reset()
            path.moveTo(x(last.timeMillis), yGlucose(plot, last.mgdl.toDouble()))
            forecast.forEach { path.lineTo(x(it.timeMillis), yGlucose(plot, it.mgdl)) }
            line.color = Brand.FORECAST; line.strokeWidth = dp(2f)
            line.pathEffect = DashPathEffect(floatArrayOf(dp(6f), dp(5f)), 0f)
            canvas.drawPath(path, line)
            line.pathEffect = null
            // "Forecast" names the dashed part; it moves to the other side of the cursor rather than lie under it.
            text.color = Brand.FORECAST; text.textSize = smallText; text.typeface = Typeface.DEFAULT
            val label = "Forecast"
            val w = text.measureText(label)
            val start = x(last.timeMillis)
            val cx = x(cursor)
            var lx = (start + dp(6f)).coerceAtMost(plot.right - w)
            if (cx in (lx - dp(6f))..(lx + w + dp(6f))) lx = if (cx - dp(8f) - w >= plot.left) cx - dp(8f) - w else cx + dp(8f)
            canvas.drawText(label, lx, plot.top + smallText, text)
        }
    }

    private fun drawHeart(canvas: Canvas, plot: RectF) {
        val shown = series.heart.filter { inRange(it.timeMillis) }
        val low = (shown.minOf { it.bpm } - 5).toFloat()
        val high = (shown.maxOf { it.bpm } + 5).toFloat()
        fun y(bpm: Int) = plot.bottom - plot.height() * (bpm - low) / (high - low)
        line.color = Brand.HEART; line.strokeWidth = dp(1.8f)
        path.reset()
        var previous: HeartSample? = null
        shown.forEach { s ->
            if (previous == null || s.timeMillis - previous!!.timeMillis > 10 * 60_000L) path.moveTo(x(s.timeMillis), y(s.bpm))
            else path.lineTo(x(s.timeMillis), y(s.bpm))
            previous = s
        }
        canvas.drawPath(path, line)
    }

    private fun drawSteps(canvas: Canvas, plot: RectF) {
        val shown = series.steps.filter { inRange(it.startMillis) }
        val high = maxOf(100, shown.maxOf { it.count }).toFloat()
        val binWidth = x(startMillis + MyViewSeries.BIN_MS) - x(startMillis)
        fill.color = Brand.MUTED
        shown.forEach { bin ->
            val left = x(bin.startMillis) + binWidth * 0.15f
            val h = (plot.height() * bin.count / high).coerceAtLeast(if (bin.count > 0) dp(1f) else 0f)
            rect.set(left, plot.bottom - h, left + maxOf(binWidth * 0.7f, dp(1f)), plot.bottom)
            canvas.drawRect(rect, fill)
        }
    }

    private fun drawEvents(canvas: Canvas, plot: RectF) {
        text.textSize = smallText; text.typeface = Typeface.DEFAULT_BOLD; text.textAlign = Paint.Align.LEFT
        // Insulin ticks hang from the top with their dose beside them; meals sit at the bottom with their carbs
        // beside them, so the two rows of labels never meet. Automatic doses are short unlabelled ticks.
        var lastLabelEnd = Float.NEGATIVE_INFINITY
        visibleDoses().sortedBy { it.timeMillis }.forEach { dose ->
            val cx = x(dose.timeMillis)
            line.color = Brand.INSULIN; line.strokeWidth = dp(if (dose.automatic) 1.5f else 2.5f)
            canvas.drawLine(cx, plot.top, cx, plot.top + dp(if (dose.automatic) 7f else 14f), line)
            if (!dose.automatic) {
                val label = "${formatAmount(dose.insulin, 1)} U"
                val lx = maxOf(cx + dp(5f), lastLabelEnd + dp(4f))
                text.color = Brand.INSULIN
                canvas.drawText(label, lx, plot.top + smallText, text)
                lastLabelEnd = lx + text.measureText(label)
            }
        }
        val mealY = plot.bottom - dp(7f)
        lastLabelEnd = Float.NEGATIVE_INFINITY
        visibleMeals().sortedBy { it.first }.forEach { (time, carbs) ->
            val cx = x(time)
            fill.color = Brand.CARBS
            canvas.drawCircle(cx, mealY, dp(6f), fill)
            if (carbs > 0) {
                val label = "${carbs.toInt()} g"
                val lx = maxOf(cx + dp(10f), lastLabelEnd + dp(4f))
                text.color = Brand.CARBS
                canvas.drawText(label, lx, mealY + smallText / 3f, text)
                lastLabelEnd = lx + text.measureText(label)
            }
        }
        text.typeface = Typeface.DEFAULT
    }

    // ---------------------------------------------------------------- touch

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; dragging = false; return true }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(event.x - downX) > slop && abs(event.x - downX) > abs(event.y - downY)) {
                    dragging = true; parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) { onMoved(); cursor = time(event.x) }
            }
            MotionEvent.ACTION_UP -> {
                // Where the finger lifts is where the cursor stays, also after a drag.
                onMoved(); cursor = time(event.x)
                if (!dragging) performClick()
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
