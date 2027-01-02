package io.github.antonkulaga.glucowatch.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

/**
 * Keeps work the person started runnable while another screen is in front: the collection of a site's download, and the making of a report.
 * Whoever started it stops it, and it ends with the last of them. No boot or background restart: a reclaimed activity restores its private
 * checkpoint when the user returns.
 */
class ExportDownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ExportDiagnostics.event(this, "collector_service_created")
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Export downloads", NotificationManager.IMPORTANCE_LOW))
        try {
            startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            ExportDiagnostics.event(this, "collector_foreground_started")
            up = this
            // Stopped before it was up: only now may it end, since Android closes an app whose service never came to the foreground.
            if (wanted.isEmpty()) stopSelf()
        } catch (e: Exception) {
            ExportDiagnostics.event(this, "collector_foreground_failed", error = e)
            stopSelf() // A system quota must not crash the export activity.
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (up === this) show()
        return START_NOT_STICKY
    }

    override fun onDestroy() { if (up === this) up = null; super.onDestroy() }

    private fun show() = getSystemService(NotificationManager::class.java).notify(ID, notification())

    private fun notification(): Notification {
        val workout = WORKOUT in wanted
        val open = PendingIntent.getActivity(this, if (workout) 1 else 0, if (workout) Intent(this, WorkoutImportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            else Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val (title, text) = when {
            REPORT in wanted -> "Making your report" to "You can leave this screen. Open GlucoPhone again to see the report."
            workout -> "Collecting workout download" to "Waiting for a completed FIT file in your selected folder"
            else -> "Collecting export downloads" to "Imports completed CSVs and opens the next selected source"
        }
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_launcher).setContentTitle(title).setContentText(text)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).build()
    }

    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }

    companion object {
        const val FOLDER = "folder"; const val WORKOUT = "workout"; const val REPORT = "report"
        private const val CHANNEL = "export-downloads"
        private const val ID = 4203
        /** Who needs the service now. Main thread, like all of this. */
        private val wanted = mutableSetOf<String>()
        private var up: ExportDownloadService? = null
        fun start(context: Context, why: String) {
            wanted += why
            try { context.startForegroundService(Intent(context, ExportDownloadService::class.java)) } catch (e: Exception) { wanted -= why; throw e }
        }
        fun stop(context: Context, why: String) {
            if (!wanted.remove(why)) return
            val service = up ?: return
            if (wanted.isEmpty()) context.stopService(Intent(context, ExportDownloadService::class.java)) else service.show()
        }
    }
}
