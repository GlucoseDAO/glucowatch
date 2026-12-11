package io.github.antonkulaga.glucowatch.data

import android.app.AlarmManager
import android.app.PendingIntent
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
        val pending = goAsync()
        scope.launch {
            try {
                refreshNow(app)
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
        suspend fun refreshNow(context: Context): GlucoseState {
            val state = GlucoseRepository(context).refresh()
            updateComplications(context)
            StaleAlertReceiver.schedule(context, state)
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

        fun kick(context: Context) {
            val app = context.applicationContext
            scope.launch { refreshNow(app) }
        }

        @Volatile private var lastStaleKick = 0L

        /**
         * The watch face asks for its complications every few minutes while it shows. When the newest
         * reading is older than a CGM's interval plus a minute, our own alarm did not fire (power saving
         * or a battery tool may drop or defer it, or stop the app and clear it): fetch now, which arms
         * the alarm again. At most once a minute, since five complications ask together.
         */
        fun kickIfStale(context: Context, state: GlucoseState, now: Long = System.currentTimeMillis()) {
            val latest = state.latest?.timeMillis ?: 0L
            if (now - latest < INTERVAL_MS + 60_000) return
            synchronized(this) {
                if (now - lastStaleKick < 60_000) return
                lastStaleKick = now
            }
            Log.i(TAG, "watch face asked with a reading ${(now - latest) / 60_000} min old: fetching")
            kick(context)
        }

        fun updateComplications(context: Context) {
            listOf(
                GlucoseValueComplicationService::class.java,
                GlucoseChartComplicationService::class.java,
                PredictionComplicationService::class.java,
                LoopComplicationService::class.java,
                TreatmentComplicationService::class.java,
            ).forEach {
                ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, it)).requestUpdateAll()
            }
            GlucoseTile.all.forEach { TileService.getUpdater(context).requestUpdate(it) }
        }

        /** CGMs upload every 5 min: aim ~20 s after the next expected reading, retry sooner if it is late. */
        private fun scheduleNext(context: Context, state: GlucoseState) {
            val now = System.currentTimeMillis()
            val latest = state.latest?.timeMillis
            val delay = when {
                state.settings.source == DataSource.DEMO -> INTERVAL_MS
                latest == null -> INTERVAL_MS
                else -> {
                    val expected = latest + INTERVAL_MS + 20_000 - now
                    when {
                        expected > 30_000 -> expected.coerceAtMost(INTERVAL_MS + 20_000)
                        now - latest < 20 * 60_000 -> 60_000L // reading is late: poll every minute for a while
                        else -> INTERVAL_MS
                    }
                }
            }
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
