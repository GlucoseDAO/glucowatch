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
import android.widget.Switch
import android.widget.TextView
import glucowatch.core.DemoData
import glucowatch.core.InsulinKind
import glucowatch.core.MyViewChoice
import glucowatch.core.MyViewSeries
import glucowatch.core.MyViewTrack
import glucowatch.core.Prediction
import glucowatch.core.HeartSample
import glucowatch.core.StepInterval
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** My view's choices, kept apart from the source settings: order, ticks, demo, and the range. */
internal class MyViewStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("my-view", Context.MODE_PRIVATE)

    /** Demo data is on by default only while the app has no source of its own: a real source is not replaced unasked. */
    fun load(settings: PhoneSettings) = MyViewChoice(
        order = MyViewChoice.decodeOrder(prefs.getString("order", null)),
        shown = MyViewChoice.decodeShown(prefs.getString("shown", null)),
        demo = prefs.getBoolean("demo", settings.demo || !settings.connected),
    )

    fun save(choice: MyViewChoice) {
        prefs.edit().putString("order", MyViewChoice.encodeOrder(choice.order))
            .putString("shown", MyViewChoice.encodeShown(choice.shown))
            .putBoolean("demo", choice.demo).apply()
    }

    var hours: Int
        get() = prefs.getInt("hours", 6).takeIf { it in RANGES } ?: 6
        set(value) { prefs.edit().putInt("hours", value).apply() }

    companion object { val RANGES = listOf(3, 6, 12, 24) }
}

/**
 * The My view tab (issue #26): the tracks a person picked, stacked on one time axis with one cursor, and the
 * settings page where they are ticked and ordered. MainActivity hands it the dashboard's state, forecast and
 * heart rate; with "Use demo data" on it draws the demo's own, which needs no account and no network.
 */
@SuppressLint("UseSwitchCompatOrMaterialCode", "ViewConstructor")
internal class MyViewPanel(context: Context, private val repository: PhoneRepository) : LinearLayout(context) {
    private val scope = MainScope()
    private val store = MyViewStore(context)
    private val settingsStore = PhoneSettingsStore(context)
    private var choice = store.load(settingsStore.load())

    /** What the dashboard last read; null until its first render. */
    var state: PhoneState? = null
        set(value) { field = value; if (isShown && page == "main") refresh() }
    var homeForecast: Prediction? = null
        set(value) { field = value; if (isShown && page == "main" && !choice.demo) refresh() }
    var homeHeart: List<HeartSample> = emptyList()
        set(value) { field = value; if (isShown && page == "main" && !choice.demo) refresh() }

    private var page = "main"
    private val main = LinearLayout(context).apply { orientation = VERTICAL }
    private val settingsPage = LinearLayout(context).apply { orientation = VERTICAL; visibility = GONE }
    private val chart = MyViewChart(context)
    private val value = TextView(context).apply { textSize = 40f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT) }
    private val valueUnit = TextView(context).apply { textSize = 14f; setTextColor(Brand.MUTED); setPadding(dp(6), 0, dp(8), dp(8)) }
    private val valueState = TextView(context).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.06f; setPadding(0, 0, 0, dp(8)) }
    private val cursorLabel = TextView(context).apply { textSize = 13f; setTextColor(Brand.MUTED); gravity = Gravity.END; setPadding(0, 0, 0, dp(9)) }
    private val demoLabel = TextView(context).apply { text = "Demo data"; textSize = 13f; setTextColor(Brand.MUTED); gravity = Gravity.END or Gravity.CENTER_VERTICAL }
    private val rangeRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val trackRows = LinearLayout(context).apply { orientation = VERTICAL }
    private val clock = SimpleDateFormat("HH:mm", Locale.getDefault())
    private var loading: Job? = null
    /** Whether the cursor follows "now" (it does until the person moves it). */
    private var cursorLive = true

    init {
        orientation = VERTICAL
        addView(main); addView(settingsPage)
        buildMain()
        buildSettings()
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    // ---------------------------------------------------------------- main page

    private fun buildMain() {
        main.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, dp(4))
            addView(TextView(context).apply { text = "My view"; textSize = 24f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT) },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(Button(context).apply {
                text = "Edit tracks"; Brand.style(this, true); minHeight = dp(40); minimumHeight = dp(40)
                setOnClickListener { showSettings() }
            })
        })
        MyViewStore.RANGES.forEach { hours ->
            rangeRow.addView(TextView(context).apply {
                text = "${hours}h"; tag = hours; textSize = 13f; gravity = Gravity.CENTER
                setPadding(dp(14), dp(7), dp(14), dp(7)); isClickable = true; contentDescription = "Show $hours hours"
                setOnClickListener { store.hours = hours; cursorLive = true; highlightRange(); refresh() }
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(6) })
        }
        rangeRow.addView(demoLabel, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        main.addView(rangeRow)
        highlightRange()
        main.addView(LinearLayout(context).apply {
            gravity = Gravity.BOTTOM; setPadding(0, dp(6), 0, dp(6))
            addView(value); addView(valueUnit); addView(valueState)
            addView(cursorLabel, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        })
        chart.onCursor = { at -> showCursor(at) }
        main.addView(chart, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        main.addView(TextView(context).apply {
            text = "Touch or drag sideways to move the cursor through every lane. For information only; not a medical device."
            textSize = 12f; setTextColor(Brand.MUTED); setPadding(0, dp(10), 0, 0)
        })
    }

    private fun highlightRange() {
        for (i in 0 until rangeRow.childCount) {
            val chip = rangeRow.getChildAt(i)
            if (chip !is TextView || chip.tag !is Int) continue
            val on = chip.tag == store.hours
            chip.background = rounded(if (on) Brand.ROW else Brand.SURFACE, 16)
            chip.setTextColor(if (on) Brand.TEXT else Brand.MUTED)
            chip.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            chip.isSelected = on
        }
    }

    private fun showCursor(at: Long) {
        cursorLive = at >= chart.nowMillis - 60_000L && at <= chart.nowMillis + 60_000L
        cursorLabel.text = "cursor ${clock.format(Date(at))}"
        val glucose = chart.glucoseAtCursor()
        val unit = chart.data.unit
        if (glucose == null) {
            value.text = "—"; value.setTextColor(Brand.MUTED); valueUnit.text = unit.label; valueState.text = ""
            return
        }
        val (mgdl, predicted) = glucose
        val color = if (predicted) Brand.FORECAST else Brand.glucoseColor(mgdl.toInt())
        value.text = unit.format(mgdl); value.setTextColor(color)
        valueUnit.text = unit.label
        valueState.text = when {
            predicted -> "FORECAST"
            mgdl < Brand.TARGET_LOW -> "LOW"
            mgdl > Brand.TARGET_HIGH -> "HIGH"
            else -> "IN RANGE"
        }
        valueState.setTextColor(color)
    }

    /** Called when the tab opens. */
    fun shown() { if (page == "main") refresh() }

    /** Back from the settings page; false when already on the main page. */
    fun back(): Boolean {
        if (page == "settings") { showMain(); return true }
        return false
    }

    fun showMain() {
        page = "main"
        main.visibility = VISIBLE; settingsPage.visibility = GONE
        refresh()
    }

    /** Reads what the lanes need (off the main thread for stored steps) and redraws. */
    fun refresh() {
        choice = store.load(settingsStore.load())
        demoLabel.visibility = if (choice.demo) VISIBLE else INVISIBLE
        val current = state ?: repository.state()
        val now = System.currentTimeMillis()
        val hours = store.hours
        val ahead = if (MyViewTrack.FORECAST in choice.shown && MyViewTrack.GLUCOSE in choice.shown) hours * 3_600_000L / 5 else 0L
        val start = now - hours * 3_600_000L
        val end = now + ahead
        val demo = choice.demo
        val shown = choice.shown
        loading?.cancel()
        loading = scope.launch {
            val data = try {
                withContext(Dispatchers.Default) { read(current, demo, shown, start, end, now) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("GlucoPhone", "My view could not read its tracks", e); MyViewData(unit = current.settings.unit)
            }
            chart.choice = choice
            // The axis runs past now only as far as the forecast does (at most a fifth of the range), so the
            // cursor can be dragged from history into forecast time and never into an empty stretch.
            val forecastEnd = data.forecast?.points?.maxOfOrNull { it.timeMillis }
            chart.startMillis = start
            chart.endMillis = if (ahead > 0 && forecastEnd != null && forecastEnd > now) minOf(end, forecastEnd + 2 * 60_000L) else now
            chart.nowMillis = data.readings.lastOrNull()?.timeMillis?.coerceAtMost(now) ?: now
            chart.data = data
            chart.cursor = if (cursorLive) chart.nowMillis else chart.cursor
        }
    }

    private suspend fun read(state: PhoneState, demo: Boolean, shown: Set<MyViewTrack>, start: Long, end: Long, now: Long): MyViewData {
        val unit = state.settings.unit
        if (demo) {
            val readings = DemoData.readings(now, 26)
            val treatments = DemoData.treatments(now, 26)
            val forecast = if (MyViewTrack.FORECAST !in shown) null
                else if (state.settings.demo) homeForecast ?: repository.forecast(state, repository.defaultForecastMinutes(state))
                else repository.forecast(state.copy(readings = readings, treatments = treatments, therapy = glucowatch.core.ForecastTherapy()), repository.defaultForecastMinutes(state))
            return MyViewData(readings, forecast, DemoData.heartRate(now, 26), DemoData.steps(now, 26),
                treatments.filter { it.carbs > 0 }.map { it.timeMillis to it.carbs },
                treatments.filter { it.insulin > 0 && it.insulinKind == InsulinKind.BOLUS }, unit)
        }
        val logged = FoodLog(context).all()
        val steps = if (MyViewTrack.STEPS !in shown) emptyList() else withContext(Dispatchers.IO) {
            val read = PhoneTracks(context).source(state.settings, start, end).read("steps", start, end)
            MyViewSeries.stepBins(read.rows.mapNotNull { row -> row.value?.let { StepInterval(row.time, row.end ?: row.time, it) } }, start, end)
        }
        return MyViewData(
            readings = state.readings,
            forecast = homeForecast,
            heart = homeHeart,
            steps = steps,
            meals = (state.treatments.filter { it.carbs > 0 }.map { it.timeMillis to it.carbs } +
                logged.filter { it.isMeal }.map { it.timeMillis to it.carbs }).sortedBy { it.first },
            doses = (state.treatments.filter { it.insulin > 0 && it.insulinKind == InsulinKind.BOLUS } +
                logged.filter { it.insulin > 0 && it.insulinKind == InsulinKind.BOLUS }
                    .map { glucowatch.core.Treatment(it.timeMillis, insulin = it.insulin, insulinKind = it.insulinKind) }).sortedBy { it.timeMillis },
            unit = unit,
        )
    }

    // ---------------------------------------------------------------- settings page

    private lateinit var demoSwitch: Switch

    private fun buildSettings() {
        settingsPage.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(PhoneChrome.back(context) { showMain() }, LayoutParams(dp(44), dp(44)))
            addView(TextView(context).apply { text = "My view settings"; textSize = 20f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT) })
        })
        settingsPage.addView(TextView(context).apply {
            text = "Tick the tracks to stack on one time axis. Drag ≡ to reorder."
            textSize = 13f; setTextColor(Brand.MUTED); setPadding(dp(4), dp(4), 0, dp(10))
        })
        settingsPage.addView(trackRows)
        demoSwitch = Switch(context).apply {
            setOnCheckedChangeListener { _, on -> if (on != choice.demo) { choice = choice.copy(demo = on); store.save(choice) } }
        }
        settingsPage.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; background = rounded(Brand.ROW, 14)
            setPadding(dp(14), dp(10), dp(10), dp(10))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(TextView(context).apply { text = "Use demo data"; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT) })
                addView(TextView(context).apply { text = "Works offline, no account. Made-up numbers."; textSize = 12f; setTextColor(Brand.MUTED) })
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(demoSwitch)
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        settingsPage.addView(Button(context).apply {
            text = "Show in My view"; Brand.style(this, true); setTextColor(Brand.GREEN); typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { showMain() }
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(54)).apply { topMargin = dp(16) })
    }

    private fun showSettings() {
        page = "settings"
        choice = store.load(settingsStore.load())
        fillTrackRows()
        demoSwitch.isChecked = choice.demo
        main.visibility = GONE; settingsPage.visibility = VISIBLE
        (parent?.parent?.parent as? android.widget.ScrollView)?.scrollTo(0, 0)
    }

    private fun color(track: MyViewTrack) = when (track) {
        MyViewTrack.GLUCOSE -> Brand.GREEN
        MyViewTrack.HEART_RATE -> Brand.HEART
        MyViewTrack.STEPS -> Brand.MUTED
        MyViewTrack.MEALS -> Brand.CARBS
        MyViewTrack.INSULIN -> Brand.INSULIN
        MyViewTrack.FORECAST -> Brand.FORECAST
    }

    private val rowGap get() = dp(6)

    private fun fillTrackRows() {
        trackRows.removeAllViews()
        choice.order.forEach { track -> trackRows.addView(trackRow(track), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = rowGap }) }
    }

    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    private fun trackRow(track: MyViewTrack): View = LinearLayout(context).apply {
        tag = track
        gravity = Gravity.CENTER_VERTICAL; background = rounded(Brand.ROW, 14)
        setPadding(dp(4), dp(8), dp(8), dp(8))
        val row = this
        val handle = TextView(context).apply {
            text = "≡"; textSize = 24f; setTextColor(Brand.MUTED); gravity = Gravity.CENTER
            contentDescription = "Drag to reorder ${track.title}"
        }
        addView(handle, LayoutParams(dp(44), dp(44)))
        addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color(track)) } },
            LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(12) })
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            addView(TextView(context).apply { text = track.title; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT) })
            addView(TextView(context).apply { text = track.subtitle; textSize = 12f; setTextColor(Brand.MUTED) })
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(CheckBox(context).apply {
            isChecked = track in choice.shown
            contentDescription = "Show ${track.title}"
            buttonTintList = android.content.res.ColorStateList.valueOf(Brand.GREEN)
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

    override fun onDetachedFromWindow() { scope.cancel(); super.onDetachedFromWindow() }
}
