package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.OverScroller
import glucowatch.core.GlucoseReading
import glucowatch.core.tempBasals
import glucowatch.core.GlucoseHistory
import glucowatch.core.GlucoseUnit
import glucowatch.core.HeartSample
import glucowatch.core.PredictedPoint
import glucowatch.core.Prediction
import glucowatch.core.Treatment
import glucowatch.core.extendedAt
import glucowatch.core.extendedDescription
import glucowatch.core.formatAmount
import glucowatch.core.isExtended
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * The glucose timeline, drawn the way the GlucoseDAO logo draws a glucose molecule: ball and
 * stick. Readings are atoms — a coloured ball with a dark core — strung on bonds and coloured by
 * where each sits. Around them: the target band, the model's forecast, dose-sized insulin atoms
 * on the chain, carbs and logged meals, and optionally a heart-rate track.
 *
 * It follows "now" until the user drags it. Drag to go back through history, fling to travel
 * further, pinch to change how much time is shown, tap to read one point, double-tap to come back.
 * Plain Canvas on a plain View: no chart library, no bundled assets.
 */
class GlucoseChartView(context: Context) : View(context) {
    var readings: List<GlucoseReading> = emptyList()
        set(value) { field = value; invalidate() }
    var forecast: Prediction? = null
        set(value) { field = value; invalidate() }
    /** Which model drew [forecast], written before its length so the simple line is never taken for a model. */
    var forecastName: String? = null
        set(value) { field = value; invalidate() }
    var treatments: List<Treatment> = emptyList()
        set(value) { field = value; invalidate() }
    /** The basal schedule, when a source gives one: it turns a temporary basal's percentage into U/h. */
    var basalProfiles: List<glucowatch.core.BasalProfile> = emptyList()
        set(value) { field = value; invalidate() }
    var heart: List<HeartSample> = emptyList()
        set(value) { field = value; invalidate() }
    var showHeart: Boolean = false
        set(value) { field = value; invalidate() }
    /** Steps per 15 minutes, for the steps lane under the glucose; the lane shows only while it has steps. */
    var steps: List<glucowatch.core.StepBin> = emptyList()
        set(value) { field = value; invalidate() }
    /** Customize Home's Steps switch (D37). */
    var showSteps: Boolean = true
        set(value) { field = value; invalidate() }
    var food: List<FoodEntry> = emptyList()
        set(value) {
            field = value
            thumbnails.keys.retainAll(value.mapNotNull(FoodEntry::photo).toSet())
            invalidate()
        }
    var unit: GlucoseUnit = GlucoseUnit.MMOL
        set(value) { field = value; invalidate() }

    /** Where to find a logged meal's photo; the activity supplies it so the view stays passive. */
    var photoLoader: (String) -> Bitmap? = { null }

    /** Told when a meal's picture or icon on the chart is tapped, so the screen can open that meal. */
    var onMealTapped: (FoodEntry) -> Unit = {}

    /** Where each drawn meal can be tapped: its picture, or its small icon when it has none. */
    private val mealBoxes = mutableListOf<Pair<RectF, FoodEntry>>()

    /** Where the forecast's label starts in this drawing, so the "Now" label stays left of it. */
    private var forecastLabelLeft: Float? = null
    /** Where "Now" goes inside the plot when the legend holds the row above it; drawn after the trace. */
    private var nowInside: Pair<Float, Float>? = null
    /** The baseline "Now" takes at the plot's foot instead, when at its top it would cover the newest reading. */
    private var nowInsideLow = 0f
    /** The newest reading's ring and number in this drawing, which the inside "Now" must not cover. */
    private var latestMark: List<android.graphics.RectF> = emptyList()
    /** Where the doses' amounts stand in this drawing, which a basal label must not cover. */
    private var doseLabels: List<android.graphics.RectF> = emptyList()

    /** Told whenever the window moves, so the screen can show "Now" and the right period. */
    var onWindowChanged: (live: Boolean, hours: Double) -> Unit = { _, _ -> }

    /** How much time the chart shows. Pinch and the period buttons change it. */
    var hours: Double
        get() = windowMs / 3_600_000.0
        set(value) {
            windowMs = (value * 3_600_000).roundToLong().coerceIn(MIN_WINDOW_MS, MAX_WINDOW_MS)
            clampEnd()
            changed()
        }

    /** Whether the chart is following the latest reading, rather than showing history. */
    val live get() = endMs == null

    private var windowMs = 6 * 3_600_000L
    /** The right edge of the window, or null to follow now. */
    private var endMs: Long? = null
    private var inspectMs: Long? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clock = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val weekday = SimpleDateFormat("EEE", Locale.getDefault())
    private val dayLabel = SimpleDateFormat("EEE d MMM", Locale.getDefault())
    private val thumbnails = mutableMapOf<String, Bitmap?>()
    private val source = Rect()
    private val scroller = OverScroller(context)
    private var plotLeft = 0f
    private var plotRight = 1f

    private fun dp(n: Float) = n * resources.displayMetrics.density

    /** Returns to the latest reading, as a double-tap does. */
    fun goLive() {
        scroller.forceFinished(true)
        endMs = null
        inspectMs = null
        changed()
    }

    /**
     * Moves the window so that [at] stands three quarters of the way across, or back to now when it is null: as a drag
     * would, but asked by Home's list when the person scrolls it (D46).
     */
    fun showAt(at: Long?) {
        scroller.forceFinished(true)
        endMs = at?.let { it + windowMs / 4 }
        inspectMs = null
        clampEnd()
        changed()
    }

    private fun changed() {
        invalidate()
        onWindowChanged(live, hours)
    }

    private val msPerPixel get() = windowMs / (plotRight - plotLeft).coerceAtLeast(1f)
    private val earliest get() = (readings.firstOrNull()?.timeMillis ?: System.currentTimeMillis()) + windowMs

    /** Keeps the window inside the data: not before the oldest reading, and snapping to live at now. */
    private fun clampEnd() {
        val end = endMs ?: return
        // No further back than the oldest reading; with less than a window of data, nowhere to go.
        val target = maxOf(end, earliest)
        endMs = if (target >= System.currentTimeMillis() - LIVE_SNAP_MS) null else target
    }

    private fun panBy(deltaMs: Long) {
        val now = System.currentTimeMillis()
        endMs = (endMs ?: now) + deltaMs
        inspectMs = null
        clampEnd()
        changed()
    }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            scroller.forceFinished(true)
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            // A mostly sideways drag belongs to the chart; a mostly vertical one to the page.
            if (abs(distanceX) <= abs(distanceY)) return false
            parent?.requestDisallowInterceptTouchEvent(true)
            panBy((distanceX * msPerPixel).roundToLong())
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (abs(velocityX) <= abs(velocityY)) return false
            val now = System.currentTimeMillis()
            val span = ((now - earliest) / msPerPixel).toInt().coerceAtLeast(0)
            val position = (((endMs ?: now) - earliest) / msPerPixel).toInt().coerceIn(0, span)
            scroller.fling(position, 0, -velocityX.toInt(), 0, 0, span, 0, 0)
            postInvalidateOnAnimation()
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            // A meal's picture or icon opens the meal; anywhere else on the chart inspects the moment.
            val slack = dp(8f)
            // Of two meals side by side the one the finger is on, not the later one.
            glucowatch.core.food.MealRow.tapped(mealBoxes.map { (box, _) -> listOf(box.left, box.top, box.right, box.bottom) }, e.x, e.y, slack)
                ?.let { onMealTapped(mealBoxes[it].second); return true }
            val at = timeAt(e.x)
            inspectMs = if (inspectMs != null && abs(inspectMs!! - at) < 15 * msPerPixel) null else at
            invalidate()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            goLive()
            return true
        }
    })

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            // Zoom around the fingers, so the moment under them stays put.
            val anchor = timeAt(detector.focusX)
            val before = windowMs
            windowMs = (windowMs / detector.scaleFactor).toLong().coerceIn(MIN_WINDOW_MS, MAX_WINDOW_MS)
            if (windowMs != before) {
                val now = System.currentTimeMillis()
                val end = endMs ?: now
                val fromRight = (end - anchor).toDouble() / before
                endMs = anchor + (fromRight * windowMs).toLong()
                clampEnd()
                changed()
            }
            return true
        }
    })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        pinch.onTouchEvent(event)
        if (!pinch.isInProgress) gestures.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        endMs = earliest + (scroller.currX * msPerPixel).toLong()
        clampEnd()
        if (endMs == null) scroller.forceFinished(true)
        changed()
        postInvalidateOnAnimation()
    }

    private fun windowEnd(now: Long) = endMs ?: now

    /** The hours the chart shows, the forecast's left out: what the list of meals and insulin follows. */
    val shownHours: LongRange get() = drawnEnd(System.currentTimeMillis()).let { it - windowMs..it }

    /** Live view ends at the last reading when nothing in the current window has arrived yet. */
    private fun drawnEnd(now: Long): Long {
        val end = windowEnd(now)
        if (endMs != null) return end
        if (readings.any { it.timeMillis in (now - windowMs)..now }) return now
        return readings.lastOrNull { it.timeMillis <= now }?.timeMillis ?: now
    }

    private fun timeAt(x: Float): Long {
        val now = System.currentTimeMillis()
        val end = plotEnd(now)
        val start = drawnEnd(now) - windowMs
        return start + ((x - plotLeft) / (plotRight - plotLeft) * (end - start)).toLong()
    }

    /** Following now, the plot runs on past it to fit the forecast; in history it ends at the window. */
    private fun plotEnd(now: Long): Long {
        val end = drawnEnd(now)
        return if (live && end == now) maxOf(now + 10 * 60_000L, forecast?.points?.lastOrNull()?.timeMillis ?: now) else end
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // The chart is what this screen is for, so it takes the height the screen can spare.
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dp(330f).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Tight gutters: just enough for the axis labels on the left and the end label on the right.
        plotLeft = dp(26f)
        plotRight = width - dp(20f)
        val left = plotLeft
        val right = plotRight
        val now = System.currentTimeMillis()
        val start = drawnEnd(now) - windowMs
        val end = plotEnd(now)
        // No basal row (Livia, D37: "remove ugly basal line"): the rate is in the line under the chart.
        val top = dp(22f)
        // Meals get a row of their own under the time axis, so a picture never lies on the curve. The row is
        // there only while a meal is in the window.
        val mealRow = if (food.any { it.timeMillis in start..end }) dp(MEAL_ROW) else 0f
        // Livia, 2026-12-13: "three separate graphs, heart and steps smaller while glucose larger", in the height the
        // glucose chart has. Heart rate (its track on) and steps each get a thin lane under the glucose, on its time
        // axis, only while the window has data for them.
        val heartOn = showHeart && heart.any { it.timeMillis in start..end }
        val stepsOn = showSteps && steps.any { it.startMillis in start..end && it.count > 0 }
        val laneGap = dp(5f)
        val lanes = (if (heartOn) dp(HEART_LANE) + laneGap else 0f) + (if (stepsOn) dp(STEPS_LANE) + laneGap else 0f)
        val bottom = height - dp(22f) - mealRow - lanes
        val laneBottom = bottom + lanes
        if (right <= left || bottom <= top) return

        val samples = readings.filter { it.timeMillis in start..end }
        val points = if (live) forecast?.points.orEmpty() else emptyList()
        val values = samples.map { it.mgdl.toDouble() } + points.map { it.mgdl }
        // Always show the 70–180 band with headroom, then fit the rest to the data rather than
        // reserving a fixed window that leaves most of the height empty.
        val min = minOf(MIN_MGDL, (values.minOrNull() ?: MIN_MGDL) - 12).coerceAtLeast(30.0)
        val max = maxOf(MAX_MGDL, (values.maxOrNull() ?: MAX_MGDL) + 15).coerceAtMost(420.0)
        fun x(t: Long) = left + (t - start).toFloat() / (end - start).coerceAtLeast(1L) * (right - left)
        fun y(v: Double) = bottom - ((v - min) / (max - min)).toFloat() * (bottom - top)

        canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
        drawBand(canvas, left, right, ::y)
        drawBasalSectors(canvas, left, right, top, bottom, start, end, now, ::x)
        drawExtendedTimes(canvas, left, right, top, bottom, start, end, now, ::x)
        if (points.isNotEmpty() && samples.isNotEmpty()) {
            val origin = samples.last().timeMillis
            val from = x(origin).coerceIn(left, right)
            paint.pathEffect = null
            paint.style = Paint.Style.FILL
            paint.color = Brand.MUTED and 0x18FFFFFF
            canvas.drawRect(from, top, right, bottom, paint)
            paint.color = Brand.FORECAST
            paint.textSize = dp(10f)
            val minutes = (points.last().timeMillis - origin) / 60_000L
            // The forecast is a narrow strip at the right edge: its label ends at the edge, and "Now" keeps clear of it.
            val text = listOfNotNull(forecastName, "+$minutes min").joinToString(" · ")
            val at = (right - paint.measureText(text)).coerceAtLeast(left)
            canvas.drawText(text, at, top - dp(7f), paint)
            forecastLabelLeft = at
        } else forecastLabelLeft = null
        drawGrid(canvas, left, right, top, bottom, start, end, ::x)
        drawLevels(canvas, left, right, min, max, ::y)
        drawGaps(canvas, left, right, top, bottom, start, minOf(end, now), ::x)
        // Cleared every frame: a window that does not hold now (history, a stale chart) must not keep the last frame's label.
        nowInside = null
        latestMark = emptyList()
        doseLabels = emptyList()
        if (now in start..end) drawNow(canvas, now, left, right, top, bottom, ::x)
        if (lanes > 0f) {
            drawGrid(canvas, left, right, bottom + laneGap, laneBottom, start, end, ::x)
            if (now in start..end) {
                paint.pathEffect = null; paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(1.3f); paint.color = Brand.MUTED
                canvas.drawLine(x(now), bottom + laneGap, x(now), laneBottom, paint)
            }
            var laneTop = bottom + laneGap
            if (heartOn) { drawHeart(canvas, left, right, laneTop, laneTop + dp(HEART_LANE), start, end, ::x); laneTop += dp(HEART_LANE) + laneGap }
            if (stepsOn) drawSteps(canvas, left, right, laneTop, laneTop + dp(STEPS_LANE), start, end, ::x)
        }
        drawFood(canvas, left, right, laneBottom, start, end, ::x, ::y)
        if (samples.isNotEmpty()) drawChain(canvas, samples, left, right, ::x, ::y)
        else drawEmpty(canvas, left, top, bottom)
        drawCarbs(canvas, start, end, ::x, ::y)
        drawInsulin(canvas, left, right, top, start, end, ::x, ::y)
        drawExtended(canvas, left, right, bottom, start, end, now, ::x)
        drawForecast(canvas, samples.lastOrNull(), points, ::x, ::y)
        if (live) drawLatest(canvas, samples.lastOrNull(), ::x, ::y)
        drawBasalLabels(canvas, left, right, top, start, end, ::x)
        drawNowInside(canvas)
        drawClock(canvas, start, end, laneBottom + dp(16f), ::x)
        if (!live) drawDate(canvas, windowEnd(now))
        inspectMs?.let { drawInspect(canvas, it, top, bottom, start, end, ::x, ::y) }
        canvas.restore()
    }

    private fun drawBand(canvas: Canvas, left: Float, right: Float, y: (Double) -> Float) {
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = BAND
        canvas.drawRect(left, y(Brand.TARGET_HIGH.toDouble()), right, y(Brand.TARGET_LOW.toDouble()), paint)
    }

    private fun drawNow(canvas: Canvas, now: Long, left: Float, right: Float, top: Float, bottom: Float, x: (Long) -> Float) {
        paint.pathEffect = null
        paint.strokeWidth = dp(1.3f)
        paint.style = Paint.Style.STROKE
        paint.color = Brand.MUTED
        canvas.drawLine(x(now), top, x(now), bottom, paint)
        paint.style = Paint.Style.FILL
        paint.textSize = dp(10f)
        val label = "Now"
        val width = paint.measureText(label)
        val most = (forecastLabelLeft?.let { it - dp(6f) } ?: right) - width
        val centred = (x(now) - width / 2).coerceAtLeast(left)
        nowInside = null
        if (centred <= most) canvas.drawText(label, centred, top - dp(7f), paint)
        // The forecast legend holds the row above the line's top (wider at large text): rather than slide away from
        // its line, the label goes just left of the line, inside the plot, drawn after the trace (drawNowInside).
        else {
            nowInside = (x(now) - dp(4f) - width).coerceAtLeast(left) to top + paint.textSize + dp(2f)
            nowInsideLow = bottom - paint.descent() - dp(4f)
        }
    }

    /** "Now" inside the plot, on a backing of the screen's colour so a high trace never covers it. */
    private fun drawNowInside(canvas: Canvas) {
        val (at, high) = nowInside ?: return
        paint.pathEffect = null
        paint.style = Paint.Style.FILL
        paint.textSize = dp(10f)
        val label = "Now"
        val pad = dp(2f)
        fun box(baseline: Float) = android.graphics.RectF(at - pad, baseline + paint.ascent() - pad,
            at + paint.measureText(label) + pad, baseline + paint.descent() + pad)
        // A reading high enough to sit under the label (about 400 mg/dL on a tall plot, gluco-astra's replay of
        // a583967) keeps its ring visible: the label goes to the foot of the plot, where that reading is not.
        val baseline = if (latestMark.any { android.graphics.RectF.intersects(it, box(high)) }) nowInsideLow else high
        paint.color = Brand.BACKGROUND
        canvas.drawRoundRect(at - pad, baseline + paint.ascent() - pad, at + paint.measureText(label) + pad,
            baseline + paint.descent() + pad, pad, pad, paint)
        paint.color = Brand.MUTED
        canvas.drawText(label, at, baseline, paint)
    }

    private fun drawGaps(
        canvas: Canvas, left: Float, right: Float, top: Float, bottom: Float,
        start: Long, until: Long, x: (Long) -> Float,
    ) {
        val gaps = GlucoseHistory.gaps(readings, until).filter { it.endMillis > start && it.startMillis < until }
        if (gaps.isEmpty()) return
        paint.pathEffect = null
        gaps.forEach { gap ->
            val from = x(maxOf(gap.startMillis, start)).coerceIn(left, right)
            val to = x(minOf(gap.endMillis, until)).coerceIn(left, right)
            paint.style = Paint.Style.FILL
            paint.color = Brand.RED and 0x22FFFFFF
            canvas.drawRect(from, top, to, bottom, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2f)
            paint.color = Brand.RED
            canvas.drawLine(from, top, to, top, paint)
        }
        paint.style = Paint.Style.FILL
        paint.textSize = dp(10f)
        paint.color = Brand.RED
        canvas.drawText("No readings", left, top - dp(7f), paint)
    }

    private fun drawGrid(
        canvas: Canvas, left: Float, right: Float, top: Float, bottom: Float,
        start: Long, end: Long, x: (Long) -> Float,
    ) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1f)
        paint.pathEffect = DashPathEffect(floatArrayOf(dp(2f), dp(6f)), 0f)
        marks(start, end).forEach { mark ->
            val at = x(mark)
            if (at <= left || at >= right) return@forEach
            // Midnight gets a stronger line, so a day boundary stands out when dragging back.
            paint.color = if (isMidnight(mark)) MIDNIGHT else GRID
            canvas.drawLine(at, top, at, bottom, paint)
        }
        paint.pathEffect = null
    }

    /** Evenly spaced time marks for the current zoom, thinned so their labels never collide. */
    private fun marks(start: Long, end: Long): List<Long> {
        val span = end - start
        val step = when {
            span <= 2 * 3_600_000L -> 30 * 60_000L
            span <= 8 * 3_600_000L -> 3_600_000L
            span <= 14 * 3_600_000L -> 2 * 3_600_000L
            span <= 26 * 3_600_000L -> 3 * 3_600_000L
            else -> 6 * 3_600_000L
        }
        // Align to local time, so marks fall on 12:00 and 15:00 rather than on UTC hours.
        val offset = java.util.TimeZone.getDefault().getOffset(start).toLong()
        val first = ceil((start + offset).toDouble() / step).toLong() * step - offset
        return generateSequence(first) { it + step }.takeWhile { it <= end }.take(40).toList()
    }

    private fun isMidnight(t: Long) = Calendar.getInstance().apply { timeInMillis = t }
        .let { it.get(Calendar.HOUR_OF_DAY) == 0 && it.get(Calendar.MINUTE) == 0 }

    private fun drawLevels(canvas: Canvas, left: Float, right: Float, min: Double, max: Double, y: (Double) -> Float) {
        val levels = (if (unit == GlucoseUnit.MMOL) MMOL_LEVELS.map { it * GlucoseUnit.MGDL_PER_MMOL } else MGDL_LEVELS)
            .filter { it in min..max }
        (levels + listOf(Brand.TARGET_LOW.toDouble(), Brand.TARGET_HIGH.toDouble())).distinct().forEach { level ->
            val target = level == Brand.TARGET_LOW.toDouble() || level == Brand.TARGET_HIGH.toDouble()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1f)
            paint.color = if (target) TARGET_LINE else GRID
            paint.pathEffect = if (target) DashPathEffect(floatArrayOf(dp(5f), dp(4f)), 0f) else null
            canvas.drawLine(left, y(level), right, y(level), paint)
            paint.pathEffect = null
            paint.style = Paint.Style.FILL
            paint.color = if (target) Brand.TEXT else Brand.MUTED
            paint.textSize = dp(if (target) 10f else 9f)
            val text = unit.format(level)
            canvas.drawText(text, left - dp(4f) - paint.measureText(text), y(level) + dp(3.5f), paint)
        }
    }

    /**
     * Bonds first, then the atoms on top, as a ball-and-stick drawing is built up. Atoms are
     * drawn only while they would stay apart; zoomed out, the chain reads as a line.
     */
    private fun drawChain(
        canvas: Canvas, samples: List<GlucoseReading>,
        left: Float, right: Float, x: (Long) -> Float, y: (Double) -> Float,
    ) {
        paint.pathEffect = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(2.6f)
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        samples.zipWithNext().forEach { (from, to) ->
            val interval = to.timeMillis - from.timeMillis
            // A dashed guide joins observed endpoints across short losses, without inventing samples.
            // Leave longer outages open; the missing-sample bands and inspection remain unchanged.
            if (interval > 15 * 60_000L + 30_000L) return@forEach
            val missing = interval > GlucoseHistory.GAP_MS
            paint.pathEffect = if (missing) DashPathEffect(floatArrayOf(dp(2f), dp(3f)), 0f) else null
            paint.strokeWidth = dp(if (missing) 1.2f else 2.6f)
            paint.color = if (missing) Brand.MUTED else Brand.glucoseColor(to.mgdl)
            canvas.drawLine(x(from.timeMillis), y(from.mgdl.toDouble()), x(to.timeMillis), y(to.mgdl.toDouble()), paint)
        }
        paint.pathEffect = null
        val spacing = (right - left) / (samples.size - 1).coerceAtLeast(1)
        if (spacing < dp(9f)) return
        samples.forEach { atom(canvas, x(it.timeMillis), y(it.mgdl.toDouble()), Brand.glucoseColor(it.mgdl), dp(3.4f)) }
    }

    /** One ball-and-stick atom: a coloured ball with a dark core, as in the GlucoseDAO logo. */
    private fun atom(canvas: Canvas, at: Float, level: Float, color: Int, radius: Float) {
        paint.pathEffect = null
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawCircle(at, level, radius, paint)
        paint.color = Brand.BACKGROUND
        canvas.drawCircle(at, level, radius * 0.42f, paint)
    }

    /**
     * A meal's mark: a small fork and knife on a dark disc, in the carbs colour. It hangs just under the
     * curve, so a dose of insulin given at the same moment (a white dot on the curve) does not cover it.
     * Returns the icon's centre height.
     */
    private fun foodIcon(canvas: Canvas, at: Float, level: Float): Float {
        val r = dp(7f)
        val centre = level + dp(13f)
        paint.pathEffect = null
        paint.style = Paint.Style.FILL
        paint.color = Brand.BACKGROUND
        canvas.drawCircle(at, centre, r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = Brand.CARBS
        paint.strokeWidth = dp(1f)
        canvas.drawCircle(at, centre, r, paint)
        paint.strokeWidth = dp(1.3f)
        // The fork: a handle and three tines joined by a bar.
        val fork = at - r * 0.36f
        canvas.drawLine(fork, centre - r * 0.10f, fork, centre + r * 0.62f, paint)
        canvas.drawLine(fork - r * 0.26f, centre - r * 0.10f, fork + r * 0.26f, centre - r * 0.10f, paint)
        listOf(-0.26f, 0f, 0.26f).forEach { canvas.drawLine(fork + r * it, centre - r * 0.62f, fork + r * it, centre - r * 0.10f, paint) }
        // The knife: a handle and a blade bowed to one side.
        val knife = at + r * 0.36f
        canvas.drawLine(knife, centre - r * 0.62f, knife, centre + r * 0.62f, paint)
        canvas.drawLine(knife, centre - r * 0.62f, knife + r * 0.26f, centre - r * 0.30f, paint)
        canvas.drawLine(knife + r * 0.26f, centre - r * 0.30f, knife, centre + r * 0.06f, paint)
        paint.strokeCap = Paint.Cap.BUTT
        paint.style = Paint.Style.FILL
        return centre
    }

    private fun drawEmpty(canvas: Canvas, left: Float, top: Float, bottom: Float) {
        paint.style = Paint.Style.FILL
        paint.color = Brand.MUTED
        paint.textSize = dp(13f)
        canvas.drawText("No readings in this window", left + dp(10f), (top + bottom) / 2, paint)
    }

    /**
     * Heart rate in its own thin lane under the glucose ([top] to [bottom]), on its own bpm scale, with its range
     * written at the lane's left.
     */
    private fun drawHeart(
        canvas: Canvas, left: Float, right: Float, top: Float, bottom: Float,
        start: Long, end: Long, x: (Long) -> Float,
    ) {
        val window = heart.filter { it.timeMillis in start..end }
        if (window.isEmpty()) return
        val low = window.minOf { it.bpm }
        val highest = window.maxOf { it.bpm }
        // The scale keeps at least 10 bpm so a flat hour does not look jagged; the label says what was measured.
        val high = highest.coerceAtLeast(low + 10)
        val bandTop = top + dp(11f)
        val bandBottom = bottom - dp(2f)
        fun y(bpm: Int) = bandBottom - (bpm - low).toFloat() / (high - low) * (bandBottom - bandTop)
        val path = Path()
        var previous: HeartSample? = null
        val lone = mutableListOf<HeartSample>()
        window.forEachIndexed { i, sample ->
            val p = previous
            if (p == null || sample.timeMillis - p.timeMillis > HEART_GAP_MS) path.moveTo(x(sample.timeMillis), y(sample.bpm))
            else path.lineTo(x(sample.timeMillis), y(sample.bpm))
            // A sample with no neighbour inside the gap draws no line: it is shown as a dot instead.
            val next = window.getOrNull(i + 1)
            if ((p == null || sample.timeMillis - p.timeMillis > HEART_GAP_MS) && (next == null || next.timeMillis - sample.timeMillis > HEART_GAP_MS)) lone += sample
            previous = sample
        }
        paint.pathEffect = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.4f)
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = Brand.HEART
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        lone.forEach { canvas.drawCircle(x(it.timeMillis), y(it.bpm), dp(2f), paint) }
        paint.textSize = dp(10f)
        paint.color = Brand.HEART
        canvas.drawText(if (low == highest) "♥ $low bpm" else "♥ $low–$highest bpm", left + dp(4f), top + paint.textSize - dp(1f), paint)
    }

    /** Steps per 15 minutes as bars in their own thin lane, the window's total written at its left. */
    private fun drawSteps(
        canvas: Canvas, left: Float, right: Float, top: Float, bottom: Float,
        start: Long, end: Long, x: (Long) -> Float,
    ) {
        val window = steps.filter { it.startMillis in start..end && it.count > 0 }
        if (window.isEmpty()) return
        val most = maxOf(window.maxOf { it.count }, 300)
        val barTop = top + dp(11f)
        paint.pathEffect = null
        paint.style = Paint.Style.FILL
        paint.color = Brand.MUTED
        window.forEach { bin ->
            val x1 = x(bin.startMillis) + dp(0.8f)
            val x2 = (x(bin.startMillis + glucowatch.core.MyViewSeries.BIN_MS) - dp(0.8f)).coerceAtLeast(x1 + dp(1f))
            canvas.drawRect(x1.coerceAtLeast(left), bottom - (bottom - barTop) * bin.count / most, x2.coerceAtMost(right), bottom, paint)
        }
        paint.textSize = dp(10f)
        val total = window.sumOf { it.count }
        canvas.drawText("Steps · ${String.format(java.util.Locale.getDefault(), "%,d", total)}", left + dp(4f), top + paint.textSize - dp(1f), paint)
    }

    /**
     * A bolus sits on the nearest glucose reading and grows with the delivered units. If no
     * reading exists within ten minutes, it stays in the top row rather than implying a value.
     */
    private fun drawInsulin(
        canvas: Canvas, left: Float, right: Float, top: Float, start: Long, end: Long,
        x: (Long) -> Float, y: (Double) -> Float,
    ) {
        val row = top - dp(5f)
        val labelBounds = mutableListOf<RectF>()
        // The direct part of a dual bolus stands on its bar instead (drawExtended).
        val extended = treatments.filter { it.isExtended }.mapTo(HashSet()) { it.timeMillis }
        treatments.filter { it.isBolus && it.timeMillis in start..end && it.timeMillis !in extended }.forEach { dose ->
            val at = x(dose.timeMillis)
            if (at < left || at > right) return@forEach
            val reading = nearest(dose.timeMillis, TREATMENT_READING_WINDOW_MS)
            val level = reading?.let { y(it.mgdl.toDouble()) } ?: row
            val radius = dp((2.8f + 1.3f * sqrt(dose.insulin.coerceAtLeast(0.0)).toFloat()).coerceAtMost(8.5f))
            if (dose.automatic) {
                atom(canvas, at, level, Brand.MUTED, radius)
                return@forEach
            }
            atom(canvas, at, level, Brand.INSULIN, radius)
            paint.style = Paint.Style.FILL
            paint.textSize = dp(10f)
            paint.color = Brand.INSULIN
            val label = "${formatAmount(dose.insulin, 1)} U"
            val labelWidth = paint.measureText(label)
            val labelX = (at + radius + dp(3f)).takeIf { it + labelWidth <= right }
                ?: (at - radius - dp(3f) - labelWidth)
            val baseline = if (reading == null) row - dp(5f)
                else (level - radius - dp(3f)).coerceAtLeast(top + paint.textSize)
            val bounds = RectF(labelX, baseline - paint.textSize, labelX + labelWidth, baseline + dp(2f))
            // Boluses close together keep their atoms but not overlapping labels.
            if (labelX >= left && bounds.right <= right && labelBounds.none { RectF.intersects(it, bounds) }) {
                canvas.drawText(label, labelX, baseline, paint)
                labelBounds += bounds
            }
        }
        doseLabels = labelBounds.toList()
    }

    private fun extendedIn(start: Long, end: Long, now: Long) = treatments.filter { it.isExtended }
        .map { it to it.extendedAt(now) }.filter { (dose, at) -> dose.timeMillis <= end && at.until >= start }

    /** The time an extended bolus ran, as a tint behind the curve; one that still runs reaches to now (issue #54). */
    private fun drawExtendedTimes(canvas: Canvas, left: Float, right: Float, top: Float, bottom: Float, start: Long, end: Long, now: Long, x: (Long) -> Float) {
        paint.pathEffect = null
        paint.style = Paint.Style.FILL
        paint.color = Brand.EXTENDED and 0x38FFFFFF
        extendedIn(start, end, now).forEach { (dose, at) ->
            canvas.drawRect(x(dose.timeMillis).coerceIn(left, right), top, x(at.until).coerceIn(left, right), bottom, paint)
        }
    }

    /**
     * A dual bolus near the plot's foot: the direct part as a large dot with its units, a bar for as long as the extended
     * part ran, and a point at the bar's end with the units. While it runs the point is at now and says what went in so
     * far, with the rest of the plan dashed.
     */
    private fun drawExtended(canvas: Canvas, left: Float, right: Float, bottom: Float, start: Long, end: Long, now: Long, x: (Long) -> Float) {
        val row = bottom - dp(15f)
        val taken = mutableListOf<RectF>()
        val shown = extendedIn(start, end, now)
        shown.forEach { (dose, at) ->
            val from = x(dose.timeMillis)
            val to = x(at.until)
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.BUTT
            paint.color = Brand.EXTENDED
            dose.plan?.takeIf { at.running }?.let {
                paint.strokeWidth = dp(1.4f)
                paint.pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(3f)), 0f)
                canvas.drawLine(to.coerceIn(left, right), row, x(dose.timeMillis + (it.minutes * 60_000).toLong()).coerceIn(left, right), row, paint)
            }
            paint.pathEffect = null
            paint.strokeWidth = dp(3f)
            canvas.drawLine(from.coerceIn(left, right), row, to.coerceIn(left, right), row, paint)
            paint.style = Paint.Style.FILL
            if (to in left..right) canvas.drawCircle(to, row, dp(5f), paint)
            if (directOf(dose) > 0 && from in left..right) atom(canvas, from, row, Brand.INSULIN, dp(7.5f))
            taken += RectF(from - dp(7.5f), row - dp(7.5f), from + dp(7.5f), row + dp(7.5f))
            taken += RectF(to - dp(5f), row - dp(5f), to + dp(5f), row + dp(5f))
        }
        // Then the words, each where it covers no dot and no other words: beside its dot on the bar's row, or above it.
        fun write(text: String, color: Int, vararg places: Pair<Float, Float>) {
            val wide = paint.measureText(text)
            places.map { (at, baseline) -> at.coerceAtMost(right - wide).coerceAtLeast(left) to baseline }.firstOrNull { (at, baseline) ->
                val box = RectF(at - dp(1f), baseline - paint.textSize, at + wide + dp(1f), baseline + dp(3f))
                taken.none { RectF.intersects(it, box) }.also { if (it) taken += box }
            }?.let { (at, baseline) ->
                paint.color = Brand.BACKGROUND and 0xB0FFFFFF.toInt()
                canvas.drawRoundRect(at - dp(1f), baseline - paint.textSize, at + wide + dp(1f), baseline + dp(3f), dp(3f), dp(3f), paint)
                paint.color = color
                canvas.drawText(text, at, baseline, paint)
            }
        }
        paint.style = Paint.Style.FILL
        paint.textSize = dp(10f)
        val on = row + dp(3.5f)
        val above = row - dp(11f)
        shown.forEach { (dose, _) ->
            val direct = directOf(dose)
            val from = x(dose.timeMillis)
            if (direct <= 0 || from !in left..right) return@forEach
            val text = "${formatAmount(direct, 1)} U"
            val wide = paint.measureText(text)
            write(text, Brand.INSULIN, from - dp(10f) - wide to on, from - wide / 2 to above)
        }
        shown.asReversed().forEach { (dose, at) ->
            val to = x(at.until)
            val text = at.label(dose.plan)
            val wide = paint.measureText(text)
            val over = to - wide / 2 to above
            val higher = to - wide / 2 to above - dp(14f)
            // A running one ends at now, where the forecast begins: its words stay on this side of it.
            val before = to - wide - dp(3f)
            if (at.running) write(text, Brand.EXTENDED, before to above, before to above - dp(14f)) else write(text, Brand.EXTENDED, to + dp(8f) to on, over, higher)
        }
    }

    private fun directOf(dose: Treatment) = treatments.filter { it.isBolus && !it.isExtended && it.timeMillis == dose.timeMillis }.sumOf { it.insulin }

    /**
     * A temporary basal as a shaded sector over its time (Livia, 2026-12-27, version A): plain when raised, hatched when
     * lowered, hatched close at 0 %. Grey, since colour is the glucose's; what is still to come is fainter.
     */
    private fun drawBasalSectors(canvas: Canvas, left: Float, right: Float, top: Float, bottom: Float, start: Long, end: Long, now: Long, x: (Long) -> Float) {
        paint.pathEffect = null
        sectorsIn(start, end).forEach { sector ->
            val from = x(sector.start).coerceIn(left, right)
            val to = x(sector.end).coerceIn(left, right).coerceAtLeast(from + dp(2f))
            val done = x(now).coerceIn(from, to)
            paint.style = Paint.Style.FILL
            paint.color = Brand.TEXT and 0x30FFFFFF
            canvas.drawRect(from, top, done, bottom, paint)
            paint.color = Brand.TEXT and 0x18FFFFFF
            canvas.drawRect(done, top, to, bottom, paint)
            if (sector.change == -1) {
                canvas.save()
                canvas.clipRect(from, top, to, bottom)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1f)
                paint.color = Brand.TEXT and 0x40FFFFFF
                val step = dp(if (sector.stopped) 5f else 11f)
                val tall = bottom - top
                // From the plot's own left edge, so the lines stand still while the chart slides.
                var at = left - tall
                while (at < to) { canvas.drawLine(at, bottom, at + tall, top, paint); at += step }
                canvas.restore()
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1f)
            paint.color = Brand.MUTED
            if (sector.start >= start) canvas.drawLine(from, top, from, bottom, paint)
            if (sector.end <= end) canvas.drawLine(to, top, to, bottom, paint)
        }
    }

    private fun sectorsIn(start: Long, end: Long) = with(glucowatch.core.TempBasals) { treatments.sectors(basalProfiles) }.filter { it.start <= end && it.end >= start }

    /**
     * "▲ 130 %" at the top of its sector, over the curve on a backing of the screen's colour; one row lower where a
     * neighbour's label, a dose or the newest reading is in the way.
     */
    private fun drawBasalLabels(canvas: Canvas, left: Float, right: Float, top: Float, start: Long, end: Long, x: (Long) -> Float) {
        paint.pathEffect = null
        paint.style = Paint.Style.FILL
        paint.textSize = dp(12f)
        val pad = dp(2f)
        val rowHeight = paint.descent() - paint.ascent() + dp(2f)
        val placed = mutableListOf<RectF>()
        sectorsIn(start, end).forEach { sector ->
            val wide = paint.measureText(sector.label)
            val at = (x(sector.start).coerceIn(left, right) + dp(4f)).coerceAtMost(right - wide - pad)
            val box = (0..3).map { row -> RectF(at - pad, top + dp(1f) + row * rowHeight, at + wide + pad, top + dp(1f) + row * rowHeight + rowHeight - dp(2f)) }
                .firstOrNull { box -> (placed + doseLabels + latestMark).none { RectF.intersects(it, box) } } ?: return@forEach
            paint.color = Brand.BACKGROUND and 0xB0FFFFFF.toInt()
            canvas.drawRoundRect(box, pad, pad, paint)
            paint.color = Brand.TEXT
            canvas.drawText(sector.label, at, box.top - paint.ascent(), paint)
            placed += box
        }
        // "Now" keeps clear of these as of the newest reading.
        latestMark = latestMark + placed
    }

    /** Carbs the loop or Careportal recorded: a small food icon under the curve with the grams. */
    private fun drawCarbs(canvas: Canvas, start: Long, end: Long, x: (Long) -> Float, y: (Double) -> Float) {
        treatments.filter { it.carbs > 0 && it.timeMillis in start..end }.forEach { meal ->
            // A meal logged on this phone at the same moment is drawn with its photo instead.
            if (food.any { abs(it.timeMillis - meal.timeMillis) < 10 * 60_000L }) return@forEach
            val at = x(meal.timeMillis)
            val level = y(valueAt(meal.timeMillis) ?: Brand.TARGET_LOW.toDouble())
            val centre = foodIcon(canvas, at, level)
            paint.textSize = dp(10f)
            paint.color = Brand.CARBS
            val label = "${formatAmount(meal.carbs, 0)} g"
            canvas.drawText(label, (at + dp(10f)).coerceAtMost(width - paint.measureText(label) - dp(1f)), centre + dp(4f), paint)
        }
    }

    private fun drawForecast(
        canvas: Canvas, last: GlucoseReading?, points: List<PredictedPoint>,
        x: (Long) -> Float, y: (Double) -> Float,
    ) {
        if (last == null || points.isEmpty()) return
        val path = Path().apply { moveTo(x(last.timeMillis), y(last.mgdl.toDouble())) }
        points.forEach { path.lineTo(x(it.timeMillis), y(it.mgdl)) }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(2f)
        paint.color = Brand.FORECAST
        paint.pathEffect = null
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        canvas.drawPath(path, paint)
        paint.pathEffect = null
        val target = points.last()
        paint.style = Paint.Style.FILL
        paint.textSize = dp(11f)
        val text = unit.format(target.mgdl)
        val at = (x(target.timeMillis) + dp(4f)).coerceAtMost(width - paint.measureText(text) - dp(1f))
        canvas.drawText(text, at, (y(target.mgdl) - dp(7f)).coerceAtLeast(dp(11f)), paint)
    }

    /** The newest reading is the atom the eye should land on: bigger, with a halo around it. */
    private fun drawLatest(canvas: Canvas, last: GlucoseReading?, x: (Long) -> Float, y: (Double) -> Float) {
        if (last == null) return
        val at = x(last.timeMillis)
        val level = y(last.mgdl.toDouble())
        val color = Brand.glucoseColor(last.mgdl)
        paint.pathEffect = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.4f)
        paint.color = color and 0x55FFFFFF
        canvas.drawCircle(at, level, dp(9f), paint)
        atom(canvas, at, level, color, dp(6f))
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.textSize = dp(13f)
        val text = unit.format(last.mgdl.toDouble())
        val textX = (at + dp(11f)).coerceAtMost(width - paint.measureText(text) - dp(1f))
        canvas.drawText(text, textX, level - dp(10f), paint)
        // The ring and the number apart: one box around both would take in the empty corner between them.
        latestMark = listOf(
            android.graphics.RectF(at - dp(10f), level - dp(10f), at + dp(10f), level + dp(10f)),
            android.graphics.RectF(textX, level - dp(10f) + paint.ascent(), textX + paint.measureText(text), level - dp(10f) + paint.descent()),
        )
    }

    /**
     * Meals logged on the phone: an atom on the curve, a faint bond down to the axis, and under the time
     * labels a small picture with the carbs beside it. The pictures stay out of the plot: the chart is for
     * reading glucose. Above the carbs stands the meal's short name and time ("Cake 13:05", RM28), and a tap on
     * the picture or on the words opens the meal.
     */
    private fun drawFood(
        canvas: Canvas, left: Float, right: Float, bottom: Float,
        start: Long, end: Long, x: (Long) -> Float, y: (Double) -> Float,
    ) {
        mealBoxes.clear()
        mealWords.clear()
        val visible = food.filter { it.timeMillis in start..end }.takeLast(MAX_FOOD)
        if (visible.isEmpty()) return mealsDrawn("")
        val size = dp(26f)
        val row = bottom + dp(22f)
        // Where the words of the meal before this one end, so the next meal's words do not run into them.
        var wordsEnd = Float.NEGATIVE_INFINITY
        // Two meals a few minutes apart: their pictures stand side by side, not on one another.
        val centres = glucowatch.core.food.MealRow.centres(visible.map { x(it.timeMillis) }, size, dp(3f), left + size / 2, right - size / 2)
        val drawnCarbs = mutableMapOf<Long, String>()
        visible.forEachIndexed { index, entry ->
            // The bond stands at the meal's time; the picture under it may have moved aside for its neighbour.
            val at = x(entry.timeMillis).coerceIn(left + size / 2, right - size / 2)
            val level = y(valueAt(entry.timeMillis) ?: Brand.TARGET_LOW.toDouble())
            paint.pathEffect = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1f)
            paint.color = Brand.CARBS and 0x55FFFFFF.toInt()
            canvas.drawLine(at, level + dp(20f), at, bottom, paint)
            foodIcon(canvas, at, level)
            paint.style = Paint.Style.FILL
            paint.textSize = dp(10f)
            paint.color = Brand.MUTED
            // The carbs sit beside the picture in the foot row, not at the curve, where the readings are; above
            // them the meal's short name and time ("Cake 13:05"), when a model named the meal.
            val label = "${formatAmount(entry.carbs, 0)} g"
            val short = glucowatch.core.food.MealName.short(entry.label)
            val picture = centres[index]
            val beside = picture + size / 2 + dp(3f)
            // The words stand right of the picture, or left of it at the chart's edge. The name is drawn whole
            // ("Cake 13:05"), without its time, or not at all: whatever is the most that reaches neither the next
            // meal's picture nor the words of the meal before.
            // The carbs obey the same rule: between two pictures side by side there is no room, and they are
            // left out there (the meal's page has them) rather than printed over the neighbour's.
            val nextPicture = centres.getOrNull(index + 1)?.let { it - size / 2 - dp(2f) } ?: Float.POSITIVE_INFINITY
            val pictureBefore = centres.getOrNull(index - 1)?.let { it + size / 2 + dp(2f) } ?: Float.NEGATIVE_INFINITY
            fun place(words: String?): Float? {
                val wide = maxOf(paint.measureText(label), words?.let(paint::measureText) ?: 0f)
                if (beside + wide <= minOf(width - dp(1f), nextPicture)) return beside
                val from = picture - size / 2 - dp(3f) - wide
                return from.takeIf { it >= maxOf(wordsEnd + dp(2f), pictureBefore, 0f) }
            }
            val name = listOf("$short ${clock.format(Date(entry.timeMillis))}", short).filter { short.isNotEmpty() }.firstOrNull { place(it) != null }
            val placed = place(name)
            val textAt = placed ?: picture
            val widest = if (placed == null) 0f else maxOf(paint.measureText(label), name?.let(paint::measureText) ?: 0f)
            if (placed != null) {
                wordsEnd = maxOf(wordsEnd, textAt + widest)
                canvas.drawText(label, textAt, row + size - dp(3f), paint)
                drawnCarbs[entry.timeMillis] = label
            }
            mealWords[entry.timeMillis] = name.orEmpty()
            if (name != null) {
                paint.color = Brand.TEXT
                canvas.drawText(name, textAt, row + dp(10f), paint)
                paint.color = Brand.MUTED
            }
            // The name and the carbs open the meal as its picture does.
            fun tappable(picture: RectF) = RectF(minOf(picture.left, textAt), picture.top, maxOf(picture.right, textAt + widest), picture.bottom)
            val photo = entry.photo?.let { name -> thumbnails.getOrPut(name) { photoLoader(name) } }
            if (photo == null) {
                // No picture: a small plate, so the meal can still be tapped open.
                val icon = size
                val plate = RectF(picture - icon / 2, row, picture + icon / 2, row + size)
                mealBoxes += tappable(plate) to entry
                paint.style = Paint.Style.FILL
                paint.color = Brand.ROW
                canvas.drawRoundRect(plate, dp(6f), dp(6f), paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1.5f)
                paint.color = Brand.CARBS
                canvas.drawCircle(plate.centerX(), plate.centerY(), icon * 0.30f, paint)
                canvas.drawCircle(plate.centerX(), plate.centerY(), icon * 0.14f, paint)
                paint.style = Paint.Style.FILL
                return@forEachIndexed
            }
            val box = RectF(picture - size / 2, row, picture + size / 2, row + size)
            mealBoxes += tappable(box) to entry
            source.set(0, 0, photo.width, photo.height)
            canvas.drawBitmap(photo, source, box, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1f)
            paint.color = Brand.MUTED
            canvas.drawRoundRect(box, dp(4f), dp(4f), paint)
            paint.style = Paint.Style.FILL
        }
        mealsDrawn(mealBoxes.joinToString("\n") { (box, entry) ->
            val name = mealWords[entry.timeMillis].orEmpty()
            "${(if (box.width() > dp(40f)) box.left + box.width() * 0.75f else box.centerX()).toInt()}\t${box.centerY().toInt()}\t${entry.timeMillis}\t$name\t${drawnCarbs[entry.timeMillis].orEmpty()}"
        })
    }

    /** The name drawn beside each meal in the last drawing, by the meal's time; empty where none had room. */
    private val mealWords = mutableMapOf<Long, String>()

    /** What was last told of the drawn meals, so the file below is written only when they change. */
    private var mealsTold: String? = null

    /**
     * Development: a debug build writes where each drawn meal can be tapped (x, y in the view, its time, the
     * name and carbs drawn beside it) to `files/debug-chart-meals.tsv`, so a check can tap a meal on the chart,
     * whose drawing no screen reader sees.
     */
    private fun mealsDrawn(rows: String) {
        if (!BuildConfig.DEBUG || rows == mealsTold) return
        mealsTold = rows
        val at = IntArray(2).also(::getLocationOnScreen)
        runCatching { context.filesDir.resolve("debug-chart-meals.tsv").writeText("${at[0]}\t${at[1]}\n$rows") }
    }

    /** The reading nearest [timeMillis] within ten minutes, so a treatment sits on the chain. */
    private fun valueAt(timeMillis: Long): Double? = nearest(timeMillis, TREATMENT_READING_WINDOW_MS)?.mgdl?.toDouble()

    private fun nearest(timeMillis: Long, within: Long): GlucoseReading? = readings
        .minByOrNull { abs(it.timeMillis - timeMillis) }
        ?.takeIf { abs(it.timeMillis - timeMillis) <= within }

    private fun drawClock(canvas: Canvas, start: Long, end: Long, baseline: Float, x: (Long) -> Float) {
        paint.pathEffect = null
        paint.style = Paint.Style.FILL
        paint.textSize = dp(10f)
        marks(start, end).forEach { mark ->
            // At midnight, name the day: dragged back, that is what tells one day from another.
            val midnight = isMidnight(mark)
            val text = if (midnight) weekday.format(Date(mark)) else clock.format(Date(mark))
            paint.color = if (midnight) Brand.TEXT else Brand.MUTED
            val at = x(mark) - paint.measureText(text) / 2
            if (at >= 0 && at + paint.measureText(text) <= width) canvas.drawText(text, at, baseline, paint)
        }
    }

    /** Which day the window is on, when it is not today's live view. */
    private fun drawDate(canvas: Canvas, end: Long) {
        paint.style = Paint.Style.FILL
        paint.textSize = dp(11f)
        paint.color = Brand.TEXT
        val text = dayLabel.format(Date(end))
        canvas.drawText(text, width - paint.measureText(text) - dp(4f), dp(11f), paint)
    }

    /** A tapped moment: a line through it and what was measured there. */
    private fun drawInspect(
        canvas: Canvas, at: Long, top: Float, bottom: Float,
        start: Long, end: Long, x: (Long) -> Float, y: (Double) -> Float,
    ) {
        if (at !in start..end) return
        val inGap = GlucoseHistory.gaps(readings, minOf(end, System.currentTimeMillis()))
            .any { at >= it.startMillis && at < it.endMillis }
        val reading = if (inGap) null else nearest(at, 8 * 60_000L)
        val time = reading?.timeMillis ?: at
        val atX = x(time)
        paint.pathEffect = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1f)
        paint.color = Brand.TEXT and 0x99FFFFFF.toInt()
        canvas.drawLine(atX, top, atX, bottom, paint)
        reading?.let { atom(canvas, atX, y(it.mgdl.toDouble()), Brand.glucoseColor(it.mgdl), dp(5.5f)) }

        val parts = buildList {
            add(clock.format(Date(time)))
            if (inGap) add("No glucose readings")
            reading?.let { add("${unit.format(it.mgdl.toDouble())} ${unit.label}") }
            if (showHeart) heart.minByOrNull { abs(it.timeMillis - time) }
                ?.takeIf { abs(it.timeMillis - time) <= 5 * 60_000L }?.let { add("♥ ${it.bpm}") }
            val now = System.currentTimeMillis()
            treatments.filter { abs(it.timeMillis - time) <= 10 * 60_000L || (it.isExtended && at in it.timeMillis..it.extendedAt(now).until + 5 * 60_000L) }.forEach { t ->
                if (t.isExtended) {
                    add(t.extendedDescription(now).substringBefore(", "))
                    val span = t.extendedAt(now)
                    add(if (span.running || t.plan != null) span.label(t.plan) else clock.format(Date(t.timeMillis)) + (if (t.length == null) "–" else " to about ") + clock.format(Date(span.until)))
                }
                else if (t.isBasal) add(t.basalDescription())
                else if (t.isBolus) add("${if (t.automatic) "Auto bolus" else "Bolus"} ${formatAmount(t.insulin, 1)} U")
                if (t.carbs > 0) add("${formatAmount(t.carbs, 0)} g")
            }
        }
        paint.textSize = dp(12f)
        val pad = dp(7f)
        val available = (width - pad * 2).coerceAtLeast(1f)
        val textPaint = android.text.TextPaint(paint)
        val maxLines = ((bottom - top - pad * 2) / dp(17f)).toInt().coerceIn(1, 8)
        val lines = (if (parts.size > maxLines) parts.take(maxLines - 1) + "…" else parts).map {
            android.text.TextUtils.ellipsize(it, textPaint, available, android.text.TextUtils.TruncateAt.END).toString()
        }
        val w = ((lines.maxOfOrNull { paint.measureText(it) } ?: 0f) + pad * 2).coerceAtMost(width.toFloat())
        val h = lines.size * dp(17f) + pad * 2
        val boxX = (atX - w / 2).coerceIn(0f, (width - w).coerceAtLeast(0f))
        val box = RectF(boxX, top + dp(2f), boxX + w, top + dp(2f) + h)
        paint.style = Paint.Style.FILL
        paint.color = INSPECT_BOX
        canvas.drawRoundRect(box, dp(8f), dp(8f), paint)
        paint.color = reading?.let { Brand.glucoseColor(it.mgdl) } ?: Brand.TEXT
        lines.forEachIndexed { index, line ->
            canvas.drawText(line, box.left + pad, box.top + pad + dp(12f) + index * dp(17f), paint)
        }
    }

    internal companion object {
        /** The chart always covers at least this, so the target band never fills the whole height. */
        const val MIN_MGDL = 60.0
        const val MAX_MGDL = 195.0

        const val MIN_WINDOW_MS = 3_600_000L
        const val MAX_WINDOW_MS = 48 * 3_600_000L

        /** Dragged to within this of now, the chart takes up following now again. */
        const val LIVE_SNAP_MS = 2 * 60_000L

        const val HEART_GAP_MS = 10 * 60_000L
        const val TREATMENT_READING_WINDOW_MS = 10 * 60_000L
        const val MAX_FOOD = 8
        /** The height in dp of the row under the time axis that holds the meals' pictures. */
        const val MEAL_ROW = 30f
        /** The heights in dp of the heart rate and steps lanes under the glucose (Livia's three graphs). */
        const val HEART_LANE = 27f
        const val STEPS_LANE = 23f

        val MGDL_LEVELS = listOf(50.0, 100.0, 150.0, 220.0, 250.0, 300.0, 350.0)
        val MMOL_LEVELS = listOf(3.0, 6.0, 8.0, 12.0, 14.0, 17.0, 19.0)

        /** A green wash for the target range, a faint white grid, white dashes at 70 and 180. */
        const val BAND = 0x12_4F_BF_85
        const val GRID = 0x18_FF_FF_FF
        const val MIDNIGHT = 0x50_FF_FF_FF
        const val TARGET_LINE = 0x70_FF_FF_FF
        const val INSPECT_BOX = 0xF0_1C_1C_1C.toInt()
    }
}
