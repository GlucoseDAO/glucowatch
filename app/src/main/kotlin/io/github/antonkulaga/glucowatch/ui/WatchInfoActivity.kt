package io.github.antonkulaga.glucowatch.ui

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.antonkulaga.glucowatch.BuildConfig
import io.github.antonkulaga.glucowatch.R
import io.github.antonkulaga.glucowatch.extras.PhoneExtras
import io.github.antonkulaga.glucowatch.extras.WatchExtras

/**
 * Which build this watch app is and its version (D36): "Full · 0.1.33" or "F-Droid · 0.1.33", so a person who
 * installed an APK by hand can tell. The full build's extras add their own panel under it (checking GitHub for an
 * update); the F-Droid build says where its updates come from.
 */
class WatchInfoActivity : Activity() {
    private lateinit var scroll: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val screen = resources.displayMetrics.widthPixels
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding((screen * 0.11).toInt(), (screen * 0.07).toInt(), (screen * 0.11).toInt(), (screen * 0.22).toInt())
        }
        val icon = (screen * 0.10).toInt()
        column.addView(ImageView(this).apply { setImageResource(R.drawable.ic_launcher) }, LinearLayout.LayoutParams(icon, icon))
        column.addView(line("GlucoWatch", 17f, Brand.TEXT, bold = true))
        column.addView(line(buildLine(this), 15f, Brand.TEXT, bold = true))
        column.addView(line(faceLine(this), 14f, Brand.TEXT))
        val panels = WatchExtras.infoPanels(this)
        if (panels.isEmpty()) column.addView(line(if (isFull(this)) "Updates come from your phone." else "Update through F-Droid", 14f, Brand.MUTED))
        panels.forEach { column.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) }
        scroll = ScrollView(this).apply { setBackgroundColor(0xFF000000.toInt()); isFillViewport = true; addView(column); attachRotary() }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        scroll.requestFocus()
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean =
        if (scroll.onRotaryScroll(event)) true else super.onGenericMotionEvent(event)

    private fun line(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
        setPadding(0, (2 * resources.displayMetrics.density).toInt(), 0, 0)
    }

    companion object {
        /**
         * The full build carries a mark in its manifest, covered by the APK's signature (the full build's library adds
         * it); the F-Droid build, which is also the free APK on GitHub, has none.
         */
        fun isFull(context: Context): Boolean = runCatching {
            context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
                .metaData?.getString(PhoneExtras.CHANNEL_META) == "full"
        }.getOrDefault(false)

        /** The face is its own package, updated apart from the app: "Face 0.1.33", or that there is none. */
        fun faceLine(context: Context): String = try {
            "Face ${context.packageManager.getPackageInfo(FACE, 0).versionName}"
        } catch (e: PackageManager.NameNotFoundException) {
            "Face not installed"
        } catch (e: RuntimeException) {
            "Face version unavailable"
        }

        private const val FACE = "io.github.antonkulaga.glucowatch.watchface"

        /** "Full · 0.1.33" or "F-Droid · 0.1.33". */
        fun buildLine(context: Context): String = "${if (isFull(context)) "Full" else "F-Droid"} · ${BuildConfig.VERSION_NAME}"
    }
}
