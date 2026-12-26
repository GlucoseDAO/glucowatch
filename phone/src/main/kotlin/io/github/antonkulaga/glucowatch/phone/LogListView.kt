package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import glucowatch.core.InsulinKind
import glucowatch.core.LogFollow
import glucowatch.core.Treatment
import glucowatch.core.formatAmount
import glucowatch.core.ExtendedLength
import glucowatch.core.isExtended
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One row: a meal or a dose logged on this phone ([logged], which a tap opens), or one the glucose or pump source
 * reported, which is only shown. Both are on the chart, so both are in its list.
 */
data class LogRow(val timeMillis: Long, val carbs: Double, val insulin: Double, val what: String, val logged: FoodEntry? = null)

/**
 * The rows of the phone's [log] and of what the source reported: its meals and the boluses the person gave. A loop's
 * automatic boluses stay on the chart alone, or they would fill the list; so do the basal pulses. What was logged here
 * and also reported is one row, the logged one, which can be opened.
 */
fun logRows(log: List<FoodEntry>, reported: List<Treatment>, source: String): List<LogRow> =
    (log.map { entry ->
        val insulin = if (entry.insulin > 0) (if (entry.insulinKind == InsulinKind.BASAL) "Basal" else "Bolus") else null
        val name = entry.note.ifEmpty { entry.label }.ifEmpty { if (entry.isMeal) "Meal" else "" }
        LogRow(entry.timeMillis, entry.carbs, entry.insulin, listOfNotNull(insulin, name.ifEmpty { null }).joinToString(" · "), entry)
    } + LogFollow.reported(reported, log.map { Treatment(it.timeMillis, it.insulin, it.carbs, insulinKind = it.insulinKind) }).flatMap {
        val plan = it.plan
        // The pump has said nothing yet of what it gave: both parts stand here as they were set.
        if (plan != null && plan.minutes == null && it.insulin <= 0) return@flatMap listOfNotNull(
            plan.direct.takeIf { d -> d > 0 }?.let { d -> LogRow(it.timeMillis, 0.0, d, "set · $source") },
            LogRow(it.timeMillis, it.carbs, plan.units, "set, extended, running · $source"))
        val what = listOfNotNull(if (it.carbs > 0) "Meal" else null, if (it.isExtended) (it.plan?.let { p -> "of ${formatAmount(p.units)} U, extended" } ?: "Extended, " + when (it.length) {
            ExtendedLength.UNKNOWN -> "length unknown"
            ExtendedLength.SEEN -> "about ${formatAmount(it.durationMinutes ?: 0.0, 0)} min"
            null -> "${formatAmount(it.durationMinutes ?: 0.0, 0)} min"
        }) else if (it.insulin > 0) "Bolus" else null).joinToString(", ")
        listOf(LogRow(it.timeMillis, it.carbs, it.insulin, "$what · $source"))
    }).sortedByDescending { it.timeMillis }

/**
 * Home's list of meals and insulin (D46, #47): newest first, scrolled up and down by hand, and moved to the chart's
 * hours when the chart is dragged. Entries outside those hours are grey. Hours with nothing logged say so instead of
 * showing the nearest entry. Every row has one height, so a row's place is known without asking the layout; a ListView
 * lost the move when its rows were redrawn in the same step.
 */
class LogListView(context: Context) : FrameLayout(context) {
    var onTapped: (LogRow) -> Unit = {}
    /**
     * Told when the person scrolls the list by hand: the time the chart should go to, or null for now (Livia,
     * 2026-12-25: "if i scroll the list the graph moves as well"). Not told when the list moves for the chart.
     */
    var onScrolledByHand: (Long?) -> Unit = {}

    private var entries = emptyList<LogRow>()
    /** At large text a row has two lines, the time and the name above the amount, so that no dose is cut off. */
    private val tall = resources.configuration.fontScale > 1.25f
    // Measured from the rows' own text size: Android enlarges big sizes less than small ones, so a height in sp falls short.
    private val rowHeight = maxOf(px(48f, TypedValue.COMPLEX_UNIT_DIP),
        px(12f, TypedValue.COMPLEX_UNIT_DIP) + (px(TEXT_SP, TypedValue.COMPLEX_UNIT_SP) * 1.4f * (if (tall) 2 else 1)).toInt())
    private val gap = px(1f, TypedValue.COMPLEX_UNIT_DIP)
    private val step = rowHeight + gap
    /** Where to stand once the rows are laid out, in pixels. */
    private var pending: Int? = null
    /** True while the list places itself (for the chart or after a refresh), so that the chart is not moved back. */
    private var placing = false

    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        dividerDrawable = GradientDrawable().apply { setColor(Brand.BACKGROUND); setSize(0, gap) }
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
    }
    private val scroll = ScrollView(context).apply {
        overScrollMode = View.OVER_SCROLL_NEVER
        isScrollbarFadingEnabled = false
        // The page scrolls too: the list takes the drag first, and the page goes on where the list ends.
        isNestedScrollingEnabled = true
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        setOnScrollChangeListener { _, _, y, _, _ -> if (!placing) handScrolled(y) }
    }
    private val nothing = TextView(context).apply { textSize = 15f; setTextColor(Brand.MUTED); gravity = Gravity.CENTER }

    init {
        background = GradientDrawable().apply { setColor(Brand.ROW); cornerRadius = px(14f, TypedValue.COMPLEX_UNIT_DIP).toFloat() }
        clipToOutline = true
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(nothing, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /**
     * Shows [rows], newest first, and the hours the chart shows now. The list moves when the chart was [moved]. A refresh
     * keeps the entry the person scrolled to in its place, also when newer ones came in above it.
     */
    fun show(rows: List<LogRow>, window: LongRange, live: Boolean, moved: Boolean) {
        val top = LogFollow.top(rows.map { it.timeMillis }, window, live)
        val before = entries
        val wasEmpty = scroll.visibility != View.VISIBLE
        val at = pending ?: scroll.scrollY
        entries = rows
        scroll.visibility = if (top == null) View.INVISIBLE else View.VISIBLE
        nothing.visibility = if (top == null) View.VISIBLE else View.GONE
        nothing.text = if (rows.isEmpty()) "No meals or insulin yet" else "No info for these hours"
        while (column.childCount > rows.size) column.removeViewAt(column.childCount - 1)
        while (column.childCount < rows.size) column.addView(row())
        val words = !moved || rows != before
        rows.forEachIndexed { i, entry -> fill(column.getChildAt(i), entry, live || entry.timeMillis in window, words) }
        // Room below the last entry, so that any entry can stand at the top when the chart moves back to it.
        column.setPadding(0, 0, 0, if (live) 0 else (ROWS - 1) * step)
        if (top == null) return
        pending = if (moved || wasEmpty) top * step else LogFollow.kept(before.map { it.timeMillis }, rows.map { it.timeMillis }, at / step) * step + at % step
        // A fling would carry the list on from its old place. The first call may start an empty glide there; the second ends it.
        if (moved) { placing = true; try { repeat(2) { scroll.smoothScrollBy(0, 0) } } finally { placing = false } }
        requestLayout()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        // Laying out may also clamp the scroll (the room below the last entry changes): neither is the person's.
        placing = true
        try {
            super.onLayout(changed, left, top, right, bottom)
            pending?.let { scroll.scrollTo(0, it) }
            pending = null
        } finally { placing = false }
    }

    private fun handScrolled(y: Int) {
        if (entries.isEmpty() || scroll.visibility != View.VISIBLE) return
        onScrolledByHand(LogFollow.scrolledTo(entries.map { it.timeMillis }, y / step, (y % step).toFloat() / step))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(ROWS * step - gap, MeasureSpec.EXACTLY))

    private class Cells(val time: TextView, val amount: TextView, val what: TextView)

    private fun row() = LinearLayout(context).apply {
        layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, rowHeight)
        val side = px(14f, TypedValue.COMPLEX_UNIT_DIP)
        setPadding(side, 0, side, 0)
        val pressed = TypedValue().also { context.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }
        setBackgroundResource(pressed.resourceId)
        setOnClickListener { entries.getOrNull(column.indexOfChild(it))?.let(onTapped) }
        fun cell() = TextView(context).apply { textSize = TEXT_SP; maxLines = 1; setPadding(0, 0, px(10f, TypedValue.COMPLEX_UNIT_DIP), 0) }
        val wrap = LayoutParams.WRAP_CONTENT
        // The time and the amount are never cut: only the name gives way.
        val cells = Cells(cell(), cell().apply { typeface = Typeface.DEFAULT_BOLD }, cell().apply { ellipsize = TextUtils.TruncateAt.END })
        if (tall) {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(context).apply {
                addView(cells.time, LinearLayout.LayoutParams(wrap, wrap)); addView(cells.what, LinearLayout.LayoutParams(0, wrap, 1f))
            })
            addView(cells.amount, LinearLayout.LayoutParams(wrap, wrap))
        } else {
            gravity = Gravity.CENTER_VERTICAL
            cells.time.minWidth = px(88f, TypedValue.COMPLEX_UNIT_DIP); cells.amount.minWidth = px(96f, TypedValue.COMPLEX_UNIT_DIP)
            addView(cells.time, LinearLayout.LayoutParams(wrap, wrap)); addView(cells.amount, LinearLayout.LayoutParams(wrap, wrap))
            addView(cells.what, LinearLayout.LayoutParams(0, wrap, 1f))
        }
        tag = cells
    }

    /** Every step of a drag comes here with the same rows: then only the colours that differ are set, not the [words]. */
    private fun fill(row: View, entry: LogRow, here: Boolean, words: Boolean) {
        val cells = row.tag as Cells
        fun TextView.put(text: String) { if (this.text.toString() != text) this.text = text }
        if (words) { cells.time.put(time(entry.timeMillis)); cells.amount.put(amount(entry)); cells.what.put(entry.what) }
        val color = if (here) Brand.TEXT else Brand.MUTED
        if (cells.time.currentTextColor != Brand.MUTED) cells.time.setTextColor(Brand.MUTED)
        for (cell in listOf(cells.amount, cells.what)) if (cell.currentTextColor != color) cell.setTextColor(color)
    }

    private fun time(at: Long): String = SimpleDateFormat(
        if (DateUtils.isToday(at)) "HH:mm" else if (System.currentTimeMillis() - at < 6 * DateUtils.DAY_IN_MILLIS) "EEE HH:mm" else "d MMM HH:mm",
        Locale.getDefault()).format(Date(at))

    private fun amount(entry: LogRow): String = listOfNotNull(
        entry.carbs.takeIf { it > 0 }?.let { "${formatAmount(it, 0)} g" },
        entry.insulin.takeIf { it > 0 }?.let { "${formatAmount(it, 2)} U" },
    ).joinToString(" · ").ifEmpty { "—" }

    private fun px(n: Float, unit: Int) = TypedValue.applyDimension(unit, n, resources.displayMetrics).toInt()

    private companion object {
        /** Three entries at once, as on the picture Livia was shown. */
        const val ROWS = 3
        const val TEXT_SP = 15f
    }
}
