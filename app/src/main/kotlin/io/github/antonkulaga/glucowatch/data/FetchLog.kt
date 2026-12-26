package io.github.antonkulaga.glucowatch.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
import glucowatch.core.FetchLogText
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * One line per refresh the watch makes, kept on the watch for a week, to find why it misses readings on a real
 * wrist (Livia, 2026-12-23: "you also had the idea to have some logs run just on the watch").
 *
 * The log adds no wake-up of its own: it writes only inside a refresh that runs anyway. Each line says when the
 * refresh ran, what woke it, the source, whether it worked, the newest reading's age, the network, the battery,
 * and whether Wear OS was dozing or saving power. A gap between two lines longer than the 5-minute alarm is the
 * thing to look at: the line after it names what finally woke the watch.
 *
 * The file sits in the app's external files folder, so `scripts/watch_diagnose.py` can copy it over adb from a
 * release build too, and the Diagnostics screen shows its last lines and gaps.
 */
object FetchLog {
    const val FILE_NAME = "fetch-log.csv"
    const val HEADER = FetchLogText.HEADER
    private const val MAX_BYTES = FetchLogText.MAX_BYTES
    private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())

    /** When the next refresh is due, kept across a stopped process so the next line can say how late it ran. */
    fun markDue(context: Context, at: Long) {
        context.getSharedPreferences("fetch_log", Context.MODE_PRIVATE).edit().putLong("due", at).apply()
    }

    fun file(context: Context): File = File(context.getExternalFilesDir(null) ?: context.filesDir, FILE_NAME)

    @Synchronized
    fun record(context: Context, trigger: String, state: GlucoseState, started: Long, now: Long = System.currentTimeMillis()) {
        runCatching {
            val f = file(context)
            if (!f.exists()) f.writeText(HEADER + "\n")
            f.appendText(line(context, trigger, state, started, now) + "\n")
            // Past the size cap or past a week at its first line: a week's rows at most, on each write.
            if (FetchLogText.needsTrim(f.bufferedReader().use { it.readLine(); it.readLine() }, f.length(), now)) trim(f, now)
        }.onFailure { Log.w("GlucoFetchLog", "could not write the fetch log", it) }
    }

    private fun line(context: Context, trigger: String, state: GlucoseState, started: Long, now: Long): String {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.let {
            val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val s = it.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (l >= 0 && s > 0) (l * 100 / s).toString() else ""
        }.orEmpty()
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val power = context.getSystemService(PowerManager::class.java)
        val result = state.lastError?.let { "error: " + FetchLogText.field(it) } ?: "ok"
        val age = state.latest?.let { ((now - it.timeMillis) / 60_000).toString() }.orEmpty()
        return listOf(
            TIME.format(Instant.ofEpochMilli(started)), trigger, state.settings.source.name.lowercase(), result, age,
            network(context), level, plugged, power?.isDeviceIdleMode ?: false, power?.isPowerSaveMode ?: false,
        due(context).let { if (it > 0) TIME.format(Instant.ofEpochMilli(it)) else "" },
        due(context).let { if (it > 0) ((started - it) / 60_000).toString() else "" },
        state.latest?.let { TIME.format(Instant.ofEpochMilli(it.timeMillis)) }.orEmpty(),
        state.settings.extras.joinToString("+") { it.name.lowercase() },
        state.settings.predictionEnabled, state.linkFailures, ((now - started) / 1000).toString(),
        FetchLogText.field(state.linkSteps),
        ).joinToString(",")
    }

    private fun due(context: Context) = context.getSharedPreferences("fetch_log", Context.MODE_PRIVATE).getLong("due", 0L)

    private fun network(context: Context): String {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return "unknown"
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return "none") ?: return "none"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "bluetooth"
            else -> "other"
        }
    }

    private fun trim(f: File, now: Long) {
        f.writeText(FetchLogText.trimmed(f.readLines(), now).joinToString("\n", postfix = "\n"))
    }

    /** The last [count] refreshes, newest first, as written. */
    fun last(context: Context, count: Int): List<String> =
        FetchLogText.body(lines(context)).takeLast(count).reversed()

    /** The last week's lines, header first: what the screen shows and the phone is sent. */
    private fun lines(context: Context, now: Long = System.currentTimeMillis()): List<String> =
        runCatching { FetchLogText.recent(file(context).readLines(), now) }.getOrDefault(emptyList())

    /** The kinds of trouble [FetchLogText.gaps] finds, newest first, as (when, what the log says about it). */
    fun gaps(context: Context, minutes: Long = 12): List<Pair<String, String>> = FetchLogText.gaps(lines(context), minutes, "Wear OS")

    /** Average battery percentage points lost per hour while off the charger, over the kept log: the whole watch, not GlucoWatch alone. */
    fun drainPerHour(context: Context): Pair<Double, Double>? = FetchLogText.drainPerHour(lines(context))

    /**
     * The lines the paired phone has not had yet, at most [FetchLogText.SEND_MAX_BYTES], and the mark to keep once it
     * took them. Null when there is nothing new or the last send was under an hour ago.
     */
    fun unsent(context: Context, now: Long = System.currentTimeMillis()): Pair<List<String>, String>? {
        val prefs = context.getSharedPreferences("fetch_log", Context.MODE_PRIVATE)
        if (now - prefs.getLong("sent_at", 0L) in 0 until SEND_EVERY_MS) return null
        val lines = FetchLogText.newerThan(lines(context, now), prefs.getString("sent_mark", null))
        return if (lines.isEmpty()) null else lines to lines.last().take(19)
    }

    /** The phone kept the lines up to [mark]; or, with a null mark, it did not, and the next try waits an hour. */
    fun sent(context: Context, mark: String?, now: Long = System.currentTimeMillis()) {
        context.getSharedPreferences("fetch_log", Context.MODE_PRIVATE).edit().putLong("sent_at", now)
            .apply { if (mark != null) putString("sent_mark", mark) }.apply()
    }

    private const val SEND_EVERY_MS = 3_600_000L
}
