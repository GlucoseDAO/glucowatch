package io.github.antonkulaga.glucowatch.phone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import glucowatch.core.DemoData
import glucowatch.core.HeartSample
import glucowatch.core.InsulinKind
import glucowatch.core.MyViewChoice
import glucowatch.core.MyViewCursor
import glucowatch.core.MyViewSeries
import glucowatch.core.MyViewSeriesData
import glucowatch.core.MyViewTrack
import glucowatch.core.Prediction
import glucowatch.core.StepInterval
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** My view's choices, kept apart from the source settings: order, ticks and the range. */
internal class MyViewStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("my-view", Context.MODE_PRIVATE)

    fun load() = MyViewChoice(
        order = MyViewChoice.decodeOrder(prefs.getString("order", null)),
        shown = MyViewChoice.decodeShown(prefs.getString("shown", null)),
    )

    fun save(choice: MyViewChoice) {
        prefs.edit().putString("order", MyViewChoice.encodeOrder(choice.order))
            .putString("shown", MyViewChoice.encodeShown(choice.shown)).apply()
    }

    var hours: Int
        get() = prefs.getInt("hours", 6).takeIf { it in RANGES } ?: 6
        set(value) { prefs.edit().putInt("hours", value).apply() }

    companion object { val RANGES = listOf(3, 6, 12, 24) }
}

/**
 * My view (issue #26), the lower part of Home: the tracks a person picked, stacked on one time axis with one
 * cursor, and the settings page where they are ticked and ordered. It draws what the dashboard has: the app's
 * own source, and the demo only when the app is on demo (D23), labelled DEMO as Home labels it. MainActivity
 * hands it the state, the forecast and the heart rate that Home's readout uses.
 */
@SuppressLint("ViewConstructor")
internal class MyViewPanel(context: Context, private val repository: PhoneRepository) : LinearLayout(context) {
    private val scope = MainScope()
    private val store = MyViewStore(context)
    private var choice = store.load()

    /** What the dashboard last read. A new reading puts the cursor back on now; a refresh with none leaves it. */
    var state: PhoneState? = null
        set(value) {
            if (value?.latest?.timeMillis != field?.latest?.timeMillis || value?.settings?.configurationKey != field?.settings?.configurationKey) cursorLive = true
            field = value
            if (isShown && page == "main") refresh()
        }
    var homeForecast: Prediction? = null
        set(value) { field = value; if (isShown && page == "main") refresh() }
    var homeHeart: List<HeartSample> = emptyList()
        set(value) { field = value; if (isShown && page == "main") refresh() }

    /** Told when the page inside changes, so the activity can hide its own back arrow on the settings page. */
    var onPageChanged: (settings: Boolean) -> Unit = {}
    /** Told when the Home screen choice changes, so the bottom bar renames its second tab. */
    var onHomeChanged: () -> Unit = {}

    private var page = "main"
    private val main = LinearLayout(context).apply { orientation = VERTICAL }
    private val settingsPage = LinearLayout(context).apply { orientation = VERTICAL; visibility = GONE }
    private val chart = MyViewChart(context)
    private val demoPill = TextView(context).apply {
        text = "DEMO"; textSize = 11f; typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.08f; setTextColor(Brand.MUTED)
        setPadding(dp(9), dp(4), dp(9), dp(4))
        background = GradientDrawable().apply { setColor(0); cornerRadius = dp(6).toFloat(); setStroke(dp(1).coerceAtLeast(1), Brand.MUTED) }
        contentDescription = "Demo data: made-up numbers"
    }
    private val readoutTime = TextView(context).apply { textSize = 13f; setTextColor(Brand.MUTED) }
    private val readoutValue = TextView(context).apply { textSize = 20f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT) }
    private val nowChip = chip("Now ›") { cursorLive = true; refresh() }.apply { contentDescription = "Back to now" }
    private val rangeRow = LinearLayout(context).apply { gravity = Gravity.CENTER; setPadding(0, dp(2), 0, 0) }
    private val trackRows = LinearLayout(context).apply { orientation = VERTICAL }
    private val clock = SimpleDateFormat("HH:mm", Locale.getDefault())
    private var loading: Job? = null
    /** Whether the cursor rests on now (the latest reading). It does until the person moves it. */
    private var cursorLive = true

    init {
        orientation = VERTICAL
        addView(main); addView(settingsPage)
        buildMain()
        buildSettings()
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    /** Home's small chip ("Now ›" over its chart): 12 sp bold white on a row-grey pill. */
    private fun chip(label: String, action: () -> Unit) = TextView(context).apply {
        text = label; textSize = 12f; setTextColor(Brand.TEXT); typeface = Typeface.DEFAULT_BOLD
        background = rounded(Brand.ROW, 12); setPadding(dp(11), dp(5), dp(11), dp(5))
        isClickable = true; isFocusable = true; setOnClickListener { action() }
    }

    // ---------------------------------------------------------------- main page

    private fun buildMain() {
        // Header as Home's "Glucose history": a 17 sp bold title, its chips on the right.
        main.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, dp(2))
            addView(TextView(context).apply { text = "My view"; textSize = 17f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT) })
            addView(demoPill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(8) })
            addView(View(context), LayoutParams(0, 1, 1f))
            addView(chip("Edit tracks") { showSettings() })
        })
        // Range as Home's period picker: plain words, the chosen one white and bold.
        MyViewStore.RANGES.forEach { hours ->
            rangeRow.addView(TextView(context).apply {
                text = "${hours}h"; tag = hours; textSize = 13f; gravity = Gravity.CENTER
                isClickable = true; contentDescription = "Show $hours hours"
                setOnClickListener { store.hours = hours; cursorLive = true; highlightRange(); refresh() }
            }, LayoutParams(0, dp(36), 1f))
        }
        main.addView(rangeRow)
        highlightRange()
        // What the cursor reads: the first ticked lane's value, and when the cursor is away from now, at which
        // time, in grey, with one tap back to now.
        main.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(2), 0, dp(8))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(readoutTime); addView(readoutValue)
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(nowChip)
        })
        chart.onCursor = { showCursor() }
        // Only the person's own tap or drag takes the cursor away from now; "Earlier" and "Later" follow from that.
        chart.onMoved = { cursorLive = false }
        main.addView(chart, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        main.addView(TextView(context).apply {
            text = "Touch or drag sideways to read every lane at one time."
            textSize = 13f; setTextColor(Brand.MUTED); setPadding(0, dp(6), 0, 0)
        })
    }

    private fun highlightRange() {
        for (i in 0 until rangeRow.childCount) {
            val child = rangeRow.getChildAt(i) as TextView
            val on = child.tag == store.hours
            child.setTextColor(if (on) Brand.TEXT else Brand.MUTED)
            child.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            child.isSelected = on
        }
    }

    private fun showCursor() {
        val at = chart.cursor
        val lane = MyViewCursor.primary(choice)
        val (text, color) = lane?.let { chart.value(it) } ?: ("—" to Brand.MUTED)
        readoutTime.text = (if (cursorLive) "Now · " else "Earlier, at ${clock.format(Date(at))} · ".takeIf { at <= chart.nowMillis }
            ?: "Later, at ${clock.format(Date(at))} · ") + (lane?.let(chart::laneTitle) ?: "No tracks")
        readoutTime.setTextColor(Brand.MUTED)
        readoutValue.text = text
        readoutValue.setTextColor(color)
        nowChip.visibility = if (cursorLive) INVISIBLE else VISIBLE
    }

    /** Called when Home is shown again (a tab switch, a return to the app): the cursor goes back to now. */
    fun shown() {
        cursorLive = true
        if (page == "main") refresh()
    }

    /** Back from the settings page; false when already on the main page. */
    fun back(): Boolean {
        if (page == "settings") { showMain(); return true }
        return false
    }

    fun showMain() {
        val wasSettings = page == "settings"
        page = "main"
        main.visibility = VISIBLE; settingsPage.visibility = GONE
        if (wasSettings) onPageChanged(false)
        refresh()
    }

    /** Reads what the lanes need (off the main thread for stored steps) and redraws. */
    fun refresh() {
        choice = store.load()
        val current = state ?: repository.state()
        demoPill.visibility = if (current.settings.demo) VISIBLE else GONE
        val now = System.currentTimeMillis()
        val hours = store.hours
        val start = now - hours * 3_600_000L
        val shown = choice.shown
        val forecast = homeForecast
        val heart = homeHeart
        loading?.cancel()
        loading = scope.launch {
            val series = try {
                withContext(Dispatchers.Default) { read(current, forecast, heart, shown, start, now) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("GlucoPhone", "My view could not read its tracks", e); MyViewSeriesData()
            }
            chart.choice = choice
            // The axis runs past now only as far as the forecast does (at most a fifth of the range).
            val forecastEnd = series.forecast?.points?.maxOfOrNull { it.timeMillis }
            val ahead = if (MyViewTrack.FORECAST in shown && MyViewTrack.GLUCOSE in shown && forecastEnd != null && forecastEnd > now)
                minOf(forecastEnd + 2 * 60_000L - now, hours * 3_600_000L / 5) else 0L
            chart.startMillis = start
            chart.endMillis = now + ahead
            chart.nowMillis = now
            chart.data = MyViewData(series, current.settings.unit)
            chart.cursor = if (cursorLive) MyViewCursor.resting(now, chart.startMillis, chart.endMillis) else chart.cursor
            showCursor()
        }
    }

    /** The app's own data, as Home has it: the demo's only when the app is on demo, which Home labels. */
    private suspend fun read(state: PhoneState, forecast: Prediction?, heart: List<HeartSample>, shown: Set<MyViewTrack>,
                             start: Long, now: Long): MyViewSeriesData {
        val logged = FoodLog(context).all()
        val steps = when {
            MyViewTrack.STEPS !in shown -> emptyList()
            state.settings.demo -> DemoData.steps(now, 26)
            !state.settings.connected -> emptyList()
            else -> withContext(Dispatchers.IO) {
                val read = PhoneTracks(context).source(state.settings, start, now).read("steps", start, now)
                MyViewSeries.stepBins(read.rows.mapNotNull { row -> row.value?.let { StepInterval(row.time, row.end ?: row.time, it) } }, start, now)
            }
        }
        return MyViewSeriesData(
            readings = state.readings,
            forecast = forecast,
            // The demo's heart rate is made for any time, so it follows the clock; a real one is what was read.
            heart = if (state.settings.demo) DemoData.heartRate(now, 26) else heart,
            steps = steps,
            meals = (state.treatments.filter { it.carbs > 0 }.map { it.timeMillis to it.carbs } +
                logged.filter { it.isMeal }.map { it.timeMillis to it.carbs }).sortedBy { it.first },
            doses = (state.treatments.filter { it.insulin > 0 && it.insulinKind == InsulinKind.BOLUS } +
                logged.filter { it.insulin > 0 && it.insulinKind == InsulinKind.BOLUS }
                    .map { glucowatch.core.Treatment(it.timeMillis, insulin = it.insulin, insulinKind = it.insulinKind) }).sortedBy { it.timeMillis },
        )
    }

    // ---------------------------------------------------------------- settings page

    private fun buildSettings() {
        settingsPage.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(PhoneChrome.back(context) { showMain() }, LayoutParams(dp(48), dp(48)))
            addView(TextView(context).apply { text = "My view settings"; textSize = 20f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT) })
        })
        settingsPage.addView(TextView(context).apply {
            text = "Tick the tracks to stack on one time axis. Drag ≡ to reorder."
            textSize = 13f; setTextColor(Brand.MUTED); setPadding(0, dp(6), 0, dp(10))
        })
        settingsPage.addView(trackRows)
        settingsPage.addView(TextView(context).apply {
            text = "The tracks show your own data from Connect. With demo data chosen there, they show made-up numbers, marked DEMO."
            textSize = 13f; setTextColor(Brand.MUTED); setPadding(0, dp(6), 0, 0)
        })
        settingsPage.addView(TextView(context).apply {
            text = "Home screen"; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT)
            setPadding(0, dp(16), 0, dp(4))
        })
        settingsPage.addView(android.widget.RadioGroup(context).apply {
            orientation = HORIZONTAL
            fun option(label: String) = android.widget.RadioButton(context).apply {
                id = View.generateViewId(); text = label; textSize = 15f; setTextColor(Brand.TEXT)
                buttonTintList = android.content.res.ColorStateList.valueOf(Brand.GREEN)
            }
            val glucose = option("Glucose"); val mine = option("My view")
            addView(glucose, LayoutParams(0, dp(48), 1f)); addView(mine, LayoutParams(0, dp(48), 1f))
            check(if (HomeScreen.isMyView(context)) mine.id else glucose.id)
            setOnCheckedChangeListener { _, checked -> HomeScreen.setMyView(context, checked == mine.id); onHomeChanged() }
        })
        settingsPage.addView(TextView(context).apply {
            text = "What the Home tab and the app open on. The other one stays in the bottom bar, right after Home."
            textSize = 13f; setTextColor(Brand.MUTED)
        })
        settingsPage.addView(Button(context).apply {
            text = "Show in My view"; Brand.style(this, true)
            setOnClickListener { showMain() }
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
    }

    private fun showSettings() {
        page = "settings"
        choice = store.load()
        fillTrackRows()
        main.visibility = GONE; settingsPage.visibility = VISIBLE
        onPageChanged(true)
    }

    private fun color(track: MyViewTrack) = when (track) {
        MyViewTrack.GLUCOSE -> Brand.GREEN
        MyViewTrack.HEART_RATE -> Brand.HEART
        MyViewTrack.STEPS -> Brand.MUTED
        MyViewTrack.MEALS -> Brand.CARBS
        MyViewTrack.INSULIN -> Brand.INSULIN
        MyViewTrack.FORECAST -> Brand.FORECAST
    }

    private val rowGap get() = dp(8)

    private fun fillTrackRows() {
        trackRows.removeAllViews()
        choice.order.forEach { track -> trackRows.addView(trackRow(track), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = rowGap }) }
    }

    /** A row as Home's action rows: row grey, 14 dp corners, 15 sp text. */
    @SuppressLint("ClickableViewAccessibility")
    private fun trackRow(track: MyViewTrack): View = LinearLayout(context).apply {
        tag = track
        gravity = Gravity.CENTER_VERTICAL; background = rounded(Brand.ROW, 14)
        setPadding(dp(2), dp(6), dp(8), dp(6))
        val row = this
        val handle = TextView(context).apply {
            text = "≡"; textSize = 24f; setTextColor(Brand.MUTED); gravity = Gravity.CENTER
            contentDescription = "Drag to reorder ${track.title}"
        }
        addView(handle, LayoutParams(dp(48), dp(48)))
        addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color(track)) } },
            LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(12) })
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            addView(TextView(context).apply { text = track.title; textSize = 15f; setTextColor(Brand.TEXT) })
            addView(TextView(context).apply { text = track.subtitle; textSize = 13f; setTextColor(Brand.MUTED) })
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(CheckBox(context).apply {
            isChecked = track in choice.shown
            contentDescription = "Show ${track.title}"
            buttonTintList = android.content.res.ColorStateList.valueOf(Brand.TEXT)
            setOnCheckedChangeListener { _, on ->
                choice = choice.copy(shown = if (on) choice.shown + track else choice.shown - track); store.save(choice)
            }
        })
        // Dragging the handle moves the row; it swaps with a neighbour once it has passed half of it.
        var lastY = 0f
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastY = event.rawY; row.parent?.requestDisallowInterceptTouchEvent(true)
                    row.elevation = dp(6).toFloat(); row.alpha = 0.9f
                }
                MotionEvent.ACTION_MOVE -> {
                    row.translationY += event.rawY - lastY; lastY = event.rawY
                    val index = trackRows.indexOfChild(row)
                    val below = trackRows.getChildAt(index + 1)
                    val above = if (index > 0) trackRows.getChildAt(index - 1) else null
                    if (below != null && row.translationY > (below.height + rowGap) / 2f) {
                        // Move the neighbour, never the dragged row: removing it would cancel this touch.
                        trackRows.removeViewAt(index + 1); trackRows.addView(below, index)
                        row.translationY -= below.height + rowGap
                    } else if (above != null && row.translationY < -(above.height + rowGap) / 2f) {
                        trackRows.removeViewAt(index - 1); trackRows.addView(above, index)
                        row.translationY += above.height + rowGap
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    row.animate().translationY(0f).setDuration(120).start()
                    row.elevation = 0f; row.alpha = 1f
                    val order = (0 until trackRows.childCount).map { trackRows.getChildAt(it).tag as MyViewTrack }
                    if (order != choice.order) { choice = choice.copy(order = order); store.save(choice) }
                }
            }
            true
        }
    }
}
