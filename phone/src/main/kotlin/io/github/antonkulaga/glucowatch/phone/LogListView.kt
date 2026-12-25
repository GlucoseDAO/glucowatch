package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import glucowatch.core.InsulinKind
import glucowatch.core.LogFollow
import glucowatch.core.Treatment
import glucowatch.core.formatAmount
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One row: a meal or a dose logged on this phone ([logged], which a tap opens), or one the glucose or pump source
 * reported, which is only shown. Both are on the chart, so both are in its list.
 */
data class LogRow(val timeMillis: Long, val carbs: Double, val insulin: Double, val what: String, val logged: FoodEntry? = null)

/** The rows of the phone's [log] and of what the source reported: its meals and boluses, without the basal pulses. */
fun logRows(log: List<FoodEntry>, reported: List<Treatment>, source: String): List<LogRow> =
    (log.map { entry ->
        val insulin = if (entry.insulin > 0) (if (entry.insulinKind == InsulinKind.BASAL) "Basal" else "Bolus") else null
        val name = entry.note.ifEmpty { entry.label }.ifEmpty { if (entry.isMeal) "Meal" else "" }
        LogRow(entry.timeMillis, entry.carbs, entry.insulin, listOfNotNull(insulin, name.ifEmpty { null }).joinToString(" · "), entry)
    } + reported.filter { it.carbs > 0 || it.isBolus && it.insulin > 0 }.map {
        val bolus = it.isBolus && it.insulin > 0
        val what = listOfNotNull(if (it.carbs > 0) "Meal" else null, if (bolus) (if (it.automatic) "Auto bolus" else "Bolus") else null).joinToString(", ")
        LogRow(it.timeMillis, it.carbs, if (bolus) it.insulin else 0.0, "$what · $source")
    }).sortedByDescending { it.timeMillis }

/**
 * Home's list of meals and insulin (D46, #47): newest first, scrolled up and down by hand,
 * and moved to the chart's hours when the chart is dragged. Entries outside those hours are grey. Hours with nothing
 * logged say so instead of showing the nearest entry.
 */
class LogListView(context: Context) : FrameLayout(context) {
    var onTapped: (LogRow) -> Unit = {}

    private var entries = emptyList<LogRow>()
    private var window = LongRange.EMPTY
    private var live = true
    private val rowHeight = maxOf(px(48f, TypedValue.COMPLEX_UNIT_DIP), px(40f, TypedValue.COMPLEX_UNIT_SP))

    private val adapter = object : BaseAdapter() {
        override fun getCount() = entries.size
        override fun getItem(position: Int) = entries[position]
        override fun getItemId(position: Int) = entries[position].timeMillis
        override fun hasStableIds() = true
        override fun getView(position: Int, old: View?, parent: ViewGroup): View =
            ((old as? LinearLayout) ?: row()).also { fill(it, entries[position]) }
    }

    private val list = ListView(context).apply {
        this.adapter = this@LogListView.adapter
        divider = ColorDrawable(Brand.BACKGROUND)
        dividerHeight = px(1f, TypedValue.COMPLEX_UNIT_DIP)
        clipToPadding = false
        overScrollMode = View.OVER_SCROLL_NEVER
        isScrollbarFadingEnabled = false
        // The page scrolls too: the list takes the drag first, and the page goes on where the list ends.
        isNestedScrollingEnabled = true
        setOnItemClickListener { _, _, position, _ -> entries.getOrNull(position)?.let(onTapped) }
    }

    private val nothing = TextView(context).apply { textSize = 15f; setTextColor(Brand.MUTED); gravity = Gravity.CENTER }

    init {
        background = GradientDrawable().apply { setColor(Brand.ROW); cornerRadius = px(14f, TypedValue.COMPLEX_UNIT_DIP).toFloat() }
        clipToOutline = true
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(nothing, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /**
     * Shows [rows], newest first, and the hours the chart shows now. The list moves only when the chart was [moved] or the entries
     * changed: a refresh each minute must not pull it from where the person scrolled it.
     */
    fun show(rows: List<LogRow>, window: LongRange, live: Boolean, moved: Boolean) {
        val changed = rows != entries
        entries = rows
        this.window = window
        this.live = live
        val top = LogFollow.top(rows.map { it.timeMillis }, window, live)
        list.visibility = if (top == null) View.INVISIBLE else View.VISIBLE
        nothing.visibility = if (top == null) View.VISIBLE else View.GONE
        nothing.text = if (rows.isEmpty()) "No meals or insulin yet" else "No info for these hours"
        // Room below the last entry, so that any entry can stand at the top when the chart moves back to it.
        list.setPadding(0, 0, 0, if (live) 0 else (ROWS - 1) * (rowHeight + list.dividerHeight))
        if (changed) adapter.notifyDataSetChanged()
        // The rows on screen take their new colour in place: telling the list that its data changed would make it go
        // back to where it stood, and drop the move below.
        else for (i in 0 until list.childCount) entries.getOrNull(list.firstVisiblePosition + i)?.let { fill(list.getChildAt(i) as LinearLayout, it) }
        if (top != null && (moved || changed)) list.setSelectionFromTop(top, 0)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(ROWS * rowHeight + (ROWS - 1) * list.dividerHeight, MeasureSpec.EXACTLY))

    private fun row() = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = rowHeight
        layoutParams = android.widget.AbsListView.LayoutParams(LayoutParams.MATCH_PARENT, rowHeight)
        val side = px(14f, TypedValue.COMPLEX_UNIT_DIP)
        setPadding(side, 0, side, 0)
        fun cell(weight: Float, bold: Boolean = false) = addView(TextView(context).apply {
            textSize = 15f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, px(8f, TypedValue.COMPLEX_UNIT_DIP), 0)
        }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, weight))
        cell(1.15f); cell(1f, bold = true); cell(1.6f)
    }

    private fun fill(row: LinearLayout, entry: LogRow) {
        val here = live || entry.timeMillis in window
        val texts = listOf(time(entry.timeMillis), amount(entry), entry.what)
        texts.forEachIndexed { i, text ->
            (row.getChildAt(i) as TextView).apply { this.text = text; setTextColor(if (here && i > 0) Brand.TEXT else Brand.MUTED) }
        }
    }

    private fun time(at: Long): String = SimpleDateFormat(
        if (DateUtils.isToday(at)) "HH:mm" else if (System.currentTimeMillis() - at < 6 * DateUtils.DAY_IN_MILLIS) "EEE HH:mm" else "d MMM HH:mm",
        Locale.getDefault()).format(Date(at))

    private fun amount(entry: LogRow): String = listOfNotNull(
        entry.carbs.takeIf { it > 0 }?.let { "${formatAmount(it, 0)} g" },
        entry.insulin.takeIf { it > 0 }?.let { "${formatAmount(it, 1)} U" },
    ).joinToString(" · ").ifEmpty { "—" }

    private fun px(n: Float, unit: Int) = TypedValue.applyDimension(unit, n, resources.displayMetrics).toInt()

    private companion object {
        /** Three entries at once, as on the picture Livia was shown. */
        const val ROWS = 3
    }
}
