package io.github.antonkulaga.glucowatch.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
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
    const val HEADER = "time,trigger,source,result,reading_age_min,network,battery_pct,charging,doze,power_save,due,late_min,reading_time,extras,forecast,link_failures,fetch_s"
    private const val MAX_BYTES = 400_000L
    private const val KEEP_MS = 7L * 24 * 3600 * 1000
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
            if (f.length() > MAX_BYTES) trim(f, now)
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
        val result = state.lastError?.let { "error: " + it.replace(',', ';').replace('\n', ' ').take(120) } ?: "ok"
        val age = state.latest?.let { ((now - it.timeMillis) / 60_000).toString() }.orEmpty()
        return listOf(
            TIME.format(Instant.ofEpochMilli(started)), trigger, state.settings.source.name.lowercase(), result, age,
            network(context), level, plugged, power?.isDeviceIdleMode ?: false, power?.isPowerSaveMode ?: false,
        due(context).let { if (it > 0) TIME.format(Instant.ofEpochMilli(it)) else "" },
        due(context).let { if (it > 0) ((started - it) / 60_000).toString() else "" },
        state.latest?.let { TIME.format(Instant.ofEpochMilli(it.timeMillis)) }.orEmpty(),
        state.settings.extras.joinToString("+") { it.name.lowercase() },
        state.settings.predictionEnabled, state.linkFailures, ((now - started) / 1000).toString(),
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

    /** Keeps the last week, and at most half the size cap, so the file never grows past [MAX_BYTES]. */
    private fun trim(f: File, now: Long) {
        val lines = f.readLines().drop(1)
        val since = TIME.format(Instant.ofEpochMilli(now - KEEP_MS))
        var kept = lines.filter { it >= since }
        while (kept.sumOf { it.length + 1 } > MAX_BYTES / 2) kept = kept.drop(kept.size / 4 + 1)
        f.writeText((listOf(HEADER) + kept).joinToString("\n", postfix = "\n"))
    }

    /** The last [count] refreshes, newest first, as written. */
    fun last(context: Context, count: Int): List<String> =
        runCatching { file(context).readLines().drop(1).takeLast(count).reversed() }.getOrDefault(emptyList())

    private fun rows(context: Context): List<Map<String, String>> = runCatching {
        val lines = file(context).readLines()
        val head = lines.first().split(',')
        lines.drop(1).map { line -> head.zip(line.split(',')).toMap() }
    }.getOrDefault(emptyList())

    private fun millis(text: String?): Long? =
        text?.takeIf { it.isNotEmpty() }?.let { runCatching { Instant.from(TIME.parse(it)).toEpochMilli() }.getOrNull() }

    /**
     * Two kinds of trouble, newest first, each as (when, what the log says about it) (gluco-astra, 2026-12-23):
     * - **No refresh** for [minutes] or more between two refresh attempts. The line after the gap says what started
     *   the next refresh; that does not prove the alarm never ran, only that no refresh was recorded.
     * - **No fresh reading** for [minutes] or more while refreshes did run: every refresh in the stretch failed, or
     *   fetched a reading older than [STALE_MIN]. A stretch still open at the last line is listed as ongoing.
     * Where the lines do not say why, the reason is "unknown".
     */
    fun gaps(context: Context, minutes: Long = 12): List<Pair<String, String>> {
        val rows = rows(context).filter { millis(it["time"]) != null }
        val out = mutableListOf<Pair<Long, Pair<String, String>>>()
        rows.zipWithNext().forEach { (a, b) ->
            val from = millis(a["time"])!!; val to = millis(b["time"])!!
            val gap = (to - from) / 60_000
            if (gap < minutes) return@forEach
            val late = b["late_min"]?.toLongOrNull()
            val why = listOfNotNull(
                "the next refresh came from ${b["trigger"]}" + (if (b["doze"] == "true") ", with Wear OS in Doze" else ""),
                late?.takeIf { it >= 5 && b["trigger"] == "alarm" }?.let { "the alarm ran $it min after it was due" },
                b["result"]?.takeIf { it.startsWith("error") }?.let { "that fetch failed: ${it.removePrefix("error: ")}" },
            ).joinToString("; ")
            out += to to ("No refresh ${span(a["time"], b["time"])} ($gap min)" to "${b["source"]} · battery ${b["battery_pct"]}% · $why")
        }
        var start: Map<String, String>? = null
        var last: Map<String, String>? = null
        fun close(end: Map<String, String>?, ongoing: Boolean) {
            val s = start ?: return
            val e = end ?: s
            // From the newest reading the stretch began with (or its first refresh, when none was read) to its last refresh.
            val begin = millis(s["reading_time"]) ?: millis(s["time"]) ?: 0
            val length = ((millis(e["time"]) ?: 0) - begin) / 60_000
            val beginText = TIME.format(Instant.ofEpochMilli(begin))
            if (length >= minutes) {
                val failed = last?.get("result")?.takeIf { it.startsWith("error") }
                val why = failed?.let { "refreshes ran but failed: ${it.removePrefix("error: ")}" }
                    ?: "refreshes ran and worked, but the source had no reading newer than ${STALE_MIN} min"
                val label = if (ongoing) "No fresh reading since ${beginText.drop(5).dropLast(3)}, ongoing"
                    else "No fresh reading ${span(beginText, e["time"])} ($length min)"
                out += (millis(e["time"]) ?: 0) to (label to "${e["source"]} · ${e["network"]} · $why")
            }
            start = null
        }
        rows.forEach { r ->
            val stale = r["result"]?.startsWith("error") == true || (r["reading_age_min"]?.toLongOrNull() ?: 0) > STALE_MIN
            if (stale) { if (start == null) start = r; last = r } else close(last, false)
        }
        close(last, true)
        return out.sortedByDescending { it.first }.map { it.second }
    }

    private const val STALE_MIN = 15L

    private fun span(a: String?, b: String?) = "${a.orEmpty().drop(5).dropLast(3)} → ${b.orEmpty().drop(11).dropLast(3)}"

    /** Average battery percentage points lost per hour while off the charger, over the kept log: the whole watch, not GlucoWatch alone. */
    fun drainPerHour(context: Context): Pair<Double, Double>? {
        var lost = 0.0; var hours = 0.0
        rows(context).zipWithNext().forEach { (a, b) ->
            if (a["charging"] != "false" || b["charging"] != "false") return@forEach
            val ta = millis(a["time"]) ?: return@forEach; val tb = millis(b["time"]) ?: return@forEach
            val la = a["battery_pct"]?.toDoubleOrNull() ?: return@forEach; val lb = b["battery_pct"]?.toDoubleOrNull() ?: return@forEach
            if (tb - ta > 3 * 3600_000 || lb > la) return@forEach
            lost += la - lb; hours += (tb - ta) / 3600_000.0
        }
        return if (hours >= 0.5) lost / hours to hours else null
    }
}
