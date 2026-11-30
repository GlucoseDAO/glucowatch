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
import glucowatch.core.GlucosePalette

/** Phone exposes the full editor; Wear keeps a compact set of delivery controls. */
abstract class AlarmDeliveryActivity : Activity() {
    protected open val detailed = false
    private val store by lazy { AlarmDeliveryPreferences(this) }
    private val preview by lazy { AlarmDeliveryPreview(this) }
    private var settings = AlarmDeliverySettings()
    private val refreshers = mutableListOf<() -> Unit>()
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
        body.addView(button("Back") { finish() }.apply {
            if (round) { minHeight = dp(32); minimumHeight = dp(32); setPadding(0, 0, 0, 0) }
        }, LinearLayout.LayoutParams(-1, if (round) dp(32) else -2))
        body.addView(label(if (detailed) "Sound, vibration & repeats" else "Alarm style", if (round) 22f else 28f, bold = true))
        if (detailed) {
            body.addView(label("Make alarms recognizable. Changes save automatically on this phone.", 13f, muted = true))
            body.addView(label("Setup only · predictive triggers are still pending.", 13f, muted = true))
        }

        val sound = card(body, "Sound")
        toggle(sound, "Play sound", { settings.sound }) { save(settings.copy(sound = it)) }
        row(sound, "Sound style", { soundName() }, { settings.sound }) { chooseSound() }
        if (detailed) {
            row(sound, "Favorite tune", { settings.customName ?: "Choose an audio file" }, { settings.sound }) { pickFavorite() }
            val forget = button("Forget favorite tune") { forgetFavorite() }.also(sound::addView)
            refreshers.add { forget.visibility = if (settings.customUri == null) View.GONE else View.VISIBLE }
            sound.addView(label("Choose your own audio from Files. If you move or delete it, choose it again.", 13f, muted = true))
            row(sound, "Volume", { "${settings.volume}% of device alarm volume" }, { settings.sound }) { volume() }
            row(sound, "Gradually increase volume", { if (settings.fadeSeconds == 0) "Off" else "Over ${settings.fadeSeconds} seconds" }, { settings.sound }) {
                select("Gradually increase volume", listOf(0, 5, 10, 20, 30), settings.fadeSeconds,
                    { if (it == 0) "Off" else "$it seconds" }) { save(settings.copy(fadeSeconds = it)) }
            }
        } else {
            row(sound, "Volume", { "${settings.volume}%" }, { settings.sound }) {
                select("Volume", listOf(25, 75, 100), settings.volume,
                    { when (it) { 25 -> "Low · 25%"; 75 -> "Medium · 75%"; else -> "High · 100%" } }) { save(settings.copy(volume = it)) }
            }
        }
        val synthetic = { settings.sound && settings.tone !in setOf(AlarmSound.SYSTEM, AlarmSound.CUSTOM) }
        interval(sound, "Repeat beep", { settings.beepEverySeconds }, "seconds", if (detailed) listOf(0, 1, 2, 3, 5, 10, 30) else listOf(0, 5, 10), 300, synthetic) {
            save(settings.copy(beepEverySeconds = it))
        }
        if (detailed) {
            toggle(sound, "Loop alarm tone / tune", { settings.loopTune }, { settings.sound && !synthetic() }) { save(settings.copy(loopTune = it)) }
            row(sound, "Sound duration", { "${settings.durationSeconds} seconds per alarm" }, { settings.sound }) {
                select("Sound duration", listOf(5, 10, 15, 30, 60, 120), settings.durationSeconds, { "$it seconds" }) { save(settings.copy(durationSeconds = it)) }
            }
            sound.addView(label("Volume is relative to the device's alarm volume. Silent mode and device sound policies still apply.", 13f, muted = true))
        }

        val vibration = card(body, "Vibration")
        toggle(vibration, "Vibrate", { settings.vibration }, { preview.hasVibrator }) { save(settings.copy(vibration = it)) }
        row(vibration, "Pattern", { settings.pattern.label }, { settings.vibration && preview.hasVibrator }) {
            val options = if (detailed) AlarmVibration.entries.toList() else listOf(AlarmVibration.SINGLE, AlarmVibration.DOUBLE, AlarmVibration.LONG)
            select("Vibration pattern", options, settings.pattern, { it.label }) { save(settings.copy(pattern = it)) }
        }
        row(vibration, "Intensity", { if (preview.hasStrengthControl) settings.strength.label else "Device default" },
            { settings.vibration && preview.hasStrengthControl }) {
            select("Vibration intensity", AlarmStrength.entries.toList(), settings.strength, { it.label }) { save(settings.copy(strength = it)) }
        }
        vibration.addView(label(when {
            !preview.hasVibrator -> "This device has no vibration motor."
            !preview.hasStrengthControl -> "This motor uses the device's fixed intensity. You can still change its pattern and frequency."
            else -> "Intensity depends on this device's vibration motor."
        }, 13f, muted = true))
        interval(vibration, "Repeat vibration", { settings.vibrateEverySeconds }, "seconds", listOf(0, 2, 5, 10, 30), 300,
            { settings.vibration && preview.hasVibrator }) { save(settings.copy(vibrateEverySeconds = it)) }

        val repeats = card(body, "Repeat & snooze")
        interval(repeats, "Remind again", { settings.repeatMinutes }, "minutes", listOf(0, 5, 10, 15, 30, 60), 1440) { save(settings.copy(repeatMinutes = it)) }
        if (detailed) {
            row(repeats, "Extra reminders", { if (settings.reminderLimit == 0) "Until acknowledged" else "Up to ${settings.reminderLimit}" }, { settings.repeatMinutes > 0 }) {
                select("Extra reminders", listOf(1, 3, 5, 10, 0), settings.reminderLimit,
                    { if (it == 0) "Until acknowledged" else "Up to $it" }) { save(settings.copy(reminderLimit = it)) }
            }
        }
        row(repeats, "Snooze for", { "${settings.snoozeMinutes} minutes" }) {
            select("Snooze duration", if (detailed) listOf(5, 10, 15, 20, 30, 60) else listOf(5, 10, 15), settings.snoozeMinutes,
                { "$it minutes" }) { save(settings.copy(snoozeMinutes = it)) }
        }
        repeats.addView(label("Reminders repeat an alarm later. Beep and vibration repeats happen inside one alarm.", 13f, muted = true))

        val test = card(body, "Try your alarm")
        test.addView(button("Preview for 5 seconds") { preview.start(settings, ::previewStatus) })
        stop = button("Stop preview") { preview.stop(); previewStatus("Preview stopped.") }.also { it.isEnabled = false; it.alpha = .45f; test.addView(it) }
        status = label("Preview plays only when you tap it. Actual predictive alarms are not active yet.", 13f, muted = true).also(test::addView)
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
        setContentView(scroll)
        refresh()
        if (round) scroll.requestFocus()
    }

    private fun soundName() = when (settings.tone) {
        AlarmSound.CUSTOM -> "Favorite tune · ${settings.customName ?: "Choose a file"}"
        AlarmSound.SYSTEM -> settings.systemName ?: "Device alarm tone"
        else -> settings.tone.label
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
                if (previous != null && previous != uri.toString() && previous != settings.systemUri) runCatching {
                    contentResolver.releasePersistableUriPermission(Uri.parse(previous), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } catch (_: Exception) {
                if (uri.toString() != settings.customUri && uri.toString() != settings.systemUri) runCatching {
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
        if (uri != null && uri != settings.systemUri) runCatching {
            contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun refresh() { syncing = true; refreshers.forEach { it() }; syncing = false }
    private fun previewStatus(message: String) { status.text = message; stop.isEnabled = preview.isActive; stop.alpha = if (preview.isActive) 1f else .45f }
    override fun onStop() {
        val wasPlaying = preview.isActive
        preview.stop()
        if (::stop.isInitialized) { stop.isEnabled = false; stop.alpha = .45f; if (wasPlaying) status.text = "Preview stopped." }
        super.onStop()
    }
    override fun onDestroy() { preview.stop(); super.onDestroy() }

    private fun interval(parent: LinearLayout, title: String, get: () -> Int, unit: String, presets: List<Int>, maximum: Int,
                         enabled: () -> Boolean = { true }, set: (Int) -> Unit) {
        fun name(value: Int) = if (value == 0) "Once only" else "Every $value $unit"
        row(parent, title, { name(get()) }, enabled) {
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

    private fun row(parent: LinearLayout, title: String, value: () -> String, enabled: () -> Boolean = { true }, action: () -> Unit) {
        parent.addView(label(title, 13f, muted = true))
        val control = button("") { action() }.also(parent::addView)
        refreshers.add { control.text = value() + "  ›"; control.contentDescription = "$title: ${value()}"; control.isEnabled = enabled(); control.alpha = if (enabled()) 1f else .45f }
    }

    private fun toggle(parent: LinearLayout, title: String, get: () -> Boolean, enabled: () -> Boolean = { true }, set: (Boolean) -> Unit) {
        val control = Switch(this).apply {
            text = title; textSize = if (round) 14f else 16f; setTextColor(GlucosePalette.WHITE); minHeight = dp(48); switchPadding = dp(8)
            thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(GlucosePalette.WHITE, GlucosePalette.GREY))
            trackTintList = ColorStateList.valueOf(GlucosePalette.GREY)
            setOnCheckedChangeListener { _, checked -> if (!syncing) set(checked) }
        }
        parent.addView(control)
        refreshers.add { control.isChecked = get(); control.isEnabled = enabled(); control.alpha = if (enabled()) 1f else .45f }
    }

    private fun card(parent: LinearLayout, title: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; val padding = dp(if (round) 10 else 16); setPadding(padding, dp(12), padding, dp(14))
        background = GradientDrawable().apply { setColor(0xff141414.toInt()); cornerRadius = dp(18).toFloat() }
        addView(label(title, if (round) 18f else 21f, bold = true))
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
    }

    private fun button(title: String, action: () -> Unit) = Button(this).apply {
        text = title; isAllCaps = false; textSize = if (round) 13f else 15f; minHeight = dp(48)
        setTextColor(GlucosePalette.WHITE); gravity = Gravity.START or Gravity.CENTER_VERTICAL
        backgroundTintList = ColorStateList.valueOf(0xff242424.toInt()); setOnClickListener { action() }
    }

    private fun label(value: String, size: Float, muted: Boolean = false, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size; setTextColor(if (muted) GlucosePalette.GREY else GlucosePalette.WHITE)
        if (bold) typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(4), 0, dp(4))
    }
    private fun styleDialog(dialog: AlertDialog) {
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).forEach { dialog.getButton(it)?.setTextColor(GlucosePalette.WHITE) }
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private companion object { const val REQUEST_TONE = 41; const val REQUEST_AUDIO = 42 }
}
