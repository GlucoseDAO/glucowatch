package io.github.antonkulaga.glucowatch.complications

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import glucowatch.core.GlucoseReading
import io.github.antonkulaga.glucowatch.chart.ChartRenderer
import io.github.antonkulaga.glucowatch.data.GlucoseState
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The Iris clock's picture (D40): glucose around the rim instead of across the face. Thirty-five five-minute places
 * go round the dial clockwise from the lower left: twenty-four past readings, the latest at three o'clock with a
 * white ring, six for the forecast, and five left empty at the bottom for the battery. Each place holds one spike
 * from the rim inward; the higher the glucose, the further in its tip, on one scale that never changes, so the
 * shape is comparable from one look to the next. A fine line joins neighbouring tips; a place with no reading has a
 * small cross and no spike, and the line stops there.
 *
 * The whole 450 px image is the app's: the ring, and in the middle the reading, its change, its age and the forecast
 * words. It is opaque black behind them, because the face lays it over the layers the other clocks use.
 */
internal object IrisFace {
    private const val PAST = 24
    private const val AHEAD = 6
    private const val PLACES = 35
    private const val STEP_MS = 5 * 60_000L
    private const val RIM = 218f
    private const val FORECAST = 0xFFAC90E0.toInt()

    /** Where a tip sits: 40 mg/dL by the rim, steeply inward up to 240, gently beyond, never past 400. */
    fun radius(mgdl: Double): Float =
        (197 - (mgdl.coerceIn(40.0, 240.0) - 40) * .31 - (mgdl.coerceAtMost(400.0) - 240).coerceAtLeast(0.0) * .042).toFloat()

    private fun angle(place: Float) = Math.toRadians(180.0 + (place + 2.5) * 360.0 / PLACES)
    private fun x(place: Float, r: Float) = (225 + r * sin(angle(place))).toFloat()
    private fun y(place: Float, r: Float) = (225 - r * cos(angle(place))).toFloat()

    /** The reading nearest each five-minute place before the latest one, and null where there is none within half a step. */
    fun places(readings: List<GlucoseReading>): Array<GlucoseReading?> {
        val result = arrayOfNulls<GlucoseReading>(PAST + 1)
        val latest = readings.lastOrNull() ?: return result
        for (reading in readings) {
            val back = ((latest.timeMillis - reading.timeMillis).toDouble() / STEP_MS).roundToInt()
            if (back in 0..PAST && kotlin.math.abs(latest.timeMillis - back * STEP_MS - reading.timeMillis) <= STEP_MS / 2) result[PAST - back] = reading
        }
        return result
    }

    fun render(context: Context, state: GlucoseState): Bitmap {
        val bitmap = Bitmap.createBitmap(450, 450, Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        c.drawColor(0xFF000000.toInt())
        track(c, state)
        val latest = state.latest
        if (latest != null) {
            val past = places(state.readings)
            // The forecast's places: its point nearest each five minutes after the latest reading.
            val ahead = (1..AHEAD).map { step ->
                state.prediction?.points?.minByOrNull { kotlin.math.abs(it.timeMillis - latest.timeMillis - step * STEP_MS) }
                    ?.takeIf { kotlin.math.abs(it.timeMillis - latest.timeMillis - step * STEP_MS) <= STEP_MS / 2 }?.mgdl
            }
            val stale = state.settings.source != io.github.antonkulaga.glucowatch.data.DataSource.DEMO && state.isStale()
            val values = past.map { it?.mgdl?.toDouble() } + ahead
            fun colour(place: Int): Int = when {
                place > PAST -> FORECAST
                place == PAST -> if (stale) 0xFF858989.toInt() else ChartRenderer.glanceColorFor(latest.mgdl.toDouble(), state, latest.trend)
                else -> ChartRenderer.colorFor(values[place]!!, state)
            }
            spikes(c, values, ::colour)
        }
        FaceText.drawCompact(context, c, state)
        return bitmap
    }

    /** The dark band the spikes stand in, the two lines of the target range, and a tick for each place. */
    private fun track(c: Canvas, state: GlucoseState) {
        val from = Math.toDegrees(angle(-.45f)).toFloat() - 90f
        val sweep = (30.9f) * 360f / PLACES
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
        fun arc(r: Float, colour: Int, width: Float) {
            paint.color = colour; paint.strokeWidth = width
            c.drawArc(RectF(225 - r, 225 - r, 225 + r, 225 + r), from, sweep, false, paint)
        }
        arc(176f, 0xFF101215.toInt(), 86f)
        arc(radius(state.settings.highMgdl.toDouble()), 0x60868D97, 1f)
        arc(radius(state.settings.lowMgdl.toDouble()), 0x40868D97, 1f)
        for (place in 0..PAST + AHEAD) {
            val major = place % 6 == 0
            paint.color = if (major) 0xFFD4D7DA.toInt() else 0xFF646769.toInt(); paint.strokeWidth = if (major) 2.45f else 1.55f
            c.drawLine(x(place.toFloat(), if (major) 126f else 129f), y(place.toFloat(), if (major) 126f else 129f), x(place.toFloat(), 132f), y(place.toFloat(), 132f), paint)
        }
    }

    private fun spikes(c: Canvas, values: List<Double?>, colour: (Int) -> Int) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        values.forEachIndexed { place, value ->
            val p = place.toFloat()
            if (value == null) {
                // No reading here: a small cross by the rim, and no spike.
                if (place <= PAST) {
                    line.color = 0xFFBBC3CA.toInt(); line.strokeWidth = 1.9f
                    val cx = x(p, 201f); val cy = y(p, 201f)
                    c.drawLine(cx - 3.1f, cy - 3.1f, cx + 3.1f, cy + 3.1f, line); c.drawLine(cx - 3.1f, cy + 3.1f, cx + 3.1f, cy - 3.1f, line)
                }
                return@forEachIndexed
            }
            val tipX = x(p, radius(value)); val tipY = y(p, radius(value))
            val base = colour(place)
            fill.shader = LinearGradient(x(p, RIM), y(p, RIM), tipX, tipY,
                intArrayOf(base and 0x00FFFFFF or (0xB5 shl 24), base, base), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
            c.drawPath(Path().apply {
                moveTo(x(p - .36f, RIM), y(p - .36f, RIM))
                quadTo(x(p, 219.6f), y(p, 219.6f), x(p + .36f, RIM), y(p + .36f, RIM))
                lineTo(tipX, tipY); close()
            }, fill)
        }
        fill.shader = null
        // The fine line from tip to tip, only between neighbours.
        for (place in 1 until values.size) {
            val a = values[place - 1] ?: continue; val b = values[place] ?: continue
            line.color = if (place > PAST) 0xB4C4A4FF.toInt() else 0x99F1F8FF.toInt(); line.strokeWidth = 2.1f
            c.drawLine(x(place - 1f, radius(a)), y(place - 1f, radius(a)), x(place.toFloat(), radius(b)), y(place.toFloat(), radius(b)), line)
        }
        values.forEachIndexed { place, value ->
            value ?: return@forEachIndexed
            val cx = x(place.toFloat(), radius(value)); val cy = y(place.toFloat(), radius(value))
            fun dot(r: Float, colour: Int) { fill.color = colour; c.drawCircle(cx, cy, r, fill) }
            if (place == PAST) { dot(10.5f, 0xFF000000.toInt()); dot(8.5f, 0xFFFFFFFF.toInt()); dot(6f, 0xFF000000.toInt()); dot(3.8f, colour(place)) }
            else { dot(4.7f, 0xFF090A0D.toInt()); dot(3.55f, colour(place)) }
        }
    }
}
