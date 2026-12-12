package io.github.antonkulaga.glucowatch.data

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import io.github.antonkulaga.glucowatch.R
import io.github.antonkulaga.glucowatch.ui.MainActivity

/** Warns once per reading when it becomes old, even if the next network fetch is delayed. */
class StaleAlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        android.util.Log.i("GlucoStale", "Stale alarm fired")
        val state = GlucoseRepository(context).state()
        RefreshReceiver.updateComplications(context)
        schedule(context, state)
        android.util.Log.i("GlucoStale", "Stale alarm handled: complications updated, alarm rescheduled or alert shown")
    }

    companion object {
        private const val NOTIFICATION_ID = 10
        // The channels of earlier versions, deleted once the current one is made.
        private const val VIBRATE_CHANNEL = "stale_vibrate"
        private const val SOUND_CHANNEL = "stale_sound"
        private const val ALERTED_KEY = "lastAlertedReading"

        fun schedule(context: Context, state: GlucoseState) {
            val alarms = context.getSystemService(AlarmManager::class.java)
            val pending = PendingIntent.getBroadcast(
                context, 0, Intent(context, StaleAlertReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            alarms.cancel(pending)
            val manager = context.getSystemService(NotificationManager::class.java)
            val latest = state.latest
            if (state.settings.source == DataSource.DEMO || latest == null) {
                manager.cancel(NOTIFICATION_ID)
                return
            }
            if (state.isStale()) {
                if (state.settings.staleAlert == StaleAlert.OFF) manager.cancel(NOTIFICATION_ID)
                else notifyOnce(context, state, manager)
                return
            }
            manager.cancel(NOTIFICATION_ID)
            val delay = (latest.timeMillis + GlucoseState.STALE_AFTER_MS + 1 - System.currentTimeMillis()).coerceAtLeast(1)
            val at = SystemClock.elapsedRealtime() + delay
            if (alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
            }
        }

        private fun notifyOnce(context: Context, state: GlucoseState, manager: NotificationManager) {
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val latest = state.latest ?: return
            val key = "${state.settings.accountKey}:${latest.timeMillis}"
            val prefs = context.getSharedPreferences("stale-alert", Context.MODE_PRIVATE)
            if (prefs.getString(ALERTED_KEY, null) == key) return
            val delivery = state.settings.staleAlert.delivery ?: return
            val channel = glucowatch.alerts.AlertDelivery.channel(context, "stale_reading", "Old glucose reading",
                "Warn when the latest glucose reading is more than 10 minutes old", delivery, legacy = listOf(VIBRATE_CHANNEL, SOUND_CHANNEL))
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            manager.notify(NOTIFICATION_ID, Notification.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("Glucose reading is old")
                .setContentText("Last reading was ${state.ageMinutes()} min ago. Check the source app.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .build())
            prefs.edit().putString(ALERTED_KEY, key).apply()
        }
    }
}
