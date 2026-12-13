package io.github.antonkulaga.glucowatch.phone

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import glucowatch.core.DexcomNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Reads only ongoing G6 notifications after the user opts in. No notification text is logged or saved. */
class DexcomNotificationService : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repository by lazy { PhoneRepository(this) }

    /** When the reading last stored was posted. A repaint within a minute of it is never a new reading ([DexcomNotification.isNew]). */
    @Volatile private var lastStored = 0L

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // Every notification of every app on the phone comes through here: the package is looked at first, and the
        // settings are read only for the G6 app's own.
        if (!DexcomNotification.supports(sbn.packageName) || !sbn.isOngoing) return
        // The G6 app repaints its notification between readings. Until 0.1.35 every repaint built the notification's
        // views, read two weeks of history and wrote the archive before it was found to be no new reading.
        if (sbn.postTime - lastStored in 0 until DexcomNotification.MIN_GAP_MS) return
        val settings = PhoneSettingsStore(this).load()
        if (!settings.usesDexcomNotifications) return
        val notification = sbn.notification
        val fields = runCatching { textFields(notification) }.getOrDefault(emptyList())
        // postTime is the time Android posted this update, not a guaranteed sensor timestamp.
        // Never import activeNotifications on reconnect or stamp an existing notification with 'now'.
        val reading = DexcomNotification.parse(sbn.packageName, fields, sbn.postTime, System.currentTimeMillis())
        scope.launch { if (repository.acceptNotification(settings, sbn.packageName, reading) && reading != null) lastStored = reading.timeMillis }
    }

    @Suppress("DEPRECATION") // G6 Quick Glance uses custom RemoteViews on some regional releases.
    private fun textFields(notification: Notification): List<String> = buildList {
        val extras = notification.extras
        listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT,
            Notification.EXTRA_SUB_TEXT).forEach { key -> extras.getCharSequence(key)?.toString()?.let(::add) }
        extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { add(it.toString()) }
        fun visit(view: View) {
            if (view.visibility != View.VISIBLE) return
            if (view is TextView) add(view.text.toString())
            // Some releases expose their arrow as an accessible image description.
            view.contentDescription?.toString()?.let(::add)
            if (view is ViewGroup) for (i in 0 until view.childCount) visit(view.getChildAt(i))
        }
        listOfNotNull(notification.contentView, notification.bigContentView).forEach { remote ->
            runCatching { visit(remote.apply(this@DexcomNotificationService, null)) }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /**
         * Asks Android to bind the listener again, when the person allowed it. Android does not always do so by itself
         * after the app was updated or its process was stopped, and until it does no reading arrives. Does nothing
         * while the listener is bound.
         */
        fun rebind(context: Context) {
            if (!hasAccess(context)) return
            runCatching { requestRebind(ComponentName(context, DexcomNotificationService::class.java)) }
        }

        fun hasAccess(context: Context): Boolean = context.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(context, DexcomNotificationService::class.java))
    }
}
