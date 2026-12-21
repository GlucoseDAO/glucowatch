package glucowatch.alerts

import android.content.Context

enum class AlarmSound(val label: String) {
    BEEP("Simple beep"), DOUBLE_BEEP("Double beep"), CHIME("Soft chime"),
    SYSTEM("Device alarm tone"), CUSTOM("Favorite tune"),
}

enum class AlarmVibration(val label: String, val timings: LongArray) {
    SINGLE("Single pulse", longArrayOf(0, 180)),
    DOUBLE("Double pulse", longArrayOf(0, 180, 120, 180)),
    TRIPLE("Triple pulse", longArrayOf(0, 120, 100, 120, 100, 120)),
    LONG("Long pulse", longArrayOf(0, 650)),
}

enum class AlarmStrength(val label: String, val amplitude: Int) {
    DEVICE("Device default", -1), LIGHT("Light", 64), MEDIUM("Medium", 150), STRONG("Strong", 255),
}

/** Delivery choices only. No glucose trigger or background alarm is enabled by saving these. */
data class AlarmDeliverySettings(
    val sound: Boolean = true,
    val vibration: Boolean = true,
    // Loud by default (Livia, 2026-12-21: a 75 % beep for 15 s was hardly louder than the vibration): the system alarm tone
    // at full alarm volume, for a minute unless acknowledged. A saved choice keeps its own values.
    val tone: AlarmSound = AlarmSound.SYSTEM,
    val systemUri: String? = null,
    val systemName: String? = null,
    val customUri: String? = null,
    val customName: String? = null,
    val volume: Int = 100,
    val fadeSeconds: Int = 0,
    val beepEverySeconds: Int = 5,
    val loopTune: Boolean = true,
    val durationSeconds: Int = 60,
    val pattern: AlarmVibration = AlarmVibration.DOUBLE,
    val strength: AlarmStrength = AlarmStrength.DEVICE,
    val vibrateEverySeconds: Int = 5,
    val repeatMinutes: Int = 0,
    /** Zero means continue reminders until acknowledged. */
    val reminderLimit: Int = 3,
    val snoozeMinutes: Int = 10,
)

class AlarmDeliveryPreferences(private val context: Context, private val alarmPattern: AlarmPattern? = null) {
    private val prefs = context.getSharedPreferences("predictive-alarm-draft", Context.MODE_PRIVATE)
    private val prefix = alarmPattern?.let { "pattern.${it.key}." }.orEmpty()
    val usesDefault get() = alarmPattern != null && !prefs.getBoolean(prefix + "custom", false)
    fun useDefault(value: Boolean) {
        check(alarmPattern != null)
        if (!value && !prefs.getBoolean(prefix + "configured", false)) save(AlarmDeliveryPreferences(context).load())
        else prefs.edit().putBoolean(prefix + "custom", !value).apply()
    }
    /** A persisted document grant belongs to the app, so keep it while any style references it. */
    fun hasAudioReference(uri: String) = prefs.all.any { (key, value) ->
        value == uri && (key.endsWith("delivery.customUri") || key.endsWith("delivery.systemUri"))
    }
    private inline fun <reified T : Enum<T>> choice(key: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == prefs.getString(prefix + key, null) } ?: default

    fun load(): AlarmDeliverySettings {
        if (usesDefault) return AlarmDeliveryPreferences(context).load()
        return AlarmDeliverySettings(
        sound = prefs.getBoolean(prefix + "sound", true), vibration = prefs.getBoolean(prefix + "vibration", true),
        tone = choice("delivery.tone", AlarmSound.SYSTEM),
        systemUri = prefs.getString(prefix + "delivery.systemUri", null), systemName = prefs.getString(prefix + "delivery.systemName", null),
        customUri = prefs.getString(prefix + "delivery.customUri", null), customName = prefs.getString(prefix + "delivery.customName", null),
        volume = prefs.getInt(prefix + "delivery.volume", 100).coerceIn(1, 100),
        fadeSeconds = prefs.getInt(prefix + "delivery.fade", 0).coerceIn(0, 30),
        beepEverySeconds = prefs.getInt(prefix + "delivery.beepEvery", 5).coerceIn(0, 300),
        loopTune = prefs.getBoolean(prefix + "delivery.loop", true),
        durationSeconds = prefs.getInt(prefix + "delivery.duration", 60).coerceIn(5, 120),
        pattern = choice("delivery.pattern", AlarmVibration.DOUBLE), strength = choice("delivery.strength", AlarmStrength.DEVICE),
        vibrateEverySeconds = prefs.getInt(prefix + "delivery.vibrateEvery", 5).coerceIn(0, 300),
        repeatMinutes = prefs.getString(prefix + "repeat", null)?.toDoubleOrNull()?.takeIf { it.isFinite() && it in 1.0..1440.0 }?.toInt() ?: 0,
        reminderLimit = prefs.getInt(prefix + "delivery.limit", 3).coerceIn(0, 10),
        snoozeMinutes = prefs.getInt(prefix + "delivery.snooze", 10).coerceIn(1, 60),
    )
    }

    fun save(s: AlarmDeliverySettings) {
        val edit = prefs.edit()
        // Write only this profile's keys; existing device defaults remain untouched.
        if (alarmPattern != null) edit.putBoolean(prefix + "custom", true).putBoolean(prefix + "configured", true)
        edit.putBoolean(prefix + "sound", s.sound).putBoolean(prefix + "vibration", s.vibration)
            .putString(prefix + "delivery.tone", s.tone.name).putString(prefix + "delivery.systemUri", s.systemUri).putString(prefix + "delivery.systemName", s.systemName)
            .putString(prefix + "delivery.customUri", s.customUri).putString(prefix + "delivery.customName", s.customName)
            .putInt(prefix + "delivery.volume", s.volume).putInt(prefix + "delivery.fade", s.fadeSeconds)
            .putInt(prefix + "delivery.beepEvery", s.beepEverySeconds).putBoolean(prefix + "delivery.loop", s.loopTune)
            .putInt(prefix + "delivery.duration", s.durationSeconds).putString(prefix + "delivery.pattern", s.pattern.name)
            .putString(prefix + "delivery.strength", s.strength.name).putInt(prefix + "delivery.vibrateEvery", s.vibrateEverySeconds)
            .putInt(prefix + "delivery.limit", s.reminderLimit).putInt(prefix + "delivery.snooze", s.snoozeMinutes)
        if (s.repeatMinutes == 0) edit.remove(prefix + "repeat") else edit.putString(prefix + "repeat", s.repeatMinutes.toString())
        edit.apply()
    }
}
