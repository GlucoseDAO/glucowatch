package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import glucowatch.core.GlucosePalette
import glucowatch.core.GlucoseReading
import glucowatch.core.GlucoseUnit
import glucowatch.core.HeartSample
import glucowatch.core.MyViewChoice
import glucowatch.core.MyViewLane
import glucowatch.core.MyViewSeries
import glucowatch.core.MyViewTrack
import glucowatch.core.Prediction
import glucowatch.core.StepBin
import glucowatch.core.Treatment
import glucowatch.core.formatAmount
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** Everything My view draws, already read from the source or the demo. */
data class MyViewData(
    val readings: List<GlucoseReading> = emptyList(),
    val forecast: Prediction? = null,
    val heart: List<HeartSample> = emptyList(),
    val steps: List<StepBin> = emptyList(),
    /** Meals as time and carbs in grams (0 when a meal has a photo but no carbs). */
    val meals: List<Pair<Long, Double>> = emptyList(),
    /** Bolus doses; basal settings are not drawn. */
    val doses: List<Treatment> = emptyList(),
    val unit: GlucoseUnit = GlucoseUnit.MGDL,
)

/**
 * My view's lanes (issue #26): every ticked track stacked on one shared time axis, glucose tallest, with one
 * cursor through all of them. A tap or a sideways drag moves the cursor; an up-and-down drag is left to the
 * page, so the screen still scrolls. Plain Canvas, like [GlucoseChartView].
 */
class MyViewChart(context: Context) : View(context) {
    var choice = MyViewChoice()
        set(value) { field = value; requestLayout(); invalidate() }
    var data = MyViewData()
        set(value) { field = value; requestLayout(); invalidate() }
    var startMillis = 0L
    var endMillis = 1L
    /** The latest time with measurements; after it the glucose lane holds only the forecast. */
    var nowMillis = 0L
    var cursor = 0L
        set(value) { field = value.coerceIn(startMillis, endMillis); invalidate(); onCursor(field) }
    var onCursor: (Long) -> Unit = {}

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private val clock = SimpleDateFormat("HH:mm", Locale.getDefault())

    private val headerText get() = sp(13f)
    private val smallText get() = sp(11f)
    private val headerHeight get() = maxOf(dp(26f), headerText * 2f)
    private val gap get() = dp(8f)
    private val axisHeight get() = maxOf(dp(22f), smallText * 2f)
    private val inset get() = dp(10f)

    private fun hasData(lane: MyViewLane): Boolean = when (lane) {
        MyViewLane.GLUCOSE -> data.readings.any { it.timeMillis in startMillis..endMillis } ||
            MyViewTrack.FORECAST in choice.shown && data.forecast?.points?.any { it.timeMillis in startMillis..endMillis } == true
        MyViewLane.HEART_RATE -> data.heart.any { it.timeMillis in startMillis..endMillis }
        MyViewLane.STEPS -> data.steps.any { it.startMillis in startMillis..endMillis }
        MyViewLane.EVENTS -> visibleMeals().isNotEmpty() || visibleDoses().isNotEmpty()
    }

    private fun visibleMeals() = if (MyViewTrack.MEALS in choice.shown) data.meals.filter { it.first in startMillis..endMillis } else emptyList()
    private fun visibleDoses() = if (MyViewTrack.INSULIN in choice.shown) data.doses.filter { it.timeMillis in startMillis..endMillis } else emptyList()

    private fun plotHeight(lane: MyViewLane): Float = if (!hasData(lane)) maxOf(dp(26f), smallText * 2.2f) else when (lane) {
        MyViewLane.GLUCOSE -> dp(170f)
        MyViewLane.HEART_RATE -> dp(70f)
        MyViewLane.STEPS -> dp(60f)
        MyViewLane.EVENTS -> maxOf(dp(46f), smallText * 3.6f)
    }

    private fun totalHeight(): Float {
        val lanes = choice.lanes()
        if (lanes.isEmpty()) return dp(90f)
        return lanes.sumOf { (headerHeight + plotHeight(it) + gap).toDouble() }.toFloat() + axisHeight
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), totalHeight().toInt())
    }

    private fun x(time: Long): Float {
        val left = inset; val right = width - inset
        return left + (right - left) * (time - startMillis).toFloat() / (endMillis - startMillis).coerceAtLeast(1)
    }

    private fun time(x: Float): Long {
        val left = inset; val right = width - inset
        return startMillis + ((x - left) / (right - left) * (endMillis - startMillis)).toLong()
    }

    override fun onDraw(canvas: Canvas) {
        val lanes = choice.lanes()
        if (lanes.isEmpty()) {
            text.color = Brand.MUTED; text.textSize = headerText; text.typeface = Typeface.DEFAULT
            text.textAlign = Paint.Align.CENTER
            canvas.drawText("No tracks ticked. Open Edit tracks to choose some.", width / 2f, dp(45f), text)
            text.textAlign = Paint.Align.LEFT
            return
        }
        var top = 0f
        var glucosePlot: RectF? = null
        // The cursor passes through every plot but not the lane headers, so it never crosses a header's value.
        val cursorSpans = mutableListOf<Pair<Float, Float>>()
        for (lane in lanes) {
            val card = RectF(0f, top, width.toFloat(), top + headerHeight + plotHeight(lane))
            fill.color = Brand.SURFACE; fill.style = Paint.Style.FILL
            canvas.drawRoundRect(card, dp(14f), dp(14f), fill)
            val plot = RectF(inset, card.top + headerHeight, width - inset, card.bottom - dp(6f))
            drawHeader(canvas, lane, card)
            if (!hasData(lane)) {
                text.color = Brand.MUTED; text.textSize = smallText; text.typeface = Typeface.DEFAULT
                canvas.drawText("No data in this range", inset + dp(4f), plot.centerY() + smallText / 3f, text)
            } else {
                drawGrid(canvas, plot)
                when (lane) {
                    MyViewLane.GLUCOSE -> { drawGlucose(canvas, plot); glucosePlot = plot }
                    MyViewLane.HEART_RATE -> drawHeart(canvas, plot)
                    MyViewLane.STEPS -> drawSteps(canvas, plot)
                    MyViewLane.EVENTS -> drawEvents(canvas, plot)
                }
            }
            cursorSpans += plot.top to card.bottom
            top = card.bottom + gap
        }
        drawAxis(canvas, top)
        // One cursor through every lane.
        val cx = x(cursor)
        line.color = GlucosePalette.withAlpha(Brand.TEXT, 210); line.strokeWidth = dp(1.5f)
        line.pathEffect = DashPathEffect(floatArrayOf(dp(5f), dp(4f)), 0f)
        cursorSpans.forEach { (from, to) -> canvas.drawLine(cx, from, cx, to, line) }
        line.pathEffect = null
        glucosePlot?.let { plot -> glucoseAtCursor()?.let { (mgdl, _) ->
            fill.color = Brand.glucoseColor(mgdl.toInt())
            canvas.drawCircle(cx, yGlucose(plot, mgdl), dp(4.5f), fill)
        } }
    }

    private fun laneColor(lane: MyViewLane) = when (lane) {
        MyViewLane.GLUCOSE -> Brand.GREEN
        MyViewLane.HEART_RATE -> Brand.HEART
        MyViewLane.STEPS -> Brand.MUTED
        MyViewLane.EVENTS -> if (MyViewTrack.MEALS in choice.shown) Brand.CARBS else Brand.INSULIN
    }

    private fun laneTitle(lane: MyViewLane) = when (lane) {
        MyViewLane.GLUCOSE -> "Glucose"
        MyViewLane.HEART_RATE -> "Heart rate"
        MyViewLane.STEPS -> "Steps"
        MyViewLane.EVENTS -> choice.eventsTitle()
    }

    private fun drawHeader(canvas: Canvas, lane: MyViewLane, card: RectF) {
        val baseline = card.top + headerHeight / 2f + headerText / 3f
        fill.color = laneColor(lane)
        canvas.drawCircle(card.left + dp(16f), baseline - headerText / 3f, dp(4f), fill)
        text.textSize = headerText; text.typeface = Typeface.DEFAULT_BOLD; text.color = Brand.TEXT
        val title = laneTitle(lane)
        canvas.drawText(title, card.left + dp(26f), baseline, text)
        val (value, color) = valueAtCursor(lane)
        text.color = color; text.textAlign = Paint.Align.RIGHT
        // A long value gives way to the title rather than running over it.
        val room = card.width() - dp(26f) - text.measureText(title) - dp(30f)
        var shown = value
        while (shown.length > 3 && text.measureText(shown) > room) shown = shown.dropLast(2).trimEnd() + "…"
        canvas.drawText(shown, card.right - dp(12f), baseline, text)
        text.textAlign = Paint.Align.LEFT
    }

    /** The glucose at the cursor: a reading, or past the last one the forecast; second is true for the forecast. */
    fun glucoseAtCursor(): Pair<Double, Boolean>? {
        MyViewSeries.glucoseAt(data.readings, cursor)?.takeIf { cursor <= nowMillis + 5 * 60_000L }?.let { return it.mgdl.toDouble() to false }
        if (MyViewTrack.FORECAST !in choice.shown) return null
        val last = data.readings.lastOrNull()?.timeMillis ?: return null
        if (cursor <= last) return null
        return MyViewSeries.forecastAt(data.forecast, cursor)?.let { it to true }
    }

    /** Each lane header's text at the cursor and its colour. Past the latest measurement only glucose has one. */
    fun valueAtCursor(lane: MyViewLane): Pair<String, Int> {
        val none = "—" to Brand.MUTED
        val future = cursor > nowMillis + 60_000L
        return when (lane) {
            MyViewLane.GLUCOSE -> glucoseAtCursor()?.let { (mgdl, predicted) ->
                (data.unit.format(mgdl) + " " + data.unit.label + if (predicted) " forecast" else "") to
                    (if (predicted) Brand.FORECAST else Brand.glucoseColor(mgdl.toInt()))
            } ?: none
            MyViewLane.HEART_RATE -> if (future) none else MyViewSeries.heartAt(data.heart, cursor)?.let { "${it.bpm} bpm" to Brand.HEART } ?: none
            MyViewLane.STEPS -> {
                val total = data.steps.filter { it.startMillis in startMillis..endMillis }.sumOf { it.count }
                val at = if (future) null else MyViewSeries.stepsAt(data.steps, cursor)?.count
                if (total == 0) none else "${at?.let(::grouped) ?: "—"} · ${grouped(total)} total" to Brand.TEXT
            }
            MyViewLane.EVENTS -> {
                if (future) return none
                val window = 20 * 60_000L
                val meal = visibleMeals().filter { abs(it.first - cursor) <= window }.minByOrNull { abs(it.first - cursor) }
                val dose = visibleDoses().filter { abs(it.timeMillis - cursor) <= window && !it.automatic }.minByOrNull { abs(it.timeMillis - cursor) }
                val parts = listOfNotNull(meal?.let { if (it.second > 0) "Meal ${it.second.toInt()} g" else "Meal" }, dose?.let { "${formatAmount(it.insulin)} u" })
                if (parts.isEmpty()) none else parts.joinToString(" · ") to (if (meal != null) Brand.CARBS else Brand.INSULIN)
            }
        }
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

    private fun drawAxis(canvas: Canvas, top: Float) {
        text.color = Brand.MUTED; text.textSize = smallText; text.typeface = Typeface.DEFAULT
        text.textAlign = Paint.Align.CENTER
        val y = top + smallText
        ticks().forEach { t ->
            val label = clock.format(Date(t))
            val half = text.measureText(label) / 2
            canvas.drawText(label, x(t).coerceIn(half, width - half), y, text)
        }
        text.textAlign = Paint.Align.LEFT
    }

    private var lowMgdl = 40.0
    private var highMgdl = 250.0
    private fun yGlucose(plot: RectF, mgdl: Double) =
        plot.bottom - (plot.height() * ((mgdl - lowMgdl) / (highMgdl - lowMgdl))).toFloat().coerceIn(0f, plot.height())

    private fun drawGlucose(canvas: Canvas, plot: RectF) {
        val shown = data.readings.filter { it.timeMillis in startMillis..endMillis }
        val forecast = data.forecast?.points?.filter { MyViewTrack.FORECAST in choice.shown && it.timeMillis in startMillis..endMillis }.orEmpty()
        val values = shown.map { it.mgdl.toDouble() } + forecast.map { it.mgdl }
        lowMgdl = minOf(55.0, values.minOrNull() ?: 55.0) - 5
        highMgdl = maxOf(220.0, values.maxOrNull() ?: 220.0) + 10
        // The target range, shaded.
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
        val last = data.readings.lastOrNull()
        if (forecast.isNotEmpty() && last != null) {
            path.reset()
            path.moveTo(x(last.timeMillis), yGlucose(plot, last.mgdl.toDouble()))
            forecast.filter { it.timeMillis > last.timeMillis }.forEach { path.lineTo(x(it.timeMillis), yGlucose(plot, it.mgdl)) }
            line.color = Brand.FORECAST; line.strokeWidth = dp(2f)
            line.pathEffect = DashPathEffect(floatArrayOf(dp(6f), dp(5f)), 0f)
            canvas.drawPath(path, line)
            line.pathEffect = null
            text.color = Brand.FORECAST; text.textSize = smallText; text.typeface = Typeface.DEFAULT
            val label = "forecast"
            val lx = (x(last.timeMillis) + dp(6f)).coerceAtMost(plot.right - text.measureText(label))
            canvas.drawText(label, lx, plot.top + smallText, text)
        }
    }

    private fun drawHeart(canvas: Canvas, plot: RectF) {
        val shown = data.heart.filter { it.timeMillis in startMillis..endMillis }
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
        val shown = data.steps.filter { it.startMillis in startMillis..endMillis }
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
        text.textSize = smallText; text.typeface = Typeface.DEFAULT_BOLD; text.textAlign = Paint.Align.CENTER
        // Insulin ticks hang from the top, meals sit below them, as on Home.
        visibleDoses().forEach { dose ->
            val cx = x(dose.timeMillis)
            line.color = Brand.INSULIN; line.strokeWidth = dp(if (dose.automatic) 1.5f else 2.5f)
            canvas.drawLine(cx, plot.top + dp(2f), cx, plot.top + dp(if (dose.automatic) 8f else 14f), line)
            if (!dose.automatic) {
                text.color = Brand.INSULIN; text.textAlign = Paint.Align.LEFT
                canvas.drawText("${formatAmount(dose.insulin)} u", cx + dp(5f), plot.top + dp(2f) + smallText, text)
                text.textAlign = Paint.Align.CENTER
            }
        }
        val mealY = plot.bottom - dp(8f)
        visibleMeals().forEach { (time, carbs) ->
            val cx = x(time)
            fill.color = Brand.CARBS
            canvas.drawCircle(cx, mealY, dp(6f), fill)
            if (carbs > 0 && MyViewTrack.INSULIN !in choice.shown) {
                text.color = Brand.CARBS; canvas.drawText("${carbs.toInt()} g", cx, mealY - dp(10f), text)
            } else if (carbs > 0) {
                text.color = Brand.CARBS; text.textAlign = Paint.Align.LEFT
                canvas.drawText("${carbs.toInt()} g", cx + dp(9f), mealY + smallText / 3f, text)
                text.textAlign = Paint.Align.CENTER
            }
        }
        text.textAlign = Paint.Align.LEFT; text.typeface = Typeface.DEFAULT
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
                if (dragging) cursor = time(event.x)
            }
            MotionEvent.ACTION_UP -> {
                // Where the finger lifts is where the cursor stays, also after a drag.
                cursor = time(event.x)
                if (!dragging) performClick()
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
