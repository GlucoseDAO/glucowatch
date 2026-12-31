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
import kotlinx.coroutines.delay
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
        // An edge says that it can be tapped (Livia, 2026-12-31: "doesn't look like a button. Why would I randomly click on text???").
        background = frame(null, Brand.MUTED, 12); setPadding(dp(14), dp(10), dp(14), dp(10))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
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
    private val make = button("", true) { make() }
    /** What the button will do, before it is tapped: the days that are here, and what is fetched now. */
    private val plan = text("", 14f, Brand.TEXT).apply { setPadding(dp(4), dp(10), dp(4), 0); setLineSpacing(dp(2).toFloat(), 1f); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private val offline = android.widget.CheckBox(activity).apply {
        textSize = 15f; setTextColor(Brand.TEXT); minHeight = dp(48); setOnCheckedChangeListener { _, on -> download = !on; render() }
    }
    private var writing = false
    private val imports = FolderImport(activity)
    private val earlier = EarlierDays(activity)
    /** Days of earlier settings that were left out, or look like another person's: only here, never asked about again. */
    private val others = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private var finding: Job? = null
    private var news: String? = null
    private val found = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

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
        // At large text it would take a third of the screen from the part that scrolls: it stands right under the dates instead.
        if (large) body.addView(plan)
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
        body.addView(found)
        body.addView(section("What")); body.addView(LinearLayout(activity).apply {
            orientation = if (large) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            contents.forEach { (_, chip) -> addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6); if (large) bottomMargin = dp(8) }) }
        })
        body.addView(section("Files")); body.addView(row().apply { listOf(pdfChip, csvChip).forEach { addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) }) } })
        body.addView(link("Show days on this phone  ›") { showCalendar() })
        body.addView(link("Your downloaded files  ›") { FilesPage().dialog.show() })
        val more = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        body.addView(link("More options  ▸") {}.apply {
            setOnClickListener { val open = more.visibility != View.VISIBLE; more.visibility = if (open) View.VISIBLE else View.GONE; text = "More options  ${if (open) "▾" else "▸"}" }
        })
        fun tick(label: String, on: Boolean, change: (Boolean) -> Unit) = android.widget.CheckBox(activity).apply {
            text = label; textSize = 15f; setTextColor(Brand.TEXT); minHeight = dp(48); isChecked = on; setOnCheckedChangeListener { _, checked -> change(checked); render() }
        }
        more.addView(offline)
        more.addView(tick("Include workouts from Strava and other imports", activities) { activities = it })
        more.addView(tick("Download every day again, also the complete ones", refreshAll) { refreshAll = it; if (it) offline.isChecked = false })
        more.addView(link("Three months (90 days)") { start = end.minusDays(ExportWindow.MAX_DAYS - 1L); dated() })
        more.addView(others)
        body.addView(more)
        foot.addView(make); if (!large) foot.addView(plan)
        dialog.setOnDismissListener { looking?.cancel(); finding?.cancel() }
        // Also when the person comes back from a browser that saved a file meanwhile; never while the screen is not in front.
        body.viewTreeObserver.addOnWindowFocusChangeListener { if (it) find() }
        dated()
    }

    fun show() = dialog.show()

    private fun said(words: String) { found.removeAllViews(); found.addView(text(words, 15f, Brand.TEXT).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE; setPadding(0, dp(12), 0, 0) }) }

    /** Days saved under earlier settings: they come first, since the files of the folder may be of the same time. The one to ask about, or null. */
    private suspend fun findEarlier(allow: Set<EarlierDays.Group>): EarlierDays.Group? {
        var slow: Job? = scope.launch { delay(800); said("Looking for days saved under earlier settings…") }
        val result = (try { earlier.look(allow) { i, n -> slow?.cancel(); slow = null; if (i % 5 == 1 || i == n) said("Adding your earlier days, $i of $n…") } } finally { slow?.cancel() }) ?: return null
        if (result.added > 0) { news = "Added ${result.added} earlier days that this phone had saved under other settings."; look() }
        if (result.failed) news = listOfNotNull(news, "Some earlier days could not be added yet. Share logs says why.").joinToString(" ")
        others.removeAllViews()
        result.left.forEach { g -> others.addView(link("Days saved under earlier settings: ${DayWords.range(ExportDates(g.first, g.last))}") { found.removeAllViews(); found.addView(question(g)) }) }
        return result.waiting.firstOrNull()
    }

    private fun question(group: EarlierDays.Group) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL; background = frame(null, Brand.YELLOW); setPadding(dp(12), dp(10), dp(12), dp(12))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        val n = if (group.days.size == 1) "1 day" else "${group.days.size} days"
        addView(text("This phone also has $n from ${DayWords.range(ExportDates(group.first, group.last))}, saved before a setting was changed. " +
            if (group.match == FileOwner.Match.OTHER) "Their values do not match your other days: they may be another person's." else "Are they yours?", 16f, Brand.TEXT))
        fun answer(label: String, main: Boolean, act: () -> Unit) = addView(button(label, main) { if (finding?.isActive != true) act() })
        val doubt = group.match == FileOwner.Match.OTHER
        answer(if (doubt) "Mine, add them anyway" else "Yes, show them", !doubt) { find(mine = setOf(group)) }
        answer(if (doubt) "Leave them out" else "No, leave them out", doubt) { earlier.leave(group); find() }
    }

    /** Looks into the GlucoPhone folder and adds what is new there; asks only about files whose person or dates are not clear. */
    private fun find(allow: Set<FolderImport.Waiting> = emptySet(), orders: Map<FolderImport.Waiting, HistoricalCsv.DateOrder> = emptyMap(), mine: Set<EarlierDays.Group> = emptySet()) {
        if (finding?.isActive == true) return
        finding = scope.launch {
            val before = findEarlier(mine)
            if (folder == null || !imports.ready()) {
                found.removeAllViews(); news?.let { found.addView(told(it)) }; before?.let { found.addView(question(it)) }
                if (folder != null) found.addView(link("Let the app add your downloaded files: allow the GlucoPhone folder once  ›") { folder.invoke() })
                return@launch
            }
            // The first look can meet many old files.
            val slow = launch { delay(800); said("Reading your GlucoPhone folder…") }
            val result = try { imports.look(allow, orders) } finally { slow.cancel() }
            if (result == null) { found.removeAllViews(); return@launch }
            lastFound = result
            if (result.added + result.failed + result.waiting.size > 0 && news?.contains("earlier days") != true) news = null
            if (result.added > 0) { news = listOfNotNull(news?.takeIf { "earlier days" in it }, "Added ${files(result.added)} from your GlucoPhone folder.").joinToString(" "); look() }
            if (result.failed > 0) news = listOfNotNull(news, "${files(result.failed)} could not be read: see Your downloaded files.").joinToString(" ")
            found.removeAllViews(); news?.let { found.addView(told(it)) }
            imports.part()?.let { part -> found.addView(link("Only GlucoPhone/$part is read. Allow the whole folder, with Dexcom, Medtronic and Strava  ›") { folder.invoke() }) }
            result.archives.firstOrNull()?.let { file -> found.addView(link("A whole Strava archive is in your GlucoPhone folder: add its workouts  ›") {
                imports.opened(file)
                activity.startActivity(android.content.Intent(activity, ExerciseActivity::class.java).setAction(android.content.Intent.ACTION_VIEW).setData(file.uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }) }
            // One question at a time; the days this phone already had come first.
            if (before != null) found.addView(question(before))
            else result.waiting.groupBy { it.why }.toSortedMap().entries.firstOrNull()?.let { (why, waiting) -> found.addView(question(why, waiting)) }
        }
    }
    private fun told(words: String) = text(words, 15f, Brand.TEXT).apply { setPadding(0, dp(12), 0, 0); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private var lastFound: FolderImport.Look? = null

    /** What the app found in the GlucoPhone folder, one line for each folder in it, and what can be done about it (Livia, 2026-12-31). */
    private inner class FilesPage : ReportPage(activity, "Your downloaded files") {
        init {
            val look = lastFound; val clock = DateTimeFormatter.ofPattern("HH:mm")
            fun line(words: String, color: Int = Brand.MUTED) = body.addView(text(words, 15f, color).apply { setPadding(0, 0, 0, dp(6)) })
            if (folder == null || !imports.ready()) line("The app has no permission to read Downloads/GlucoPhone/Raw yet. Allow it once, and the files there are added when you open Export.", Brand.TEXT)
            else {
                val part = imports.part()
                line("Folder: Downloads/GlucoPhone/${part ?: "Raw"}, with the folders in it.", Brand.TEXT)
                if (part != null) line("Only this part is allowed: the app cannot see the rest of GlucoPhone/Raw. Tap Choose the folder, then pick Raw itself.", Brand.YELLOW)
                if (look != null) line("Read at ${java.time.Instant.ofEpochMilli(look.at).atZone(java.time.ZoneId.systemDefault()).format(clock)}. " + if (look.added == 0) "Nothing new was added." else "${files(look.added)} added.")
                if (look != null && look.places.isEmpty()) line("There are no files in it.", Brand.TEXT)
                look?.places?.forEach { place ->
                    body.addView(text("${place.name.ifEmpty { "Raw itself" }} · ${files(place.files)}", 18f, Brand.TEXT, bold = true).apply { setPadding(0, dp(14), 0, dp(4)) })
                    place.ends.forEach { (end, n) -> line("$n ${end.words}" + if (end == FolderImport.End.ADDED && place.now > 0) ", ${place.now} of them now" else "",
                        when (end) { FolderImport.End.ADDED, FolderImport.End.STORED -> Brand.GREEN; FolderImport.End.SEEN, FolderImport.End.LEFT, FolderImport.End.OTHER, FolderImport.End.EMPTY -> Brand.MUTED; else -> Brand.YELLOW }) }
                }
            }
            if (folder != null) body.addView(button("Choose the folder", false) { dialog.dismiss(); folder.invoke() }.apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(22) })
            body.addView(button("Add one file from another folder", false) { dialog.dismiss(); addOne() })
            body.addView(button("Storage: what takes space", false) { dialog.dismiss(); StorageScreen(activity, scope, folder).show() })
            foot.addView(button("Back", false) { dialog.dismiss() })
        }
    }
    private fun addOne() { scope.launch {
        try { val n = addFiles(); if (n > 0) { said("Added."); look() } }
        catch (e: CancellationException) { if (!dialog.isShowing) throw e }
        catch (e: Exception) { said(e.message ?: "The file could not be added.") }
    } }
    private fun files(n: Int) = if (n == 1) "1 file" else "$n files"

    private fun question(why: FolderImport.Why, waiting: List<FolderImport.Waiting>) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL; background = frame(null, Brand.YELLOW); setPadding(dp(12), dp(10), dp(12), dp(12))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        val new = "${waiting.size} new ${if (waiting.size == 1) "file" else "files"} in your GlucoPhone folder"
        addView(text(when (why) {
            FolderImport.Why.PERSON -> "$new. Are the files in this folder from the same person as the data on this phone?"
            FolderImport.Why.UNCLEAR -> "$new: too little of ${if (waiting.size == 1) "it" else "them"} matches the data on this phone to tell whose ${if (waiting.size == 1) "it is" else "they are"}. The same person?"
            FolderImport.Why.CONTRADICTS -> "$new: the values do not match the data on this phone. ${if (waiting.size == 1) "It" else "They"} may be another person's."
            FolderImport.Why.DATES -> "$new: is the first number of a date the day or the month?"
        }, 16f, Brand.TEXT))
        fun answer(label: String, main: Boolean, act: () -> Unit) = addView(button(label, main) { if (finding?.isActive != true) act() })
        when (why) {
            FolderImport.Why.PERSON -> { answer("Yes, add them", true) { imports.confirm(waiting); find() }; answer("No, leave them out", false) { imports.leave(waiting); find() } }
            FolderImport.Why.UNCLEAR -> { answer("Same person, add", true) { find(waiting.toSet()) }; answer("Leave out", false) { imports.leave(waiting); find() } }
            FolderImport.Why.CONTRADICTS -> { answer("Leave out", true) { imports.leave(waiting); find() }; answer("Same person, add anyway", false) { find(waiting.toSet()) } }
            FolderImport.Why.DATES -> { answer("Day first: 31/12", true) { find(orders = waiting.associateWith { HistoricalCsv.DateOrder.DAY_FIRST }) }
                answer("Month first: 12/31", false) { find(orders = waiting.associateWith { HistoricalCsv.DateOrder.MONTH_FIRST }) } }
        }
    }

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
        val downloads = if (download) wanted().filterValues { it.isNotEmpty() } else emptyMap()
        val checked = if (known == null || !content.sensor) null else stored.checkedOn(ExportPortal.CLARITY, start, end)
        offline.text = "Use only what is on this phone, no sign-in." + if (!content.sensor) "" else
            " Dexcom notes last checked: ${checked?.let(DayWords::day) ?: "not for all these days"}."
        plan.text = if (known == null) "" else DayWords.plan(known, content, downloads)
        plan.visibility = if (plan.text.isEmpty()) View.GONE else View.VISIBLE
        val ready = problem == null && known != null && (pdf || csv) && (downloads.isNotEmpty() || known.any { !it.empty(content) })
        make.text = when {
            problem != null -> "Choose other dates"
            known == null -> "Looking at the stored days…"
            !pdf && !csv -> "Choose PDF or CSV"
            !ready -> "Nothing stored for these days"
            else -> "Make ${known.size}-day report"
        }
        make.isEnabled = ready; make.alpha = if (ready) 1f else .5f
    }

    private fun given(known: List<DayCoverage>) = stored.given(PhoneSettingsStore(activity).load(), known)
    private fun wanted(): Map<ExportPortal, List<ExportDates>> {
        val known = days ?: return emptyMap()
        return if (refreshAll) ExportCollection(content, LatestDevice.MINIMED_PUMP, ExportWindow(LatestDevice.MINIMED_PUMP, start, start, end, start, content, true)).ranges
            .filterKeys { it in DayCoverage.asked(content) }
        else DayCoverage.toDownload(known, content, given(known), notes = true)
    }

    private fun make() {
        draft.edit().remove("anchor").remove("anchorKind").remove("start").remove("end").putInt("days", ExportDates(start, end).days).putString("content", content.name)
            .putBoolean("pdf", pdf).putBoolean("csv", csv).putBoolean("independentFormats", true).putBoolean("activities", activities).apply()
        dialog.dismiss()
        onMake(ReportChoice(ExportDates(start, end), content, pdf, csv, activities, download && wanted().values.any { it.isNotEmpty() }, refreshAll))
    }

    private fun showCalendar() = StoredCalendar(activity, scope, stored, content, start, end, today).dialog.show()

    private companion object { const val MOST = "Up to 90 days fit in one report." }
}

/** A month at a time: the more of a day is stored, the stronger its green (D57); on a tap, what is known of it. */
internal class StoredCalendar(activity: Activity, private val scope: CoroutineScope, private val stored: StoredDays, private val content: ExportContent,
    private val start: LocalDate, private val end: LocalDate, private val today: LocalDate) : ReportPage(activity, "Days on this phone") {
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
        body.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(18), 0, 0)
            addView(text("nothing", 14f, Brand.TEXT).apply { setPadding(0, 0, dp(8), 0) })
            SHADES.indices.forEach { addView(View(activity).apply { background = shade(it, null) }, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(5) }) }
            addView(text("whole day", 14f, Brand.TEXT).apply { setPadding(dp(4), 0, 0, 0) })
        })
        body.addView(text("A day counts as whole when at least 80% of it is there. Any other shows its percentage, and a red letter for what is missing, P pump or S sensor.", 14f).apply { setPadding(0, dp(12), 0, 0) })
        body.addView(text("White frames mark the first and last day of the report.", 14f).apply { setPadding(0, dp(12), 0, 0) })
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
                    addView(LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; minimumHeight = dp(54); setPadding(0, dp(4), 0, dp(4))
                        val edge = when (day) { picked -> Brand.YELLOW; start, end -> Brand.TEXT; else -> null }
                        if (known != null) background = shade(known.level(content), edge)
                        addView(text("${day.dayOfMonth}", 17f, if (known == null) 0xFF7A7F82.toInt() else Brand.TEXT, bold = known != null).apply { gravity = Gravity.CENTER })
                        // A day that is not whole says how much is there and, in red on black, whose data is short.
                        val lacks = known?.let { DayWords.lacks(it, content) }.orEmpty()
                        if (known != null && lacks.isNotEmpty()) {
                            addView(text("${known.percent(content)}%", 12f, Brand.TEXT).apply { gravity = Gravity.CENTER; maxLines = 1 })
                            addView(text(lacks, 12f, Brand.RED, bold = true).apply { gravity = Gravity.CENTER; maxLines = 1; background = frame(Brand.BACKGROUND, null, 5); setPadding(dp(5), 0, dp(5), dp(1)) },
                                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                        }
                        if (known != null) {
                            isClickable = true; isFocusable = true
                            contentDescription = "${day.format(spoken)}, " + DayWords.spoken(known, content) +
                                (if (day == start) ", first day of the report" else "") + (if (day == end) ", last day of the report" else "")
                            setOnClickListener { picked = day; draw(days); tell(known) }
                        }
                    }, cell())
                }
            })
        }
    }

    private fun last(portal: ExportPortal, day: LocalDate) = stored.checkedOn(portal, day).let { on ->
        val what = if (portal == ExportPortal.CLARITY) "Dexcom notes" else "CareLink"
        if (on == null) "$what: no download known" else "$what last downloaded ${DayWords.day(on)}"
    }

    private fun tell(day: DayCoverage) {
        val zone = java.time.ZoneId.systemDefault()
        val lines = listOf(day.day.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())), "Pump: ${DayWords.share(day.pump)}. ${last(ExportPortal.CARELINK, day.day)}", "Sensor: ${DayWords.share(day.sensor)}. ${last(ExportPortal.CLARITY, day.day)}") +
            listOfNotNull(day.sensor.gaps.takeIf { it.isNotEmpty() && !day.sensor.empty }?.let { g -> "Sensor gaps over 30 minutes: ${g.take(5).joinToString { DayWords.gap(it, zone) }}${if (g.size > 5) " and ${g.size - 5} more" else ""}" })
        about.text = lines.joinToString("\n")
        telling?.cancel()
        telling = scope.launch {
            val rest = try { stored.others(day.day) } catch (e: CancellationException) { throw e } catch (_: Exception) { listOf("Heart rate and workouts could not be read.") }
            about.text = (lines + rest).joinToString("\n")
        }
    }

    private fun shade(level: Int, edge: Int?) = frame(SHADES[level], edge ?: if (level == 0) 0xFF6A6F72.toInt() else null, 9, if (edge != null) 3 else 1)

    private companion object {
        /** By [DayCoverage.level]: nothing stored has only a frame. White stays readable on the strongest. */
        val SHADES = listOf(null, 0xFF10261A.toInt(), 0xFF184530.toInt(), 0xFF1F6242.toInt(), 0xFF26895A.toInt())
    }
}

/** The work on a report, step by step: each download, then the files. [ReportProgress.show] draws where it stands. */
internal class ReportProgress(activity: Activity) : ReportPage(activity, "Making your report") {
    enum class State { DONE, NOW, WAITING }
    data class Step(val title: String, val about: String, val state: State)
    private val steps = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val status = text("", 16f, Brand.TEXT).apply { setPadding(0, dp(16), 0, 0); setLineSpacing(dp(3).toFloat(), 1f); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private val bar = android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000; visibility = View.GONE; progressTintList = android.content.res.ColorStateList.valueOf(Brand.GREEN)
        // The words above it say the same, day by day.
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    init { body.addView(steps); body.addView(status); body.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(24))) }

    /** How far the files are: [share] of the whole, from 0 to 1. A screen reader is told each kind of work once, not every day of it. */
    fun progress(words: String, share: Float) {
        val work = words.substringBefore(',')
        status.accessibilityLiveRegion = if (status.text.startsWith(work)) View.ACCESSIBILITY_LIVE_REGION_NONE else View.ACCESSIBILITY_LIVE_REGION_POLITE
        status.text = "$words ${(share.coerceIn(0f, 1f) * 100).toInt()}% of the whole report"; bar.visibility = View.VISIBLE; bar.progress = (share.coerceIn(0f, 1f) * 1000).toInt()
    }
    fun noProgress() { bar.visibility = View.GONE; status.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }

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
