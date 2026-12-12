package io.github.antonkulaga.glucowatch.extras

import android.content.Context
import android.util.Log
import glucowatch.core.link.LinkFile
import java.util.ServiceConfigurationError
import java.util.ServiceLoader

/**
 * A feature only the full build of the watch app carries (D17): installing the watch packages the paired phone
 * offers. Implementations live in the full build's libraries and are listed in
 * `META-INF/services/io.github.antonkulaga.glucowatch.extras.WatchExtra`. The F-Droid build has none.
 */
interface WatchExtra {
    val label: String

    /** After a successful sync with the paired phone, on a background thread; [phone] reaches it again. */
    fun afterSync(context: Context, phone: PhoneFiles) {}
}

/** The paired phone's file requests, each one link connection ([glucowatch.core.link.WatchLinkClient.files]). */
interface PhoneFiles {
    fun files(installed: Map<String, Long>): List<LinkFile>
    fun chunk(file: LinkFile, offset: Long, length: Int): ByteArray
}

object WatchExtras {
    val all: List<WatchExtra> by lazy {
        val found = mutableListOf<WatchExtra>()
        val loader = ServiceLoader.load(WatchExtra::class.java, WatchExtra::class.java.classLoader).iterator()
        while (true) {
            val more = try { loader.hasNext() } catch (e: ServiceConfigurationError) { Log.w(TAG, "Extras could not be listed", e); false }
            if (!more) break
            try { found += loader.next() } catch (e: ServiceConfigurationError) { Log.w(TAG, "An extra could not be loaded", e) }
        }
        found
    }

    /** Runs every extra's [WatchExtra.afterSync]; one that fails is logged, and the sync is unaffected. */
    fun afterSync(context: Context, phone: PhoneFiles) = all.forEach { extra ->
        runCatching { extra.afterSync(context, phone) }.onFailure { Log.w(TAG, "${extra.label} failed after sync", it) }
    }

    private const val TAG = "GlucoExtras"
}
