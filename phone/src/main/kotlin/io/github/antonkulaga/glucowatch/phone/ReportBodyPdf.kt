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
    private val pixels = if (report.days.size > 14) 220 else 480
    private val hearts by lazy { body.heart.groupBy { day(it.timeMillis) } }
    private val meals by lazy { body.meals.sortedBy { it.timeMillis }.groupBy { day(it.timeMillis) } }
    private val glucose by lazy { report.readings.groupBy { day(it.timeMillis) } }
    private fun day(t: Long) = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
    private fun paint(color: Int = Color.BLACK, size: Float = 8f, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        this.color = color; textSize = size; typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }
    private fun text(c: Canvas, x: Float, y: Float, s: String, size: Float = 8f, bold: Boolean = false, color: Int = Color.BLACK) = c.drawText(s, x, y, paint(color, size, bold))
    private fun amount(v: Double) = String.format(Locale.US, if (v % 1 == 0.0) "%.0f" else "%.1f", v)

    fun of(date: LocalDate): List<(Canvas) -> Unit> {
        val heart = hearts[date].orEmpty(); val food = meals[date].orEmpty()
        if (heart.isEmpty() && food.isEmpty()) return emptyList()
        val first = food.take(3); val rest = food.drop(3).chunked(6)
        return listOf<(Canvas) -> Unit>({ c -> curves(c, date, heart, food); cards(c, 408f, first) }) + rest.map { chunk -> { c: Canvas -> cards(c, 120f, chunk) } }
    }

    /** A watch measures every minute or every ten: a gap is a wait over twice the day's usual one, and is left open. */
    private fun spacing(heart: List<HeartSample>): Long = heart.zipWithNext { a, b -> b.timeMillis - a.timeMillis }.sorted().let { if (it.isEmpty()) 60_000L else it[it.size / 2] } * 2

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
        panel(125f, 100f, "Glucose", "mg/dL. Grey lines: meals logged on this phone, numbered as below", 40.0, 300.0, listOf(70, 180, 300), Color.BLACK,
            glucose[date].orEmpty().map { it.timeMillis to it.mgdl.toDouble() }, 900_000L, "No sensor readings on this day.")
        food.forEachIndexed { i, m -> text(c, x(m.timeMillis) + 2, 132f, "${i + 1}", 7f, true) }
        val values = heart.map { it.bpm }
        val note = if (values.isEmpty()) "" else "beats per minute, averaged by the minute. Lowest ${values.min()}, average ${Math.round(values.average())}, highest ${values.max()}; measured in ${values.size} of ${(until - from) / 60_000} minutes"
        val top = maxOf(160, ((values.maxOrNull() ?: 0) + 19) / 20 * 20)
        panel(270f, 90f, "Heart rate", note, 40.0, top.toDouble(), listOf(40, 80, 120, top).distinct(), ReportStyle.HEART, heart.map { it.timeMillis to it.bpm.toDouble() }, spacing(heart), "No heart rate stored for this day.")
    }

    private fun cards(c: Canvas, top: Float, food: List<ReportMealDetail>) {
        food.forEachIndexed { row, meal ->
            val y = top + row * 104f; val number = meals.getValue(day(meal.timeMillis)).indexOf(meal) + 1
            c.drawLine(22f, y, 590f, y, paint(ReportStyle.GRID))
            val box = RectF(22f, y + 8, 134f, y + 96)
            val picture = meal.photos.firstOrNull()?.let(::load)
            if (picture == null) text(c, 50f, y + 54, "No photo", 8f, color = ReportStyle.GREY) else {
                val scale = minOf(box.width() / picture.width, box.height() / picture.height); val w = picture.width * scale; val h = picture.height * scale
                c.drawBitmap(picture, null, RectF(box.centerX() - w / 2, box.centerY() - h / 2, box.centerX() + w / 2, box.centerY() + h / 2), paint())
            }
            fun fit(s: String, size: Float, bold: Boolean = false): String { val p = paint(size = size, bold = bold); return if (p.measureText(s) <= 440f) s else s.take(p.breakText(s, true, 430f, null)).trimEnd() + "…" }
            var at = y + 20
            text(c, 146f, at, fit("$number. ${clock.format(Instant.ofEpochMilli(meal.timeMillis))}  ${meal.name.ifEmpty { "Meal" }}", 10.5f, true), 10.5f, true); at += 17
            text(c, 146f, at, if (meal.carbs > 0) "Carbohydrates ${amount(meal.carbs)} g: ${meal.origin.words}" else "No carbohydrates entered", 9.5f); at += 14
            val parts = listOfNotNull(meal.fat?.let { "fat ${amount(it)} g" }, meal.protein?.let { "protein ${amount(it)} g" }, meal.kcal?.let { "energy ${amount(it)} kcal" }, meal.mass?.let { "weight ${amount(it)} g" })
            if (parts.isNotEmpty()) { text(c, 146f, at, parts.joinToString(", ").replaceFirstChar { it.uppercase() }, 8.5f); at += 13 }
            if (meal.estimate.isNotEmpty()) { text(c, 146f, at, fit("Models said: ${meal.estimate}", 7.5f), 7.5f, color = ReportStyle.GREY); at += 12 }
            if (meal.note.isNotEmpty()) { text(c, 146f, at, fit("Note: ${meal.note}", 8f), 8f); at += 12 }
            if (meal.photos.size > 1) text(c, 146f, at, "${meal.photos.size} photos on the phone, the first is shown", 7f, color = ReportStyle.GREY)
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
}
