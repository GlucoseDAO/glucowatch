package io.github.antonkulaga.glucowatch.complications

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import glucowatch.core.formatAge
import glucowatch.core.lastDelta
import io.github.antonkulaga.glucowatch.R
import io.github.antonkulaga.glucowatch.chart.ChartRenderer
import io.github.antonkulaga.glucowatch.data.DataSource
import io.github.antonkulaga.glucowatch.data.GlucoseState

/**
 * Everything the face says about glucose in words: the reading with its trend arrow, the change, the age and the
 * forecast, one under the other in the left of the 450 px face. A clock that takes the right half (Gluco Arc Side,
 * Gluco Arc Lite) leaves that side to them; only the line crosses the whole face.
 *
 * One copy of each word. The glucose image, behind the clock, carries the reading, its arrow, the change and the age
 * with a black outline ([top] false). The chart image, in front of everything, carries no second copy (the two images
 * are updated one after the other, and two copies of different moments would show through each other): it only wipes
 * its line away under those glyphs and a margin around them, so a green line never runs through a green number
 * ([top] true). The forecast words are an image of their own ([forecastImage]). A face whose chart slot was given to something else still shows the reading.
 */
internal object FaceText {
    /** Where every line begins: the reading, the change, the age and the forecast share one visible left edge. */
    private const val LEFT = 40f
    private const val MAX_WIDTH = 148f
    private const val BLACK = 0xFF000000.toInt()

    /**
     * The same words for the Iris clock, which keeps the rim for the graph: smaller, inside the ring, to the left of
     * a smaller clock, with the forecast words centred under both. One image, so nothing is repeated or wiped.
     */
    fun drawCompact(context: Context, canvas: Canvas, state: GlucoseState) {
        val latest = state.latest ?: return
        val stale = state.settings.source != DataSource.DEMO && state.isStale()
        val demo = state.settings.demo || state.relayedSource?.startsWith("Demo") == true
        val unit = state.settings.unit
        val delta = if (demo) "DEMO" else state.readings.lastDelta()?.let(unit::formatDelta)
        canvas.save()
        canvas.translate(111f, 162f)
        canvas.scale(0.395f, 0.445f)
        // 256 wide, not 300: a wide reading with a double arrow then stays clear of the clock's hour.
        digits(context, canvas, 256f, 192f, state, unit.format(latest.mgdl.toDouble()), latest.trend.arrow, stale, erase = false)
        canvas.restore()
        // 92 px keeps a change in mmol/L clear of the clock; the type may shrink to 15 px for it.
        caption(canvas, state, delta, stale, erase = false, left = 111f, size = 23f, maxWidth = 92f, first = 242f, second = 251f, smallest = 15f)
        forecast(canvas, state, 327f, centred = true, size = 23f)
    }

    fun draw(context: Context, canvas: Canvas, state: GlucoseState, top: Boolean) {
        val latest = state.latest ?: return
        val stale = state.settings.source != DataSource.DEMO && state.isStale()
        // Made-up numbers say so on the face itself (D23): the watch's own demo data, or the phone relaying its demo.
        val demo = state.settings.demo || state.relayedSource?.startsWith("Demo") == true
        val unit = state.settings.unit
        val delta = if (demo) "DEMO" else state.readings.lastDelta()?.let(unit::formatDelta)
        canvas.save()
        canvas.translate(LEFT, 178f)
        canvas.scale(0.5f, 0.5f)
        digits(context, canvas, 300f, 192f, state, unit.format(latest.mgdl.toDouble()), latest.trend.arrow, stale, top)
        canvas.restore()
        caption(canvas, state, delta, stale, top)
    }

    /**
     * The forecast words alone, on a clear 450 px image the face lays over everything. Two places, and the face shows
     * the one its clock wants (the app cannot see which clock is chosen): [centred] at the bottom middle for Classic,
     * as it was before 0.1.36, else under the age at the common left edge for the clocks that take the right half.
     */
    fun forecastImage(state: GlucoseState, centred: Boolean): android.graphics.Bitmap {
        val bitmap = android.graphics.Bitmap.createBitmap(450, 450, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (state.latest == null) return bitmap
        if (centred) forecast(canvas, state, 378f, centred = true)
        else {
            val stale = state.settings.source != DataSource.DEMO && state.isStale()
            val demo = state.settings.demo || state.relayedSource?.startsWith("Demo") == true
            val delta = if (demo) "DEMO" else state.readings.lastDelta()?.let(state.settings.unit::formatDelta)
            // Only measured here: erasing on a clear image draws nothing, and gives the line under the age.
            forecast(canvas, state, caption(canvas, state, delta, stale, erase = true), centred = false)
        }
        return bitmap
    }

    private val bounds = android.graphics.Rect()
    private val wipe = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)

    /**
     * [text] with its first glyph's ink starting at [at]: a "1" or a "+" has space before it that would indent the line.
     * Outlined in black; or, with [erase], nothing drawn and whatever is under the glyphs and their outline wiped away.
     */
    private fun text(canvas: Canvas, text: String, at: Float, y: Float, paint: Paint, erase: Boolean, ink: Boolean = true) {
        val x = if (ink) synchronized(bounds) { paint.getTextBounds(text, 0, text.length, bounds); at - bounds.left } else at
        val color = paint.color
        val outline = (paint.textSize * 0.16f).coerceAtLeast(4f)
        paint.strokeJoin = Paint.Join.ROUND
        if (erase) {
            paint.style = Paint.Style.FILL_AND_STROKE; paint.strokeWidth = outline + 3f; paint.xfermode = wipe
            canvas.drawText(text, x, y, paint)
            paint.xfermode = null; paint.style = Paint.Style.FILL
            return
        }
        paint.style = Paint.Style.STROKE; paint.strokeWidth = outline; paint.color = BLACK
        canvas.drawText(text, x, y, paint)
        paint.style = Paint.Style.FILL; paint.color = color
        canvas.drawText(text, x, y, paint)
    }

    /** Change and age under the reading, one line each. Returns the baseline for a line under them. */
    private fun caption(canvas: Canvas, state: GlucoseState, delta: String?, stale: Boolean, erase: Boolean,
                        left: Float = LEFT, size: Float = 26f, maxWidth: Float = MAX_WIDTH, first: Float = 268f, second: Float? = null,
                        smallest: Float = 18f): Float {
        val minutes = state.ageMinutes() ?: 0
        val age = if (minutes < 1) "now" else "${formatAge(minutes)} ago"
        val change = when {
            stale -> "OLD DATA"
            delta != null -> "$delta ${state.settings.unit.label}"
            else -> null
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (stale) 0xFFF0B000.toInt() else 0xFFD5D8DA.toInt()
            textAlign = Paint.Align.LEFT
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = size
        }
        while (paint.textSize > smallest && (
            (change != null && paint.measureText(change) > maxWidth) || paint.measureText(age) > maxWidth
        )) {
            paint.textSize -= 1f
        }
        var baseline = first
        if (change != null) {
            text(canvas, change, left, baseline, paint, erase)
            baseline = if (second != null) second + paint.textSize else baseline + paint.textSize + 8f
        } else if (second != null) baseline = 268f
        paint.color = 0xFFD5D8DA.toInt()
        text(canvas, age, left, baseline, paint, erase)
        return baseline + paint.textSize + 6f
    }

    /**
     * The forecast's value in the person's unit and the minutes left until its own time, or null when there is
     * nothing to say: no forecast, an old reading ("in 30 min" would count from a time long past), or a forecast
     * whose time has come. What is painted and what is spoken both ask here, so they never disagree.
     */
    fun forecastWords(state: GlucoseState, now: Long = System.currentTimeMillis()): Pair<String, Int>? {
        if (state.settings.source != DataSource.DEMO && state.isStale(now)) return null
        val point = state.shown?.points?.lastOrNull() ?: return null
        val left = kotlin.math.round((point.timeMillis - now) / 60_000.0).toInt()
        return if (left < 1) null else state.settings.unit.format(point.mgdl) to left
    }

    /** "85 in 30 min" in the forecast's colour, under the age. The dial is narrow there: the type shrinks to fit. */
    private fun forecast(canvas: Canvas, state: GlucoseState, baseline: Float, centred: Boolean, size: Float = 26f) {
        val words = forecastWords(state)?.let { (value, left) -> "$value in $left min" } ?: return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ChartRenderer.forecastTextColor(state, ChartRenderer.Palette.DARK)
            textAlign = Paint.Align.LEFT
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = 22f
        }
        if (centred) {
            paint.textSize = size; paint.textAlign = Paint.Align.CENTER
            text(canvas, words, 225f, baseline, paint, erase = false, ink = false)
            return
        }
        while (paint.textSize > 16f && LEFT + paint.measureText(words) > 218f) paint.textSize -= 1f
        text(canvas, words, LEFT, baseline, paint, erase = false)
    }

    /** Digits in a 300 by 192 box. The face scales that box into the left of the middle band. */
    private fun digits(
        context: Context, canvas: Canvas, width: Float, height: Float, state: GlucoseState,
        number: String, arrow: String, stale: Boolean, erase: Boolean,
    ) {
        val latest = state.latest ?: return
        val color = if (stale) 0xFF858989.toInt()
            else ChartRenderer.glanceColorFor(latest.mgdl.toDouble(), state, latest.trend)
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textAlign = Paint.Align.LEFT
            typeface = roundedDigits(context)
            textSize = 128f
        }
        val squash = 0.62f
        val gap = 4f
        // The rounded face has no arrow glyphs, so the trend mark stays in the system font.
        val arrowPaint = Paint(valuePaint).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        var size = valuePaint.textSize
        var valueWidth = valuePaint.measureText(number)
        var rawArrow = 0f
        var arrowVisual = 0f
        fun measureArrow() {
            if (arrow.isEmpty()) {
                rawArrow = 0f
                arrowVisual = 0f
            } else {
                arrowPaint.textSize = size * 0.72f
                rawArrow = arrowPaint.measureText(arrow)
                arrowVisual = rawArrow * squash
            }
        }
        measureArrow()
        while (size > 64f && valueWidth + (if (arrow.isEmpty()) 0f else gap + arrowVisual) > width - 8f) {
            size -= 4f
            valuePaint.textSize = size
            valueWidth = valuePaint.measureText(number)
            measureArrow()
        }
        val left = 0f
        val baseline = height * 0.62f
        text(canvas, number, left, baseline, valuePaint, erase)
        if (arrow.isNotEmpty()) {
            val center = left + valueWidth + gap + arrowVisual / 2f
            val arrowBaseline = baseline - (size - arrowPaint.textSize) * 0.22f
            canvas.save()
            canvas.scale(squash, 1f, center, arrowBaseline)
            text(canvas, arrow, center - rawArrow / 2f, arrowBaseline, arrowPaint, erase, ink = false)
            canvas.restore()
        }
    }

    /** Baloo 2 ExtraBold, the open rounded face used for the reading. */
    private fun roundedDigits(context: Context): Typeface =
        rounded ?: Typeface.create(context.resources.getFont(R.font.baloo2), 800, false).also { rounded = it }

    @Volatile private var rounded: Typeface? = null
}
