package glucowatch.alerts

import android.content.Context
import android.graphics.Typeface
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import glucowatch.core.GlucosePalette

/** A whole-row disclosure with a clear title/summary hierarchy and a removable body. */
class AlarmSection(context: Context, val title: String, private val expanded: (AlarmSection) -> Unit) : LinearLayout(context) {
    val body = LinearLayout(context).apply { orientation = VERTICAL }
    private val round = resources.configuration.isScreenRound
    private val summary = TextView(context).apply {
        textSize = if (round) 13f else 15f; setTextColor(GlucosePalette.GREY)
        maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        setPadding(0, dp(4), 0, 0)
    }
    private val arrow = TextView(context).apply {
        textSize = 22f; setTextColor(GlucosePalette.GREY); text = "⌄"
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val header: LinearLayout
    var isExpanded = false
        private set

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply { setColor(0xff141414.toInt()); cornerRadius = dp(18).toFloat() }
        val padding = dp(if (round) 10 else 16)
        header = LinearLayout(context).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(64)
            setPadding(padding, dp(14), padding, dp(14)); isClickable = true; isFocusable = true
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(TextView(context).apply {
                    text = title; textSize = if (round) 18f else 22f
                    typeface = Typeface.DEFAULT_BOLD; setTextColor(GlucosePalette.WHITE)
                })
                addView(summary)
            }, LayoutParams(0, -2, 1f))
            addView(arrow, LayoutParams(-2, -2).apply { leftMargin = dp(8) })
            setOnClickListener {
                setExpanded(!isExpanded)
                if (isExpanded) {
                    expanded(this@AlarmSection)
                    // Collapsing a preceding row changes this row's position. Keep its opening
                    // and first controls visible after that layout, including on a round screen.
                    this@AlarmSection.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                            this@AlarmSection.removeOnLayoutChangeListener(this)
                            if (isExpanded) this@AlarmSection.requestRectangleOnScreen(
                                Rect(0, 0, v.width, minOf(v.height, (resources.displayMetrics.heightPixels * .55).toInt())), true)
                        }
                    })
                    this@AlarmSection.requestLayout()
                }
            }
        }
        addView(header)
        body.setPadding(padding, 0, padding, dp(16)); body.visibility = View.GONE
        addView(body, LayoutParams(-1, -2))
        updateDescription()
    }

    fun summary(value: String) { summary.text = value; updateDescription() }
    fun setExpanded(value: Boolean) {
        isExpanded = value; body.visibility = if (value) View.VISIBLE else View.GONE
        arrow.text = if (value) "⌃" else "⌄"; updateDescription()
    }
    private fun updateDescription() { header.contentDescription = "$title. ${summary.text}. ${if (isExpanded) "Expanded" else "Collapsed"}" }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
