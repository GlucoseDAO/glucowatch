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

class AlertPreferences(context: Context) {
    val prefs = context.getSharedPreferences("glucose-alerts", Context.MODE_PRIVATE)
    fun bindAccount(account: String) {
        val key = DebugDefaults.fingerprint(account)
        if (prefs.getString("account", "") != key) prefs.edit().putString("account", key)
            .remove("reading").remove("sent").remove("kind").remove("history").apply()
    }
    fun load() = GlucoseAlertSettings(
        enabled = prefs.getBoolean("enabled", false), lowEnabled = prefs.getBoolean("low", true), highEnabled = prefs.getBoolean("high", true),
        lowMgdl = prefs.getInt("lowMgdl", 90), urgentLowMgdl = prefs.getInt("urgent", 54),
        fallMgdlPerMinute = prefs.getFloat("fall", 2f).toDouble(), highMgdl = prefs.getInt("highMgdl", 220),
        forecastMinutes = prefs.getInt("forecast", 20), repeatMinutes = prefs.getInt("repeat", 15))
    /** How a warning reaches the person; sound and vibration unless they chose one of them. */
    var delivery: AlertDelivery
        get() = AlertDelivery.of(prefs.getString("delivery", null))
        set(value) { prefs.edit().putString("delivery", value.name).apply() }
    fun save(s: GlucoseAlertSettings) { prefs.edit().putBoolean("enabled", s.enabled).putBoolean("low", s.lowEnabled)
        .putBoolean("high", s.highEnabled).putInt("lowMgdl", s.lowMgdl).putInt("urgent", s.urgentLowMgdl)
        .putFloat("fall", s.fallMgdlPerMinute.toFloat()).putInt("highMgdl", s.highMgdl)
        .putInt("forecast", s.forecastMinutes).putInt("repeat", s.repeatMinutes).apply() }
}

/** Same evaluation and notification behavior on each device. Never sends pump commands. */
object AlertNotifications {
    /** The channel earlier versions used: the device's quiet notification sound, now replaced by [channelId]. */
    private const val LEGACY_CHANNEL = "glucose_danger_alerts"
    private const val ID = 31
    /** The channel for the person's chosen delivery, made if missing. */
    fun channelId(context: Context): String = AlertDelivery.channel(context, "glucose_warnings", "Glucose warnings",
        "Rapid falls near low glucose, urgent lows and high glucose", AlertPreferences(context).delivery, listOf(LEGACY_CHANNEL))
    fun channel(context: Context): NotificationManager = context.getSystemService(NotificationManager::class.java).also { channelId(context) }
    fun available(context: Context): Boolean {
        val manager = channel(context)
        return manager.areNotificationsEnabled() && manager.getNotificationChannel(channelId(context))?.importance.let { it != null && it != NotificationManager.IMPORTANCE_NONE } &&
            (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }
    @Synchronized
    fun evaluate(context: Context, account: String, demo: Boolean, readings: List<GlucoseReading>, forecast: Prediction?, icon: Int, destination: Class<out Activity>) {
        val manager = channel(context); val store = AlertPreferences(context); val settings = store.load()
        val key = DebugDefaults.fingerprint(account); val p = store.prefs
        if (p.getString("account", "") != key) { store.bindAccount(account); manager.cancel(ID) }
        val event = if (demo) null else GlucoseAlerts.evaluate(readings, forecast, settings, System.currentTimeMillis())
        if (event == null) { manager.cancel(ID); p.edit().remove("kind").apply(); return }
        val now = System.currentTimeMillis()
        if (p.getLong("reading", 0) >= event.readingTime) return
        val last = p.getString("kind", "")
        val escalation = event.kind == GlucoseAlertKind.URGENT_LOW && last != GlucoseAlertKind.URGENT_LOW.name ||
            event.kind == GlucoseAlertKind.FALLING_LOW && last == GlucoseAlertKind.HIGH.name
        if (!escalation && now - p.getLong("sent", 0) < settings.repeatMinutes * 60_000L) return
        if (!available(context)) return
        val open = PendingIntent.getActivity(context, ID, Intent(context, destination), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(context, channelId(context)).setSmallIcon(icon).setContentTitle(event.title)
            .setContentText("${event.mgdl} mg/dL. ${event.message}")
            .setStyle(Notification.BigTextStyle().bigText("${event.mgdl} mg/dL${if (event.predicted) " now; forecast crosses threshold" else ""}. ${event.message}"))
            .setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(open).setAutoCancel(true).setLocalOnly(true).build()
        try { manager.notify(ID, notification) } catch (_: SecurityException) { return }
        val history = JSONArray(p.getString("history", "[]"))
        history.put(JSONObject().put("time", now).put("title", event.title).put("mgdl", event.mgdl))
        val bounded = JSONArray(); (maxOf(0, history.length() - 30) until history.length()).forEach { bounded.put(history.getJSONObject(it)) }
        p.edit().putLong("reading", event.readingTime).putLong("sent", now).putString("kind", event.kind.name).putString("history", bounded.toString()).apply()
    }
}
