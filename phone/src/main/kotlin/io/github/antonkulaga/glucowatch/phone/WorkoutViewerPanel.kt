package io.github.antonkulaga.glucowatch.phone

import android.app.DatePickerDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import glucowatch.core.WorkoutCalendar
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/** Metadata-only calendar, with one lazily loaded activity comparison expanded below the day. */
internal class WorkoutViewerPanel(context: Context, private val scope: CoroutineScope, state: Bundle?, private val initialId: String?) : LinearLayout(context) {
    private val store = WorkoutStore(context)
    private var entries = emptyList<WorkoutStore.Entry>()
    private var month = state?.getString("month")?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
    private var date = state?.getString("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    private var sport = state?.getString("sport")
    private var openId = state?.getString("openId") ?: initialId
    private var page = 0
    private var zoneId = state?.getString("zone")
    private var active: WorkoutComparisonPanel? = null
    private var loadJob: Job? = null; private var updates: Job? = null; private var debounce: Job? = null
    private val watched = listOf("cache", "settings").map { context.applicationContext.getSharedPreferences(it, Context.MODE_PRIVATE) }
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        // Clear a previous account's visible comparison synchronously before loading another one.
        active?.refresh(); schedule()
    }
    init { orientation = VERTICAL }
    fun save(out: Bundle) { out.putString("month", month?.toString()); out.putString("date", date?.toString()); out.putString("sport", sport); out.putString("openId", openId); out.putString("zone", zoneId) }
    fun start() {
        active?.refresh()
        watched.forEach { it.registerOnSharedPreferenceChangeListener(listener) }
        updates?.cancel(); updates = scope.launch { WorkoutUpdates.changes.collect { schedule() } }
    }
    fun stop() {
        watched.forEach { it.unregisterOnSharedPreferenceChangeListener(listener) }
        updates?.cancel(); debounce?.cancel(); loadJob?.cancel(); active?.close()
    }
    private fun schedule() { debounce?.cancel(); debounce = scope.launch { delay(200); reload() } }
    private fun reload() {
        loadJob?.cancel()
        loadJob = scope.launch {
            try {
                val loading = if (childCount == 0) label("Loading saved activities…") else null
                val work = currentCoroutineContext()
                val next = withContext(Dispatchers.IO) { store.catalog { n, total ->
                    work.ensureActive()
                    if (n % 25 == 0 && loading != null) post { loading.text = "Indexing stored activities: $n / $total" }
                } }
                val first = month == null
                if (first) {
                    val initial = next.firstOrNull { it.id == initialId || initialId in it.aliases } ?: next.firstOrNull()
                    zoneId = zoneId ?: initial?.zone
                    if (initialId != null) openId = initial?.id
                    month = initial?.let { YearMonth.from(Instant.ofEpochMilli(it.start).atZone(zone)) } ?: YearMonth.now(zone)
                    if (initialId != null && initial != null) date = Instant.ofEpochMilli(initial.start).atZone(zone).toLocalDate()
                }
                if (first || next != entries || childCount == 0) { entries = next; render() } else active?.refresh()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { removeAllViews(); label("Could not read workout calendar: ${e.message}"); action("Try again") { reload() } }
        }
    }
    private val zone get() = zoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
    private fun render() {
        active?.close(); active = null; removeAllViews()
        label("Viewer", 30f)
        label("Saved exercise history · ${zone.id}. Select a marked day to expand its activities.", muted = true)
        action("Time zone: ${zone.id}") {
            val zones = (listOfNotNull(entries.firstOrNull()?.zone) + ZoneId.systemDefault().id + "UTC").distinct()
            android.app.AlertDialog.Builder(context).setTitle("Report time zone").setItems(zones.toTypedArray()) { _, i -> zoneId = zones[i]; date = null; openId = null; render() }.show()
        }
        val options = listOf("All exercise types") + WorkoutCalendar.sports(entries)
        if (sport !in options.drop(1)) sport = null
        val filter = Spinner(context).apply {
            contentDescription = "Filter exercise type"
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, options)
            setSelection(if (sport == null) 0 else options.indexOf(sport))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) {}
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val next = options[position].takeIf { position > 0 }
                    if (sport != next) { sport = next; page = 0; render() }
                }
            }
        }
        label("Exercise type", 18f); addView(filter, LayoutParams(-1, dp(52)))
        val selectedMonth = month ?: YearMonth.now(zone)
        val days = WorkoutCalendar.month(entries, selectedMonth, zone, sport)
        val navigation = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }.also(::addView)
        fun nav(text: String, description: String, weight: Float, click: () -> Unit) {
            navigation.addView(Button(context).apply { this.text = text; textSize = 17f; Brand.style(this, false); contentDescription = description; setOnClickListener { click() } }, LayoutParams(0, dp(52), weight))
        }
        nav("‹", "Previous month", 1f) { month = selectedMonth.minusMonths(1); date = null; openId = null; render() }
        nav(selectedMonth.format(DateTimeFormatter.ofPattern("MMM yyyy")), "Choose calendar month", 3f) {
            val initial = date ?: selectedMonth.atDay(1)
            DatePickerDialog(context, { _, year, m, day -> month = YearMonth.of(year, m + 1); date = LocalDate.of(year, m + 1, day); openId = null; page = 0; render() }, initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
        }
        nav("›", "Next month", 1f) { month = selectedMonth.plusMonths(1); date = null; openId = null; render() }
        val startOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek
        val weekdays = LinearLayout(context).also(::addView)
        repeat(7) { offset -> weekdays.addView(TextView(context).apply {
            text = startOfWeek.plus(offset.toLong()).getDisplayName(TextStyle.SHORT, Locale.getDefault()).take(3)
            textSize = 12f; gravity = Gravity.CENTER; setTextColor(Brand.MUTED)
        }, LayoutParams(0, dp(30), 1f)) }
        val offset = (selectedMonth.atDay(1).dayOfWeek.value - startOfWeek.value + 7) % 7
        repeat((offset + selectedMonth.lengthOfMonth() + 6) / 7) { week ->
            val row = LinearLayout(context).also(::addView)
            repeat(7) { col ->
                val day = week * 7 + col - offset + 1
                row.addView(TextView(context).apply {
                    gravity = Gravity.CENTER; textSize = 16f
                    if (day in 1..selectedMonth.lengthOfMonth()) {
                        val current = selectedMonth.atDay(day); val count = days[current]?.size ?: 0
                        text = "$day\n${if (count == 0) "" else "• $count"}"
                        setTextColor(if (current == date) Brand.BACKGROUND else if (count > 0) Brand.TEXT else Brand.MUTED)
                        if (count > 0) typeface = Typeface.DEFAULT_BOLD
                        background = GradientDrawable().apply { setColor(if (current == date) Brand.TEXT else Brand.BACKGROUND); cornerRadius = dp(10).toFloat() }
                        contentDescription = "$current. $count ${if (count == 1) "activity" else "activities"}"
                        isClickable = true; isFocusable = true; isSelected = current == date
                        setOnClickListener { date = if (date == current) null else current; openId = null; page = 0; render() }
                    }
                }, LayoutParams(0, dp(54), 1f))
            }
        }
        label("${days.values.flatten().distinctBy { it.id }.size} activities this month · ${days.size} marked days", muted = true)
        val jump = LinearLayout(context).apply { orientation = HORIZONTAL }.also(::addView)
        action("Today", jump) { month = YearMonth.now(zone); date = LocalDate.now(zone); openId = null; page = 0; render() }
        action("Refresh", jump) { reload() }
        if (entries.isEmpty()) label("No saved exercises yet. Import a Strava archive or an activity recording from Workouts → Import.")
        else if (days.isEmpty()) label("No saved activities match this month and filter. Blank days mean no saved recording, rather than confirmed inactivity.")
        date?.takeIf { YearMonth.from(it) == selectedMonth }?.let { selected -> renderDay(selected, days[selected].orEmpty()) }
    }
    private fun renderDay(selected: LocalDate, matches: List<WorkoutStore.Entry>) {
        var initializing = true
        val day = WorkoutDisclosure(context, selected.format(DateTimeFormatter.ofPattern("EEEE d MMMM")), "${matches.size} saved ${if (matches.size == 1) "activity" else "activities"}${sport?.let { " · $it" }.orEmpty()}") { open ->
            if (!initializing) {
                if (open) { date = selected; render() }
                else { date = null; openId = null; active?.close(); active = null }
            }
        }
        day.body.setPadding(0, 0, 0, dp(8))
        addView(day, LayoutParams(-1, -2).apply { topMargin = dp(14) }); day.setOpen(true)
        initializing = false
        if (matches.isEmpty()) { label("No saved exercises match this day and filter.", parent = day.body); return }
        val pages = ((matches.size + 39) / 40).coerceAtLeast(1); page = page.coerceIn(0, pages - 1)
        if (openId == null && matches.size == 1) openId = matches.single().id
        if (openId != null) matches.indexOfFirst { it.id == openId }.takeIf { it >= 0 }?.let { page = it / 40 }
        val disclosures = mutableListOf<WorkoutDisclosure>()
        matches.drop(page * 40).take(40).forEach { entry ->
            lateinit var card: WorkoutDisclosure
            card = WorkoutDisclosure(context, entry.name, "${WorkoutCalendar.sportLabel(entry.sport)} · ${stamp(entry.start)} to ${stamp(entry.end)}") { open ->
                if (open) {
                    disclosures.filter { it !== card }.forEach { it.setOpen(false) }
                    active?.close(); openId = entry.id
                    active = WorkoutComparisonPanel(context, scope, entry.id, selected, zone).also { card.body.addView(it); it.refresh() }
                } else {
                    card.body.removeAllViews()
                    if (openId == entry.id) { openId = null; active?.close(); active = null }
                }
            }
            card.body.setPadding(0, 0, 0, 0)
            disclosures += card; day.body.addView(card, LayoutParams(-1, -2).apply { topMargin = dp(12) })
            if (entry.id == openId) card.setOpen(true)
        }
        if (page > 0) action("Previous activities", day.body) { page--; openId = null; render() }
        if (page + 1 < pages) action("Next activities", day.body) { page++; openId = null; render() }
    }
    private fun stamp(time: Long) = DateTimeFormatter.ofPattern("d MMM HH:mm").withZone(zone).format(Instant.ofEpochMilli(time))
    private fun label(value: String, size: Float = 16f, muted: Boolean = false, parent: LinearLayout = this) = TextView(context).apply {
        text = value; textSize = size; setTextColor(if (muted) Brand.MUTED else Brand.TEXT); if (size > 17) typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(7), 0, dp(7))
    }.also(parent::addView)
    private fun action(value: String, parent: LinearLayout = this, click: () -> Unit) {
        parent.addView(Button(context).apply { text = value; Brand.style(this, false); setOnClickListener { click() } })
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
}
