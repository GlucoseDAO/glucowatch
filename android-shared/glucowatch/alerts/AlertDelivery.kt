package glucowatch.alerts

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager

/**
 * How a warning reaches the person: sound and vibration (the default), sound only, or vibration only. A watch's
 * notification sound is quiet or off by default and a short buzz is easy to miss, so the sound is the device's
 * alarm tone on the alarm stream, and the vibration three long pulses.
 */
enum class AlertDelivery(val label: String, val sound: Boolean, val vibrate: Boolean) {
    BOTH("Sound and vibration", true, true),
    SOUND("Sound only", true, false),
    VIBRATE("Vibration only", false, true);

    companion object {
        val PATTERN = longArrayOf(0, 600, 300, 600, 300, 600)
        /** A gentle warning: one short double pulse, and the notification tone rather than the alarm tone. */
        val GENTLE_PATTERN = longArrayOf(0, 250, 200, 250)

        fun of(name: String?): AlertDelivery = entries.firstOrNull { it.name == name } ?: BOTH

        /**
         * The notification channel for [delivery] of one kind of warning, made if missing: `<prefix>_<delivery>`. Android
         * fixes a channel's sound and vibration once it exists, so each choice has its own channel; the others of
         * the same kind, and [legacy] ones an earlier version made, are deleted so the system settings list only one.
         */
        fun channel(context: Context, prefix: String, name: String, description: String, delivery: AlertDelivery, legacy: List<String> = emptyList(), gentle: Boolean = false): String {
            val manager = context.getSystemService(NotificationManager::class.java)
            val id = "${prefix}_${delivery.name.lowercase()}"
            if (manager.getNotificationChannel(id) == null) {
                manager.createNotificationChannel(NotificationChannel(id, "$name (${delivery.label.lowercase()})", NotificationManager.IMPORTANCE_HIGH).apply {
                    this.description = description
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
                    if (delivery.sound) {
                        val tone = if (gentle) RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                            else RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                        // Both on the alarm stream, so a watch with its notification sound off still plays them.
                        setSound(tone, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    } else setSound(null, null)
                    enableVibration(delivery.vibrate)
                    if (delivery.vibrate) vibrationPattern = if (gentle) GENTLE_PATTERN else PATTERN
                })
            }
            (entries.filter { it != delivery }.map { "${prefix}_${it.name.lowercase()}" } + legacy)
                .forEach { old -> if (manager.getNotificationChannel(old) != null) manager.deleteNotificationChannel(old) }
            return id
        }
    }
}
