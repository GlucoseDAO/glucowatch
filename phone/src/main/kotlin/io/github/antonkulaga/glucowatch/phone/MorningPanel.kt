package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import glucowatch.core.GlucosePalette
import glucowatch.core.GlucoseReading
import glucowatch.core.GlucoseUnit
import glucowatch.core.hrv.*
import glucowatch.core.store.ImportedTrack
import glucowatch.core.store.TrackRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What the morning card shows: last night's HRV (Health Connect's, the watch's beat intervals', or a Samsung Health
 * export's, each source on its own), or else the
 * night's resting heart rate (Health Connect's, or from heart rate). Null when there is none: then no card at all.
 */
internal data class Morning(
    val morning: LocalDate,
    val source: NightSource,
    val value: Double,
    val usual: Usual?,
    /** The metric's nights, oldest first, last night last. */
    val nights: List<Pair<LocalDate, Double>>,
    val night: NightHrv?,
    /** The chart's hours: those of last night that have data, rounded out to the hour. */
    val from: Long,
    val until: Long,
    val glucose: List<GlucoseReading>,
    val yesterday: List<String>,
    val factual: String?,
) {
    val hrv get() = source.hrv
    val unit get() = if (hrv) "ms" else "bpm"
    val position get() = usual?.position(value)
}

internal object MorningData {
    const val NIGHTS = 15
    val clock = NightClock()

    /** Reads the store; call it off the main thread. Null in demo mode: the card never mixes real nights with invented glucose. */
    suspend fun load(context: Context, state: PhoneState, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Morning? {
        val settings = state.settings
        if (settings.demo) return null
        val last = clock.lastMorning(now, zone)
        val first = last.minusDays((NIGHTS - 1).toLong())
        val from = clock.from(first, zone); val until = clock.until(last, zone)
        val nightFrom = clock.from(last, zone)
        // Yesterday is the calendar day before last night's morning.
        val dayFrom = last.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val dayUntil = last.atStartOfDay(zone).toInstant().toEpochMilli()
        // Health Connect's own HRV and resting heart rate, where the person allowed them (D43), into the store first.
        NightHealthSource(context).sync(now)
        val tracks = PhoneTracks(context)
        val source = tracks.source(settings, minOf(from, dayFrom), until)
        // Movement: the steps kept (an import's) and Health Connect's own, which the phone reads but does not keep.
        val stepRows = source.read("steps", minOf(from, dayFrom), until).rows
        val healthSteps = runCatching { StepsSource(context).bins(minOf(from, dayFrom), until) }.getOrNull()
            ?: runCatching { StepsSource(context).bins(dayFrom, dayUntil) }.getOrNull().orEmpty()
        val movements = stepRows.filter { (it.value ?: 0.0) > 0 }.map { Movement(it.time, maxOf(it.end ?: it.time, it.time + 60_000L)) } +
            healthSteps.map { Movement(it.startMillis, it.startMillis + glucowatch.core.MyViewSeries.BIN_MS) }
        val mornings = (NIGHTS - 1 downTo 0).map { last.minusDays(it.toLong()) }
        // Recorded sleep, where there is some: HRV and resting heart rate of such a night come only from inside it.
        val sleeps = source.read("sleep_stage", from, until).rows.mapNotNull { r -> r.end?.takeIf { it > r.time }?.let { r.time to it } }
        val nightSpans = mornings.map { clock.from(it, zone) to clock.until(it, zone) }
        // Each source is a candidate of its own (D43): nights and the usual band never mix two of them.
        val hrv = NightPick.ordered(
            tracks.sourcesOf(settings, "hrv_rmssd").mapNotNull { src -> BodySources.hrv(src)?.let { kind -> kind to {
                val ready = source.read("hrv_rmssd", from, until, source = src).rows.mapNotNull { r -> r.value?.let { if (src == BodySources.SAMSUNG) RmssdAt.samsung(r.time, it) else RmssdAt(r.time, it) } }
                    .let { Asleep.keep(it, RmssdAt::timeMillis, sleeps, nightSpans) }
                ReadyNights.nights(ready, last, NIGHTS, zone, clock, movements) } } } +
            tracks.sourcesOf(settings, "beat_interval").mapNotNull { src -> BodySources.beats(src)?.let { kind -> kind to {
                val beats = source.read("beat_interval", from, until, source = src).rows.mapNotNull { r -> r.value?.let { Beat(r.time, it) } }
                    .let { Asleep.keep(it, Beat::timeMillis, sleeps, nightSpans) }
                NightHrvs.nights(beats, last, NIGHTS, zone, clock, movements) } } })
        val resting = tracks.sourcesOf(settings, "resting_heart_rate").filter { BodySources.hrv(it) == NightSource.HEALTH_CONNECT_HRV }.map { src ->
            NightSource.HEALTH_CONNECT_RESTING to {
                val records = source.read("resting_heart_rate", minOf(from, dayFrom), until + 86_400_000L, source = src).rows
                    .mapNotNull { r -> r.value?.let { RestingAt(r.time, it) } }
                ReadyNights.resting(records, mornings, zone, clock)
            } }
        // Resting heart rate from heart rate only inside recorded sleep (a Samsung export's or a watch's sleep sessions):
        // without sleep data there is no resting heart rate, and no card (the owner, 2026-12-16: "when you will have sleep
        // data you make assumptions on sleep heart rate and if you don't have data you don't clutter the ui").
        val fromHeart = NightSource.HEART_RATE to {
            val heart = source.read("heartrate", from, until).rows.mapNotNull { r -> r.value?.let { HeartRateAt(r.time, it) } }
            mornings.mapNotNull { m ->
                val nightFrom = clock.from(m, zone); val nightUntil = clock.until(m, zone)
                val asleep = sleeps.filter { (a, b) -> b > nightFrom && a < nightUntil }
                if (asleep.isEmpty()) return@mapNotNull null
                val inside = heart.filter { h -> asleep.any { (a, b) -> h.timeMillis in a until b } }
                RestingHeart.asleep(inside, asleep.minOf { it.first }, asleep.maxOf { it.second })?.let { m to it }
            }
        }
        val metric = NightPick.pick(last, hrv, resting + fromHeart) ?: return null
        val usual = UsualBand.of(metric.nights.dropLast(1).map { it.second })

        // The chart covers the hours that have data, not the whole search window (a night may run 01:00 to 10:00).
        val heartTimes = source.read("heartrate", nightFrom, until).rows.map { it.time }
        val windowTimes = metric.night?.windows.orEmpty().map { (it.start + it.end) / 2 }
        val dataTimes = when {
            metric.source.hrv && metric.source.ready -> windowTimes + heartTimes
            metric.source.hrv -> windowTimes
            else -> heartTimes
        }.filter { it in nightFrom until until }
        val nightGlucose = state.readings.filter { it.timeMillis in nightFrom until until }
        val (spanFrom, spanUntil) = NightSpan.of(dataTimes.ifEmpty { nightGlucose.map { it.timeMillis } }, nightFrom, until, zone)

        val glucose = state.readings.filter { it.timeMillis in spanFrom until spanUntil }
        // Yesterday's time above the line is yesterday's alone; the night's highs are only for the one sentence.
        val highs = MorningDebrief.highStretches(state.readings, dayFrom, dayUntil)
        val nightHighs = MorningDebrief.highStretches(state.readings, nightFrom, spanUntil)
        val steps = healthSteps.filter { it.startMillis in dayFrom until dayUntil }.sumOf { it.count.toLong() }.takeIf { it > 0 }
            ?: stepRows.filter { it.time in dayFrom until dayUntil }.sumOf { it.value ?: 0.0 }.toLong()
        // The last meal before the night began (after midnight too, for a late sleeper).
        val mealUntil = maxOf(dayUntil, spanFrom)
        val logged = FoodLog(context).all().filter { it.isMeal && it.timeMillis in dayFrom until mealUntil }
            .map { MealSeen(it.timeMillis, it.carbs.takeIf { c -> c > 0 }, it.label.ifBlank { it.note }.ifBlank { null }) }
        val reported = state.treatments.filter { it.carbs > 0 && it.timeMillis in dayFrom until mealUntil }.map { MealSeen(it.timeMillis, it.carbs) }
        val meal = (logged + reported).maxByOrNull { it.timeMillis }
        // Yesterday's walks and workouts the phone already keeps (imported or relayed workouts); no Health Connect read.
        val activity = MorningDebrief.activity(source.read("exercise", dayFrom, dayUntil).rows
            .map { Session(it.label.orEmpty(), it.time, it.end ?: it.time) }, dayFrom, dayUntil)
        // "Lowest while high" needs a night of windows; one value a night has no lowest stretch.
        val windowed = metric.night?.takeIf { it.accepted >= HrvRules().minWindows }
        return Morning(last, metric.source, metric.value, usual, metric.nights, metric.night, spanFrom, spanUntil,
            glucose,
            MorningDebrief.lines(steps, meal, highs, settings.unit, zone, activity),
            windowed?.let { MorningDebrief.lowestWhileHigh(it, nightHighs, settings.unit, zone) })
    }

    private val DEBUG_SIGNALS = setOf("beat_interval", "heartrate", "steps", "hrv_rmssd", "resting_heart_rate", "sleep_stage")

    /**
     * Development only: a file of `signal,offset_ms,value[,end_offset_ms]` lines, offsets from the start of last
     * night on this device, kept in the store as body rows of the source "debug_synthetic". The emulator has no
     * watch; this is how the morning card can be shown on it. Signals: beat_interval, heartrate, steps, hrv_rmssd, resting_heart_rate, sleep_stage (a session, with its end).
     */
    fun debugSeed(context: Context, file: File, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()) {
        val anchor = clock.from(clock.lastMorning(now, zone), zone)
        val rows = file.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.mapNotNull { line ->
            val p = line.split(',')
            if (p.size < 3 || p[0] !in DEBUG_SIGNALS) null
            else p[0] to TrackRow(anchor + p[1].toLong(), now, p[2].toDouble(), end = p.getOrNull(3)?.let { anchor + it.toLong() })
        }
        val tracks = rows.groupBy({ it.first }, { it.second }).map { (signal, r) -> ImportedTrack(signal, r.sortedBy { it.time }) }
        PhoneTracks(context).keepBodyRows("debug_synthetic", file.name, "$anchor:${file.length()}:${file.lastModified()}", tracks)
    }
}

/** Home's morning card (mockup v2). It is gone, with no placeholder, until a night has data. */
internal class MorningPanel(context: Context, private val scope: CoroutineScope) : LinearLayout(context) {
    private var job: Job? = null
    private var key = ""
    private var loadedAt = 0L
    private val title = text(15f, Brand.MUTED)
    private val label = text(15f, Brand.MUTED)
    // The big number keeps its font padding and a gap above, so a large font setting cannot draw it over the line above.
    private val value = text(44f, Brand.TEXT).apply { typeface = Typeface.DEFAULT_BOLD; includeFontPadding = true; isFallbackLineSpacing = true; setPadding(0, dp(8), 0, 0) }
    private val position = text(17f, Brand.TEXT).apply { setPadding(dp(14), 0, 0, dp(10)) }
    private val usual = text(14f, Brand.MUTED)
    /** Where the number came from, in one short muted line (D43). */
    private val origin = text(13f, Brand.MUTED)
    private val chart = NightChartView(context)
    private val legend = text(13f, Brand.TEXT)
    private val yesterdayTitle = text(16f, Brand.TEXT).apply { typeface = Typeface.DEFAULT_BOLD; text = "Yesterday"; setPadding(0, dp(14), 0, dp(2)) }
    private val yesterday = text(15f, Brand.TEXT).apply { setLineSpacing(dp(4).toFloat(), 1f) }
    private val note = text(13f, Brand.MUTED).apply { setPadding(0, dp(10), 0, 0) }
    private val factual = text(15f, Brand.MUTED).apply { setPadding(dp(4), dp(10), dp(4), 0) }

    init {
        orientation = VERTICAL
        visibility = View.GONE
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(16))
            background = GradientDrawable().apply { setColor(Brand.SURFACE); cornerRadius = dp(18).toFloat() }
            addView(title); addView(label)
            addView(LinearLayout(context).apply { gravity = Gravity.BOTTOM; clipChildren = false; addView(value); addView(position) })
            addView(usual); addView(origin)
            addView(chart, LayoutParams(-1, dp(130)).apply { topMargin = dp(10) })
            addView(legend)
            addView(yesterdayTitle); addView(yesterday); addView(note)
            isClickable = true; isFocusable = true
            setOnClickListener { context.startActivity(Intent(context, MorningDetailActivity::class.java)) }
        }, LayoutParams(-1, -2))
        addView(factual)
        layoutParams = LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(6) }
    }

    /** The next render reads the store again (a permission just changed). */
    fun forget() { key = "" }

    /** Called with every render; reads the store again only when the night, the source or ten minutes have changed. */
    fun update(state: PhoneState) {
        val now = System.currentTimeMillis()
        val morning = MorningData.clock.lastMorning(now, ZoneId.systemDefault())
        val next = "${state.settings.configurationKey}|$morning|${state.readings.size}|${state.settings.unit}"
        if (next == key && now - loadedAt < 10 * 60_000L) return
        key = next; loadedAt = now
        job?.cancel()
        job = scope.launch {
            val result = try { withContext(Dispatchers.IO) { MorningData.load(context, state, now) } }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { android.util.Log.w("GlucoPhone", "Morning card unavailable", e); null }
            show(result, state.settings.unit)
        }
    }

    private fun show(m: Morning?, unit: GlucoseUnit) {
        if (m == null) { visibility = View.GONE; return }
        visibility = View.VISIBLE
        val now = System.currentTimeMillis()
        val hour = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).hour
        val day = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()).format(m.morning)
        title.text = (if (hour < 12 && m.morning == LocalDate.now()) "Good morning · " else "Last night · ") + day
        label.text = if (m.hrv) "Last night's HRV" else "Resting heart rate last night"
        value.text = "${Math.round(m.value)} ${m.unit}"
        position.text = m.position?.let(MorningDebrief::positionWords).orEmpty()
        position.visibility = if (m.position == null) View.GONE else View.VISIBLE
        // Nothing is said about "usual" until seven earlier nights make one.
        usual.text = m.usual?.let { MorningDebrief.usualLine(it, m.unit) }.orEmpty()
        usual.visibility = if (m.usual == null) View.GONE else View.VISIBLE
        origin.text = m.source.label
        val showChart = m.hrv || m.glucose.size >= 2
        chart.visibility = if (showChart) View.VISIBLE else View.GONE
        legend.visibility = chart.visibility
        chart.set(m.from, m.until, m.glucose, m.night?.windows.orEmpty())
        legend.text = SpannableStringBuilder().apply {
            if (m.hrv) append("●  HRV      ")
            if (m.glucose.isNotEmpty()) {
                // The line takes the colour of where glucose sits, so the legend names it without a colour of its own.
                val start = length; append("— glucose overnight, coloured by range")
                setSpan(ForegroundColorSpan(Brand.MUTED), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        yesterday.text = m.yesterday.joinToString("\n") { "·  $it" }
        yesterday.visibility = if (m.yesterday.isEmpty()) View.GONE else View.VISIBLE
        yesterdayTitle.visibility = yesterday.visibility
        note.text = if (m.hrv) "" else "HRV shows here once Health Connect or your watch gives the phone a night of HRV."
        note.visibility = if (m.hrv) View.GONE else View.VISIBLE
        factual.text = m.factual.orEmpty()
        factual.visibility = if (m.factual == null) View.GONE else View.VISIBLE
        contentDescription = "${title.text}. ${label.text} ${value.text}, ${position.text}. ${usual.text}. ${origin.text}"
    }

    private fun text(size: Float, color: Int) = TextView(context).apply { textSize = size; setTextColor(color) }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
}

/** The night: glucose as a line coloured by where it sits, HRV windows as white dots, each on its own scale. */
internal class NightChartView(context: Context) : View(context) {
    private var from = 0L
    private var until = 1L
    private var readings: List<GlucoseReading> = emptyList()
    private var windows: List<HrvWindow> = emptyList()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2.5f); strokeCap = Paint.Cap.ROUND }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Brand.TEXT }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Brand.MUTED; textSize = dp(12f) }

    fun set(from: Long, until: Long, readings: List<GlucoseReading>, windows: List<HrvWindow>) {
        this.from = from; this.until = until; this.readings = readings.sortedBy { it.timeMillis }; this.windows = windows
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val left = dp(6f); val right = width - dp(6f); val top = dp(8f); val bottom = height - dp(22f)
        fun x(t: Long) = left + (right - left) * (t - from).toFloat() / (until - from).coerceAtLeast(1)
        if (readings.size >= 2) {
            val lo = minOf(readings.minOf { it.mgdl }, 70); val hi = maxOf(readings.maxOf { it.mgdl }, 200)
            fun y(mgdl: Int) = bottom - (bottom - top) * (mgdl - lo).toFloat() / (hi - lo)
            readings.zipWithNext().forEach { (a, b) ->
                if (b.timeMillis - a.timeMillis > 15 * 60_000L) return@forEach
                line.color = Brand.glucoseColor((a.mgdl + b.mgdl) / 2)
                canvas.drawLine(x(a.timeMillis), y(a.mgdl), x(b.timeMillis), y(b.mgdl), line)
            }
        }
        val calm = windows.filter { it.accepted }
        if (calm.isNotEmpty()) {
            val hi = calm.maxOf { it.rmssd!! } * 1.15; val lo = calm.minOf { it.rmssd!! } * 0.7
            calm.forEach { w ->
                val y = bottom - (bottom - top) * ((w.rmssd!! - lo) / (hi - lo).coerceAtLeast(1.0)).toFloat()
                canvas.drawCircle(x((w.start + w.end) / 2), y, dp(4.5f), dot)
            }
        }
        val zone = ZoneId.systemDefault()
        label.textAlign = Paint.Align.LEFT
        canvas.drawText(MorningDebrief.clock(from, zone), left, height - dp(4f), label)
        label.textAlign = Paint.Align.RIGHT
        canvas.drawText(MorningDebrief.clock(until, zone), right, height - dp(4f), label)
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density
}

/** Nights as bars against the usual band: below-usual nights in grey, the rest in white. */
internal class NightBarsView(context: Context) : View(context) {
    private var nights: List<Pair<LocalDate, Double>> = emptyList()
    private var usual: Usual? = null
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val band = Paint().apply { color = GlucosePalette.withAlpha(Brand.MUTED, 56) }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Brand.MUTED; textSize = dp(12f) }

    fun set(nights: List<Pair<LocalDate, Double>>, usual: Usual?) { this.nights = nights; this.usual = usual; invalidate() }

    override fun onDraw(canvas: Canvas) {
        if (nights.isEmpty()) return
        val left = dp(4f); val right = width - dp(4f); val top = dp(22f); val bottom = height - dp(22f)
        val hi = maxOf(nights.maxOf { it.second }, usual?.high?.toDouble() ?: 0.0) * 1.1
        val lo = minOf(nights.minOf { it.second }, usual?.low?.toDouble() ?: Double.MAX_VALUE) * 0.6
        fun y(v: Double) = bottom - (bottom - top) * ((v - lo) / (hi - lo).coerceAtLeast(1.0)).toFloat()
        usual?.let { u ->
            canvas.drawRect(left, y(u.high.toDouble()), right, y(u.low.toDouble()), band)
            label.textAlign = Paint.Align.RIGHT
            canvas.drawText("your usual", right, y(u.high.toDouble()) - dp(5f), label)
        }
        val slot = (right - left) / nights.size
        nights.forEachIndexed { i, (_, v) ->
            bar.color = if (usual?.position(v) == Position.BELOW) Brand.MUTED else Brand.TEXT
            val x0 = left + i * slot + slot * 0.18f
            canvas.drawRect(x0, y(v), x0 + slot * 0.64f, bottom, bar)
        }
        val format = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
        label.textAlign = Paint.Align.LEFT
        canvas.drawText(format.format(nights.first().first), left, height - dp(4f), label)
        label.textAlign = Paint.Align.RIGHT
        canvas.drawText(format.format(nights.last().first), right, height - dp(4f), label)
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density
}
