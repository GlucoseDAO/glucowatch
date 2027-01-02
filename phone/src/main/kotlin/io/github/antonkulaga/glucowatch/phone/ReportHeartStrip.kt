package io.github.antonkulaga.glucowatch.phone

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import glucowatch.core.HeartSample

/** Heart rate as a narrow strip under the glucose of the same hours: drawn alike, a tenth of its height. */
internal object ReportHeartStrip {
    fun draw(c: Canvas, heart: List<HeartSample>, from: Long, until: Long, box: RectF, words: Boolean) {
        fun paint(color: Int, size: Float = 6f, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; textSize = size; typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL) }
        val low = 40; val high = maxOf(140, ((heart.maxOfOrNull { it.bpm } ?: 0) + 19) / 20 * 20)
        fun x(t: Long) = box.left + box.width() * ((t - from).toDouble() / (until - from)).toFloat()
        fun y(v: Int) = box.bottom - ((v - low).toFloat() / (high - low)).coerceIn(0f, 1f) * box.height()
        c.drawText("Heart rate", 22f, if (words) box.top - 5 else box.top - 3, paint(ReportStyle.HEART, if (words) 10f else 7f, true))
        listOf(low, 100, high).forEach { v -> c.drawLine(box.left, y(v), box.right, y(v), paint(ReportStyle.GRID).apply { strokeWidth = .5f }) }
        listOf(low, high).forEach { v -> c.drawText("$v", box.right + 3, y(v) + 2, paint(ReportStyle.GREY)) }
        // A watch measures every minute or every ten: a gap is a wait over twice the day's usual one, and is left open.
        val gap = heart.zipWithNext { a, b -> b.timeMillis - a.timeMillis }.sorted().let { if (it.isEmpty()) 60_000L else it[it.size / 2] } * 2
        val path = Path(); var previous: Long? = null
        heart.forEachIndexed { i, h ->
            val apart = previous == null || h.timeMillis - previous!! > gap; if (apart) path.moveTo(x(h.timeMillis), y(h.bpm)) else path.lineTo(x(h.timeMillis), y(h.bpm)); previous = h.timeMillis
            // A reading with none beside it has no line: a dot, or it would not be seen at all.
            if (apart && (i == heart.lastIndex || heart[i + 1].timeMillis - h.timeMillis > gap)) c.drawCircle(x(h.timeMillis), y(h.bpm), .8f, paint(ReportStyle.HEART))
        }
        c.drawPath(path, paint(ReportStyle.HEART).apply { style = Paint.Style.STROKE; strokeWidth = .8f })
        if (heart.isEmpty()) c.drawText("No heart rate stored for this day.", box.left + 8, box.centerY() + 3, paint(ReportStyle.GREY, 7f))
        else { val v = heart.map { it.bpm }; c.drawText("beats per minute: lowest ${v.min()}, average ${Math.round(v.average())}, highest ${v.max()}; measured in ${v.size} of ${(until - from) / 60_000} minutes",
            if (words) 100f else 62f, if (words) box.top - 5 else box.top - 3, paint(Color.BLACK, if (words) 7f else 6f)) }
    }
}
