package glucowatch.core

/** The lamp on a connection card. [OFF] means nothing is set up to connect, so there is nothing to judge. */
enum class Light { GREEN, YELLOW, RED, OFF }

data class ConnectionStatus(val light: Light, val text: String)

/**
 * Judges the phone's three connections (sensor, pump, watch) from what the app already records,
 * so the Connect cards can show a green, yellow or red lamp with the reason beside it.
 * Red is kept for a known fault or a connection that has clearly stopped; anything still
 * settling is yellow.
 */
object ConnectionLights {
    /** The watch's freshness limit: a reading older than this is stale. */
    const val FRESH_MS = 10 * 60_000L

    /** Past this, a sensor that used to deliver counts as stopped. */
    const val SENSOR_LOST_MS = 30 * 60_000L

    /** A watch on the Phone app source asks about every five minutes. */
    const val WATCH_FRESH_MS = 15 * 60_000L

    /**
     * @param problem a setting that keeps the source from being asked at all (no login, bad address)
     * @param error the last fetch's failure for this source, or null when it succeeded
     */
    fun sensor(
        demo: Boolean, label: String, problem: String?, error: String?,
        lastFetchMillis: Long, latestReadingMillis: Long?, now: Long,
    ): ConnectionStatus {
        if (demo) return ConnectionStatus(Light.OFF, "Demo data. Choose a source to connect your sensor.")
        if (problem != null) return ConnectionStatus(Light.RED, problem)
        val age = latestReadingMillis?.let { (now - it).coerceAtLeast(0) }
        return when {
            age == null && lastFetchMillis <= 0 -> ConnectionStatus(Light.YELLOW, "$label: not checked yet. Tap Save & test.")
            age == null -> ConnectionStatus(Light.RED, error?.let { "$label: $it" } ?: "$label: no glucose readings.")
            age <= FRESH_MS && error == null -> ConnectionStatus(Light.GREEN, "$label: reading ${ago(age)}.")
            age <= FRESH_MS -> ConnectionStatus(Light.YELLOW, "$label: last check failed ($error). Reading ${ago(age)}.")
            age <= SENSOR_LOST_MS -> ConnectionStatus(Light.YELLOW, "$label: last reading ${ago(age)}." + (error?.let { " $it" } ?: ""))
            else -> ConnectionStatus(Light.RED, "$label: no reading for ${span(age)}." + (error?.let { " $it" } ?: ""))
        }
    }

    /**
     * One insulin source: its fault (a setting that blocks it, else the last fetch's failure) and when that
     * source itself was last fetched, 0 for never. A source added to an account that fetched before has not
     * been asked yet, whatever the sensor's last fetch says.
     */
    data class Pump(val label: String, val fault: String?, val lastFetchMillis: Long)

    /** Pump data arrives in bursts, so a pump is judged by its own last fetch, not by the age of its data. */
    fun pump(pumps: List<Pump>): ConnectionStatus {
        if (pumps.isEmpty()) return ConnectionStatus(Light.OFF, "No insulin source chosen.")
        val failing = pumps.filter { it.fault != null }
        val unasked = pumps.filter { it.lastFetchMillis <= 0 }
        return when {
            failing.isNotEmpty() -> ConnectionStatus(Light.RED, failing.joinToString("\n") { "${it.label}: ${it.fault}" })
            unasked.isNotEmpty() -> ConnectionStatus(Light.YELLOW, unasked.joinToString { it.label } + ": not checked yet. Tap Save & test.")
            else -> ConnectionStatus(Light.GREEN, pumps.joinToString { it.label } + ": connected.")
        }
    }

    /**
     * @param problem the phone's Bluetooth service fault (Bluetooth off, permission missing)
     * @param lastSyncMillis the newest sync any paired watch made through this phone, or null
     *
     * An old sync is yellow, never red: a paired watch that fetches on its own (a copied login) stops
     * syncing through the phone and is still fine. Red is for a fault the phone knows of.
     */
    fun watch(paired: Int, pairing: Boolean, problem: String?, lastSyncMillis: Long?, now: Long): ConnectionStatus {
        if (problem != null && (paired > 0 || pairing)) return ConnectionStatus(Light.RED, problem)
        if (pairing) return ConnectionStatus(Light.YELLOW, "Pairing…")
        if (paired == 0) return ConnectionStatus(Light.OFF, "No watch paired.")
        val age = lastSyncMillis?.let { (now - it).coerceAtLeast(0) }
            ?: return ConnectionStatus(Light.YELLOW, "Paired. No sync through this phone yet; set the watch's source to Phone app to relay.")
        return when {
            age <= WATCH_FRESH_MS -> ConnectionStatus(Light.GREEN, "Watch synced ${ago(age)}.")
            else -> ConnectionStatus(Light.YELLOW, "Last watch sync ${ago(age)}. If the watch's source is Phone app, is it in Bluetooth range?")
        }
    }

    private fun ago(ms: Long) = if (ms < 60_000) "just now" else "${span(ms)} ago"

    private fun span(ms: Long): String {
        val minutes = ms / 60_000
        return when {
            minutes < 60 -> "$minutes min"
            minutes < 48 * 60 -> "${minutes / 60} h"
            else -> "${minutes / (24 * 60)} days"
        }
    }
}
