package io.github.antonkulaga.glucowatch.chart

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ComposeShader
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import glucowatch.core.GlucoseHistory
import glucowatch.core.GlucosePalette
import glucowatch.core.GlucoseReading
import glucowatch.core.PredictionCheck
import glucowatch.core.Treatment
import glucowatch.core.Trend
import glucowatch.core.extendedAt
import glucowatch.core.formatAmount
import glucowatch.core.isExtended
import io.github.antonkulaga.glucowatch.data.GlucoseState
import io.github.antonkulaga.glucowatch.ui.Brand
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The glucose chart for the face, the tile and the app: a smooth line coloured by range over a
 * faint target band, the forecast as a continuous continuation, boluses as dose-sized dots on the
 * glucose curve and carbs as dots above it, all in GlucoseDAO colours (see [Brand]). The background is
 * transparent, so it sits on any face.
 */
object ChartRenderer {
    const val COLOR_LOW = Brand.LOW
    const val COLOR_HIGH = Brand.HIGH
    const val COLOR_IN_RANGE = Brand.GREEN
    const val COLOR_INSULIN = Brand.INSULIN
    const val COLOR_CARBS = Brand.CARBS
    const val COLOR_FORECAST = Brand.FORECAST

    /** Chart colors for the app, the glucose-only tile, and both glucose-first tiles. */
    class Palette(
        val low: Int, val high: Int, val inRange: Int, val insulin: Int, val carbs: Int, val forecast: Int,
        val band: Int, val guide: Int, val grid: Int, val label: Int, val background: Int,
        /** The extended part of a dual bolus. */
        val extended: Int = GlucosePalette.EXTENDED,
    ) {
        companion object {
            val DARK = Palette(
                low = COLOR_LOW, high = COLOR_HIGH, inRange = COLOR_IN_RANGE,
                insulin = COLOR_INSULIN, carbs = COLOR_CARBS, forecast = COLOR_FORECAST,
                band = Brand.GREEN and 0x00FFFFFF or 0x1A000000,
                guide = 0x4DFFFFFF,
                grid = 0x12FFFFFF, label = 0x8CFFFFFF.toInt(), background = 0xFF000000.toInt(),
            )

            /** GlucoseDAO's poster colours as printed: they are made for a light background. */
            val LIGHT = Palette(
                low = Brand.LIGHT_LOW, high = Brand.LIGHT_HIGH, inRange = Brand.LIGHT_CARBS,
                insulin = Brand.LIGHT_INSULIN, carbs = Brand.LIGHT_CARBS, forecast = Brand.LIGHT_FORECAST,
                band = Brand.LIGHT_CARBS and 0x00FFFFFF or 0x1A000000,
                guide = Brand.LIGHT_TEXT and 0x00FFFFFF or 0x66000000,
                grid = Brand.LIGHT_TEXT and 0x00FFFFFF or 0x1A000000, label = Brand.LIGHT_TEXT and 0x00FFFFFF or 0xB3000000.toInt(),
                background = Brand.LIGHT_BACKGROUND, extended = GlucosePalette.LIGHT_EXTENDED,
            )

            /** Black and gray framing with glucose-state colors for the glucose-all tile. */
            val GLUCOSE_ALL = Palette(
                low = Brand.LOW, high = Brand.LOW, inRange = Brand.CARBS,
                insulin = 0xFF898D8D.toInt(), carbs = 0xFF898D8D.toInt(), forecast = 0xFF898D8D.toInt(),
                band = 0xFF1A1C1C.toInt(), guide = 0xFF5C6161.toInt(), grid = 0xFF292D2D.toInt(),
                label = 0xFF858989.toInt(), background = 0xFF000000.toInt(),
            )

            /** The same clean range chart on an off-white surface, with darker state colors. */
            val GLUCOSE_LIGHT = Palette(
                low = Brand.LIGHT_LOW, high = Brand.LIGHT_LOW, inRange = Brand.LIGHT_CARBS,
                insulin = 0xFF777E7B.toInt(), carbs = 0xFF777E7B.toInt(), forecast = 0xFF777E7B.toInt(),
                band = 0xFFE8EBE8.toInt(), guide = 0xFFAEB6B0.toInt(), grid = 0xFFE0E4E0.toInt(),
                label = 0xFF68716C.toInt(), background = Brand.LIGHT_BACKGROUND, extended = GlucosePalette.LIGHT_EXTENDED,
            )
        }
    }

    /** Readings further apart than this are not joined by the line. */
    private const val GAP_MS = 12 * 60_000L

    fun colorFor(mgdl: Double, state: GlucoseState, palette: Palette = Palette.DARK): Int = when {
        mgdl < state.settings.lowMgdl -> palette.low
        mgdl > state.settings.highMgdl -> palette.high
        else -> palette.inRange
    }

    /** Glance color: green in range, yellow near a limit, red beyond it or on a fastest trend. */
    fun glanceColorFor(mgdl: Double, state: GlucoseState, trend: Trend, palette: Palette = Palette.GLUCOSE_ALL): Int {
        val low = state.settings.lowMgdl.toDouble()
        val high = state.settings.highMgdl.toDouble()
        if (mgdl < low || mgdl > high || trend == Trend.DoubleUp || trend == Trend.DoubleDown) return palette.low
        val near = min(20.0, (high - low) / 6.0)
        return if (mgdl <= low + near || mgdl >= high - near) {
            if (palette === Palette.GLUCOSE_LIGHT) Brand.LIGHT_HIGH else Brand.HIGH
        } else palette.inRange
    }

    /**
     * [edge]: the chart spans a round screen from rim to rim, as on the face. The plot then fills
     * the whole width, labels sit inside it, and nothing that matters (labels, the latest reading,
     * the forecast) comes closer than 7% to the sides, where the circle cuts the corners off.
     */
    /** The in-range band for the face, in the same vertical scale as [render] with `overlay`. */
    fun rangeWash(state: GlucoseState, width: Int, height: Int, now: Long = System.currentTimeMillis()): Bitmap =
        render(state, width, height, labels = false, overlay = true, washOnly = true, now = now)

    /** The forecast's colour; paler for one made from the reading before ([GlucoseState.earlier]). */
    fun forecastColor(state: GlucoseState, palette: Palette) = if (state.earlier == null) palette.forecast else palette.forecast and 0x00FFFFFF or (0x99 shl 24)

    /** The same for text, less pale: at least 4.5 to 1 against black and against the light background, for poor eyesight (gluco-astra, 2026-12-28). */
    fun forecastTextColor(state: GlucoseState, palette: Palette) = if (state.earlier == null) palette.forecast
        else palette.forecast and 0x00FFFFFF or ((if (palette.background and 0xFF > 0x7F) 0xE6 else 0xCC) shl 24)

    /**
     * [overlay]: the line the face paints on top of the clock. No grid or labels. Boluses are small
     * dots on the line, with the units beside a bolus the user gave. The right-hand side is always
     * the forecast horizon, so the prediction has a place to land.
     * [washOnly]: the in-range band alone, which the face paints behind the type.
     */
    fun render(
        state: GlucoseState, width: Int, height: Int, labels: Boolean = true, edge: Boolean = false,
        palette: Palette = Palette.DARK, now: Long = System.currentTimeMillis(),
        overlay: Boolean = false,
        washOnly: Boolean = false,
        amounts: Boolean = true,
        caption: Boolean = true,
        appMarks: Boolean = false,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val s = state.settings
        // [appMarks], the app's own chart: the forecast only to the right of the last reading, that reading's time
        // above it, and the forecast's end value inside the circle. The face and the tiles keep theirs.
        val lastReadingMillis = state.readings.lastOrNull { it.timeMillis <= now }?.timeMillis
        // One from the reading before (D54) keeps its own start and is drawn paler.
        val forecast = state.shown?.points.orEmpty()
            .let { points -> if (appMarks && state.earlier == null && lastReadingMillis != null) points.filter { it.timeMillis > lastReadingMillis } else points }
        val glanceStyle = palette === Palette.GLUCOSE_ALL || palette === Palette.GLUCOSE_LIGHT
        val inset = if (edge && !overlay) width * 0.07f else 0f

        // The face keeps two hours of history so the forecast is still a clear part of the width.
        // The in-app chart follows now, and slides back to the last reading when that window is empty.
        val historyMs = if (overlay) 120L * 60_000L else s.chartHours * 3_600_000L
        val liveHasReadings = state.readings.any { it.timeMillis in (now - historyMs)..now }
        val axisEnd = if (overlay || liveHasReadings) now
            else state.readings.lastOrNull { it.timeMillis <= now }?.timeMillis ?: now
        val start = axisEnd - historyMs
        val end = if (overlay) now + s.horizonMinutes * 60_000L
            else if (axisEnd == now) maxOf(now + 10 * 60_000L, forecast.lastOrNull()?.timeMillis ?: now)
            else axisEnd
        val visible = state.readings.filter { it.timeMillis in start..end }
        // The glucose-first tiles reserve this short chart for the trajectory and target band.
        val marks = if (glanceStyle || overlay) emptyList() else state.treatments.map { it.atEnd(now) }.filter { it.timeMillis in start..end }
        // The time an extended bolus ran is a tint behind the curve; its point stands at the end of it (issue #54).
        val extendedTimes = if (glanceStyle || overlay) emptyList() else state.treatments.filter { it.isExtended }
            .map { it.timeMillis to it.extendedAt(now).until }.filter { (from, to) -> from <= end && to >= start }
        val boluses = marks.filter { it.isBolus }
        // A temporary basal is a sector over its time, as on the phone (Livia, 2026-12-27); the row keeps the reported rates.
        val sectors = if (glanceStyle || overlay) emptyList() else with(glucowatch.core.TempBasals) { state.treatments.sectors() }
            .filter { it.start <= end && it.end >= start }
        val basals = marks.filter { it.isBasal && it.durationMinutes == null }
        val carbs = marks.filter { it.carbs > 0 }
        fun readingAt(timeMillis: Long) = visible.minByOrNull { abs(it.timeMillis - timeMillis) }
            ?.takeIf { abs(it.timeMillis - timeMillis) <= TREATMENT_READING_WINDOW_MS }
        val bolusesWithoutReading = boluses.filter { readingAt(it.timeMillis) == null }

        val values = visible.map { it.mgdl.toDouble() } + forecast.map { it.upper ?: it.mgdl } + forecast.map { it.lower ?: it.mgdl }
        val yMin = min(s.lowMgdl - 15.0, (values.minOrNull() ?: 60.0) - 12).coerceAtLeast(39.0)
        val yMax = max(s.highMgdl + 40.0, (values.maxOrNull() ?: 220.0) + 12).coerceAtMost(401.0)

        val textSize = height * 0.12f
        val stroke = if (overlay) max(4.5f, height * 0.013f) else max(2.5f, height / 60f)
        val dot = stroke * 1.25f
        val font = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.label; this.textSize = textSize; typeface = font }

        // Rows: carbs above; boluses, basal and the time axis below. Empty rows take no space.
        val carbRow = if (carbs.isEmpty()) 0f else textSize * 1.25f
        val bolusRow = if (bolusesWithoutReading.isEmpty()) 0f else textSize * 1.25f
        val basalRow = if (basals.isEmpty()) 0f else textSize * 1.25f
        val axisRow = if (labels) textSize * 1.35f else 0f
        val left = when {
            overlay || edge -> 0f
            labels -> label.measureText(s.unit.format(s.highMgdl.toDouble())) + textSize * 0.5f
            else -> 2f
        }
        val right = when {
            overlay -> width.toFloat()
            edge -> width - inset
            else -> width - stroke * 2.5f
        }
        // Inset so the forecast ends inside the circle instead of on the rim.
        val plot = if (overlay) RectF(width * 0.09f, height * 0.06f, width * 0.91f, height * 0.94f)
            else RectF(left, carbRow + stroke * 2, right, height - axisRow - bolusRow - basalRow - stroke)

        fun x(t: Long) = plot.left + (t - start).toFloat() / (end - start) * plot.width()
        fun y(v: Double) = plot.bottom - ((v - yMin) / (yMax - yMin)).toFloat() * plot.height()
        val yHigh = y(s.highMgdl.toDouble())
        val yLow = y(s.lowMgdl.toDouble())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (washOnly) {
            // Light gray, kept faint so the band is a tint and the type stays on top of it.
            paint.color = 0xFFD5D8DA.toInt() and 0x00FFFFFF or 0x28000000
            c.drawRect(0f, yHigh, width.toFloat(), yLow, paint)
            return bmp
        }

        sectors.forEach { sector ->
            val from = x(max(sector.start, start)); val to = max(x(min(sector.end, end)), from + stroke)
            val done = x(now.coerceIn(start, end)).coerceIn(from, to)
            paint.color = palette.label and 0x00FFFFFF or 0x40000000
            c.drawRect(from, plot.top, done, plot.bottom, paint)
            paint.color = palette.label and 0x00FFFFFF or 0x20000000
            c.drawRect(done, plot.top, to, plot.bottom, paint)
            if (sector.change == -1) {
                val hatch = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.label and 0x00FFFFFF or 0x60000000; strokeWidth = max(1f, stroke / 2.5f) }
                c.save()
                c.clipRect(from, plot.top, to, plot.bottom)
                var at = plot.left - plot.height()
                while (at < to) { c.drawLine(at, plot.bottom, at + plot.height(), plot.top, hatch); at += stroke * if (sector.stopped) 2.5f else 5f }
                c.restore()
            }
        }

        paint.color = palette.extended and 0x00FFFFFF or 0x38000000
        extendedTimes.forEach { (from, to) -> c.drawRect(x(max(from, start)), plot.top, x(min(to, end)), plot.bottom, paint) }

        // Hour grid and labels. The face overlay is only the line.
        if (!overlay) {
            val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.grid; strokeWidth = max(1f, stroke / 2.5f) }
            label.textAlign = Paint.Align.CENTER
            for (h in s.chartHours downTo 1) {
                val gx = x(axisEnd - h * 3_600_000L)
                c.drawLine(gx, plot.top, gx, plot.bottom, grid)
                val half = label.measureText("-${h}h") / 2
                if (labels && gx - half >= inset && gx + half <= width - inset) c.drawText("-${h}h", gx, height - textSize * 0.3f, label)
            }
        }

        // Target range: a faint band with thin dashed edges, labelled on the left.
        // The face paints its own wash behind the type, so the line layer stays clear of it.
        if (!overlay) {
            paint.color = palette.band
            c.drawRect(plot.left, yHigh, plot.right, yLow, paint)
        }
        if (!overlay) {
            val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; color = palette.guide; strokeWidth = max(1f, stroke / 2.5f)
                pathEffect = DashPathEffect(floatArrayOf(stroke * 1.5f, stroke * 1.5f), 0f)
            }
            c.drawLine(plot.left, yHigh, plot.right, yHigh, guide)
            c.drawLine(plot.left, yLow, plot.right, yLow, guide)
        }
        if (labels && edge) {
            // Inside the plot, just above each guide, on a black outline so the line can pass behind.
            label.textAlign = Paint.Align.LEFT
            listOf(s.lowMgdl, s.highMgdl).forEach { v ->
                outlined(c, s.unit.format(v.toDouble()), inset, y(v.toDouble()) - textSize * 0.3f, label, palette.label, palette.background)
            }
        } else if (labels) {
            label.textAlign = Paint.Align.RIGHT
            listOf(s.lowMgdl, s.highMgdl).forEach { v ->
                c.drawText(s.unit.format(v.toDouble()), plot.left - textSize * 0.35f, y(v.toDouble()) + textSize * 0.35f, label)
            }
        }

        // Forecast: a soft cone if the model gives one, then a continuous line from the latest reading.
        val last = visible.lastOrNull()
        if (forecast.isNotEmpty() && last != null) {
            val madeFrom = visible.lastOrNull { state.earlier != null && it.timeMillis == state.earlierAt } ?: last
            val from = PointF(x(madeFrom.timeMillis), y(madeFrom.mgdl.toDouble()))
            if (!overlay && forecast.all { it.lower != null && it.upper != null }) {
                val cone = Path().apply {
                    moveTo(from.x, from.y)
                    forecast.forEach { lineTo(x(it.timeMillis), y(it.upper!!)) }
                    forecast.asReversed().forEach { lineTo(x(it.timeMillis), y(it.lower!!)) }
                    close()
                }
                paint.color = palette.forecast and 0x00FFFFFF or 0x2E000000
                c.drawPath(cone, paint)
            }
            val line = smooth(listOf(from) + forecast.map { PointF(x(it.timeMillis), y(it.mgdl)) })
            c.drawPath(line, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; color = forecastColor(state, palette); strokeWidth = stroke * 0.85f; strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            })
        }

        // Readings: one smooth line per run without gaps, coloured by the band it passes through.
        // The glow under it takes the colour of the line above each column and fades downwards,
        // so a high line over the target band does not paint the band green.
        val runs = mutableListOf(mutableListOf<PointF>())
        visible.forEachIndexed { i, r ->
            if (i > 0 && r.timeMillis - visible[i - 1].timeMillis > GAP_MS) runs += mutableListOf<PointF>()
            runs.last() += PointF(x(r.timeMillis), y(r.mgdl.toDouble()))
        }
        val bands = listOf(Triple(0f, yHigh, palette.high), Triple(yHigh, yLow, palette.inRange), Triple(yLow, height.toFloat(), palette.low))
        fun bandColor(py: Float) = bands.first { py < it.second || it === bands.last() }.third
        val lineStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        runs.filter { it.isNotEmpty() }.forEach { run ->
            val line = smooth(run)
            if (run.size > 1 && !glanceStyle && !overlay) {
                val area = Path(line).apply { lineTo(run.last().x, plot.bottom); lineTo(run.first().x, plot.bottom); close() }
                paint.shader = ComposeShader(
                    glowColors(run, yHigh, yLow, ::bandColor),
                    LinearGradient(0f, run.minOf { it.y }, 0f, plot.bottom, 0xFF000000.toInt(), 0, Shader.TileMode.CLAMP),
                    PorterDuff.Mode.DST_IN,
                )
                c.drawPath(area, paint)
                paint.shader = null
            }
            if (glanceStyle) {
                val near = min(20.0, (s.highMgdl - s.lowMgdl) / 6.0)
                val positions = floatArrayOf(
                    0f,
                    (yHigh - plot.top) / plot.height(),
                    (y(s.highMgdl - near) - plot.top) / plot.height(),
                    (y(s.highMgdl - near * 2) - plot.top) / plot.height(),
                    (y(s.lowMgdl + near * 2) - plot.top) / plot.height(),
                    (y(s.lowMgdl + near) - plot.top) / plot.height(),
                    (yLow - plot.top) / plot.height(),
                    1f,
                )
                lineStroke.shader = LinearGradient(
                    0f, plot.top, 0f, plot.bottom,
                    intArrayOf(
                        palette.low, palette.low,
                        if (palette === Palette.GLUCOSE_LIGHT) Brand.LIGHT_HIGH else Brand.HIGH,
                        palette.inRange, palette.inRange,
                        if (palette === Palette.GLUCOSE_LIGHT) Brand.LIGHT_HIGH else Brand.HIGH,
                        palette.low, palette.low,
                    ),
                    positions, Shader.TileMode.CLAMP,
                )
                if (run.size == 1) c.drawCircle(run[0].x, run[0].y, stroke * 0.8f, lineStroke) else c.drawPath(line, lineStroke)
                lineStroke.shader = null
            } else {
                for ((top, bottom, color) in bands) {
                    c.save()
                    c.clipRect(0f, top, width.toFloat(), bottom)
                    lineStroke.color = color
                    if (run.size == 1) c.drawCircle(run[0].x, run[0].y, stroke * 0.8f, lineStroke) else c.drawPath(line, lineStroke)
                    c.restore()
                }
            }
        }

        if (glanceStyle && last != null && glanceColorFor(last.mgdl.toDouble(), state, last.trend, palette) == palette.low) {
            val tail = runs.lastOrNull().orEmpty()
            if (tail.size >= 2) {
                lineStroke.color = palette.low
                c.drawLine(tail[tail.size - 2].x, tail[tail.size - 2].y, tail.last().x, tail.last().y, lineStroke)
            }
        }

        // The glucose-first tiles turn recent samples and the forecast into a small,
        // functional connected-circle mark inspired by the app logo.
        if (glanceStyle && last != null) {
            val previous = runs.lastOrNull().orEmpty().dropLast(1).asReversed()
            var rightmost = x(last.timeMillis)
            var shown = 0
            val node = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = if (palette === Palette.GLUCOSE_LIGHT) 0xFF757D78.toInt() else 0xFFB8BAB9.toInt()
                strokeWidth = stroke * 0.8f
            }
            for (point in previous) {
                if (rightmost - point.x < stroke * 7) continue
                c.drawCircle(point.x, point.y, stroke * 2f, node)
                rightmost = point.x
                if (++shown == 2) break
            }
            forecast.lastOrNull()?.let {
                c.drawCircle(x(it.timeMillis), y(it.mgdl), stroke * 2.1f, node)
            }
        }

        // Latest reading: a dot with a halo in its range colour.
        if (last != null) {
            val cx = x(last.timeMillis)
            val cy = y(last.mgdl.toDouble())
            val color = if (glanceStyle) glanceColorFor(last.mgdl.toDouble(), state, last.trend, palette) else colorFor(last.mgdl.toDouble(), state, palette)
            if (!glanceStyle) {
                paint.color = color and 0x00FFFFFF or 0x40000000
                c.drawCircle(cx, cy, stroke * 3.2f, paint)
                paint.color = palette.background
                c.drawCircle(cx, cy, stroke * 2.1f, paint)
            }
            paint.color = color
            c.drawCircle(cx, cy, stroke * if (glanceStyle) 2.5f else 1.5f, paint)
        }

        val markBounds = mutableListOf<RectF>()
        if (appMarks && last != null) {
            val small = Paint(label).apply { this.textSize = textSize * 0.95f; textAlign = Paint.Align.LEFT; typeface = Typeface.DEFAULT_BOLD }
            val taken = markBounds
            fun place(text: String, cx: Float, cy: Float, color: Int) {
                val w = small.measureText(text)
                val tx = (cx - w / 2).coerceIn(inset, width - inset - w)
                // Above the point, or below it when the top of the plot is too close.
                var baseline = cy - stroke * 3.6f
                if (baseline - small.textSize < plot.top) baseline = cy + stroke * 3.6f + small.textSize * 0.8f
                val box = RectF(tx, baseline - small.textSize, tx + w, baseline + stroke)
                if (taken.any { RectF.intersects(it, box) }) return
                outlined(c, text, tx, baseline, small, color, palette.background)
                taken += box
            }
            // "Last", by its clock time: the reading's own moment, never "now" (a stale reading stays stale).
            val at = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
                .format(java.time.Instant.ofEpochMilli(last.timeMillis).atZone(java.time.ZoneId.systemDefault()))
            place(at, x(last.timeMillis), y(last.mgdl.toDouble()), palette.label)
            forecast.lastOrNull()?.let { end ->
                val ex = x(end.timeMillis).coerceAtMost(width - inset - stroke * 2)
                val ey = y(end.mgdl)
                paint.color = palette.forecast
                c.drawCircle(ex, ey, stroke * 1.4f, paint)
                place(s.unit.format(end.mgdl), ex, ey, palette.forecast)
            }
        }

        // Treatments. Labels that would overlap the previous one on the same row are skipped.
        val markLabel = Paint(label).apply { this.textSize = textSize * 0.95f; textAlign = Paint.Align.LEFT; typeface = Typeface.DEFAULT_BOLD }
        fun row(items: List<Treatment>, rowY: Float, color: Int, text: (Treatment) -> String?) {
            var free = Float.NEGATIVE_INFINITY
            items.sortedBy { text(it) != null }.forEach {
                val cx = x(it.timeMillis)
                val t = text(it)
                if (t == null) {
                    // Automatic boluses: a short faint tick, so they do not read as part of a label.
                    paint.color = color and 0x00FFFFFF or 0x99000000.toInt()
                    c.drawRoundRect(cx - stroke * 0.35f, rowY - dot, cx + stroke * 0.35f, rowY + dot, stroke, stroke, paint)
                    return@forEach
                }
                paint.color = color
                if (it.isBasal) c.drawRect(cx - dot, rowY + dot * 1.4f, cx + dot, rowY + dot * 2.6f, paint)
                else c.drawCircle(cx, rowY, dot, paint)
                val tx = cx + dot * 1.6f
                if (labels && t.isNotEmpty() && tx >= free && tx >= inset && tx + markLabel.measureText(t) <= width - inset) {
                    outlined(c, t, tx, rowY + textSize * (if (it.isBasal) 0.05f else 0.34f), markLabel, color, palette.background)
                    free = tx + markLabel.measureText(t) + dot * 2
                }
            }
        }
        // [amounts] off: the dots stay, their "45g" and "4.5U" go. A tile writes the reading over the chart, and
        // the amounts landed on it.
        // On a tile the meal row (at the top, where the reading is written) goes altogether; dose circles stay on the line.
        if (carbs.isNotEmpty() && amounts) row(carbs, carbRow / 2 + stroke, palette.carbs) { "${formatAmount(it.carbs, 0)}g" }

        // Put each bolus on the glucose measured at about the same time. When glucose is missing,
        // retain a compact row below the plot rather than inventing a glucose level. Circle area
        // grows with the dose, which keeps small automatic boluses legible without letting a large
        // manual dose cover too much of the curve.
        val bolusLabelBounds = mutableListOf<RectF>()
        boluses.forEach { bolus ->
            val reading = readingAt(bolus.timeMillis)
            val cx = x(bolus.timeMillis)
            val cy = reading?.let { y(it.mgdl.toDouble()) } ?: (plot.bottom + stroke + bolusRow / 2)
            val radius = (dot * (0.75f + 0.35f * sqrt(bolus.insulin.coerceAtLeast(0.0)).toFloat()))
                .coerceIn(dot * 0.8f, dot * 2.1f)
            val ink = if (bolus.isExtended) palette.extended else palette.insulin
            paint.color = if (bolus.automatic) ink and 0x00FFFFFF or 0x99000000.toInt() else ink
            // One that still runs is at now, on the newest reading: the words say it, and the reading keeps its dot.
            if (!bolus.runsTo(now)) c.drawCircle(cx, cy, radius, paint)
            if (!labels || !amounts || bolus.automatic) return@forEach

            val text = bolus.dose()
            val textWidth = markLabel.measureText(text)
            val tx = (cx + radius + stroke).takeIf { it + textWidth <= width - inset }
                ?: (cx - radius - stroke - textWidth)
            val baseline = if (reading == null) cy + textSize * 0.34f
                else (cy - radius - stroke).coerceAtLeast(plot.top + markLabel.textSize)
            val bounds = RectF(tx, baseline - markLabel.textSize, tx + textWidth, baseline + stroke)
            if (tx >= inset && bounds.right <= width - inset && bolusLabelBounds.none { RectF.intersects(it, bounds) }) {
                outlined(c, text, tx, baseline, markLabel, ink, palette.background)
                bolusLabelBounds += bounds
            }
        }
        if (labels && amounts) {
            // At the top of its sector, else at the foot, else one row lower: never over another number.
            val taken = (bolusLabelBounds + markBounds).toMutableList()
            last?.let { val cx = x(it.timeMillis); val cy = y(it.mgdl.toDouble()); taken += RectF(cx - stroke * 2, cy - stroke * 2, cx + stroke * 2, cy + stroke * 2) }
            val tall = markLabel.textSize + stroke
            sectors.forEach { sector ->
                val wide = markLabel.measureText(sector.label)
                val tx = (x(max(sector.start, start)) + stroke).coerceIn(inset, width - inset - wide)
                val box = listOf(plot.top, plot.bottom - tall, plot.top + tall).map { RectF(tx, it, tx + wide + stroke * 2, it + tall) }
                    .firstOrNull { box -> taken.none { RectF.intersects(it, box) } } ?: return@forEach
                outlined(c, sector.label, tx, box.top + markLabel.textSize, markLabel, palette.label, palette.background)
                taken += box
            }
        }
        if (basals.isNotEmpty()) row(basals, plot.bottom + stroke + bolusRow + basalRow / 2, palette.label) { "B ${it.basalValue().replace(" ", "")}" }

        if (visible.isEmpty() && !overlay) {
            label.textAlign = Paint.Align.CENTER
            c.drawText("No readings", plot.centerX(), plot.centerY() + textSize * 0.35f, label)
        }
        if (overlay) {
            drawFaceBoluses(c, state.treatments.map { it.atEnd(now) }.filter { it.isBolus && it.timeMillis in start..now }, ::x, ::y, ::readingAt, palette, width, now)
            val point = forecast.lastOrNull()
            if (point != null && caption) {
                val caption = "${s.unit.format(point.mgdl)} in ${s.horizonMinutes} min"
                val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = palette.forecast
                    textAlign = Paint.Align.CENTER
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    this.textSize = 26f
                }
                // In the gap under the stacked time and above the battery.
                outlined(c, caption, width / 2f, 378f, captionPaint, palette.forecast, 0xFF000000.toInt())
            }
        }
        return bmp
    }

    /**
     * A horizontal gradient with hard stops where the polyline through [run] crosses [yHigh] or
     * [yLow], so every column gets the colour of the line above it. Alpha 25%.
     */
    private fun glowColors(run: List<PointF>, yHigh: Float, yLow: Float, bandColor: (Float) -> Int): Shader {
        val x0 = run.first().x
        val span = max(run.last().x - x0, 1f)
        val colors = mutableListOf<Int>()
        val stops = mutableListOf<Float>()
        fun stop(x: Float, color: Int) { colors += color and 0x00FFFFFF or 0x40000000; stops += ((x - x0) / span).coerceIn(0f, 1f) }
        stop(x0, bandColor(run.first().y))
        for (i in 0 until run.size - 1) {
            val a = run[i]
            val b = run[i + 1]
            // A segment can cross both guides (low to high in one step): handle them in x order.
            val towardsB = if (b.y > a.y) 0.5f else -0.5f
            listOf(yHigh, yLow)
                .filter { (a.y - it) * (b.y - it) < 0 }
                .map { it to a.x + (b.x - a.x) * (it - a.y) / (b.y - a.y) }
                .sortedBy { it.second }
                .forEach { (guide, xc) ->
                    stop(xc, colors.last())
                    stop(xc, bandColor(guide + towardsB))
                }
        }
        stop(run.last().x, bandColor(run.last().y))
        return LinearGradient(x0, 0f, x0 + span, 0f, colors.toIntArray(), stops.toFloatArray(), Shader.TileMode.CLAMP)
    }

    /** An extended bolus as the point at its end, or at now while it runs, with what it gave by then. */
    private fun Treatment.atEnd(now: Long) = if (!isExtended) this else extendedAt(now).let { copy(timeMillis = it.until, insulin = it.units) }

    private fun Treatment.runsTo(now: Long) = plan != null && timeMillis == now

    /**
     * "4.5U", or "1.2/2U" for an extended bolus that has not given all of its plan, "~1.5/2U" where that is an estimate:
     * more than the pump reported for [Treatment.durationMinutes].
     */
    private fun Treatment.dose() = (if (plan?.let { length != null || insulin - it.units * (durationMinutes ?: 0.0) / it.minutes >= 0.05 } == true) "~" else "") + formatAmount(insulin, 1) + (plan?.let { "/${formatAmount(it.units, 1)}" }.orEmpty()) + "U"

    /** Small insulin dots on the face line, with the dose beside a bolus the user gave. */
    private fun drawFaceBoluses(
        c: Canvas,
        boluses: List<Treatment>,
        xOf: (Long) -> Float,
        yOf: (Double) -> Float,
        readingAt: (Long) -> GlucoseReading?,
        palette: Palette,
        width: Int,
        now: Long,
    ) {
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = palette.insulin }
        val markLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.insulin
            textAlign = Paint.Align.LEFT
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = 18f
        }
        val taken = mutableListOf<RectF>()
        boluses.forEach { bolus ->
            val reading = readingAt(bolus.timeMillis) ?: return@forEach
            val cx = xOf(bolus.timeMillis)
            val cy = yOf(reading.mgdl.toDouble())
            val ink = if (bolus.isExtended) palette.extended else palette.insulin
            dot.color = ink
            if (!bolus.runsTo(now)) c.drawCircle(cx, cy, if (bolus.automatic) 4.5f else 7f, dot)
            if (bolus.automatic) return@forEach
            val text = bolus.dose()
            val wide = markLabel.measureText(text)
            // The amount so far stands at now, near the round edge: left of its point where the right would be cut off.
            val rim = c.width / 2f - 8f
            val cut = bolus.isExtended && kotlin.math.hypot(cx + 10f + wide - c.width / 2f, cy - c.height / 2f) > rim
            val from = if (cut) cx - 14f - wide else cx + 10f
            val bounds = RectF(from, cy - 16f, from + wide, cy + 4f)
            if (bounds.right <= width - 8f && taken.none { RectF.intersects(it, bounds) } && FACE_TEXT_ROWS.none { RectF.intersects(it, bounds) }) {
                outlined(c, text, bounds.left, cy + 6f, markLabel, ink, 0xFF000000.toInt())
                taken += bounds
            }
        }
    }

    /**
     * One stored forecast (dashed) laid over the readings that landed in its window (solid).
     * The window runs from the moment the forecast was stored to its last point.
     */
    fun comparison(
        check: PredictionCheck, readings: List<GlucoseReading>, width: Int, height: Int,
        cursorMillis: Long? = null,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF000000.toInt())
        val points = check.prediction.points.sortedBy { it.timeMillis }
        if (points.isEmpty()) return bmp
        val from = check.savedAt
        val to = points.last().timeMillis
        val actual = readings.filter { it.timeMillis in from..to }.sortedBy { it.timeMillis }
        val values = actual.map { it.mgdl.toDouble() } + points.map { it.mgdl }
        var yMin = (values.minOrNull() ?: 70.0) - 12.0
        var yMax = (values.maxOrNull() ?: 180.0) + 12.0
        if (yMax - yMin < 30.0) {
            yMin -= 15.0
            yMax += 15.0
        }
        val plot = RectF(6f, 8f, width - 6f, height - 8f)
        val span = (to - from).coerceAtLeast(1L)
        fun x(t: Long) = plot.left + plot.width() * (t - from).toFloat() / span
        fun y(v: Double) = plot.bottom - plot.height() * ((v - yMin) / (yMax - yMin)).toFloat()
        if (actual.size >= 2) {
            val path = Path()
            actual.forEachIndexed { i, reading ->
                val px = x(reading.timeMillis)
                val py = y(reading.mgdl.toDouble())
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3.5f
                color = 0xFFFFFFFF.toInt()
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            })
        }
        val forecastPath = Path()
        points.forEachIndexed { i, point ->
            val px = x(point.timeMillis)
            val py = y(point.mgdl)
            if (i == 0) forecastPath.moveTo(px, py) else forecastPath.lineTo(px, py)
        }
        c.drawPath(forecastPath, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.5f
            color = 0xFFA78BDB.toInt()
            pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
            strokeCap = Paint.Cap.ROUND
        })
        cursorMillis?.let { cursor ->
            val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9AA3A8.toInt(); strokeWidth = 2f }
            c.drawLine(x(cursor), plot.top, x(cursor), plot.bottom, marker)
            val point = points.minByOrNull { abs(it.timeMillis - cursor) }
            if (point != null) {
                marker.color = 0xFFA78BDB.toInt()
                c.drawCircle(x(point.timeMillis), y(point.mgdl), 5f, marker)
            }
            val actualPoint = actual.minByOrNull { abs(it.timeMillis - cursor) }
                ?.takeIf { abs(it.timeMillis - cursor) <= GlucoseHistory.GAP_MS }
            if (actualPoint != null) {
                marker.color = 0xFFFFFFFF.toInt()
                c.drawCircle(x(actualPoint.timeMillis), y(actualPoint.mgdl.toDouble()), 5f, marker)
            }
        }
        return bmp
    }

    /** [text] with an outline in the [background] colour first, so lines and ticks never run into it. */
    private fun outlined(c: Canvas, text: String, x: Float, y: Float, paint: Paint, color: Int, background: Int) {
        val style = paint.style
        val strokeWidth = paint.strokeWidth
        paint.style = Paint.Style.STROKE; paint.strokeWidth = paint.textSize * 0.3f; paint.color = background
        c.drawText(text, x, y, paint)
        paint.style = Paint.Style.FILL; paint.color = color
        c.drawText(text, x, y, paint)
        paint.style = style; paint.strokeWidth = strokeWidth
    }

    private const val TREATMENT_READING_WINDOW_MS = 10 * 60_000L

    /**
     * Where watchface.xml writes text over the face chart (slots 2 and 3: the forecast and the insulin and carbs, at
     * y 372 to 400 on the 450-pixel face), with a margin. A dose label there would run into it; the dot stays.
     */
    private val FACE_TEXT_ROWS = listOf(RectF(12f, 362f, 296f, 408f))

    /**
     * The stored day as one strip. [width] is the whole day, wider than the watch, so the screen
     * can pan along it. Hour labels are clock times. A local midnight is a dotted line, with the
     * day that ends there (`dd.MM`) at the bottom of the line.
     */
    fun renderHistory(
        state: GlucoseState, width: Int, height: Int, start: Long, end: Long,
        zone: ZoneId = ZoneId.systemDefault(), palette: Palette = Palette.DARK,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val s = state.settings
        val visible = state.readings.filter { it.timeMillis in start..end }
        val values = visible.map { it.mgdl.toDouble() }
        val yMin = min(s.lowMgdl - 15.0, (values.minOrNull() ?: 60.0) - 12).coerceAtLeast(39.0)
        val yMax = max(s.highMgdl + 40.0, (values.maxOrNull() ?: 220.0) + 12).coerceAtMost(401.0)
        val textSize = height * 0.075f
        val stroke = max(2.5f, height / 70f)
        val axisRow = textSize * 1.6f
        val edge = stroke * 2
        val plot = RectF(edge, stroke * 2, width - edge, height - axisRow)
        val span = (end - start).coerceAtLeast(1L)
        fun x(t: Long) = plot.left + (t - start).toFloat() / span * plot.width()
        fun y(v: Double) = plot.bottom - ((v - yMin) / (yMax - yMin)).toFloat() * plot.height()
        val yHigh = y(s.highMgdl.toDouble())
        val yLow = y(s.lowMgdl.toDouble())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = palette.band
        c.drawRect(plot.left, yHigh, plot.right, yLow, paint)
        val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = palette.guide; strokeWidth = max(1f, stroke / 2.5f)
            pathEffect = DashPathEffect(floatArrayOf(stroke * 1.5f, stroke * 1.5f), 0f)
        }
        c.drawLine(plot.left, yHigh, plot.right, yHigh, guide)
        c.drawLine(plot.left, yLow, plot.right, yLow, guide)

        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.label; this.textSize = textSize; textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val hourFormat = DateTimeFormatter.ofPattern("HH:mm")
        val dayFormat = DateTimeFormatter.ofPattern("dd.MM")
        var hour = Instant.ofEpochMilli(start).atZone(zone).truncatedTo(ChronoUnit.HOURS)
        if (hour.toInstant().toEpochMilli() < start) hour = hour.plusHours(1)
        while (hour.toInstant().toEpochMilli() <= end) {
            val t = hour.toInstant().toEpochMilli()
            val gx = x(t)
            c.drawLine(gx, plot.top, gx, plot.bottom, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.grid; strokeWidth = max(1f, stroke / 2.5f)
            })
            val text = hour.format(hourFormat)
            val half = label.measureText(text) / 2
            if (gx - half >= 0f && gx + half <= width) c.drawText(text, gx, height - textSize * 0.25f, label)
            hour = hour.plusHours(1)
        }

        val dayLine = Paint(guide).apply {
            color = palette.label
            pathEffect = DashPathEffect(floatArrayOf(stroke, stroke * 1.4f), 0f)
        }
        val dayLabel = Paint(label).apply { color = palette.label; this.textSize = textSize * 0.9f }
        var midnight = Instant.ofEpochMilli(start).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone)
        while (midnight.toInstant().toEpochMilli() <= end) {
            val t = midnight.toInstant().toEpochMilli()
            if (t > start) {
                val gx = x(t)
                c.drawLine(gx, plot.top, gx, plot.bottom, dayLine)
                val text = midnight.minusDays(1).format(dayFormat)
                val half = dayLabel.measureText(text) / 2
                val tx = gx.coerceIn(half, width - half)
                outlined(c, text, tx, plot.bottom - stroke, dayLabel, palette.label, palette.background)
            }
            midnight = midnight.plusDays(1)
        }

        val runs = mutableListOf(mutableListOf<PointF>())
        visible.forEachIndexed { i, r ->
            if (i > 0 && r.timeMillis - visible[i - 1].timeMillis > GAP_MS) runs += mutableListOf<PointF>()
            runs.last() += PointF(x(r.timeMillis), y(r.mgdl.toDouble()))
        }
        val bands = listOf(Triple(0f, yHigh, palette.high), Triple(yHigh, yLow, palette.inRange), Triple(yLow, height.toFloat(), palette.low))
        val lineStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        runs.filter { it.isNotEmpty() }.forEach { run ->
            val line = smooth(run)
            for ((top, bottom, color) in bands) {
                c.save()
                c.clipRect(0f, top, width.toFloat(), bottom)
                lineStroke.color = color
                if (run.size == 1) c.drawCircle(run[0].x, run[0].y, stroke * 0.8f, lineStroke) else c.drawPath(line, lineStroke)
                c.restore()
            }
        }
        visible.lastOrNull()?.let { last ->
            paint.color = colorFor(last.mgdl.toDouble(), state, palette)
            c.drawCircle(x(last.timeMillis), y(last.mgdl.toDouble()), stroke * 1.5f, paint)
        }
        if (visible.isEmpty()) {
            label.textAlign = Paint.Align.CENTER
            c.drawText("No readings", plot.centerX(), plot.centerY(), label)
        }
        return bmp
    }

    /** Catmull-Rom spline through [points], as cubic Béziers. */
    private fun smooth(points: List<PointF>): Path = Path().apply {
        if (points.isEmpty()) return@apply
        moveTo(points[0].x, points[0].y)
        for (i in 0 until points.size - 1) {
            val p0 = points[max(i - 1, 0)]
            val p1 = points[i]
            val p2 = points[i + 1]
            val p3 = points[min(i + 2, points.size - 1)]
            cubicTo(
                p1.x + (p2.x - p0.x) / 6, p1.y + (p2.y - p0.y) / 6,
                p2.x - (p3.x - p1.x) / 6, p2.y - (p3.y - p1.y) / 6,
                p2.x, p2.y,
            )
        }
    }
}
