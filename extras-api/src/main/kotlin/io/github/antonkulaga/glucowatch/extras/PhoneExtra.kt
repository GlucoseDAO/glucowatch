package io.github.antonkulaga.glucowatch.extras

import android.app.Activity
import android.util.Log
import java.util.ServiceConfigurationError
import java.util.ServiceLoader

/**
 * A feature only the full build carries (D17): the updater that downloads from GitHub releases, Garmin's bridge.
 * Implementations live in GlucoseDAO/glucowatch-extra and are listed there in
 * `META-INF/services/io.github.antonkulaga.glucowatch.extras.PhoneExtra`. The F-Droid build has none.
 */
interface PhoneExtra {
    /** What this extra adds, in a few words, said on About under the version, e.g. "updates from GitHub". */
    val label: String

    /** Called once per app process, when the main screen first opens. */
    fun onStart(activity: Activity) {}

    /** Entries on the About page: a title, a line under it, and what a tap does. */
    fun aboutEntries(activity: Activity): List<Entry> = emptyList()

    data class Entry(val title: String, val line: String, val open: (Activity) -> Unit)
}

/** The extras this build carries, each loaded on its own: one that fails is logged and left out, never the rest. */
object PhoneExtras {
    const val CHANNEL_META = "io.github.antonkulaga.glucowatch.channel"

    val all: List<PhoneExtra> by lazy {
        val found = mutableListOf<PhoneExtra>()
        val loader = ServiceLoader.load(PhoneExtra::class.java, PhoneExtra::class.java.classLoader).iterator()
        while (true) {
            val more = try { loader.hasNext() } catch (e: ServiceConfigurationError) { Log.w(TAG, "Extras could not be listed", e); false }
            if (!more) break
            try { found += loader.next() } catch (e: ServiceConfigurationError) { Log.w(TAG, "An extra could not be loaded", e) }
        }
        found
    }

    private var started = false

    /** Starts every extra once per process; one that fails is logged and the app goes on without it. */
    fun start(activity: Activity) {
        if (started) return
        started = true
        all.forEach { extra -> runCatching { extra.onStart(activity) }.onFailure { Log.w(TAG, "${extra.label} failed to start", it) } }
    }

    private const val TAG = "GlucoExtras"
}
