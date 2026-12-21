package glucowatch.alerts

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import glucowatch.core.*
import org.json.JSONArray
import org.json.JSONObject

class AlertPreferences(private val context: Context) {
    val prefs = context.getSharedPreferences("glucose-alerts", Context.MODE_PRIVATE)
    fun bindAccount(account: String) {
        val key = DebugDefaults.fingerprint(account)
        if (prefs.getString("account", "") != key) {
            // Another account's warning must not stay on the screen or hold back this account's first one.
            prefs.edit().putString("account", key).remove("reading").remove("sent").remove("kind").remove("strength").remove("history").apply()
            context.getSystemService(NotificationManager::class.java)?.cancel(AlertNotifications.ID)
        }
    }
    fun load() = GlucoseAlertSettings(
        enabled = prefs.getBoolean("enabled", false), lowEnabled = prefs.getBoolean("low", true), highEnabled = prefs.getBoolean("high", true),
        lowMgdl = prefs.getInt("lowMgdl", 90), urgentLowMgdl = prefs.getInt("urgent", 54),
        fallMgdlPerMinute = prefs.getFloat("fall", 2f).toDouble(), highMgdl = prefs.getInt("highMgdl", 220),
        forecastMinutes = prefs.getInt("forecast", 20), repeatMinutes = prefs.getInt("repeat", 15),
        lowRepeatMinutes = prefs.getInt("lowRepeat", 5).coerceIn(5, 60), hypoMgdl = prefs.getInt("hypo", 70).coerceIn(40, 80))
    /** How a strong warning reaches the person; sound and vibration unless they chose one of them. */
    var delivery: AlertDelivery
        get() = AlertDelivery.of(prefs.getString("delivery", null))
        set(value) { prefs.edit().putString("delivery", value.name).apply() }
    /** How a gentle warning (out of range, forecast recovering) or an early one (in range, forecast crossing) reaches the person. */
    var gentleDelivery: AlertDelivery
        get() = AlertDelivery.of(prefs.getString("gentleDelivery", null))
        set(value) { prefs.edit().putString("gentleDelivery", value.name).apply() }
    fun delivery(strength: GlucoseAlertStrength) = if (strength == GlucoseAlertStrength.STRONG) delivery else gentleDelivery
    fun save(s: GlucoseAlertSettings) { prefs.edit().putBoolean("enabled", s.enabled).putBoolean("low", s.lowEnabled)
        .putBoolean("high", s.highEnabled).putInt("lowMgdl", s.lowMgdl).putInt("urgent", s.urgentLowMgdl)
        .putFloat("fall", s.fallMgdlPerMinute.toFloat()).putInt("highMgdl", s.highMgdl)
        .putInt("forecast", s.forecastMinutes).putInt("repeat", s.repeatMinutes).putInt("lowRepeat", s.lowRepeatMinutes).putInt("hypo", s.hypoMgdl).apply() }
}

/** Same evaluation and notification behavior on each device. Never sends pump commands. */
object AlertNotifications {
    /** The channel earlier versions used: the device's quiet notification sound, now replaced by [channelId]. */
    private const val LEGACY_CHANNEL = "glucose_danger_alerts"
    internal const val ID = 31
    /** The channel for the person's chosen delivery of a strong warning, made if missing. */
    fun channelId(context: Context): String = AlertDelivery.channel(context, "glucose_warnings", "Glucose warnings",
        "Urgent lows, lows and highs the forecast does not bring back", AlertPreferences(context).delivery, listOf(LEGACY_CHANNEL))
    /**
     * The channel of a gentle or early warning: its own sound and vibration choice, and short, as a channel's sound is
     * fixed; the strong one rings with the alarm tone and three long pulses.
     */
    fun gentleChannelId(context: Context): String = AlertDelivery.channel(context, "glucose_gentle", "Glucose warnings, gentle",
        "Out of range but the forecast is recovering, or in range but the forecast crosses the line", AlertPreferences(context).gentleDelivery,
        gentle = true)
    fun channelId(context: Context, strength: GlucoseAlertStrength): String =
        if (strength == GlucoseAlertStrength.STRONG) channelId(context) else gentleChannelId(context)
    fun channel(context: Context): NotificationManager = context.getSystemService(NotificationManager::class.java).also { channelId(context) }
    /** Whether a warning of [strength] can be shown: notifications allowed, and that warning's own channel not turned off. */
    fun available(context: Context, strength: GlucoseAlertStrength = GlucoseAlertStrength.STRONG): Boolean {
        val manager = channel(context)
        return manager.areNotificationsEnabled() && manager.getNotificationChannel(channelId(context, strength))?.importance.let { it != null && it != NotificationManager.IMPORTANCE_NONE } &&
            (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }
    private fun rank(strength: GlucoseAlertStrength) = when (strength) {
        GlucoseAlertStrength.EARLY -> 0; GlucoseAlertStrength.GENTLE -> 1; GlucoseAlertStrength.STRONG -> 2
    }
    @Synchronized
    fun evaluate(context: Context, account: String, demo: Boolean, readings: List<GlucoseReading>, forecast: Prediction?, icon: Int, destination: Class<out Activity>) {
        val manager = channel(context); val store = AlertPreferences(context); val settings = store.load()
        val key = DebugDefaults.fingerprint(account); val p = store.prefs
        if (p.getString("account", "") != key) { store.bindAccount(account); manager.cancel(ID) }
        // An evaluation that runs on older readings than the last warning (a slow fetch finishing late) changes nothing.
        val newest = readings.maxOfOrNull { it.timeMillis } ?: 0L
        if (newest < p.getLong("reading", 0)) return
        val event = if (demo) null else GlucoseAlerts.evaluate(readings, forecast, settings, System.currentTimeMillis())
        if (event == null) { manager.cancel(ID); p.edit().remove("kind").remove("strength").apply(); return }
        val now = System.currentTimeMillis()
        val last = p.getString("kind", "").orEmpty()
        val lastStrength = p.getString("strength", null)?.let { name -> GlucoseAlertStrength.entries.firstOrNull { it.name == name } }
        // A new episode (none before, or another kind: low after high, urgent after low) and a rise in strength come at
        // once, even on the same reading; a plain repeat needs a newer reading and its interval.
        val newEpisode = last != event.kind.name
        val stronger = lastStrength != null && rank(event.strength) > rank(lastStrength)
        if (!newEpisode && !stronger) {
            if (p.getLong("reading", 0) >= event.readingTime) return
            if (now - p.getLong("sent", 0) < settings.repeatMs(event)) return
        }
        if (!available(context, event.strength)) return
        val open = PendingIntent.getActivity(context, ID, Intent(context, destination), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(context, channelId(context, event.strength)).setSmallIcon(icon).setContentTitle(event.title)
            .setContentText("${event.mgdl} mg/dL. ${event.message}")
            .setStyle(Notification.BigTextStyle().bigText("${event.mgdl} mg/dL${if (event.predicted) " now; forecast crosses threshold" else ""}. ${event.message}"))
            .setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(open).setAutoCancel(true)
            // The phone's warning goes on to a paired watch through the watch's own app (Galaxy Wearable, Wear OS), so the
            // watch buzzes with the phone even when its own readings are behind; the watch's own warning stays on the watch.
            .setLocalOnly(!AlertBridge.onPhone(context)).build()
        try { manager.notify(ID, notification) } catch (_: SecurityException) { return }
        val history = JSONArray(p.getString("history", "[]"))
        history.put(JSONObject().put("time", now).put("title", event.title).put("mgdl", event.mgdl))
        val bounded = JSONArray(); (maxOf(0, history.length() - 30) until history.length()).forEach { bounded.put(history.getJSONObject(it)) }
        p.edit().putLong("reading", event.readingTime).putLong("sent", now).putString("kind", event.kind.name).putString("strength", event.strength.name).putString("history", bounded.toString()).apply()
    }
}
