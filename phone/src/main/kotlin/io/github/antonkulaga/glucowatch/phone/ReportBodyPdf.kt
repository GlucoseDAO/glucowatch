package io.github.antonkulaga.glucowatch.phone

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import glucowatch.core.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** After a day's page: its heart rate under its glucose, on one clock, then each meal logged on this phone with its photo. */
internal class ReportBodyPdf(private val report: GlucoseReport, private val body: ReportBody, private val zone: ZoneId) {
    private val left = 60f; private val right = 560f
    private val clock = DateTimeFormatter.ofPattern("HH:mm").withZone(zone)
    // PdfDocument keeps every picture until the file is written: a long report prints them smaller.
    private val pixels = if (report.days.size > 14) 160 else 300
    private val hearts by lazy { body.heart.groupBy { day(it.timeMillis) } }
    private val meals by lazy { body.meals.sortedBy { it.timeMillis }.groupBy { day(it.timeMillis) } }
    private val glucose by lazy { report.readings.groupBy { day(it.timeMillis) } }
    private fun day(t: Long) = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
    private fun paint(color: Int = Color.BLACK, size: Float = 8f, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        this.color = color; textSize = size; typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }
    private fun text(c: Canvas, x: Float, y: Float, s: String, size: Float = 8f, bold: Boolean = false, color: Int = Color.BLACK) = c.drawText(s, x, y, paint(color, size, bold))
    private fun amount(v: Double) = String.format(Locale.US, if (v % 1 == 0.0) "%.0f" else "%.1f", v)

    fun heart(date: LocalDate): List<HeartSample> = hearts[date].orEmpty()
    fun of(date: LocalDate): List<(Canvas) -> Unit> {
        val heart = hearts[date].orEmpty(); val food = meals[date].orEmpty()
        if (heart.isEmpty() && food.isEmpty()) return emptyList()
        val first = food.take(FIRST); val rest = food.drop(FIRST).chunked(NEXT)
        return listOf<(Canvas) -> Unit>({ c -> curves(c, date, heart, food); cards(c, 322f, first) }) + rest.map { chunk -> { c: Canvas -> cards(c, 120f, chunk) } }
    }

    private fun curves(c: Canvas, date: LocalDate, heart: List<HeartSample>, food: List<ReportMealDetail>) {
        val from = date.atStartOfDay(zone).toInstant().toEpochMilli(); val until = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        fun x(t: Long) = left + (right - left) * ((t - from).toDouble() / (until - from)).toFloat()
        fun panel(top: Float, height: Float, name: String, note: String, low: Double, high: Double, ticks: List<Int>, color: Int, points: List<Pair<Long, Double>>, gap: Long, empty: String) {
            fun y(v: Double) = top + height - ((v - low) / (high - low)).coerceIn(0.0, 1.0).toFloat() * height
            text(c, 22f, top - 10, name, 10f, true, color); text(c, 100f, top - 10, note, 7f)
            ticks.forEach { v -> c.drawLine(left, y(v.toDouble()), right, y(v.toDouble()), paint(ReportStyle.GRID).apply { strokeWidth = .5f }); text(c, right + 4, y(v.toDouble()) + 2, "$v", 6.5f, color = ReportStyle.GREY) }
            food.forEach { m -> c.drawLine(x(m.timeMillis), top, x(m.timeMillis), top + height, paint(ReportStyle.GREY).apply { strokeWidth = .7f }) }
            val path = Path(); var previous: Long? = null
            points.forEach { (t, v) -> if (previous == null || t - previous!! > gap) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v)); previous = t }
            // A reading with none beside it has no line: a dot, or it would not be seen at all.
            points.forEachIndexed { i, (t, v) -> if ((i == 0 || t - points[i - 1].first > gap) && (i == points.lastIndex || points[i + 1].first - t > gap)) c.drawCircle(x(t), y(v), .9f, paint(color)) }
            c.drawPath(path, paint(color).apply { style = Paint.Style.STROKE; strokeWidth = .9f })
            if (points.isEmpty()) text(c, left + 8, top + height / 2, empty, color = ReportStyle.GREY)
            (0..24 step 3).forEach { h -> val t = from + (until - from) * h / 24; text(c, x(t) - 7, top + height + 11, if (h == 24) "24:00" else clock.format(Instant.ofEpochMilli(t)), 6.5f) }
        }
        // The sensor's whole scale, as on the day's first page: a day over 300 was cut flat (Livia, 2027-01-02).
        panel(125f, 100f, "Glucose", "mg/dL. Grey lines: meals logged on this phone, numbered as below", 40.0, 400.0, listOf(70, 180, 300, 400), Color.BLACK,
            glucose[date].orEmpty().map { it.timeMillis to it.mgdl.toDouble() }, 900_000L, "No sensor readings on this day.")
        // Meals some minutes apart: each number below the one before, or they lie on each other.
        var before = -99f; var step = 0
        food.forEachIndexed { i, m -> val at = x(m.timeMillis); step = if (at - before < 12f) step + 1 else 0; before = at; text(c, at + 2, 132f + step % 6 * 8, "${i + 1}", 7f, true) }
        ReportHeartStrip.draw(c, heart, from, until, RectF(left, 262f, right, 290f), true)
        food.forEach { m -> c.drawLine(x(m.timeMillis), 262f, x(m.timeMillis), 290f, paint(ReportStyle.GREY).apply { strokeWidth = .7f }) }
    }

    /** Two meals beside each other, read from left to right, each with a small photo. */
    private fun cards(c: Canvas, top: Float, food: List<ReportMealDetail>) {
        food.forEachIndexed { place, meal ->
            val x = if (place % 2 == 0) 22f else 312f; val y = top + place / 2 * ROW; val number = meals.getValue(day(meal.timeMillis)).indexOf(meal) + 1
            c.drawLine(x, y, x + CARD, y, paint(ReportStyle.GRID))
            val box = RectF(x, y + 6, x + 56f, y + 50)
            val picture = meal.photos.firstOrNull()?.let(::load)
            if (picture == null) text(c, x + 12, y + 30, "No photo", 7f, color = ReportStyle.GREY) else {
                val scale = minOf(box.width() / picture.width, box.height() / picture.height); val w = picture.width * scale; val h = picture.height * scale
                c.drawBitmap(picture, null, RectF(box.centerX() - w / 2, box.centerY() - h / 2, box.centerX() + w / 2, box.centerY() + h / 2), paint())
            }
            val from = x + 64; val wide = CARD - 64
            /** [s] in at most [most] lines, the last one cut with an ellipsis. */
            fun lines(s: String, size: Float, bold: Boolean, most: Int): List<String> { val p = paint(size = size, bold = bold); val out = ArrayList<String>(); var left = s
                while (left.isNotEmpty() && out.size < most) { val n = p.breakText(left, true, wide, null)
                    if (n >= left.length) { out += left; left = "" } else if (out.size == most - 1) { out += left.take(p.breakText(left, true, wide - p.measureText("…"), null)).trimEnd() + "…"; left = "" }
                    else { val cut = left.lastIndexOf(' ', n).takeIf { it > 0 } ?: n; out += left.take(cut); left = left.drop(cut).trimStart() } }
                return out }
            var at = y + 14
            fun say(s: String, size: Float, bold: Boolean = false, color: Int = Color.BLACK, most: Int = 1) = lines(s, size, bold, most).forEach { text(c, from, at, it, size, bold, color); at += size + 2.2f }
            say("$number. ${clock.format(Instant.ofEpochMilli(meal.timeMillis))}  ${meal.name.ifEmpty { "Meal" }}", 8.5f, true, most = 2)
            say(if (meal.carbs > 0) "Carbohydrates ${amount(meal.carbs)} g: ${meal.origin.words}" else "No carbohydrates entered", 7.5f)
            val parts = listOfNotNull(meal.fat?.let { "fat ${amount(it)} g" }, meal.protein?.let { "protein ${amount(it)} g" }, meal.kcal?.let { "energy ${amount(it)} kcal" }, meal.mass?.let { "weight ${amount(it)} g" })
            if (parts.isNotEmpty()) say(parts.joinToString(", ").replaceFirstChar { it.uppercase() }, 7f)
            if (meal.estimate.isNotEmpty()) say("Models said: ${meal.estimate}", 6.5f, color = ReportStyle.GREY)
            if (meal.note.isNotEmpty()) say("Note: ${meal.note}", 7f)
            if (meal.photos.size > 1) say("${meal.photos.size} photos on the phone, the first is shown", 6.5f, color = ReportStyle.GREY)
        }
    }

    private fun load(file: java.io.File): Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(file.path, size)
        val longest = maxOf(size.outWidth, size.outHeight); if (longest <= 0) return null
        var sample = 1; while (longest / (sample * 2) >= pixels) sample *= 2
        val full = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = pixels.toFloat() / maxOf(full.width, full.height)
        return if (scale >= 1f) full else Bitmap.createScaledBitmap(full, (full.width * scale).toInt().coerceAtLeast(1), (full.height * scale).toInt().coerceAtLeast(1), true)
    }

    private companion object { const val CARD = 278f; const val ROW = 78f; const val FIRST = 10; const val NEXT = 16 }
}
