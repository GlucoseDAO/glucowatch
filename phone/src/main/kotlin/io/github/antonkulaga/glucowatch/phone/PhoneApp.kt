package io.github.antonkulaga.glucowatch.phone

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import glucowatch.core.CrashText
import glucowatch.core.FetchLogText
import java.io.File

/** Only here to note a crash before Android ends the app, so that Share logs can say what happened. */
class PhoneApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Nothing here may stop Android's own handling, also when there is no memory left to write with.
            try { CrashLog.record(this, if (thread === mainLooper.thread) "main" else "worker", error) } catch (_: Throwable) {}
            before?.uncaughtException(thread, error)
        }
    }
}

/** The app's last crashes: where in the code, never the error's own words, which can hold a value or an address. */
object CrashLog {
    const val FILE = "crash-log.txt"
    private const val KEEP = 10
    private fun folder(context: Context) = File(PhoneFetchLog.folder(context), "crashes").apply { mkdirs() }

    fun record(context: Context, thread: String, error: Throwable, now: Long = System.currentTimeMillis()) {
        val heap = Runtime.getRuntime()
        val head = "${FetchLogText.format(now)} GlucoPhone ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}, thread $thread, " +
            "memory ${(heap.totalMemory() - heap.freeMemory()) shr 20} of ${heap.maxMemory() shr 20} MB"
        File(folder(context), "$now.txt").writeText(head + "\n" + CrashText.of(error) + "\n")
        folder(context).listFiles().orEmpty().sortedByDescending { it.name }.drop(KEEP).forEach { it.delete() }
    }

    /** The last week's crashes, and what Android itself noted about each time the app ended; null when there is neither. */
    fun text(context: Context, now: Long = System.currentTimeMillis()): String? {
        val since = now - 7 * 86_400_000L
        val own = folder(context).listFiles().orEmpty().filter { (it.name.removeSuffix(".txt").toLongOrNull() ?: 0L) >= since }
            .sortedBy { it.name }.map { it.readText() }
        val exits = if (Build.VERSION.SDK_INT < 30) emptyList() else runCatching {
            context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, 0, 0)
                .filter { it.timestamp >= since && reason(it.reason) != null }.sortedBy { it.timestamp }
                .map { "${FetchLogText.format(it.timestamp)} ${reason(it.reason)}, memory ${it.rss shr 10} MB, ${if (it.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) "on screen" else "in the background"}" }
        }.onFailure { Log.w("GlucoCrashLog", "could not read how the app ended", it) }.getOrDefault(emptyList())
        if (own.isEmpty() && exits.isEmpty()) return null
        return (own + (if (exits.isEmpty()) emptyList() else listOf("Android's own notes of when the app ended:\n" + exits.joinToString("\n")))).joinToString("\n") + "\n"
    }

    /** Only the ends that nobody asked for. */
    private fun reason(code: Int) = when (code) {
        ApplicationExitInfo.REASON_CRASH -> "crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash in native code"
        ApplicationExitInfo.REASON_ANR -> "did not respond"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "ended by Android, the phone was short of memory"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "ended by Android, it used too much"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "did not start"
        else -> null
    }
}
