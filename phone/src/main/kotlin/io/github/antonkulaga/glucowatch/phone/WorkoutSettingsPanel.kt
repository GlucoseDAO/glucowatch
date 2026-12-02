package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.*

/** The single editor for existing workout preferences, shared by reports and the viewer. */
internal class WorkoutSettingsPanel(context: Context) : LinearLayout(context) {
    private val heartInputs = mutableListOf<EditText>()
    private val paceInputs = mutableListOf<EditText>()
    init {
        orientation = VERTICAL
        label("Pace zones", 22f)
        label("Estimated grade-adjusted pace · min:sec/km. Five increasing boundaries define six zones.")
        WorkoutZones.pace(context).forEachIndexed { index, value ->
            field("Zone ${6 - index} · ${if (index == 0) "faster than" else "up to"}", "${value / 60}:${(value % 60).toString().padStart(2, '0')}", paceInputs, true)
        }
        label("Zone 1 is slower than the final boundary.")
        label("Heart-rate zones", 22f)
        val heart = WorkoutZones.read(context)
        repeat(4) { field("Zone ${it + 1} · below", heart.getOrNull(it)?.toString().orEmpty(), heartInputs, false) }
        label("Four increasing bpm boundaries define five zones. Clear all four to disable HR zones.")
        label("Valid edits save automatically and update both the viewer and exports.")
        label("Activity context", 22f)
        addView(CheckBox(context).apply {
            text = "Pump disconnected during swimming"; textSize = 17f; setTextColor(Brand.TEXT)
            isChecked = WorkoutStore(context).swimPumpDisconnected()
            setOnCheckedChangeListener { _, checked -> WorkoutStore(context).setSwimPumpDisconnected(checked); WorkoutUpdates.changed() }
        })
        label("User-reported context. Swim session bounds approximate disconnection timing; raw pump records are kept.")
        addView(CheckBox(context).apply {
            text = "Generate a report after a Strava download"; textSize = 17f; setTextColor(Brand.TEXT)
            val prefs = context.getSharedPreferences("workout-import", Context.MODE_PRIVATE)
            isChecked = prefs.getBoolean("generateReport", false)
            setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("generateReport", checked).apply() }
        })
    }
    private fun label(value: String, size: Float = 16f) = TextView(context).apply {
        text = value; textSize = size; setTextColor(if (size > 16) Brand.TEXT else Brand.MUTED)
        if (size > 16) typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(10), 0, dp(6))
    }.also(::addView)
    private fun field(label: String, value: String, fields: MutableList<EditText>, pace: Boolean) {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        row.addView(TextView(context).apply { text = label; textSize = 16f; setTextColor(Brand.TEXT) }, LayoutParams(0, -2, 1f))
        val field = EditText(context).apply {
            setText(value); textSize = 18f; setTextColor(Brand.TEXT); setSingleLine()
            inputType = if (pace) InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME else InputType.TYPE_CLASS_NUMBER
            contentDescription = "${if (pace) "Pace" else "Heart rate"} $label"
        }
        fields += field; row.addView(field, LayoutParams(dp(100), -2)); addView(row)
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun afterTextChanged(s: Editable?) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { validate(false) }
        })
    }
    fun validate(showErrors: Boolean = true): Boolean {
        if (paceInputs.size != 5 || heartInputs.size != 4) return false
        val pace = paceInputs.map { input ->
            val p = input.text.toString().trim().split(':'); val m = p.getOrNull(0)?.toIntOrNull(); val s = p.getOrNull(1)?.toIntOrNull()
            if (p.size == 2 && m != null && m in 0..120 && s != null && s in 0..59) m * 60 + s else null
        }.filterNotNull()
        val heart = heartInputs.mapNotNull { it.text.toString().trim().toIntOrNull() }
        val blank = heartInputs.all { it.text.isBlank() }
        val paceValid = pace.size == 5 && pace.first() > 0 && pace == pace.sorted().distinct()
        val heartValid = blank || heart.size == 4 && heart.all { it in 1..250 } && heart == heart.sorted().distinct()
        if (paceValid) WorkoutZones.savePace(context, pace)
        if (heartValid) WorkoutZones.save(context, if (blank) emptyList() else heart)
        if (showErrors) {
            paceInputs.forEach { it.error = if (paceValid) null else "Use five increasing min:sec boundaries" }
            heartInputs.forEach { it.error = if (heartValid) null else "Use four increasing bpm boundaries, or clear all four" }
        }
        return paceValid && heartValid
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
}
