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

/** The forecast the alarms read. With none to read, [id] is null, [name] says why, and [fix] is the way out of it. */
data class AlarmModel(val id: String?, val name: String, val unit: GlucoseUnit, val fix: AlarmModelFix? = null)

/** What to do when there is no forecast to read: a sentence, and a button to the place where it is done. */
class AlarmModelFix(val help: String, val button: String, val open: () -> Unit)

/** Saved rules and device delivery settings; only complete rules can evaluate. */
class PredictiveAlarmsPanel(
    context: Context,
    private val model: () -> AlarmModel,
    private val openCurrentWarnings: () -> Unit,
    private val customizeDelivery: (AlarmPattern?) -> Unit,
    private val device: String,
    private val onChanged: () -> Unit = {},
) : LinearLayout(context) {
    private val prefs = context.getSharedPreferences("predictive-alarm-draft", Context.MODE_PRIVATE)
    private val round = resources.configuration.isScreenRound
    private val sections = mutableListOf<AlarmSection>()
    private val refreshers = mutableListOf<() -> Unit>()
    private val switches = mutableListOf<Pair<Switch, () -> Boolean>>()
    private val configuration = LinearLayout(context).apply { orientation = VERTICAL }
    private val master: Switch
    private val modelName: TextView
    private val status: TextView
    private val fix: Button
    private var updating = false
    private lateinit var selectedModel: AlarmModel

    init {
        orientation = VERTICAL; setBackgroundColor(GlucosePalette.BLACK)
        addView(text("Alarms", if (round) 26f else 32f, bold = true))
        val source = LinearLayout(context).apply {
            orientation = VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(14))
            background = GradientDrawable().apply { setColor(0xff141414.toInt()); cornerRadius = dp(18).toFloat() }
        }
        source.addView(text(if (round) "Prediction" else "Predictive alarms", if (round) 18f else 22f, bold = true))
        master = toggle("ON", true).apply { textSize = if (round) 24f else 30f; typeface = Typeface.DEFAULT_BOLD }
        source.addView(master)
        source.addView(text("Prediction model", helperSize, muted = true))
        modelName = text("", bodySize, bold = true).also(source::addView)
        status = text("", helperSize, muted = true).also(source::addView)
        fix = action("") { selectedModel.fix?.open?.invoke() }.also(source::addView)
        source.addView(action("Notification permission / settings") {
            val activity=context as? android.app.Activity
            if(android.os.Build.VERSION.SDK_INT>=33&&context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED&&activity!=null)
                activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),31037)
            else context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,context.packageName))
        })
        addView(source, spaced(6, 14))
        master.setOnCheckedChangeListener { _, checked ->
            if (!updating) { prefs.edit().putBoolean("enabled", checked).apply(); refresh() }
        }
        addView(configuration)

        val default = section(configuration, "Default alert style")
        preferenceToggle(default.body, "Sound", { prefs.getBoolean("sound", true) }) {
            prefs.edit().putBoolean("sound", it).apply(); refresh()
        }
        preferenceToggle(default.body, "Vibration", { prefs.getBoolean("vibration", true) }) {
            prefs.edit().putBoolean("vibration", it).apply(); refresh()
        }
        default.body.addView(text("Used by every pattern unless you give that pattern its own style. Saved on this $device.", bodySize, muted = true))
        default.body.addView(action("Customize default style") { customizeDelivery(null) })
        refreshers.add { default.summary(AlarmDeliveryPreferences(context).load().styleSummary()) }

        configuration.addView(text("Prediction patterns", if (round) 20f else 24f, bold = true), spaced(12, 2))
        configuration.addView(text("Open one pattern to choose when it applies and how it should sound.", bodySize, muted = true), spaced(0, 10))
        AlarmPattern.entries.forEach(::pattern)

        val other = section(this, "Current glucose warnings")
        other.summary("Current-reading warnings are separate")
        other.body.addView(text("These are the existing warnings for current glucose readings. Their settings are separate from predictive alarm setup.", bodySize, muted = true))
        other.body.addView(action("Open current glucose warnings") { openCurrentWarnings() })
        configuration.addView(text("Only complete enabled rules can trigger. Fresh selected-model output is required; Android may delay background checks. Historical imports and demo readings never trigger live alerts.", helperSize, muted = true), spaced(10, 4))
        refresh()
    }

    fun refresh() {
        selectedModel = model()
        val hasModel = !selectedModel.id.isNullOrBlank()
        val on = hasModel && prefs.getBoolean("enabled", true)
        updating = true
        master.isChecked = on; master.text = if (on) "ON" else "OFF"; master.isEnabled = hasModel
        master.contentDescription = "Predictive alarms: ${if (on) "On" else "Off"}"
        switches.forEach { (view, get) -> view.isChecked = get() }
        updating = false
        modelName.text = selectedModel.name
        status.text = when {
            !hasModel -> selectedModel.fix?.help.orEmpty()
            !on -> if (round) "Saved. Turn on to customize." else "Your choices are kept. Turn on to customize."
            else -> {
                val complete=PredictiveAlarmPreferences(context).rules.count {it.enabled&&it.complete}
                if(complete==0)"Inactive: complete a rule's values and forecast window." else
                    "$complete complete rules enabled. "+context.getSharedPreferences("predictive-alarm-runtime",Context.MODE_PRIVATE).getString("status","Waiting for a fresh selected-model forecast.")
            }
        }
        fix.text = selectedModel.fix?.button.orEmpty()
        fix.visibility = if (selectedModel.fix != null) View.VISIBLE else View.GONE
        configuration.visibility = if (on) View.VISIBLE else View.GONE
        refreshers.forEach { it() }
        if(!on||!PredictiveAlarmPreferences(context).requested)PredictiveAlarmMonitor.cancel(context,if(!on)"Predictive alarms are off or no model is selected."else"No complete rules are enabled.")
        onChanged()
    }

    private fun pattern(pattern: AlarmPattern) {
        val key = pattern.key
        val section = section(configuration, pattern.title)
        val enabled = { prefs.getBoolean(key, pattern != AlarmPattern.RISE) }
        preferenceToggle(section.body, "Enable this pattern", enabled) { prefs.edit().putBoolean(key, it).apply(); refresh() }
        val details = LinearLayout(context).apply { orientation = VERTICAL }.also(section.body::addView)
        val off = text("Turn on this pattern to show its settings.", bodySize, muted = true).also(section.body::addView)
        details.addView(text("When to warn", if (round) 17f else 20f, bold = true))
        val rapid = pattern == AlarmPattern.FALL || pattern == AlarmPattern.RISE
        val falling = pattern == AlarmPattern.FALL
        val explanation = if (rapid) {
            "Look for a predicted ${if (falling) "drop" else "rise"} of at least the amount you choose over a set number of minutes, inside the forecast window. Warn as soon as a fresh forecast shows that change."
        } else {
            "Warn as soon as a fresh forecast shows glucose going ${if (pattern == AlarmPattern.LOW) "below" else "above"} your threshold within the chosen window. The warning is immediate; the predicted crossing may be later."
        }
        details.addView(text(explanation, bodySize))
        if (rapid) {
            valueRow(details, "Change by at least", key + "Change", glucose = true, legacyRate = if (falling) "fallRate" else null, periodKey = key + "Period")
            valueRow(details, "Over a period of", key + "Period", periodKey = key + "Period", windowKey = key + "LookAhead")
            details.addView(text("The period measures how quickly glucose changes. The forecast window below says how far ahead to search for that change.", helperSize, muted = true))
            if (falling) {
                val legacy = text("", helperSize, muted = true).also(details::addView)
                refreshers.add {
                    val rate = number("fallRate")
                    legacy.visibility = if (rate != null && number("fallChange") == null) View.VISIBLE else View.GONE
                    if (rate != null) {
                        val formatted = String.format(Locale.ROOT, "%.2f", selectedModel.unit.convert(rate)).trimEnd('0').trimEnd('.')
                        legacy.text = "Previous rate: $formatted ${selectedModel.unit.label}/min. Choose a period to express it as a total drop."
                    }
                }
            }
        } else {
            valueRow(details, if (pattern == AlarmPattern.LOW) "Goes below" else "Goes above", key + "Threshold", glucose = true)
        }
        valueRow(details, "Within the next", key + "LookAhead", fallback = "lookAhead", periodKey = if (rapid) key + "Period" else null, windowKey = key + "LookAhead")
        details.addView(text("Minutes are counted from the latest glucose reading. Only the selected model's available forecast points are used.", helperSize, muted = true))

        if (rapid) {
            val limited = { prefs.getBoolean(key + "StartLimited", prefs.contains(key + "Threshold")) }
            preferenceToggle(details, "Limit the starting glucose", limited) {
                prefs.edit().putBoolean(key + "StartLimited", it).apply(); refresh()
            }
            val start = LinearLayout(context).apply { orientation = VERTICAL }.also(details::addView)
            valueRow(start, if (falling) "Start at or below" else "Start at or above", key + "Threshold", glucose = true)
            refreshers.add { start.visibility = if (limited()) View.VISIBLE else View.GONE }
        }
        val composed = text("", bodySize, bold = true).also(details::addView)
        val styleSection = AlarmSection(context, "Alert style") {}
        details.addView(styleSection, spaced(14, 2))
        val style = AlarmDeliveryPreferences(context, pattern)
        preferenceToggle(styleSection.body, "Use default alert style", { style.usesDefault }) { style.useDefault(it); refresh() }
        val styleSummary = text("", helperSize, muted = true).also(styleSection.body::addView)
        val customize = action("Customize ${pattern.title.lowercase()} style") { customizeDelivery(pattern) }.also(styleSection.body::addView)
        val hint = text(if (rapid) "Use a different tune or a faster beep tempo for a rapid fall or rise." else
            "Turn off default style to give lows and highs different sounds or vibration.", helperSize, muted = true).also(styleSection.body::addView)
        refreshers.add {
            details.visibility = if (enabled()) View.VISIBLE else View.GONE
            off.visibility = if (enabled()) View.GONE else View.VISIBLE
            val sentence = ruleSummary(pattern)
            val period = number(key + "Period")
            val amount = number(key + "Change") ?: if (falling && period != null) number("fallRate")?.times(period) else null
            val limited = rapid && prefs.getBoolean(key + "StartLimited", prefs.contains(key + "Threshold"))
            val ready = number(key + "LookAhead", "lookAhead") != null &&
                (if (rapid) period != null && amount != null else number(key + "Threshold") != null) &&
                (!limited || number(key + "Threshold") != null)
            composed.text = "Your rule: $sentence."
            composed.visibility = if (ready) View.VISIBLE else View.GONE
            section.summary(if (!enabled()) "Off" else sentence)
            styleSummary.text = (if (style.usesDefault) "Default: " else "Own style: ") + style.load().styleSummary()
            styleSection.summary(if (style.usesDefault) "Uses default style" else style.load().styleSummary())
            customize.visibility = if (style.usesDefault) View.GONE else View.VISIBLE
            hint.visibility = if (style.usesDefault) View.VISIBLE else View.GONE
        }
    }

    private fun number(key: String, fallback: String? = null): Double? =
        (prefs.getString(key, null) ?: fallback?.let { prefs.getString(it, null) })?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }

    private fun ruleSummary(pattern: AlarmPattern): String {
        val key = pattern.key; val unit = selectedModel.unit
        val horizon = number(key + "LookAhead", "lookAhead")?.toInt()
        val within = horizon?.let { "within $it min" } ?: "set forecast window"
        if (pattern == AlarmPattern.LOW || pattern == AlarmPattern.HIGH) {
            val value = number(key + "Threshold")?.let { "${unit.format(it)} ${unit.label}" }
                ?: return "Set a threshold and forecast window"
            return "${if (pattern == AlarmPattern.LOW) "Below" else "Above"} $value · $within"
        }
        val period = number(key + "Period")?.toInt()
        val change = number(key + "Change") ?: if (pattern == AlarmPattern.FALL && period != null) number("fallRate")?.times(period) else null
        val amount = change?.let { "${unit.format(it)} ${unit.label}" } ?: "set change amount"
        if (change == null || period == null) return "Choose the change amount and time span"
        val limited = prefs.getBoolean(key + "StartLimited", prefs.contains(key + "Threshold"))
        val start = number(key + "Threshold")
        if (limited && start == null) return "Set the starting glucose limit"
        return "${if (pattern == AlarmPattern.FALL) "Drop" else "Rise"} $amount over $period min · $within" +
            if (limited && start != null) " · starts ${if (pattern == AlarmPattern.FALL) "≤" else "≥"} ${unit.format(start)} ${unit.label}" else ""
    }

    private fun valueRow(parent: LinearLayout, title: String, key: String, glucose: Boolean = false, fallback: String? = null,
                         legacyRate: String? = null, periodKey: String? = null, windowKey: String? = null) {
        parent.addView(text(title, bodySize, bold = true), spaced(8, 0))
        fun value(): Double? {
            number(key, fallback)?.let { return it }
            if (legacyRate != null && periodKey != null) return number(legacyRate)?.let { rate -> number(periodKey)?.times(rate) }
            return null
        }
        val button = action("") {
            val unit = selectedModel.unit
            val suffix = if (glucose) unit.label else "minutes"
            val input = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or if (glucose) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0
                setSingleLine(); hint = "Not set"; contentDescription = "$title ($suffix)"
                value()?.let { setText(if (glucose) unit.format(it) else it.toInt().toString()) }; selectAll()
            }
            val dialog = AlertDialog.Builder(context).setTitle("$title ($suffix)").setView(input)
                .setPositiveButton("Save", null).setNegativeButton("Cancel", null)
                .setNeutralButton("Clear") { _, _ ->
                    val edit = prefs.edit().remove(key)
                    if (legacyRate != null) edit.remove(legacyRate)
                    if (fallback != null) edit.putString(key, "")
                    edit.apply(); refresh()
                }.create()
            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val entered = input.text.toString().trim().replace(',', '.').toDoubleOrNull()
                    if (entered == null || !entered.isFinite() || entered <= 0 || (!glucose && (entered % 1 != 0.0 || entered > 1440))) {
                        input.error = if (glucose) "Enter a positive value" else "Enter 1–1440 whole minutes"; return@setOnClickListener
                    }
                    if (!glucose && periodKey != null && windowKey != null) {
                        val span = if (key == periodKey) entered else number(periodKey)
                        val window = if (key == windowKey) entered else number(windowKey, "lookAhead")
                        if (span != null && window != null && span > window) {
                            input.error = "The change period must fit inside the forecast window"; return@setOnClickListener
                        }
                    }
                    val canonical = if (glucose && unit == GlucoseUnit.MMOL) entered * GlucoseUnit.MGDL_PER_MMOL else entered
                    if (!canonical.isFinite()) { input.error = "Enter a smaller value"; return@setOnClickListener }
                    prefs.edit().putString(key, canonical.toString()).apply(); refresh(); dialog.dismiss()
                }
            }
            dialog.show()
        }
        parent.addView(button)
        refreshers.add {
            val current = value()
            val suffix = if (glucose) selectedModel.unit.label else "min"
            val formatted = current?.let { if (glucose) selectedModel.unit.format(it) else it.toInt().toString() }
            button.text = if (formatted == null) "Set value  ›" else "$formatted $suffix  ›"
            button.contentDescription = "$title: ${formatted?.let { "$it $suffix" } ?: "Not set"}"
        }
    }

    private fun section(parent: LinearLayout, title: String) = AlarmSection(context, title) { opened ->
        sections.filter { it !== opened }.forEach { it.setExpanded(false) }
    }.also { sections.add(it); parent.addView(it, spaced(0, 10)) }
    private fun preferenceToggle(parent: LinearLayout, title: String, get: () -> Boolean, set: (Boolean) -> Unit) =
        toggle(title, get()).apply {
            parent.addView(this); switches.add(this to get)
            setOnCheckedChangeListener { _, checked -> if (!updating) set(checked) }
        }
    private fun toggle(title: String, checked: Boolean) = Switch(context).apply {
        text = title; textSize = bodySize; setTextColor(GlucosePalette.WHITE); isChecked = checked; minHeight = dp(52); switchPadding = dp(8)
        thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(GlucosePalette.WHITE, GlucosePalette.GREY))
        trackTintList = ColorStateList.valueOf(GlucosePalette.GREY)
    }
    private val bodySize get() = if (round) 14f else 16f
    private val helperSize get() = if (round) 13f else 14f
    private fun text(value: String, size: Float, muted: Boolean = false, bold: Boolean = false) = TextView(context).apply {
        text = value; textSize = size; setTextColor(if (muted) GlucosePalette.GREY else GlucosePalette.WHITE)
        if (bold) typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(4), 0, dp(4)); setLineSpacing(dp(2).toFloat(), 1f)
    }
    private fun action(title: String, action: () -> Unit) = Button(context).apply {
        text = title; isAllCaps = false; textSize = if (round) 15f else 18f; setTextColor(GlucosePalette.WHITE)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL; minHeight = dp(52)
        backgroundTintList = ColorStateList.valueOf(0xff242424.toInt()); setOnClickListener { action() }
    }
    private fun spaced(top: Int, bottom: Int) = LayoutParams(-1, -2).apply { topMargin = dp(top); bottomMargin = dp(bottom) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
