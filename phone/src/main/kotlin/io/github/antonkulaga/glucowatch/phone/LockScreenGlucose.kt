package io.github.antonkulaga.glucowatch.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.View
import glucowatch.core.LockScreenText
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A quiet notification with the latest glucose, readable on the lock screen without unlocking (Livia, 2026-12-22:
 * "before you press any button you just press the on button and you have a notification"). Off until the user turns
 * it on, since anyone holding the phone can read it. While the watch link runs, its notification carries the glucose
 * instead, so there is one notification and not two.
 */
object LockScreenGlucose {
    /**
     * Default importance with no sound or vibration: Android's lock screen hides "silent" (low-importance) notifications
     * by default (seen on the API 36 emulator, 2026-12-22), and a channel's importance cannot be raised later.
     */
    private const val CHANNEL = "glucose_lock"
    const val OWN_ID = 7

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("lockScreen", Context.MODE_PRIVATE)

    fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)

    /** Turns it on or off; on also starts the five-minute background fetch, which keeps the number fresh. */
    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("enabled", on).apply()
        PhoneAlertReceiver.schedule(context)
        Thread { update(context, PhoneRepository(context).state()) }.start()
    }

    /** Posts, replaces or removes the notification for [state]. Called after every change to the readings. */
    fun update(context: Context, state: PhoneState) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!enabled(context)) {
            manager.cancel(OWN_ID)
            if (LinkService.active) manager.notify(LinkService.NOTIFICATION_ID, LinkService.linkNotification(context))
            return
        }
        val notification = build(context, state)
        // Its forecast can take seconds: a source changed meanwhile gets no glucose of the old one.
        if (PhoneSettingsStore(context).load().configurationKey != state.settings.configurationKey) return
        when {
            notification == null -> manager.cancel(OWN_ID)
            LinkService.active -> { manager.cancel(OWN_ID); manager.notify(LinkService.NOTIFICATION_ID, notification) }
            else -> manager.notify(OWN_ID, notification)
        }
    }

    /** The notification for [state], or null with no reading yet. */
    fun build(context: Context, state: PhoneState): Notification? {
        val latest = state.latest ?: return null
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Glucose on the lock screen", NotificationManager.IMPORTANCE_DEFAULT).apply {
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(false); setSound(null, null); enableVibration(false)
        })
        val now = System.currentTimeMillis()
        val repository = PhoneRepository(context)
        val prediction = if (now - latest.timeMillis > LockScreenText.STALE_MINUTES * 60_000L) null
            else runCatching { repository.forecast(state, repository.defaultForecastMinutes(state)) }.getOrNull()
        val forecast = prediction?.points?.lastOrNull()
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val unit = state.settings.unit
        val chart = runCatching { chart(context, state, prediction) }.getOrNull()
        return Notification.Builder(context, CHANNEL)
            .apply { if (chart != null) style = Notification.BigPictureStyle().bigPicture(chart) }
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(LockScreenText.title(latest, unit))
            .setContentText(LockScreenText.text(latest, forecast, unit, now).ifEmpty { null })
            .setWhen(latest.timeMillis).setShowWhen(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_STATUS)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    /**
     * Home's chart, three hours and the forecast after them, drawn into a picture for the expanded notification. The
     * chart view needs the main thread (its gesture detectors take a Looper), so it is drawn there and waited for.
     */
    private fun chart(context: Context, state: PhoneState, prediction: glucowatch.core.Prediction?): Bitmap? {
        val width = 1080; val height = 480
        val draw = {
            val view = GlucoseChartView(context).apply {
                unit = state.settings.unit; showSteps = false; showHeart = false
                readings = state.readings; treatments = state.treatments; forecast = prediction; hours = 3.0
            }
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { drawColor(Brand.BACKGROUND); view.draw(this) } }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) return draw()
        val done = CountDownLatch(1); var bitmap: Bitmap? = null
        Handler(Looper.getMainLooper()).post { try { bitmap = draw() } finally { done.countDown() } }
        return if (done.await(5, TimeUnit.SECONDS)) bitmap else null
    }
}
