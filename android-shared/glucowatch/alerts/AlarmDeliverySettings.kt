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
    val tone: AlarmSound = AlarmSound.BEEP,
    val systemUri: String? = null,
    val systemName: String? = null,
    val customUri: String? = null,
    val customName: String? = null,
    val volume: Int = 75,
    val fadeSeconds: Int = 0,
    val beepEverySeconds: Int = 5,
    val loopTune: Boolean = true,
    val durationSeconds: Int = 15,
    val pattern: AlarmVibration = AlarmVibration.DOUBLE,
    val strength: AlarmStrength = AlarmStrength.DEVICE,
    val vibrateEverySeconds: Int = 5,
    val repeatMinutes: Int = 0,
    /** Zero means continue reminders until acknowledged. */
    val reminderLimit: Int = 3,
    val snoozeMinutes: Int = 10,
)

class AlarmDeliveryPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("predictive-alarm-draft", Context.MODE_PRIVATE)
    private inline fun <reified T : Enum<T>> choice(key: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == prefs.getString(key, null) } ?: default

    fun load() = AlarmDeliverySettings(
        sound = prefs.getBoolean("sound", true), vibration = prefs.getBoolean("vibration", true),
        tone = choice("delivery.tone", AlarmSound.BEEP),
        systemUri = prefs.getString("delivery.systemUri", null), systemName = prefs.getString("delivery.systemName", null),
        customUri = prefs.getString("delivery.customUri", null), customName = prefs.getString("delivery.customName", null),
        volume = prefs.getInt("delivery.volume", 75).coerceIn(1, 100),
        fadeSeconds = prefs.getInt("delivery.fade", 0).coerceIn(0, 30),
        beepEverySeconds = prefs.getInt("delivery.beepEvery", 5).coerceIn(0, 300),
        loopTune = prefs.getBoolean("delivery.loop", true),
        durationSeconds = prefs.getInt("delivery.duration", 15).coerceIn(5, 120),
        pattern = choice("delivery.pattern", AlarmVibration.DOUBLE), strength = choice("delivery.strength", AlarmStrength.DEVICE),
        vibrateEverySeconds = prefs.getInt("delivery.vibrateEvery", 5).coerceIn(0, 300),
        repeatMinutes = prefs.getString("repeat", null)?.toDoubleOrNull()?.takeIf { it.isFinite() && it in 1.0..1440.0 }?.toInt() ?: 0,
        reminderLimit = prefs.getInt("delivery.limit", 3).coerceIn(0, 10),
        snoozeMinutes = prefs.getInt("delivery.snooze", 10).coerceIn(1, 60),
    )

    fun save(s: AlarmDeliverySettings) {
        val edit = prefs.edit().putBoolean("sound", s.sound).putBoolean("vibration", s.vibration)
            .putString("delivery.tone", s.tone.name).putString("delivery.systemUri", s.systemUri).putString("delivery.systemName", s.systemName)
            .putString("delivery.customUri", s.customUri).putString("delivery.customName", s.customName)
            .putInt("delivery.volume", s.volume).putInt("delivery.fade", s.fadeSeconds)
            .putInt("delivery.beepEvery", s.beepEverySeconds).putBoolean("delivery.loop", s.loopTune)
            .putInt("delivery.duration", s.durationSeconds).putString("delivery.pattern", s.pattern.name)
            .putString("delivery.strength", s.strength.name).putInt("delivery.vibrateEvery", s.vibrateEverySeconds)
            .putInt("delivery.limit", s.reminderLimit).putInt("delivery.snooze", s.snoozeMinutes)
        if (s.repeatMinutes == 0) edit.remove("repeat") else edit.putString("repeat", s.repeatMinutes.toString())
        edit.apply()
    }
}
