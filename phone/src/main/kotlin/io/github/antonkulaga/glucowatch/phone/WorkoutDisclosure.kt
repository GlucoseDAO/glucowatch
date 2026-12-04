package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

internal class WorkoutDisclosure(context: Context, val title: String, subtitle: String,
                                 private val light: Boolean = false,
                                 private val changed: (Boolean) -> Unit = {}) : LinearLayout(context) {
    val body = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(14), 0, dp(14), dp(16)) }
    private val heading = TextView(context).apply {
        textSize = 20f; typeface = Typeface.DEFAULT_BOLD; setTextColor(if (light) ReportStyle.INK else Brand.TEXT)
        setPadding(dp(14), dp(14), dp(14), dp(8)); isClickable = true; isFocusable = true
        setOnClickListener { setOpen(!isOpen) }
    }
    var isOpen = false; private set
    init {
        orientation = VERTICAL
        background = GradientDrawable().apply { setColor(if (light) 0xfff3f3f3.toInt() else Brand.SURFACE); cornerRadius = dp(16).toFloat() }
        addView(heading)
        if (subtitle.isNotEmpty()) addView(TextView(context).apply {
            text = subtitle; textSize = 15f; setTextColor(if (light) ReportStyle.GREY else Brand.MUTED); setPadding(dp(14), 0, dp(14), dp(12))
        })
        addView(body); update()
    }
    fun setOpen(open: Boolean) { if (isOpen == open) return; isOpen = open; update(); changed(open) }
    private fun update() {
        heading.text = "$title  ${if (isOpen) "⌃" else "⌄"}"
        heading.contentDescription = "$title. ${if (isOpen) "Expanded" else "Collapsed"}"
        body.visibility = if (isOpen) View.VISIBLE else View.GONE
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
}
