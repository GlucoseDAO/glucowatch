package io.github.antonkulaga.glucowatch.phone

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Trials go on with the screen closed (the owner, 2026-12-11: "pushing people to constantly have the screen open is
 * idiotic"): every running trial whose [TrialEntry.backgroundSeconds] is above 0 gets a round at about that interval.
 * Five minutes or more: the same inexact alarm and job the glucose alarms use, cheap on battery, which Android may
 * stretch in deep sleep. Under five minutes: [TrialStreamService], a foreground service with a notification, which
 * Android 15+ allows about 6 hours a day; when it may not run, the periodic job carries on at five minutes.
 * A round shares (or streams) new readings, reads a streamed host's readings, and scores guesses whose time has passed.
 */
object TrialRounds {
    const val DEFAULT_SECONDS = 300
    /** Under this, a foreground service; at or above, the periodic job. */
    const val FAST_BELOW_SECONDS = 300
    /** The intervals offered, in seconds; 0 is "only while the Trials screen is open". */
    val CHOICES = listOf(30, 60, 300, 900, 3600, 0)
    private const val JOB = 32
    private const val LAST = "trial-rounds"

    /** Set while the Trials screen shows: its own loop plays the trials then, and background rounds stand aside. */
    @Volatile var visible = false

    fun label(seconds: Int) = when {
        seconds == 0 -> "Only while this screen is open"
        seconds < 60 -> "Every $seconds s"
        seconds < 3600 -> "Every ${seconds / 60} min"
        else -> "Every ${seconds / 3600} h"
    }

    private fun background(context: Context) = TrialStore(context).all().filter { it.running && it.backgroundSeconds > 0 }

    /**
     * Sets the next periodic round, and starts or stops the fast service. Called whenever a trial starts, stops, leaves
     * or changes its interval, and after a reboot ([fromBoot]: Android 15 lets no data-sync service start then).
     */
    fun schedule(context: Context, fromBoot: Boolean = false) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val pending = PendingIntent.getBroadcast(context, JOB, Intent(context, TrialRoundReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        alarms.cancel(pending)
        val running = background(context)
        val fast = running.filter { it.backgroundSeconds < FAST_BELOW_SECONDS }
        if (fast.isNotEmpty() && !fromBoot) TrialStreamService.start(context) else TrialStreamService.stop(context)
        if (running.isEmpty()) { context.getSystemService(JobScheduler::class.java).cancel(JOB); return }
        // The periodic round covers every trial, and the fast ones too whenever their service may not run.
        val seconds = running.minOf { maxOf(it.backgroundSeconds, FAST_BELOW_SECONDS) }
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + seconds * 1000L, pending)
    }

    /** The shortest interval among the running fast trials, for the service's loop; null when there is none. */
    internal fun fastSeconds(context: Context): Int? =
        background(context).filter { it.backgroundSeconds < FAST_BELOW_SECONDS }.minOfOrNull { it.backgroundSeconds }

    internal fun startJob(context: Context) {
        context.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(JOB, ComponentName(context, TrialRoundJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setOverrideDeadline(60_000).build())
    }

    /** One background round for every running trial whose own interval has passed. */
    internal suspend fun run(context: Context) {
        if (visible) return
        val prefs = context.getSharedPreferences(LAST, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        // A little slack (a fifth of the interval, at most a minute), so a wake-up a moment early still counts.
        val due = TrialStore(context).all().filter { entry ->
            entry.running && entry.backgroundSeconds > 0 &&
                now - prefs.getLong(entry.id, 0L) >= entry.backgroundSeconds * 1000L - minOf(60_000L, entry.backgroundSeconds * 200L)
        }
        if (due.isEmpty()) return
        TrialRunner(context).round(due, now)
        prefs.edit().apply { due.forEach { putLong(it.id, now) } }.apply()
    }
}

/** The alarm of [TrialRounds]: network work goes to a job, not to the short life of a broadcast. */
class TrialRoundReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        TrialRounds.schedule(context)
        TrialRounds.startJob(context)
    }
}

class TrialRoundJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        running = scope.launch {
            try { TrialRounds.run(this@TrialRoundJob) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { android.util.Log.w("GlucoTrials", "Background trial round failed", e) }
            finally { if (isActive) jobFinished(params, false) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { running?.cancel(); return true }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}

/**
 * The fast interval (under five minutes): a foreground service with a notification saying what is shared, looping
 * [TrialRounds.run]. Stops itself when no fast trial runs any more; Android may stop it (the data-sync limit), and the
 * periodic job then carries on.
 */
class TrialStreamService : android.app.Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(android.app.NotificationManager::class.java)
        manager.createNotificationChannel(android.app.NotificationChannel(CHANNEL, "Trials sharing in the background",
            android.app.NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while a trial shares at short intervals" })
        val open = PendingIntent.getActivity(this, 0, Intent(this, TrialsActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = android.app.Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Trial sharing").setContentText("Sending your trial data often; this uses more battery. Tap to change.")
            .setContentIntent(open).setOngoing(true).build()
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) startForeground(ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(ID, notification)
        } catch (e: Exception) {
            // Not allowed now (from the background, or over Android's daily limit): the periodic job carries on.
            android.util.Log.w("GlucoTrials", "Fast trial sharing could not start", e); stopSelf(); return START_NOT_STICKY
        }
        if (loop?.isActive != true) loop = scope.launch {
            while (isActive) {
                val seconds = TrialRounds.fastSeconds(this@TrialStreamService) ?: break
                try { TrialRounds.run(this@TrialStreamService) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { android.util.Log.w("GlucoTrials", "Fast trial round failed", e) }
                kotlinx.coroutines.delay(seconds * 1000L)
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        private const val CHANNEL = "trial_streaming"
        private const val ID = 33
        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, TrialStreamService::class.java)) }
                .onFailure { android.util.Log.w("GlucoTrials", "Fast trial sharing not started", it) }
        }
        fun stop(context: Context) { context.stopService(Intent(context, TrialStreamService::class.java)) }
    }
}
