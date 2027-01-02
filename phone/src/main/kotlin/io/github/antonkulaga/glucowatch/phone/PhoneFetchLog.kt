package io.github.antonkulaga.glucowatch.phone

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
import androidx.core.content.FileProvider
import glucowatch.core.CareLinkLog
import glucowatch.core.FetchLogText
import java.io.File

/**
 * The phone's refresh log and the copy of its watches' logs (Livia, 2026-12-24: "we need the logger to be there on
 * both watch and phone", and a way "to pass it further").
 *
 * The phone writes one line each time it really fetches from its source, inside that fetch: no wake-up of its own.
 * A watch sends the lines of its own log over the link at most once an hour, after a sync it makes anyway; they are
 * kept here beside the phone's. Both stay private in the app's files, a week at most, and leave the phone only when
 * the person shares them.
 */
object PhoneFetchLog {
    const val PHONE_FILE = "phone-refresh-log.csv"
    const val WATCH_FILE = "watch-refresh-log.csv"
    const val CARELINK_FILE = "carelink-log.csv"

    fun folder(context: Context) = File(context.filesDir, "logs").apply { mkdirs() }
    fun phoneFile(context: Context) = File(folder(context), PHONE_FILE)
    fun watchFile(context: Context) = File(folder(context), WATCH_FILE)
    fun carelinkFile(context: Context) = File(folder(context), CARELINK_FILE)

    /** Whether the CareLink log is written: on until the person switches it off in Troubleshooting. */
    fun carelinkOn(context: Context) = context.getSharedPreferences("fetch_log", Context.MODE_PRIVATE).getBoolean("carelink_on", true)
    fun setCarelinkOn(context: Context, on: Boolean) = context.getSharedPreferences("fetch_log", Context.MODE_PRIVATE).edit().putBoolean("carelink_on", on).apply()

    /** The CareLink log's last week, header dropped: what CareLink reported about basal and insulin ([CareLinkLog]). */
    fun carelinkLines(context: Context, now: Long = System.currentTimeMillis()): List<String> =
        runCatching { carelinkFile(context).let { if (it.isFile) CareLinkLog.recent(it.readLines(), now) else emptyList() } }.getOrDefault(emptyList())

    /**
     * Adds what is new in the last CareLink answer's [notes], as [CareLinkLog.encode] wrote them. The log holds one
     * account's doses: notes of another [account] start it anew. Called with null notes it only drops what is too old.
     */
    @Synchronized
    fun recordCareLink(context: Context, account: String?, notes: String?, now: Long = System.currentTimeMillis()) {
        runCatching {
            val f = carelinkFile(context)
            val prefs = context.getSharedPreferences("fetch_log", Context.MODE_PRIVATE)
            if (account != null && prefs.getString("carelink_account", null) != account) {
                f.delete()
                prefs.edit().putString("carelink_account", account).apply()
            }
            val old = if (f.isFile) CareLinkLog.body(f.readLines()) else emptyList()
            val added = if (notes.isNullOrEmpty() || !carelinkOn(context)) emptyList() else CareLinkLog.added(old, CareLinkLog.decode(notes), now)
            val kept = CareLinkLog.recent(old + added, now)
            when {
                kept.isEmpty() -> f.delete()
                // Written whole at most about once a day, or when it is too large; else only the new lines are added.
                old.isEmpty() || f.length() > CareLinkLog.MAX_BYTES || kept.size < (old.size + added.size) * 6 / 7 -> replace(f, listOf(CareLinkLog.HEADER) + kept)
                added.isNotEmpty() -> f.appendText(added.joinToString("\n", postfix = "\n"))
            }
        }.onFailure { Log.w("GlucoFetchLog", "could not write the CareLink log", it) }
    }

    @Synchronized
    fun forgetCareLink(context: Context) { carelinkFile(context).delete() }

    private fun replace(f: File, lines: List<String>) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(lines.joinToString("\n", postfix = "\n"))
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    /** The last week's lines of [file], header first; empty when it has none. */
    fun lines(file: File, now: Long = System.currentTimeMillis()): List<String> =
        runCatching { if (file.isFile) FetchLogText.recent(file.readLines(), now) else emptyList() }.getOrDefault(emptyList())

    /**
     * Fetches and answers to a watch together took about 120 KB a day in one person's log (27 Dec 2026), and a trim keeps
     * half of this: a week.
     */
    private const val PHONE_MAX_BYTES = 2_000_000L

    /** One line for a fetch from the phone's source that began at [started], started by [trigger]; or, as "answer", for one answer to a watch, with its [steps]. */
    @Synchronized
    fun record(context: Context, trigger: String, state: PhoneState, started: Long, now: Long = System.currentTimeMillis(), steps: String = "") {
        runCatching {
            val f = phoneFile(context)
            if (!f.exists()) f.writeText(FetchLogText.HEADER + "\n")
            f.appendText(line(context, trigger, state, started, now, steps) + "\n")
            // Past the size cap or past a week at its first line: a week's rows at most, on each write.
            if (FetchLogText.needsTrim(f.bufferedReader().use { it.readLine(); it.readLine() }, f.length(), now, maxBytes = PHONE_MAX_BYTES)) f.writeText(FetchLogText.trimmed(f.readLines(), now, maxBytes = PHONE_MAX_BYTES).joinToString("\n", postfix = "\n"))
        }.onFailure { Log.w("GlucoFetchLog", "could not write the phone's refresh log", it) }
    }

    /** Keeps the lines [added] a watch sent, each once, a week at most. */
    @Synchronized
    fun keepWatchLines(context: Context, added: List<String>, now: Long = System.currentTimeMillis()) {
        val f = watchFile(context)
        val merged = FetchLogText.trimmed(FetchLogText.merged(lines(f), added.map { it.replace("\n", " ").replace("\r", " ") }), now)
        replace(f, merged)
    }

    private fun line(context: Context, trigger: String, state: PhoneState, started: Long, now: Long, steps: String): String {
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
            FetchLogText.format(started), trigger, state.settings.source.name.lowercase(), result, age,
            network(context), level, plugged, power?.isDeviceIdleMode ?: false, power?.isPowerSaveMode ?: false,
            "", "", state.latest?.let { FetchLogText.format(it.timeMillis) }.orEmpty(),
            state.settings.extras.joinToString("+") { it.name.lowercase() }, "", "", ((now - started) / 1000).toString(), FetchLogText.field(steps, max = 400),
        ).joinToString(",")
    }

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

    /**
     * The share sheet for the refresh logs and the CareLink log, or null when none has a row. It hands out copies taken now
     * (cacheDir/share/<time>-<n>, a new folder each share, kept a day), never the live files, so a line written after the tap never reaches the recipient
     * (gluco-astra, 2026-12-24). Each copy is readable by the app the person picks alone, for this share.
     */
    fun shareIntent(context: Context, now: Long = System.currentTimeMillis()): Intent? {
        val folder = FetchLogText.shareFolder(File(context.cacheDir, "share"), now)
        val files = listOf(phoneFile(context), watchFile(context)).mapNotNull { live ->
            File(folder, live.name).takeIf { FetchLogText.snapshot(live, it, now) }
        } + listOfNotNull(carelinkLines(context).takeIf { it.isNotEmpty() }?.let { lines ->
            File(folder, CARELINK_FILE).apply { writeText((listOf(CareLinkLog.HEADER) + lines).joinToString("\n", postfix = "\n")) }
        }) + listOfNotNull(CrashLog.text(context, now)?.let { File(folder, CrashLog.FILE).apply { writeText(it) } }) +
            listOfNotNull(ExportDiagnostics.text(context, now)?.let { File(folder, ExportDiagnostics.FILE).apply { writeText(it) } }) +
            listOfNotNull(HistoryCopies.text(context)?.let { File(folder, HistoryCopies.FILE).apply { writeText(it) } })
        if (files.isEmpty()) return null
        val uris = ArrayList(files.map { FileProvider.getUriForFile(context, "${context.packageName}.photos", it) })
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).setType(if (files.any { it.name.endsWith(".txt") }) "text/*" else "text/csv")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            .putExtra(Intent.EXTRA_SUBJECT, "GlucoWatch logs")
            .putExtra(Intent.EXTRA_TEXT, "GlucoWatch logs: " + files.joinToString(", ") { it.name } +
                ". The last 7 days" + (if (files.any { it.name == HistoryCopies.FILE }) ", ${HistoryCopies.FILE} goes back further" else "") + ". GlucoPhone ${BuildConfig.VERSION_NAME}.")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(files.first().name, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        return Intent.createChooser(send, "Share logs").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
