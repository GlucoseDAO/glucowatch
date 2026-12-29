package io.github.antonkulaga.glucowatch.phone

import android.app.Activity
import android.app.Dialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import glucowatch.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What a report is to be made of, as chosen on [ReportScreen]. */
internal data class ReportChoice(val dates: ExportDates, val content: ExportContent, val pdf: Boolean, val csv: Boolean,
    val activities: Boolean, val download: Boolean, val refreshAll: Boolean)

/** The parts the report screens share: a black full screen with a title, a body that scrolls and one place at the foot for buttons. */
internal open class ReportPage(protected val activity: Activity, title: String) {
    val dialog = Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar)
    protected val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(16)) }
    protected val foot = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(14)) }
    val heading = text(title, 27f, Brand.TEXT, bold = true).apply { setPadding(0, dp(6), 0, dp(14)); if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }

    init {
        body.addView(heading)
        dialog.setContentView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Brand.BACKGROUND); fitsSystemWindows = true
            addView(ScrollView(activity).apply { addView(body) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(foot)
        })
    }

    protected fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()
    protected fun text(value: String, size: Float = 15f, color: Int = Brand.MUTED, bold: Boolean = false) = TextView(activity).apply {
        text = value; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    protected fun section(value: String) = text(value, 14f).apply { setPadding(0, dp(18), 0, dp(6)) }
    protected fun frame(fill: Int?, line: Int?, radius: Int = 12, width: Int = 1) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat(); setColor(fill ?: android.graphics.Color.TRANSPARENT); if (line != null) setStroke(dp(width), line)
    }
    protected fun row() = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }

    /** A rounded button of at least 48 dp. The main one is white. */
    fun button(label: String, primary: Boolean, onTap: () -> Unit) = text(label, 17f, if (primary) Brand.BACKGROUND else Brand.TEXT, bold = true).apply {
        gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(16), dp(10), dp(16), dp(10))
        background = frame(if (primary) Brand.TEXT else null, if (primary) null else Brand.TEXT, 28, 2)
        isClickable = true; isFocusable = true; setOnClickListener { onTap() }
        accessibilityDelegate = asButton
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
    }
    protected fun link(label: String, onTap: () -> Unit) = text(label, 16f, Brand.TEXT).apply {
        minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL; isClickable = true; isFocusable = true; accessibilityDelegate = asButton; setOnClickListener { onTap() }
    }
    protected fun chip(label: String, onTap: () -> Unit) = text(label, 15f, Brand.TEXT, bold = true).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(14), dp(8), dp(14), dp(8)); isClickable = true; isFocusable = true
        accessibilityDelegate = asButton; setOnClickListener { onTap() }
    }
    protected fun paint(chip: TextView, on: Boolean) {
        chip.background = frame(if (on) Brand.TEXT else null, if (on) null else Brand.MUTED, 24)
        chip.setTextColor(if (on) Brand.BACKGROUND else Brand.TEXT); chip.isSelected = on
    }
    protected val asButton = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info); info.className = "android.widget.Button"
        }
    }
    protected fun grow(end: Int = 0) = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(end) }
}

/**
 * One screen to make a report from (Livia's second drawing, D55 and D56): the dates, what goes in, the files, and whether days that are
 * not complete are downloaded first. The button says what a tap will do.
 */
internal class ReportScreen(activity: Activity, private val scope: CoroutineScope, private val today: LocalDate,
    private val pickDate: (LocalDate, (LocalDate) -> Unit) -> Unit, private val addFiles: suspend () -> Int, private val folder: (() -> Unit)?,
    private val onMake: (ReportChoice) -> Unit) : ReportPage(activity, "Export") {
    private val stored = StoredDays(activity)
    private val draft = activity.getSharedPreferences("export-draft", Activity.MODE_PRIVATE)
    private var end = today
    private var start = today.minusDays(draft.getInt("days", 14).coerceIn(1, ExportWindow.MAX_DAYS) - 1L)
    private var content = runCatching { ExportContent.valueOf(draft.getString("content", "").orEmpty()) }.getOrDefault(ExportContent.SENSOR_AND_PUMP)
    private var pdf = draft.getBoolean("pdf", true)
    private var csv = draft.getBoolean("csv", true)
    private var activities = draft.getBoolean("activities", true)
    private var download = true
    private var refreshAll = false
    private var days: List<DayCoverage>? = null
    private var problem: String? = null
    private var looking: Job? = null

    private val large = activity.resources.configuration.fontScale >= 1.3f
    private val startText = text("", 18f, Brand.TEXT, bold = true)
    private val endText = text("", 18f, Brand.TEXT, bold = true)
    private val endLabel = text("End", 13f)
    private val daysField = EditText(activity).apply {
        inputType = InputType.TYPE_CLASS_NUMBER; textSize = 18f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT); background = null
        setPadding(0, 0, 0, 0); contentDescription = "Number of days, 1 to 90"; isSingleLine = true
    }
    private val dateError = text("", 15f, Brand.RED).apply { setPadding(0, dp(8), 0, 0); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private val contents = listOf(ExportContent.SENSOR_AND_PUMP to "Pump and sensor", ExportContent.PUMP to "Pump", ExportContent.SENSOR to "Sensor")
        .map { (value, label) -> value to chip(label) { content = value; render() } }
    private val pdfChip = chip("PDF") { pdf = !pdf; render() }
    private val csvChip = chip("CSV") { csv = !csv; render() }
    private val useStored = Source("Use stored data") { download = false; render() }
    private val getMissing = Source("Download missing days") { download = true; render() }
    private val make = button("", true) { make() }
    private var writing = false

    private inner class Source(val name: String, onTap: () -> Unit) {
        val title = text(name, 18f, Brand.TEXT, bold = true); val about = text("", 15f).apply { setPadding(0, dp(4), 0, 0); setLineSpacing(dp(2).toFloat(), 1f) }
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12)); addView(title); addView(about)
            isClickable = true; isFocusable = true; setOnClickListener { onTap() }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
        }
        fun show(on: Boolean, words: String) {
            title.text = "${if (on) "◉" else "○"}  $name"; about.text = words; card.background = frame(null, if (on) Brand.TEXT else Brand.MUTED, 14, if (on) 2 else 1)
            card.isSelected = on; card.contentDescription = "$name, ${if (on) "selected" else "not selected"}. $words"
        }
    }

    init {
        fun box(label: TextView, value: View, onTap: (() -> Unit)?) = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(8), dp(8), dp(8)); minimumHeight = dp(64); background = frame(null, Brand.MUTED)
            addView(label); addView(value)
            if (onTap != null) { isClickable = true; isFocusable = true; accessibilityDelegate = asButton; setOnClickListener { onTap() } } else setOnClickListener { value.requestFocus() }
        }
        body.addView(row().apply {
            addView(box(text("Start", 13f), startText) { pickDate(start) { start = it; dated() } }, grow(8))
            addView(box(endLabel, endText) { pickDate(end) { end = it; dated() } }, grow(8))
            addView(box(text("Days", 13f), daysField, null), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, .7f))
        })
        body.addView(text("Change any one and the others follow.", 14f).apply { setPadding(0, dp(8), 0, 0) }); body.addView(dateError)
        daysField.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (writing) return
                val n = s?.toString()?.toIntOrNull()
                if (n == null || n !in 1..ExportWindow.MAX_DAYS) { problem = if (n != null && n > ExportWindow.MAX_DAYS) MOST else "Enter 1 to 90 days."; render(); return }
                start = end.minusDays(n - 1L); dated()
            }
        })
        // At large text the three do not fit beside each other, and one past the edge is not seen: they stand below each other.
        body.addView(section("What")); body.addView(LinearLayout(activity).apply {
            orientation = if (large) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            contents.forEach { (_, chip) -> addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6); if (large) bottomMargin = dp(8) }) }
        })
        body.addView(section("Files")); body.addView(row().apply { listOf(pdfChip, csvChip).forEach { addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) }) } })
        body.addView(section("Where from")); body.addView(useStored.card); body.addView(getMissing.card)
        body.addView(link("Show days on this phone  ›") { showCalendar() })
        val more = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        body.addView(link("More options  ▸") {}.apply {
            setOnClickListener { val open = more.visibility != View.VISIBLE; more.visibility = if (open) View.VISIBLE else View.GONE; text = "More options  ${if (open) "▾" else "▸"}" }
        })
        fun tick(label: String, on: Boolean, change: (Boolean) -> Unit) = android.widget.CheckBox(activity).apply {
            text = label; textSize = 15f; setTextColor(Brand.TEXT); minHeight = dp(48); isChecked = on; setOnCheckedChangeListener { _, checked -> change(checked); render() }
        }
        more.addView(tick("Include workouts from Strava and other imports", activities) { activities = it })
        more.addView(tick("Download every day again, also the complete ones", refreshAll) { refreshAll = it; if (it) download = true })
        more.addView(link("Three months (90 days)") { start = end.minusDays(ExportWindow.MAX_DAYS - 1L); dated() })
        folder?.let { more.addView(link("Automatic download folder") { it() }) }
        body.addView(more)
        foot.addView(make)
        dialog.setOnDismissListener { looking?.cancel() }
        dated()
    }

    fun show() = dialog.show()

    private fun dated() {
        problem = when {
            start > end -> "The start is after the end. Choose ${DayWords.day(end)} or earlier."
            ChronoUnit.DAYS.between(start, end) >= ExportWindow.MAX_DAYS -> MOST
            else -> null
        }
        writing = true
        if (start <= end) { val n = (ChronoUnit.DAYS.between(start, end) + 1).toString(); if (daysField.text.toString() != n) { daysField.setText(n); daysField.setSelection(n.length) } }
        writing = false
        look()
    }

    private fun look() {
        looking?.cancel(); days = null; render()
        if (problem != null) return
        looking = scope.launch {
            try { days = stored.load(start, end) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { problem = "Could not read the stored days: ${e.message ?: e.javaClass.simpleName}" }
            catch (e: OutOfMemoryError) { problem = "This phone ran out of memory for so many days. Choose fewer." }
            render()
        }
    }

    private fun render() {
        startText.text = DayWords.day(start); endText.text = DayWords.day(end); endLabel.text = if (end == today && !large) "End (yesterday)" else "End"
        dateError.text = problem.orEmpty(); dateError.visibility = if (problem == null) View.GONE else View.VISIBLE
        contents.forEach { (value, chip) -> paint(chip, content == value) }
        listOf(pdfChip to pdf, csvChip to csv).forEach { (chip, on) -> paint(chip, on) }
        pdfChip.text = if (pdf) "✓ PDF" else "PDF"; csvChip.text = if (csv) "✓ CSV" else "CSV"
        val known = days
        val short = known?.count { it.missing(content).isNotEmpty() } ?: 0
        val wanted = wanted()
        useStored.show(!download, "Only what is already on this phone. No sign-in.\n" + when {
            known == null -> if (problem == null) "Looking at the stored days…" else ""
            known.all { it.empty(content) } -> "Nothing is stored for these days."
            short == 0 -> if (known.size == 1) "The day is complete." else "All ${known.size} days are complete."
            else -> if (known.size == 1) "The day is not complete." else "$short of ${known.size} days ${if (short == 1) "is" else "are"} not complete."
        })
        getMissing.show(download, "Gets them from ${listOfNotNull("CareLink".takeIf { content.pump }, "Clarity".takeIf { content.sensor }).joinToString(" and ")}, adds them to your stored data, then makes the report.\n" + when {
            known == null -> ""
            wanted.values.all { it.isEmpty() } -> if (short == 0) "Nothing to download: the days are complete." else "Nothing to download: the site has already given what it had for these days."
            else -> "To download: " + wanted.filterValues { it.isNotEmpty() }.map { (portal, dates) -> "${if (portal == ExportPortal.CARELINK) "pump" else "sensor"} ${DayWords.ranges(dates)}" }.joinToString() + "."
        })
        val count = if (download) wanted.values.flatten().flatMap { d -> generateSequence(d.start) { it.plusDays(1) }.takeWhile { it <= d.end }.toList() }.distinct().size else 0
        val ready = problem == null && known != null && (pdf || csv) && (download && count > 0 || known.any { !it.empty(content) })
        make.text = when {
            problem != null -> "Choose other dates"
            known == null -> "Looking at the stored days…"
            !pdf && !csv -> "Choose PDF or CSV"
            count > 0 -> "Download $count ${if (count == 1) "day" else "days"} and make report"
            !ready -> "Nothing stored for these days"
            else -> "Make report"
        }
        make.isEnabled = ready; make.alpha = if (ready) 1f else .5f
    }

    private fun wanted(): Map<ExportPortal, List<ExportDates>> {
        val known = days ?: return emptyMap()
        return if (refreshAll) ExportCollection(content, LatestDevice.MINIMED_PUMP, ExportWindow(LatestDevice.MINIMED_PUMP, start, start, end, start, content, true)).ranges
            .filterKeys { it in DayCoverage.asked(content) }
        else DayCoverage.toDownload(known, content, stored.given(PhoneSettingsStore(activity).load(), known))
    }

    private fun make() {
        draft.edit().remove("anchor").remove("anchorKind").remove("start").remove("end").putInt("days", ExportDates(start, end).days).putString("content", content.name)
            .putBoolean("pdf", pdf).putBoolean("csv", csv).putBoolean("independentFormats", true).putBoolean("activities", activities).apply()
        dialog.dismiss()
        onMake(ReportChoice(ExportDates(start, end), content, pdf, csv, activities, download && wanted().values.any { it.isNotEmpty() }, refreshAll))
    }

    private fun showCalendar() = StoredCalendar(activity, scope, stored, content, start, end, today) { val n = addFiles(); if (n > 0) look(); n }.dialog.show()

    private companion object { const val MOST = "Up to 90 days fit in one report." }
}

/** A month at a time: which days are complete, which source is short on the others, and on a tap all that is known of a day. */
internal class StoredCalendar(activity: Activity, private val scope: CoroutineScope, private val stored: StoredDays, private val content: ExportContent,
    private val start: LocalDate, private val end: LocalDate, private val today: LocalDate, private val addFiles: suspend () -> Int) : ReportPage(activity, "Days on this phone") {
    private var month = YearMonth.from(end)
    private var picked: LocalDate? = null
    private var looking: Job? = null
    private var telling: Job? = null
    private val title = text("", 19f, Brand.TEXT, bold = true).apply { gravity = Gravity.CENTER; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private val grid = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val about = text("Tap a day to read what it has.", 15f, Brand.TEXT).apply { setPadding(0, dp(14), 0, 0); setLineSpacing(dp(3).toFloat(), 1f); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private val next: TextView

    init {
        fun arrow(sign: String, said: String, by: Long) = text(sign, 24f, Brand.TEXT, bold = true).apply {
            gravity = Gravity.CENTER; background = frame(null, Brand.MUTED); contentDescription = said; isClickable = true; isFocusable = true; accessibilityDelegate = asButton
            setOnClickListener { month = month.plusMonths(by); picked = null; look() }
        }
        next = arrow("›", "Next month", 1)
        body.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(arrow("‹", "Previous month", -1), LinearLayout.LayoutParams(dp(56), dp(52))); addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); addView(next, LinearLayout.LayoutParams(dp(56), dp(52)))
        })
        body.addView(grid); body.addView(about)
        listOfNotNull("✓" to "at least 80% of the day", ("P" to "pump data for less than 80% of the day").takeIf { content.pump },
            ("S" to "sensor data for less than 80% of the day").takeIf { content.sensor }, "–" to "nothing stored").forEachIndexed { i, (mark, words) ->
            body.addView(row().apply {
                setPadding(0, dp(if (i == 0) 18 else 4), 0, 0)
                addView(text(mark, 15f, when (mark) { "✓" -> Brand.GREEN; "–" -> Brand.TEXT; else -> Brand.YELLOW }, bold = true), LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(text(words, 15f, Brand.TEXT))
            })
        }
        body.addView(text("White frames mark the first and last day of the report.", 14f).apply { setPadding(0, dp(12), 0, 0) })
        foot.addView(button("Add downloaded files", false) {
            scope.launch {
                try { val n = addFiles(); if (n > 0) { look(); about.text = "Added. The calendar shows the days again." } }
                catch (e: CancellationException) { about.text = "Nothing was added."; if (!dialog.isShowing) throw e }
                catch (e: Exception) { about.text = e.message ?: "The files could not be added." }
            }
        })
        foot.addView(button("Back", false) { dialog.dismiss() })
        dialog.setOnDismissListener { looking?.cancel(); telling?.cancel() }
        look()
    }

    private fun look() {
        looking?.cancel(); telling?.cancel(); about.text = "Tap a day to read what it has."
        title.text = month.format(DateTimeFormatter.ofPattern("LLLL yyyy", Locale.getDefault()))
        val more = month < YearMonth.from(today); next.isEnabled = more; next.alpha = if (more) 1f else .3f
        draw(emptyMap())
        val last = minOf(month.atEndOfMonth(), today); if (last < month.atDay(1)) return
        looking = scope.launch {
            try { draw(stored.load(month.atDay(1), last).associateBy { it.day }) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { about.text = "Could not read the stored days: ${e.message ?: e.javaClass.simpleName}" }
        }
    }

    private fun draw(days: Map<LocalDate, DayCoverage>) {
        grid.removeAllViews()
        val spoken = DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault())
        fun cell() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
        val monday = month.atDay(1).minusDays(month.atDay(1).dayOfWeek.value - 1L)
        grid.addView(row().apply { (0L..6).forEach { addView(text(monday.plusDays(it).format(DateTimeFormatter.ofPattern("EEE", Locale.getDefault())).take(2), 13f).apply { gravity = Gravity.CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, cell()) } })
        var at = monday
        while (at <= month.atEndOfMonth()) {
            grid.addView(row().apply {
                repeat(7) {
                    val day = at; at = at.plusDays(1)
                    if (YearMonth.from(day) != month) { addView(View(activity), cell()); return@repeat }
                    val known = days[day]
                    val mark = known?.let { DayWords.mark(it, content) }.orEmpty()
                    val complete = mark == "✓"; val none = mark == "–"
                    addView(LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; minimumHeight = dp(54); setPadding(0, dp(4), 0, dp(4))
                        val edge = day == start || day == end
                        background = frame(when { known == null -> null; complete -> DONE; none -> null; else -> SHORT }, when { day == picked -> Brand.YELLOW; edge -> Brand.TEXT; none -> 0xFF555555.toInt(); else -> null }, 9, if (edge || day == picked) 3 else 1)
                        addView(text("${day.dayOfMonth}", 15f, if (known == null) 0xFF7A7F82.toInt() else Brand.TEXT).apply { gravity = Gravity.CENTER })
                        addView(text(mark, 13f, if (complete) Brand.GREEN else if (none) Brand.TEXT else Brand.YELLOW, bold = true).apply { gravity = Gravity.CENTER })
                        if (known != null) {
                            isClickable = true; isFocusable = true
                            contentDescription = "${day.format(spoken)}, " + when { complete -> "complete"; none -> "nothing stored"
                                else -> known.missing(content).joinToString(", ") { p -> "${if (p == ExportPortal.CARELINK) "pump" else "sensor"} ${DayWords.share(known.of(p))}" } } +
                                (if (day == start) ", first day of the report" else "") + (if (day == end) ", last day of the report" else "")
                            setOnClickListener { picked = day; draw(days); tell(known) }
                        }
                    }, cell())
                }
            })
        }
    }

    private fun tell(day: DayCoverage) {
        val zone = java.time.ZoneId.systemDefault()
        val lines = listOf(day.day.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())), "Pump: ${DayWords.share(day.pump)}", "Sensor: ${DayWords.share(day.sensor)}") +
            listOfNotNull(day.sensor.gaps.takeIf { it.isNotEmpty() && !day.sensor.empty }?.let { g -> "Sensor gaps over 30 minutes: ${g.take(5).joinToString { DayWords.gap(it, zone) }}${if (g.size > 5) " and ${g.size - 5} more" else ""}" })
        about.text = lines.joinToString("\n")
        telling?.cancel()
        telling = scope.launch {
            val rest = try { stored.others(day.day) } catch (e: CancellationException) { throw e } catch (_: Exception) { listOf("Heart rate and workouts could not be read.") }
            about.text = (lines + rest).joinToString("\n")
        }
    }

    private companion object { const val DONE = 0xFF1A3A28.toInt(); const val SHORT = 0xFF4A3C10.toInt() }
}

/** The work on a report, step by step: each download, then the files. [ReportProgress.show] draws where it stands. */
internal class ReportProgress(activity: Activity) : ReportPage(activity, "Making your report") {
    enum class State { DONE, NOW, WAITING }
    data class Step(val title: String, val about: String, val state: State)
    private val steps = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val status = text("", 16f, Brand.TEXT).apply { setPadding(0, dp(16), 0, 0); setLineSpacing(dp(3).toFloat(), 1f); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    init { body.addView(steps); body.addView(status) }

    fun show(all: List<Step>, buttons: List<Triple<String, Boolean, () -> Unit>>) {
        steps.removeAllViews()
        all.forEachIndexed { i, step ->
            steps.addView(row().apply {
                setPadding(0, dp(8), 0, dp(8)); contentDescription = "Step ${i + 1}, ${step.title}, ${when (step.state) { State.DONE -> "done"; State.NOW -> "now"; State.WAITING -> "waiting" }}. ${step.about}"
                isFocusable = true
                addView(text(if (step.state == State.DONE) "✓" else "${i + 1}", 16f, if (step.state == State.DONE) Brand.BACKGROUND else Brand.TEXT, bold = true).apply {
                    gravity = Gravity.CENTER; background = frame(if (step.state == State.DONE) Brand.GREEN else null, if (step.state == State.DONE) null else if (step.state == State.NOW) Brand.TEXT else Brand.MUTED, 20, 2)
                }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(14) })
                addView(LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; addView(text(step.title, 18f, Brand.TEXT, bold = true)); addView(text(step.about, 15f)) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
        }
        foot.removeAllViews()
        buttons.forEach { (label, primary, onTap) -> foot.addView(button(label, primary, onTap)) }
    }
}
