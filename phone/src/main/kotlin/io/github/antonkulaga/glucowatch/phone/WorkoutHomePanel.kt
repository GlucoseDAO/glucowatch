package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.LinearLayout
import android.widget.TextView

/** The same four destinations from the dashboard tab and the external workout entry point. */
internal class WorkoutHomePanel(context: Context) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        addView(TextView(context).apply { text = "Workouts"; textSize = 32f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT); setPadding(0, dp(8), 0, dp(16)) })
        destination("Settings", "Heart-rate and pace zones, swimming context and download preferences.") {
            context.startActivity(Intent(context, WorkoutImportActivity::class.java).putExtra("section", "settings"))
        }
        destination("Import", "Strava archives, activity recordings, historical glucose and pump data.") {
            context.startActivity(Intent(context, ExerciseActivity::class.java).putExtra("section", "import"))
        }
        destination("Generate & export", "PDF exercise reports and CSV exports from saved activities.") {
            context.startActivity(Intent(context, WorkoutImportActivity::class.java).putExtra("section", "exports"))
        }
        destination("Viewer", "Calendar, exercise filters and interactive glucose, heart-rate and insulin comparisons.") {
            context.startActivity(Intent(context, ExerciseActivity::class.java).putExtra("section", "viewer"))
        }
    }
    private fun destination(title: String, summary: String, action: () -> Unit) {
        addView(LinearLayout(context).apply {
            orientation = VERTICAL; setPadding(dp(18), dp(16), dp(18), dp(16))
            background = GradientDrawable().apply { setColor(Brand.SURFACE); cornerRadius = dp(18).toFloat() }
            addView(TextView(context).apply { text = "$title  ›"; textSize = 22f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT) })
            addView(TextView(context).apply { text = summary; textSize = 16f; setTextColor(Brand.MUTED); setPadding(0, dp(8), 0, 0) })
            isClickable = true; isFocusable = true; contentDescription = "$title. $summary"; setOnClickListener { action() }
        }, LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
}
