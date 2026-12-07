package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.*
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import glucowatch.core.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*

/** Interactive, responsive plots drawn by the same painter as the reviewed PDF. */
internal class ExerciseChartView(context: Context, private val workout: Workout, private val analysis: WorkoutAnalysis.Result,
    private val glucose: List<GlucoseReading>, private val rows: List<ExportRow>, private val from: Long, private val until: Long,
    private val unit: GlucoseUnit = GlucoseUnit.MGDL, private val zone: ZoneId = ZoneId.systemDefault(),
    private val inspect: (String) -> Unit) : View(context) {
    private var leftTime = from.toDouble(); private var span = (until - from).toDouble(); private var cursor: Long? = null
    private val basal = ReportBasalEstimate.build(rows, zone, from, until)
    private val bolus = BolusLedger.records(rows)
    private val heartBounds = WorkoutZones.read(context)
    private val paceBounds = WorkoutZones.pace(context)
    private val clock = DateTimeFormatter.ofPattern("HH:mm").withZone(zone)
    private val scale get() = width / 470f
    private val plotWidth get() = 329f * scale
    private fun at(x: Float) = (leftTime + ((x - 60 * scale) / plotWidth.coerceAtLeast(1f)).coerceIn(0f, 1f) * span).toLong()
    private fun clamp() { span = span.coerceIn(minOf(300_000.0, (until - from).toDouble()), (until - from).toDouble()); leftTime = leftTime.coerceIn(from.toDouble(), until - span) }
    data class Viewport(val left: Double, val span: Double, val cursor: Long?)
    fun viewport() = Viewport(leftTime, span, cursor)
    fun restore(v: Viewport) { leftTime = v.left; span = v.span; cursor = v.cursor; clamp(); cursor?.let(::describe); invalidate() }
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val focus = at(d.focusX); span /= d.scaleFactor; leftTime = focus - span * ((d.focusX - 60 * scale) / plotWidth.coerceAtLeast(1f))
            clamp(); invalidate(); return true
        }
    })
    private val gesture = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
            if (pinch.isInProgress || abs(dx) < abs(dy)) return false
            parent?.requestDisallowInterceptTouchEvent(true); leftTime += dx / plotWidth.coerceAtLeast(1f) * span; clamp(); invalidate(); return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean { cursor = at(e.x); describe(cursor!!); performClick(); invalidate(); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean { leftTime = from.toDouble(); span = (until - from).toDouble(); cursor = null; inspect("Timeline reset. Tap a plot to inspect a time."); invalidate(); return true }
    })
    init { setBackgroundColor(Color.TRANSPARENT); isClickable = true; contentDescription = "Workout report plots. Heart rate, pace, glucose and combined insulin. Tap to inspect, drag to pan, pinch to zoom, double tap to reset." }
    override fun performClick(): Boolean { super.performClick(); return true }
    override fun onTouchEvent(event: MotionEvent): Boolean { if (event.pointerCount > 1) parent?.requestDisallowInterceptTouchEvent(true); pinch.onTouchEvent(event); gesture.onTouchEvent(event); return true }
    private fun zoneHeight(values: List<Double>, boundaries: List<Int>) = if (boundaries.isEmpty() || values.sum() == 0.0) 48f else values.size * 26f + 78f
    private val logicalHeight get() = 4 * 246f + zoneHeight(analysis.heartZones, heartBounds) + if (analysis.gap.isNotEmpty()) zoneHeight(analysis.gapZones, paceBounds) else 42f
    override fun onMeasure(w: Int, h: Int) { val width = MeasureSpec.getSize(w); setMeasuredDimension(width, (logicalHeight * width / 470f).roundToInt()) }
    private fun describe(t: Long) {
        fun value(groups: List<List<WorkoutPoint>>) = groups.flatten().minByOrNull { abs(it.time - t) }?.takeIf { abs(it.time - t) <= 90_000 }?.value?.let { "%.1f".format(Locale.US, it) } ?: "unavailable"
        val g = glucose.minByOrNull { abs(it.timeMillis - t) }?.takeIf { abs(it.timeMillis - t) <= GlucoseHistory.SAMPLE_MS / 2 }
        val b = basal.intervals.firstOrNull { t in it.start until it.end }
        val doses = bolus.filter { abs(it.timeMillis - t) <= 150_000L }.sumOf { it.insulinU ?: 0.0 }
        val message = "${clock.format(Instant.ofEpochMilli(t))}\nHR ${value(analysis.heart)} bpm · ${analysis.motionTitle} ${value(analysis.motion)} ${analysis.motionUnit}\nGlucose ${g?.let { unit.format(it.mgdl.toDouble()) } ?: "unavailable"} ${unit.label}\nRecorded bolus nearby: ${if (doses > 0) "%.2f U".format(Locale.US, doses) else "no recorded dose"}\nBasal setting: ${b?.let { "%.2f U/h".format(Locale.US, it.programmedRate) } ?: "unavailable"}"
        inspect(message); contentDescription = message
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas); canvas.save(); canvas.scale(scale, scale)
        val painter = ReviewedReportPdf.Painter(canvas, zone, 2.1f, unit, dark = true)
        val a = leftTime.toLong(); val b = maxOf(a + 1, (leftTime + span).toLong())
        var y = 0f
        fun cursor(top: Float) { cursor?.takeIf { it in a..b }?.let { val x = 60f + 329f * (it - a).toFloat() / (b - a); painter.line(x, top, x, top + 155, ReportStyle.GREY, 1f) } }
        fun missing(top: Float, text: String) { painter.text(70f, top + 40, text, 7f, color = ReportStyle.GREY) }
        var top = y + 46f
        painter.profile(a,b,top,"Heart rate",analysis.heart,analysis.elevation,70.0,190.0,listOf(80.0,130.0,180.0),ReportStyle.HEART,"bpm",155f)
        if (analysis.heart.isEmpty()) missing(top,"Heart rate unavailable")
        cursor(top); y += 246f
        y += zones(canvas,y,"Heart-rate zones",analysis.heartZones,heartBounds.map(Int::toString),"bpm",ReportStyle.HEART,false,
            "Average ${analysis.heartMean?.roundToInt() ?: "unavailable"} / Max ${analysis.heartMax?.roundToInt() ?: "unavailable"} bpm")
        top = y + 46f
        if (analysis.gap.isNotEmpty()) {
            painter.profile(a,b,top,"Estimated GAP",analysis.gap,analysis.elevation,33.0,3.0,listOf(5.0,10.0,20.0,30.0),ReportStyle.PACE,"min/km",155f)
            cursor(top); y += 246f
            val seconds=analysis.gapMean?.let { (it*60).roundToInt() }
            y += zones(canvas,y,"GAP zones",analysis.gapZones,paceBounds.map { "${it / 60}:${(it % 60).toString().padStart(2,'0')}" },"min/km",ReportStyle.PACE,true,
                "Mean GAP ${seconds?.let { "${it/60}:${(it%60).toString().padStart(2,'0')}" } ?: "unavailable"} · Minetti estimate")
        } else {
            val values=analysis.motion.flatten().map { it.value }; val lo=max(0.0,floor(values.minOrNull()?:0.0)); val hi=max(lo+1,ceil(values.maxOrNull()?:10.0))
            val reversed=analysis.motionUnit.startsWith("min/")
            painter.profile(a,b,top,analysis.motionTitle,analysis.motion,analysis.elevation,if(reversed)hi else lo,if(reversed)lo else hi,(0..3).map { lo+(hi-lo)*it/3 },ReportStyle.PACE,analysis.motionUnit,155f)
            if(values.isEmpty())missing(top,"Motion unavailable")
            cursor(top); y += 246f + 42f
        }
        top = y + 46f
        painter.glucose(a,b,top,155f,glucose,listOf(workout),389f,analysis.elevation)
        if(glucose.none { it.timeMillis in a..b })missing(top,"Glucose unavailable")
        cursor(top); y += 246f; top = y + 46f
        painter.Plot(a,b,top,155f,0.0,1.0,389f).elevation(analysis.elevation)
        ReportInsulinPdf.draw(canvas,zone,a,b,top,155f,rows,basal,389f,emptyList(),2.1f,dark = true)
        cursor(top); canvas.restore()
    }
    private fun zones(c: Canvas, top: Float, title: String, values: List<Double>, boundaries: List<String>, unit: String, color: Int, reverse: Boolean, note: String): Float {
        fun text(x: Float,y: Float,s: String,bold: Boolean=false,right: Boolean=false) { val p=Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color=if(bold)Brand.TEXT else Brand.MUTED;textSize=17f;typeface=if(bold)Typeface.DEFAULT_BOLD else Typeface.DEFAULT };c.drawText(s,if(right)x-p.measureText(s)else x,y,p) }
        text(22f,top+14,"$title / $unit",true)
        val total=values.sum()
        if(total==0.0||boundaries.isEmpty()){text(22f,top+40,"Zone observations unavailable");return 48f}
        values.indices.reversed().forEachIndexed { row,i ->
            val y=top+43+row*26f; text(22f,y,"Z${i+1}",true)
            val max=values.maxOrNull()?:1.0
            val p=Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color=color;alpha=110+(i*120/values.size) }
            c.drawRoundRect(70f,y-13,70f+(160*values[i]/max).toFloat(),y+1,3f,3f,p)
            text(306f,y,"%.1f%%".format(Locale.US,100*values[i]/total),right=true)
            val range=if(reverse)when(i){0->"${boundaries.last()}+";boundaries.size->"<${boundaries.first()}";else->"${boundaries[boundaries.lastIndex-i]}–${boundaries[boundaries.size-i]}"}
                else when(i){0->"<${boundaries.first()}";boundaries.size->"${boundaries.last()}+";else->"${boundaries[i-1]}–${boundaries[i].toInt()-1}"}
            text(460f,y,range,right=true)
        }
        text(22f,top+values.size*26f+46f,note)
        return values.size*26f+78f
    }
}
