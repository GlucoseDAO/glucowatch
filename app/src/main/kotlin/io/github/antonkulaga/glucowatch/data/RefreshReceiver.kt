package io.github.antonkulaga.glucowatch.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import io.github.antonkulaga.glucowatch.complications.GlucoseChartComplicationService
import io.github.antonkulaga.glucowatch.complications.GlucoseValueComplicationService
import io.github.antonkulaga.glucowatch.complications.LoopComplicationService
import io.github.antonkulaga.glucowatch.complications.PredictionComplicationService
import io.github.antonkulaga.glucowatch.complications.TreatmentComplicationService
import io.github.antonkulaga.glucowatch.tile.GlucoseTile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Alarm target: fetch, push complication updates, schedule the next run. Also re-arms after boot/update. */
class RefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        // Android tells it when Bluetooth connects: no timer of ours. It is of use only while the watch waits after failed tries.
        val back = intent.action == BluetoothDevice.ACTION_ACL_CONNECTED
        if (back) {
            val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
            if (!GlucoseRepository(app).phoneIsBack(device.address)) return
            Log.i(TAG, "Bluetooth is back to the phone: asking it now")
        }
        val pending = goAsync()
        scope.launch {
            try {
                refreshNow(app, if (back) "reconnected" else intent.action?.substringAfterLast('.')?.lowercase() ?: "alarm")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "GlucoRefresh"
        private const val INTERVAL_MS = 5 * 60_000L
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Fetch now, update all complications and arm the next alarm. Safe to call from anywhere. */
        suspend fun refreshNow(context: Context, trigger: String = "app"): GlucoseState {
            // The next run is set before this one fetches. Until 0.1.35 it was set only after the fetch and everything
            // below it, so a fetch that outlived the receiver's time, a stopped process or one failing step left the
            // watch with no alarm at all, until its face or the app asked again. The exact time replaces this one below.
            runCatching { arm(context, INTERVAL_MS + 20_000) }.onFailure { Log.w(TAG, "Could not set the next refresh", it) }
            // The full build's night recorder (D43) follows its setting: its alarms, and a night already begun after a
            // reboot or an update. Nothing in the free build, which has no recorder.
            runCatching { io.github.antonkulaga.glucowatch.extras.NightBeats.arrange(context) }.onFailure { Log.w(TAG, "Could not arrange night beats", it) }
            val started = System.currentTimeMillis()
            val state = GlucoseRepository(context).refresh()
            FetchLog.record(context, trigger, state, started)
            runCatching { updateComplications(context) }.onFailure { Log.w(TAG, "Could not update the complications", it) }
            runCatching { StaleAlertReceiver.schedule(context, state) }.onFailure { Log.w(TAG, "Could not set the stale alert", it) }
            if (SettingsStore(context).load().accountKey == state.settings.accountKey) runCatching {
                glucowatch.alerts.AlertNotifications.evaluate(context,
                    state.settings.accountKey + ":" + state.relayedAccount.orEmpty(),
                    state.settings.source == DataSource.DEMO || state.relayedSource?.startsWith("Demo") == true, state.readings, state.prediction,
                    io.github.antonkulaga.glucowatch.R.drawable.ic_launcher,
                    io.github.antonkulaga.glucowatch.ui.GlucoseAlertsActivity::class.java)
            }.onFailure { Log.w(TAG, "Could not evaluate glucose warnings", it) }
            if(SettingsStore(context).load().accountKey==state.settings.accountKey)runCatching {
                val id=state.settings.predictorId
                val chosen=state.prediction?.takeIf {state.settings.predictionEnabled&&
                    (id==glucowatch.core.link.PhoneLink.MODEL_ID||id==glucowatch.core.LoopStatus.MODEL_ID||
                        it.modelId==id||glucowatch.core.ForecastReviewer.title(id)==it.modelId)}
                glucowatch.alerts.PredictiveAlarmMonitor.evaluate(context,
                    state.settings.accountKey+":"+state.relayedAccount.orEmpty(),state.settings.predictionEnabled,
                    state.settings.source==DataSource.DEMO||state.relayedSource?.startsWith("Demo")==true,
                    state.readings,chosen,io.github.antonkulaga.glucowatch.R.drawable.ic_launcher,
                    io.github.antonkulaga.glucowatch.ui.AlarmsActivity::class.java)
            }.onFailure {Log.w(TAG,"Could not evaluate predictive alarms",it)}
            scheduleNext(context, state)
            return state
        }

        fun kick(context: Context, trigger: String = "kick") {
            val app = context.applicationContext
            scope.launch { refreshNow(app, trigger) }
        }

        @Volatile private var lastMissedKick = 0L
        private const val MISSED_MS = INTERVAL_MS + 90_000

        /**
         * The watch face and tiles ask for data every few minutes while they show. The alarm never waits
         * more than [INTERVAL_MS] + 20 s, so a last fetch attempt older than [MISSED_MS] means it did not
         * fire (power saving or a battery tool may drop or defer it, or stop the app and clear it): fetch
         * now, which arms it again. The reading's own age says nothing here: it lags the sensor by up to
         * a CGM interval plus the upload and relay, with every alarm on time. At most once a minute,
         * since five complications ask together.
         */
        fun kickIfMissed(context: Context, state: GlucoseState, now: Long = System.currentTimeMillis()) {
            if (now - state.lastFetchMillis < MISSED_MS) return
            // A wait after failed tries to reach the phone is meant: only an alarm that is late past its own time was missed.
            if (now < nextAt + 90_000) return
            synchronized(this) {
                if (now - lastMissedKick < 60_000) return
                lastMissedKick = now
            }
            Log.i(TAG, "no fetch for ${(now - state.lastFetchMillis) / 60_000} min: the alarm was missed, fetching")
            kick(context, "missed")
        }

        @Volatile private var lastLookKick = 0L

        /**
         * Someone is looking at a tile: on the phone link, a reading older than 5 minutes is asked for at once while the
         * phone answers, at most once a minute (Livia, 2026-12-22: the watch should get the data "when
         * I get the watch out of sleep"). The app does the same on opening, through its own refresh.
         */
        fun kickIfLookedAt(context: Context, state: GlucoseState, now: Long = System.currentTimeMillis()) {
            if (state.settings.source != DataSource.PHONE) return kickIfMissed(context, state, now)
            val latest = state.latest?.timeMillis
            if (latest != null && now - latest < INTERVAL_MS) return
            // A phone that is not answering is left to the backoff: a tile shown again and again adds no tries.
            if (state.linkFailures > 0) return kickIfMissed(context, state, now)
            synchronized(this) {
                if (now - lastLookKick < 60_000) return
                lastLookKick = now
            }
            Log.i(TAG, "a tile is shown with an old reading: asking the phone now")
            kick(context, "looked")
        }

        fun updateComplications(receiverContext: Context) {
            // A receiver's own context may not bind to services (ReceiverCallNotAllowedException, the stale alarm's
            // crash in 0.1.27); the requesters bind, so they get the application's.
            val context = receiverContext.applicationContext
            listOf(
                GlucoseValueComplicationService::class.java,
                GlucoseChartComplicationService::class.java,
                PredictionComplicationService::class.java,
                LoopComplicationService::class.java,
                TreatmentComplicationService::class.java,
                io.github.antonkulaga.glucowatch.complications.ForecastWordsComplicationService::class.java,
                io.github.antonkulaga.glucowatch.complications.ForecastWordsCentredComplicationService::class.java,
                io.github.antonkulaga.glucowatch.complications.IrisComplicationService::class.java,
            ).forEach {
                ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, it)).requestUpdateAll()
            }
            GlucoseTile.all.forEach { TileService.getUpdater(context).requestUpdate(it) }
        }

        /** CGMs upload every 5 min: aim ~20 s after the next expected reading, retry sooner if it is late. */
        private fun scheduleNext(context: Context, state: GlucoseState) {
            val now = System.currentTimeMillis()
            val latest = state.latest?.timeMillis
            val phone = state.settings.source == DataSource.PHONE
            // While the watch fetches the phone's account itself it keeps the normal schedule; the phone is asked less often.
            val delay = glucowatch.core.link.LinkBackoff.delayMs(state.linkFailures).takeIf { state.fetchedWithoutPhone == 0L } ?: when {
                state.settings.source == DataSource.DEMO -> INTERVAL_MS
                latest == null -> INTERVAL_MS
                else -> {
                    val expected = latest + INTERVAL_MS + 20_000 - now
                    when {
                        expected > 30_000 -> expected.coerceAtMost(INTERVAL_MS + 20_000)
                        // The reading is late: ask again soon for a while; every 2 minutes over the phone link, whose
                        // tries cost the watch more than a fetch of its own.
                        now - latest < 20 * 60_000 -> if (phone) 2 * 60_000L else 60_000L
                        else -> INTERVAL_MS
                    }
                }
            }
            arm(context, delay)
            nextAt = now + delay
            FetchLog.markDue(context, nextAt)
        }

        /** When the next fetch is due, so a face asking in between does not undo a longer wait ([kickIfMissed]). */
        @Volatile private var nextAt = 0L

        /** One alarm at a time: the same pending intent, so a later call replaces an earlier one. */
        private fun arm(context: Context, delay: Long) {
            val am = context.getSystemService(AlarmManager::class.java)
            val pi = PendingIntent.getBroadcast(
                context, 0, Intent(context, RefreshReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val at = SystemClock.elapsedRealtime() + delay
            // USE_EXACT_ALARM is granted on install from API 33 (the minimum); a user can still revoke it.
            val exact = am.canScheduleExactAlarms()
            if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
            }
            Log.d(TAG, "next refresh in ${delay / 1000}s (exact=$exact)")
        }
    }
}
