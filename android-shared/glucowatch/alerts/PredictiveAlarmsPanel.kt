package glucowatch.alerts

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import glucowatch.core.GlucosePalette
import glucowatch.core.GlucoseUnit
import java.util.Locale

/** The saved forecast choice, rather than a separate alarm-specific model picker. */
data class AlarmModel(val id: String?, val name: String, val unit: GlucoseUnit)

/**
 * First-stage alarm configuration, shared by phone and watch. These draft preferences are
 * deliberately separate from the existing live glucose warnings: no new trigger values or
 * delivery rules have been agreed yet. Nothing in this panel schedules or sends an alarm.
 */
class PredictiveAlarmsPanel(
    context: Context,
    private val model: () -> AlarmModel,
    private val openModel: () -> Unit,
    private val openCurrentWarnings: () -> Unit,
    private val customizeDelivery: () -> Unit,
    private val device: String,
) : LinearLayout(context) {
    private val prefs = context.getSharedPreferences("predictive-alarm-draft", Context.MODE_PRIVATE)
    private val round = resources.configuration.isScreenRound
    private val modelName: TextView
    private val setupStatus: TextView
    private val master: Switch
    private val dependent = mutableListOf<View>()
    private val valueRefreshers = mutableListOf<() -> Unit>()
    private val preferenceSwitches = mutableListOf<Pair<String, Switch>>()
    private var updating = false
    private lateinit var selectedModel: AlarmModel

    init {
        orientation = VERTICAL
        setBackgroundColor(GlucosePalette.BLACK)
        if (!round) addView(label("FORECAST ALERTS", 11f, muted = true))
        addView(label("Alarms", if (round) 24f else 30f, bold = true).apply { if (round) gravity = Gravity.CENTER })
        if (!round) addView(label("Get a warning before a predicted low, high or rapid fall.", 14f, muted = true), spaced(0, 14))

        val source = card()
        modelName = label("", 18f, bold = true)
        master = switch("Predictive alarms", true)
        master.setOnCheckedChangeListener { _, checked ->
            if (!updating) { prefs.edit().putBoolean("enabled", checked).apply(); refresh() }
        }
        setupStatus = label("", 13f, muted = true)
        if (round) { source.addView(master); source.addView(setupStatus) }
        source.addView(label("SELECTED MODEL", 11f, muted = true))
        source.addView(modelName)
        source.addView(action("Choose model") { openModel() })
        if (!round) { source.addView(master); source.addView(setupStatus) }

        val delivery = card()
        delivery.addView(label("Sound & vibration", 18f, bold = true))
        delivery.addView(label("On this $device", 13f, muted = true))
        delivery.addView(preferenceSwitch("Sound", "sound"))
        delivery.addView(preferenceSwitch("Vibration", "vibration"))
        val deliverySummary = label("", 13f, muted = true).also(delivery::addView)
        valueRefreshers.add {
            val s = AlarmDeliveryPreferences(context).load()
            deliverySummary.text = listOfNotNull(s.tone.label.takeIf { s.sound }, s.pattern.label.takeIf { s.vibration },
                if (s.repeatMinutes > 0) "Remind every ${s.repeatMinutes} min" else "No extra reminders").joinToString(" · ")
        }
        delivery.addView(action(if (round) "Customize alarms" else "Sound, vibration & repeats") { customizeDelivery() })
        delivery.addView(label("Choose either or both. Each device has its own settings.", 13f, muted = true))

        addView(label("Prediction patterns", 20f, bold = true), spaced(12, 4))
        addView(label("Choose thresholds in your selected glucose unit.", 13f, muted = true), spaced(0, 8))
        pattern("Predicted low", "low", "When the selected forecast goes below your value.", "Warn below", "lowThreshold")
        pattern("Predicted high", "high", "When the selected forecast goes above your value.", "Warn above", "highThreshold")
        val falling = pattern("Rapid fall", "fall", "When the selected forecast falls quickly near your starting value.", "Start at or below", "fallThreshold")
        valueRow(falling, "Fall rate", "fallRate", glucose = true, rate = true)

        val timing = card()
        timing.addView(label("Timing", 18f, bold = true))
        valueRow(timing, "Look ahead", "lookAhead", glucose = false)

        val pending = card()
        pending.addView(label("Setup in progress", 16f, bold = true))
        pending.addView(label("Your choices are saved on this device. Predictive alarm delivery is not active yet; thresholds and trigger rules still need to be defined.", 13f, muted = true))
        addView(action("Current glucose warnings") { openCurrentWarnings() }, spaced(4, 4))
        addView(label("Existing glucose warnings are configured separately.", 13f, muted = true))
        refresh()
    }

    /** Called on tab entry/resume so a model or unit change never leaves an old label behind. */
    fun refresh() {
        val selected = model()
        selectedModel = selected
        val hasModel = !selected.id.isNullOrBlank()
        updating = true
        master.isChecked = hasModel && prefs.getBoolean("enabled", true)
        master.isEnabled = hasModel
        preferenceSwitches.forEach { (key, control) -> control.isChecked = prefs.getBoolean(key, true) }
        updating = false
        modelName.text = selected.name
        setupStatus.text = when {
            !hasModel -> if (round) "Off · choose a model." else "Off · choose a prediction model to enable alarms."
            !master.isChecked -> if (round) "Off · settings kept." else "Off · your alarm settings are kept."
            else -> if (round) "On · setup pending." else "On · uses this model's forecast. Delivery is pending setup."
        }
        val enabled = hasModel && master.isChecked
        dependent.forEach { it.isEnabled = enabled; it.alpha = if (enabled) 1f else .45f }
        valueRefreshers.forEach { it() }
    }

    private fun pattern(title: String, key: String, description: String, threshold: String, valueKey: String): LinearLayout = card().also {
        it.addView(preferenceSwitch(title, key))
        it.addView(label(description, 13f, muted = true))
        valueRow(it, threshold, valueKey, glucose = true)
    }

    private fun preferenceSwitch(title: String, key: String) = switch(title, prefs.getBoolean(key, true)).apply {
        dependent.add(this)
        preferenceSwitches.add(key to this)
        setOnCheckedChangeListener { _, checked -> if (!updating) { prefs.edit().putBoolean(key, checked).apply(); refresh() } }
    }

    private fun switch(title: String, checked: Boolean) = Switch(context).apply {
        text = title; textSize = if (round) 14f else 16f
        setTextColor(GlucosePalette.WHITE); isChecked = checked
        minHeight = dp(48); switchPadding = dp(8)
        thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(GlucosePalette.WHITE, GlucosePalette.GREY))
        trackTintList = ColorStateList.valueOf(GlucosePalette.GREY)
    }

    private fun valueRow(parent: LinearLayout, title: String, key: String, glucose: Boolean, rate: Boolean = false) {
        parent.addView(label(title, 13f, muted = true), spaced(6, 0))
        val button = action("") { editValue(title, key, glucose, rate) }
        dependent.add(button)
        parent.addView(button)
        valueRefreshers.add {
            val selected = selectedModel
            val value = prefs.getString(key, null)?.toDoubleOrNull()
            val unit = if (glucose) selected.unit.label + if (rate) "/min" else "" else "min"
            val formatted = value?.let { displayValue(it, selected.unit, glucose, rate) }
            button.text = if (formatted == null) "Not set  ›" else "$formatted $unit  ›"
            button.contentDescription = "$title: " + if (formatted == null) "Not set" else "$formatted $unit"
        }
    }

    private fun editValue(title: String, key: String, glucose: Boolean, rate: Boolean) {
        val unit = selectedModel.unit
        val suffix = if (glucose) unit.label + if (rate) "/min" else "" else "min"
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or if (glucose) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0
            setSingleLine(); hint = "Not set"; contentDescription = "$title ($suffix)"
            prefs.getString(key, null)?.toDoubleOrNull()?.let { setText(displayValue(it, unit, glucose, rate)) }
            selectAll()
        }
        val container = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(20), 0, dp(20), 0); addView(input) }
        val dialog = AlertDialog.Builder(context).setTitle("$title ($suffix)")
            .setView(container).setPositiveButton("Save", null).setNegativeButton("Cancel", null)
            .setNeutralButton("Clear") { _, _ -> prefs.edit().remove(key).apply(); refresh() }.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val text = input.text.toString().trim().replace(',', '.')
                if (text.isEmpty()) { prefs.edit().remove(key).apply(); refresh(); dialog.dismiss(); return@setOnClickListener }
                val value = text.toDoubleOrNull()
                if (value == null || !value.isFinite() || value <= 0 || (!glucose && (value % 1.0 != 0.0 || value > Int.MAX_VALUE))) {
                    input.error = if (glucose) "Enter a positive value" else "Enter a positive whole number"
                    return@setOnClickListener
                }
                val mgdl = if (glucose && unit == GlucoseUnit.MMOL) value * GlucoseUnit.MGDL_PER_MMOL else value
                if (!mgdl.isFinite()) { input.error = "Enter a smaller value"; return@setOnClickListener }
                prefs.edit().putString(key, mgdl.toString()).apply()
                refresh(); dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun displayValue(value: Double, unit: GlucoseUnit, glucose: Boolean, rate: Boolean): String = when {
        !glucose -> value.toInt().toString()
        rate -> String.format(Locale.ROOT, "%.2f", unit.convert(value)).trimEnd('0').trimEnd('.')
        else -> unit.format(value)
    }

    private fun card() = LinearLayout(context).apply {
        orientation = VERTICAL; setPadding(dp(if (round) 10 else 14), dp(10), dp(if (round) 10 else 14), dp(12))
        background = GradientDrawable().apply { setColor(0xff141414.toInt()); cornerRadius = dp(18).toFloat() }
        this@PredictiveAlarmsPanel.addView(this, spaced(0, 10))
    }

    private fun label(value: String, size: Float, muted: Boolean = false, bold: Boolean = false) = TextView(context).apply {
        text = value; textSize = size; setTextColor(if (muted) GlucosePalette.GREY else GlucosePalette.WHITE)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(3), 0, dp(3))
    }

    private fun action(title: String, action: () -> Unit) = Button(context).apply {
        text = title; isAllCaps = false; textSize = if (round) 13f else 14f
        setTextColor(GlucosePalette.WHITE); gravity = Gravity.START or Gravity.CENTER_VERTICAL
        minHeight = dp(48); minimumHeight = dp(48)
        backgroundTintList = ColorStateList.valueOf(0xff242424.toInt())
        setOnClickListener { action() }
    }

    private fun spaced(top: Int, bottom: Int) = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(top); bottomMargin = dp(bottom)
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
