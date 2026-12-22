package glucowatch.alerts

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import glucowatch.core.AlarmVolume
import glucowatch.core.GlucosePalette

/** A default style or an independent pattern style, with progressive disclosure. */
abstract class AlarmDeliveryActivity : Activity() {
    protected open val showBackButton = true
    protected open val detailed = false
    private val alarmPattern by lazy { AlarmPattern.fromKey(intent.getStringExtra(EXTRA_PATTERN)) }
    private val store by lazy { AlarmDeliveryPreferences(this, alarmPattern) }
    private val preview by lazy { AlarmDeliveryPreview(this) }
    private var settings = AlarmDeliverySettings()
    private val refreshers = mutableListOf<() -> Unit>()
    private val sections = mutableListOf<AlarmSection>()
    private lateinit var status: TextView
    private lateinit var stop: Button
    private var syncing = false
    private val round get() = resources.configuration.isScreenRound

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        settings = store.load()
        val side = if (round) (resources.displayMetrics.widthPixels * .12).toInt() else dp(18)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(GlucosePalette.BLACK)
            setPadding(side, dp(if (round) 28 else 12), side, dp(if (round) 70 else 24))
        }
        if (showBackButton) body.addView(button("Back") { finish() }.apply {
            if (round) { minHeight = dp(32); minimumHeight = dp(32); setPadding(0, 0, 0, 0) }
        }, LinearLayout.LayoutParams(-1, if (round) dp(32) else -2))
        body.addView(label(alarmPattern?.styleTitle ?: "Default alert style", if (round) 24f else 30f, bold = true))
        body.addView(label(if (!detailed) "Saved on this watch." else if (alarmPattern == null) "Shared by patterns that use the default style." else
            "Choose a separate sound, vibration or tempo for ${alarmPattern!!.title.lowercase()}.", if (round) 13f else 16f, muted = true))
        // A quiet device alarm volume makes every alert quiet, whatever is chosen here (Livia, 2026-12-21: "the alarms
        // on phone are really quiet"). Said at the top, with a button that raises it.
        val audio = getSystemService(android.media.AudioManager::class.java)
        val quiet = label("", if (round) 14f else 16f, bold = true).apply { setTextColor(GlucosePalette.ORANGE) }
        val raise = button("Raise to full") {
            runCatching { audio.setStreamVolume(android.media.AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(android.media.AudioManager.STREAM_ALARM), android.media.AudioManager.FLAG_SHOW_UI) }
            refresh()
        }
        body.addView(quiet); body.addView(raise)
        refreshers.add {
            val percent = AlarmVolume.percent(audio.getStreamVolume(android.media.AudioManager.STREAM_ALARM), audio.getStreamMaxVolume(android.media.AudioManager.STREAM_ALARM))
            val low = AlarmVolume.tooLow(percent)
            quiet.text = if (percent == 0) "⚠ The device alarm volume is off. Alerts make no sound." else "⚠ The device alarm volume is at $percent%. Alerts may be hard to hear."
            quiet.visibility = if (low) View.VISIBLE else View.GONE
            raise.visibility = quiet.visibility
        }
        val inherited = label("", if (round) 14f else 16f, muted = true)
        if (alarmPattern != null) {
            toggle(body, "Use default alert style", { store.usesDefault }) {
                preview.stop(); store.useDefault(it); settings = store.load(); refresh()
                previewStatus(if (it) "Using the default style." else "This pattern has its own style.")
            }
            body.addView(inherited)
        }
        val edit = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also(body::addView)
        refreshers.add {
            edit.visibility = if (store.usesDefault) View.GONE else View.VISIBLE
            inherited.visibility = if (store.usesDefault) View.VISIBLE else View.GONE
            inherited.text = if (!detailed) "Using default style." else "Default: ${settings.styleSummary()}\nTurn off default style to customize only this pattern."
        }

        val soundSection = section(edit, "Sound")
        val sound = soundSection.body
        toggle(sound, "Play sound", { settings.sound }) { save(settings.copy(sound = it)) }
        val soundOptions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also(sound::addView)
        refreshers.add { soundOptions.visibility = if (settings.sound) View.VISIBLE else View.GONE }
        row(soundOptions, "Sound style", { settings.tone.label }) { chooseSound() }
        if (detailed) {
            row(soundOptions, "Device tone", { settings.systemName ?: "Default alarm tone" }, visible = { settings.tone == AlarmSound.SYSTEM }) { pickSystemTone() }
            val favorite = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also(soundOptions::addView)
            row(favorite, "Audio file", { settings.customName ?: "Choose a file" }) { pickFavorite() }
            favorite.addView(button("Forget favorite tune") { forgetFavorite() })
            favorite.addView(label("If the file is moved or removed, choose it again.", 14f, muted = true))
            refreshers.add { favorite.visibility = if (settings.tone == AlarmSound.CUSTOM) View.VISIBLE else View.GONE }
            row(soundOptions, "Volume", { "${settings.volume}% of device alarm volume" }) { volume() }
        } else {
            row(soundOptions, "Volume", { "${settings.volume}%" }) {
                select("Volume", listOf(25, 75, 100), settings.volume,
                    { when (it) { 25 -> "Low · 25%"; 75 -> "Medium · 75%"; else -> "High · 100%" } }) { save(settings.copy(volume = it)) }
            }
        }
        val synthetic = { settings.tone !in setOf(AlarmSound.SYSTEM, AlarmSound.CUSTOM) }
        interval(soundOptions, "Beep tempo", { settings.beepEverySeconds }, "seconds",
            if (detailed) listOf(0, 1, 2, 3, 5, 10, 30) else listOf(0, 5, 10), 300, visible = synthetic) {
            save(settings.copy(beepEverySeconds = it))
        }
        val tempoHint = label("Shorter interval = faster beeps. Each pattern can use a different tempo.", if (round) 13f else 14f, muted = true).also(soundOptions::addView)
        refreshers.add { tempoHint.visibility = if (synthetic()) View.VISIBLE else View.GONE }
        if (detailed) {
            toggle(soundOptions, "Loop the tone / tune", { settings.loopTune }, visible = { !synthetic() }) { save(settings.copy(loopTune = it)) }
            val advanced = AlarmSection(this, "More sound options") {}
            soundOptions.addView(advanced, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            row(advanced.body, "Gradually increase volume", { if (settings.fadeSeconds == 0) "Off" else "Over ${settings.fadeSeconds} seconds" }) {
                select("Gradually increase volume", listOf(0, 5, 10, 20, 30), settings.fadeSeconds,
                    { if (it == 0) "Off" else "$it seconds" }) { save(settings.copy(fadeSeconds = it)) }
            }
            row(advanced.body, "Sound duration", { "${settings.durationSeconds} seconds per alarm" }) {
                select("Sound duration", listOf(5, 10, 15, 30, 60, 120), settings.durationSeconds, { "$it seconds" }) { save(settings.copy(durationSeconds = it)) }
            }
            advanced.body.addView(label("Volume follows the device's alarm volume and sound policies.", 14f, muted = true))
            refreshers.add { advanced.summary("Fade ${if (settings.fadeSeconds == 0) "off" else "${settings.fadeSeconds}s"} · duration ${settings.durationSeconds}s") }
        }
        refreshers.add { soundSection.summary(if (!settings.sound) "Off" else settings.tone.label + " · ${settings.volume}%") }

        val vibrationSection = section(edit, "Vibration")
        val vibration = vibrationSection.body
        toggle(vibration, "Vibrate", { settings.vibration }, { preview.hasVibrator }) { save(settings.copy(vibration = it)) }
        if (!preview.hasVibrator) vibration.addView(label("Vibration is unavailable on this device.", 14f, muted = true))
        val vibrationOptions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also(vibration::addView)
        refreshers.add { vibrationOptions.visibility = if (settings.vibration && preview.hasVibrator) View.VISIBLE else View.GONE }
        row(vibrationOptions, "Pattern", { settings.pattern.label }) {
            select("Vibration pattern", if (detailed) AlarmVibration.entries.toList() else listOf(AlarmVibration.SINGLE, AlarmVibration.DOUBLE, AlarmVibration.LONG), settings.pattern,
                { it.label }) { save(settings.copy(pattern = it)) }
        }
        row(vibrationOptions, "Intensity", { if (preview.hasStrengthControl) settings.strength.label else "Device default" }, { preview.hasStrengthControl }) {
            select("Vibration intensity", AlarmStrength.entries.toList(), settings.strength, { it.label }) { save(settings.copy(strength = it)) }
        }
        if (!preview.hasStrengthControl) vibrationOptions.addView(label("This motor has a fixed intensity; pattern and frequency are still adjustable.", if (round) 13f else 14f, muted = true))
        interval(vibrationOptions, "Repeat vibration", { settings.vibrateEverySeconds }, "seconds", listOf(0, 2, 5, 10, 30), 300) { save(settings.copy(vibrateEverySeconds = it)) }
        refreshers.add { vibrationSection.summary(if (!settings.vibration || !preview.hasVibrator) "Off" else settings.pattern.label +
            if (settings.vibrateEverySeconds == 0) " · once" else " · every ${settings.vibrateEverySeconds}s") }

        val repeatsSection = section(edit, "Reminders & snooze")
        val repeats = repeatsSection.body
        interval(repeats, "Remind again", { settings.repeatMinutes }, "minutes", listOf(0, 5, 10, 15, 30, 60), 1440) { save(settings.copy(repeatMinutes = it)) }
        if (detailed) row(repeats, "Extra reminders", { if (settings.reminderLimit == 0) "Until acknowledged" else "Up to ${settings.reminderLimit}" }, visible = { settings.repeatMinutes > 0 }) {
            select("Extra reminders", listOf(1, 3, 5, 10, 0), settings.reminderLimit,
                { if (it == 0) "Until acknowledged" else "Up to $it" }) { save(settings.copy(reminderLimit = it)) }
        }
        row(repeats, "Snooze for", { "${settings.snoozeMinutes} minutes" }) {
            select("Snooze duration", if (detailed) listOf(5, 10, 15, 20, 30, 60) else listOf(5, 10, 15), settings.snoozeMinutes,
                { "$it minutes" }) { save(settings.copy(snoozeMinutes = it)) }
        }
        repeats.addView(label("Reminders repeat the whole alarm later. Beep tempo and vibration frequency apply inside one alarm.", if (round) 13f else 14f, muted = true))
        refreshers.add { repeatsSection.summary((if (settings.repeatMinutes == 0) "No reminders" else "Every ${settings.repeatMinutes} min") + " · snooze ${settings.snoozeMinutes} min") }

        val test = card(body, "Try this style")
        val start = button("Preview for 5 seconds") { preview.start(settings, ::previewStatus) }.also(test::addView)
        refreshers.add { start.isEnabled = settings.sound || settings.vibration && preview.hasVibrator; start.alpha = if (start.isEnabled) 1f else .45f }
        stop = button("Stop preview") { preview.stop(); previewStatus("Preview stopped.") }.also { it.visibility = View.GONE; test.addView(it) }
        status = label("Setup only · automatic predictive alerts are not active yet.", if (round) 13f else 14f, muted = true).also(test::addView)
        val scroll = ScrollView(this).apply {
            addView(body); isVerticalScrollBarEnabled = false
            if (round) {
                isFocusableInTouchMode = true
                setOnGenericMotionListener { _, event ->
                    if (event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER) && event.action == MotionEvent.ACTION_SCROLL) {
                        scrollBy(0, (-event.getAxisValue(MotionEvent.AXIS_SCROLL) * 48 * resources.displayMetrics.density).toInt()); true
                    } else false
                }
            }
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                    view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                } else {
                    @Suppress("DEPRECATION") view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                insets
            }
        }
        setContentView(scroll); refresh()
        if (detailed) soundSection.setExpanded(true)
        if (round) scroll.requestFocus()
    }

    private fun chooseSound() {
        select("Sound style", AlarmSound.entries.filter { detailed || it != AlarmSound.CUSTOM }, settings.tone, { it.label }) {
            when {
                it == AlarmSound.CUSTOM -> if (settings.customUri == null) pickFavorite() else save(settings.copy(tone = it))
                it == AlarmSound.SYSTEM && detailed -> pickSystemTone()
                else -> save(settings.copy(tone = it))
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun pickSystemTone() {
        try { startActivityForResult(Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Alarm sound")
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, settings.systemUri?.let(Uri::parse) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)), REQUEST_TONE)
        } catch (_: ActivityNotFoundException) { previewStatus("No device tone picker is available. Choose a beep or favorite tune instead.") }
    }

    @Suppress("DEPRECATION")
    private fun pickFavorite() {
        try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), REQUEST_AUDIO)
        } catch (_: ActivityNotFoundException) { previewStatus("No audio file picker is available on this device.") }
    }

    @Deprecated("The platform file and tone pickers need no additional dependency")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        if (requestCode == REQUEST_TONE) {
            val uri = if (Build.VERSION.SDK_INT >= 33) data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
                else { @Suppress("DEPRECATION") data.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI) }
            if (uri == null || uri.scheme !in setOf("content", "android.resource")) { previewStatus("Choose an audible alarm tone."); return }
            val name = runCatching { RingtoneManager.getRingtone(this, uri)?.getTitle(this) }.getOrNull() ?: "Device alarm tone"
            save(settings.copy(tone = AlarmSound.SYSTEM, systemUri = uri.toString(), systemName = name))
        }
        if (requestCode == REQUEST_AUDIO) {
            val uri = data.data?.takeIf { it.scheme == "content" } ?: return
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                contentResolver.openAssetFileDescriptor(uri, "r")?.use { } ?: error("No readable audio")
                val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                } ?: "My audio file"
                val previous = settings.customUri
                save(settings.copy(tone = AlarmSound.CUSTOM, customUri = uri.toString(), customName = name))
                if (previous != null && previous != uri.toString() && !store.hasAudioReference(previous)) runCatching {
                    contentResolver.releasePersistableUriPermission(Uri.parse(previous), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } catch (_: Exception) {
                if (!store.hasAudioReference(uri.toString())) runCatching {
                    contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                previewStatus("Could not keep access to this audio file. Choose a local audio file from Files.")
            }
        }
    }

    private fun save(value: AlarmDeliverySettings) {
        preview.stop(); settings = value; store.save(value); refresh()
        previewStatus("Saved on this device. Tap Preview to try it.")
    }

    private fun forgetFavorite() {
        val uri = settings.customUri
        save(settings.copy(customUri = null, customName = null, tone = if (settings.tone == AlarmSound.CUSTOM) AlarmSound.BEEP else settings.tone))
        if (uri != null && !store.hasAudioReference(uri)) runCatching {
            contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun refresh() { syncing = true; refreshers.forEach { it() }; syncing = false }

    // The device volume may have changed while this screen was away.
    override fun onResume() { super.onResume(); refresh() }
    private fun previewStatus(message: String) { status.text = message; stop.visibility = if (preview.isActive) View.VISIBLE else View.GONE }
    override fun onStop() {
        val wasPlaying = preview.isActive
        preview.stop()
        if (::stop.isInitialized) { stop.visibility = View.GONE; if (wasPlaying) status.text = "Preview stopped." }
        super.onStop()
    }
    override fun onDestroy() { preview.stop(); super.onDestroy() }

    private fun interval(parent: LinearLayout, title: String, get: () -> Int, unit: String, presets: List<Int>, maximum: Int,
                         enabled: () -> Boolean = { true }, visible: () -> Boolean = { true }, set: (Int) -> Unit) {
        fun name(value: Int) = if (value == 0) "Once only" else "Every $value ${if (value == 1) unit.removeSuffix("s") else unit}"
        row(parent, title, { name(get()) }, enabled, visible) {
            val options = presets.map(::name) + if (detailed) listOf("Custom interval…") else emptyList()
            menu(title, options, presets.indexOf(get())) { index ->
                if (index < presets.size) set(presets[index]) else customInterval(title, unit, maximum, get(), set)
            }
        }
    }

    private fun customInterval(title: String, unit: String, maximum: Int, value: Int, set: (Int) -> Unit) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; setSingleLine(); hint = "1–$maximum $unit"
            contentDescription = "$title in $unit"; if (value > 0) setText(value.toString()); selectAll()
        }
        val dialog = AlertDialog.Builder(this).setTitle("$title ($unit)").setView(input)
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create()
        dialog.setOnShowListener {
            styleDialog(dialog)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val number = input.text.toString().toIntOrNull()
                if (number == null || number !in 1..maximum) input.error = "Use 1–$maximum $unit"
                else { set(number); dialog.dismiss() }
            }
        }
        dialog.show()
    }

    private fun volume() {
        var selected = settings.volume
        val value = label("$selected%", 22f, bold = true)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), 0, dp(20), dp(12)); addView(value)
            addView(SeekBar(this@AlarmDeliveryActivity).apply {
                min = 1; max = 100; progress = selected; contentDescription = "Alarm volume percent"
                thumbTintList = ColorStateList.valueOf(GlucosePalette.WHITE); progressTintList = ColorStateList.valueOf(GlucosePalette.GREY)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) { selected = progress; value.text = "$selected%" }
                    override fun onStartTrackingTouch(bar: SeekBar) {}
                    override fun onStopTrackingTouch(bar: SeekBar) {}
                })
            })
            addView(label("Relative to your device's alarm volume.", 13f, muted = true))
        }
        AlertDialog.Builder(this).setTitle("Alarm volume").setView(container)
            .setPositiveButton("Save") { _, _ -> save(settings.copy(volume = selected)) }.setNegativeButton("Cancel", null)
            .create().apply { setOnShowListener { styleDialog(this) }; show() }
    }

    private fun <T> select(title: String, values: List<T>, selected: T, name: (T) -> String, set: (T) -> Unit) =
        menu(title, values.map(name), values.indexOf(selected)) { set(values[it]) }

    private fun menu(title: String, values: List<String>, checked: Int, choose: (Int) -> Unit) {
        if (round) {
            val dialog = Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar)
            val body = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val side = (resources.displayMetrics.widthPixels * .12).toInt()
                setPadding(side, dp(28), side, dp(70)); setBackgroundColor(GlucosePalette.BLACK)
                addView(label(title, 22f, bold = true).apply { gravity = Gravity.CENTER })
                values.forEachIndexed { i, name ->
                    addView(button(if (i == checked) "✓ $name" else name) { dialog.dismiss(); choose(i) }, LinearLayout.LayoutParams(-1, -2))
                }
                addView(button("Cancel") { dialog.dismiss() }, LinearLayout.LayoutParams(-1, -2))
            }
            val scroll = ScrollView(this).apply {
                addView(body); isVerticalScrollBarEnabled = false; isFocusableInTouchMode = true
                setOnGenericMotionListener { _, event ->
                    if (event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER) && event.action == MotionEvent.ACTION_SCROLL) {
                        scrollBy(0, (-event.getAxisValue(MotionEvent.AXIS_SCROLL) * 48 * resources.displayMetrics.density).toInt()); true
                    } else false
                }
            }
            dialog.setContentView(scroll); dialog.show()
            dialog.window?.setLayout(-1, -1); scroll.requestFocus()
            return
        }
        AlertDialog.Builder(this).setTitle(title).setItems(values.mapIndexed { i, name -> if (i == checked) "✓ $name" else name }.toTypedArray()) { _, i -> choose(i) }
            .setNegativeButton("Cancel", null).create().apply { setOnShowListener { styleDialog(this) }; show() }
    }

    private fun row(parent: LinearLayout, title: String, value: () -> String, enabled: () -> Boolean = { true }, visible: () -> Boolean = { true }, action: () -> Unit) {
        val group = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also(parent::addView)
        group.addView(label(title, if (round) 14f else 16f, bold = true))
        val control = button("") { action() }.also(group::addView)
        refreshers.add { group.visibility = if (visible()) View.VISIBLE else View.GONE }
        refreshers.add { control.text = value() + "  ›"; control.contentDescription = "$title: ${value()}"; control.isEnabled = enabled(); control.alpha = if (enabled()) 1f else .45f }
    }

    private fun toggle(parent: LinearLayout, title: String, get: () -> Boolean, enabled: () -> Boolean = { true }, visible: () -> Boolean = { true }, set: (Boolean) -> Unit) {
        val control = Switch(this).apply {
            text = title; textSize = if (round) 15f else 18f; setTextColor(GlucosePalette.WHITE); minHeight = dp(52); switchPadding = dp(8)
            thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(GlucosePalette.WHITE, GlucosePalette.GREY))
            trackTintList = ColorStateList.valueOf(GlucosePalette.GREY)
            setOnCheckedChangeListener { _, checked -> if (!syncing) set(checked) }
        }
        parent.addView(control)
        refreshers.add { control.isChecked = get(); control.isEnabled = enabled(); control.alpha = if (enabled()) 1f else .45f; control.visibility = if (visible()) View.VISIBLE else View.GONE }
    }

    private fun section(parent: LinearLayout, title: String) = AlarmSection(this, title) { opened ->
        sections.filter { it !== opened }.forEach { it.setExpanded(false) }
    }.also { sections.add(it); parent.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }) }

    private fun card(parent: LinearLayout, title: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; val padding = dp(if (round) 10 else 16); setPadding(padding, dp(12), padding, dp(14))
        background = GradientDrawable().apply { setColor(0xff141414.toInt()); cornerRadius = dp(18).toFloat() }
        addView(label(title, if (round) 18f else 21f, bold = true))
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
    }

    private fun button(title: String, action: () -> Unit) = Button(this).apply {
        text = title; isAllCaps = false; textSize = if (round) 15f else 18f; minHeight = dp(52)
        setTextColor(GlucosePalette.WHITE); gravity = Gravity.START or Gravity.CENTER_VERTICAL
        backgroundTintList = ColorStateList.valueOf(0xff242424.toInt()); setOnClickListener { action() }
    }

    private fun label(value: String, size: Float, muted: Boolean = false, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size; setTextColor(if (muted) GlucosePalette.GREY else GlucosePalette.WHITE)
        if (bold) typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(4), 0, dp(4)); setLineSpacing(dp(2).toFloat(), 1f)
    }
    private fun styleDialog(dialog: AlertDialog) {
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).forEach { dialog.getButton(it)?.setTextColor(GlucosePalette.WHITE) }
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    companion object {
        const val EXTRA_PATTERN = "alarmPattern"
        private const val REQUEST_TONE = 41
        private const val REQUEST_AUDIO = 42
    }
}
