package io.github.antonkulaga.glucowatch.extras

import android.content.Context
import android.util.Log
import glucowatch.core.link.BeatInterval
import glucowatch.core.link.SensorBatch
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.ServiceConfigurationError
import java.util.ServiceLoader

/**
 * A sensor that records beat-to-beat intervals at night on the watch (D43): in the full build, Samsung's Health
 * Sensor SDK on a Galaxy watch. Implementations live in the full build's libraries and are listed in
 * `META-INF/services/io.github.antonkulaga.glucowatch.extras.BeatSource`. The F-Droid build has none, and then the
 * watch shows no Night beats setting and records nothing.
 */
interface BeatSource {
    val label: String

    /** The runtime permissions recording needs while it runs, asked first. */
    fun permissions(): List<String>

    /** The ones it needs to run started by an alarm, with the screen off; asked after [permissions]. */
    fun backgroundPermissions(): List<String> = emptyList()

    /**
     * Makes the recorder follow [NightBeats.mode]: arms or cancels its night alarms and starts or stops recording now.
     * Called on every refresh of the watch (every few minutes) and when the setting changes; must be cheap and must
     * not throw for a start Android refuses from the background.
     */
    fun arrange(context: Context)

    /** Whether it is recording now. */
    fun recording(context: Context): Boolean
}

/**
 * The Night beats setting, the queue of recorded batches and the line the watch shows. Free code: the recorder
 * (full build) appends beats here, and the watch app sends the sealed batches to the paired phone
 * ([glucowatch.core.link.WatchLinkClient.sensor]) and removes each only once the phone kept it.
 */
object NightBeats {
    enum class Mode(val label: String) { OFF("Off"), NIGHTS("Nights") }

    /** Recording runs from [START_HOUR] to [END_HOUR], local time. */
    const val START_HOUR = 22
    const val END_HOUR = 10

    /** A batch is sealed after an hour of beats, so a night reaches the phone in pieces, each a small message. */
    private const val BATCH_MS = 3_600_000L
    private const val BATCH_BEATS = 10_000

    /** About three weeks of nights; the oldest batches go first when the phone stays away longer. */
    private const val MAX_BATCHES = 250

    val sources: List<BeatSource> by lazy {
        val found = mutableListOf<BeatSource>()
        val loader = ServiceLoader.load(BeatSource::class.java, BeatSource::class.java.classLoader).iterator()
        while (true) {
            val more = try { loader.hasNext() } catch (e: ServiceConfigurationError) { Log.w(TAG, "Beat sources could not be listed", e); false }
            if (!more) break
            try { found += loader.next() } catch (e: ServiceConfigurationError) { Log.w(TAG, "A beat source could not be loaded", e) }
        }
        found
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("night_beats", Context.MODE_PRIVATE)
    private fun folder(context: Context) = context.applicationContext.filesDir.resolve("night-beats").also { it.mkdirs() }

    /** Off until the person turns it on in watch Settings (D44): the sensor runs all night, which costs battery. */
    fun mode(context: Context): Mode = prefs(context).getString("mode", null)?.let { m -> Mode.entries.firstOrNull { it.name == m } } ?: Mode.OFF

    fun setMode(context: Context, mode: Mode) {
        prefs(context).edit().putString("mode", mode.name).remove("problem").apply()
        arrange(context)
    }

    /** Every source follows the setting; one that fails is logged and the rest go on. */
    fun arrange(context: Context) = sources.forEach { source ->
        runCatching { source.arrange(context.applicationContext) }.onFailure { Log.w(TAG, "${source.label} could not arrange the night", it) }
    }

    /** Why recording cannot run, in words for the watch, or null; set by the recorder. */
    fun problem(context: Context): String? = prefs(context).getString("problem", null)

    fun setProblem(context: Context, problem: String?) = prefs(context).edit().apply { if (problem == null) remove("problem") else putString("problem", problem) }.apply()

    /** Whether [time] falls in the recording window. */
    fun inNight(time: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val hour = Instant.ofEpochMilli(time).atZone(zone).hour
        return hour >= START_HOUR || hour < END_HOUR
    }

    /** The next time the clock shows [hour]:00 after [time]. */
    fun next(hour: Int, time: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val now = Instant.ofEpochMilli(time).atZone(zone)
        var at = now.toLocalDate().atTime(hour, 0).atZone(zone)
        if (!at.isAfter(now)) at = now.toLocalDate().plusDays(1).atTime(hour, 0).atZone(zone)
        return at.toInstant().toEpochMilli()
    }

    /** The evening a night began on: beats before [END_HOUR] belong to the day before. */
    fun nightOf(time: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        ZonedDateTime.ofInstant(Instant.ofEpochMilli(time), zone).minusHours(END_HOUR.toLong()).toLocalDate()

    private val lock = Any()
    private var openFirst = 0L
    private var openLast = 0L
    private var openCount = -1

    private fun openFile(context: Context) = folder(context).resolve("open.txt")

    private fun loadOpen(context: Context) {
        if (openCount >= 0) return
        val lines = openFile(context).takeIf { it.isFile }?.readLines().orEmpty().mapNotNull(::parse)
        openCount = lines.size
        openFirst = lines.firstOrNull()?.tMs ?: 0L
        openLast = lines.lastOrNull()?.tMs ?: 0L
    }

    private fun parse(line: String): BeatInterval? {
        val p = line.split(',')
        if (p.size != 2) return null
        val t = p[0].toLongOrNull() ?: return null
        val ibi = p[1].toIntOrNull() ?: return null
        return BeatInterval(t, ibi).takeIf { ibi in 1..10_000 }
    }

    /**
     * Keeps [beats] (beat end times estimated from the intervals) in the open batch. Beats not after the last one
     * kept are left out, so a batch's times only rise. The open batch is sealed once it spans an hour.
     */
    fun append(context: Context, beats: List<BeatInterval>) = synchronized(lock) {
        loadOpen(context)
        val fresh = beats.filter { it.ibiMs in 1..10_000 }.sortedBy { it.tMs }.fold(ArrayList<BeatInterval>()) { out, b ->
            if (b.tMs > maxOf(openLast, out.lastOrNull()?.tMs ?: Long.MIN_VALUE)) out += b; out
        }
        if (fresh.isEmpty()) return@synchronized
        openFile(context).appendText(fresh.joinToString("") { "${it.tMs},${it.ibiMs}\n" })
        if (openCount == 0) openFirst = fresh.first().tMs
        openCount += fresh.size
        openLast = fresh.last().tMs
        if (openLast - openFirst >= BATCH_MS || openCount >= BATCH_BEATS) seal(context)
    }

    /** Closes the open batch, so the next sync sends it. Called when recording stops. */
    fun seal(context: Context) = synchronized(lock) {
        loadOpen(context)
        val open = openFile(context)
        if (openCount > 0 && open.isFile) {
            // Named by its first and last beat: the same on every resend, unique per watch.
            val name = "batch-$openFirst-$openLast.txt"
            if (!open.renameTo(folder(context).resolve(name))) Log.w(TAG, "Could not seal $name")
        } else open.delete()
        openCount = 0; openFirst = 0L; openLast = 0L
        trim(context)
    }

    private fun trim(context: Context) {
        val all = pending(context)
        if (all.size > MAX_BATCHES) all.take(all.size - MAX_BATCHES).forEach { Log.w(TAG, "Dropping unsent ${it.name}"); it.delete() }
    }

    /** Sealed batches, oldest first. */
    fun pending(context: Context): List<File> =
        folder(context).listFiles { f -> f.name.startsWith("batch-") && f.name.endsWith(".txt") }.orEmpty()
            .sortedBy { it.name.removePrefix("batch-").substringBefore('-').toLongOrNull() ?: 0L }

    /** A sealed batch as the link sends it, or null for a file that no longer reads (it is then removed). */
    fun read(file: File): SensorBatch? = runCatching {
        val beats = file.readLines().mapNotNull(::parse)
        SensorBatch(file.name.removePrefix("batch-").removeSuffix(".txt"), SensorBatch.KIND_BEATS, measured = false, beats = beats)
    }.onFailure { Log.w(TAG, "Unreadable ${file.name}", it); file.delete() }.getOrNull()

    /** The phone kept [batch] from [file]: the watch's copy goes, and the night's total grows. */
    fun sent(context: Context, file: File, batch: SensorBatch) {
        file.delete()
        val night = nightOf(batch.beats.last().tMs).toString()
        val p = prefs(context)
        val before = if (p.getString("sentNight", null) == night) p.getLong("sentMs", 0L) else 0L
        if (night >= p.getString("sentNight", "").orEmpty()) p.edit().putString("sentNight", night).putLong("sentMs", before + batch.spanMs).apply()
    }

    /** The one line under the setting: recording, last night's hours sent, or what stops it. */
    fun line(context: Context, now: Long = System.currentTimeMillis()): String {
        if (mode(context) == Mode.OFF) return "Off. Nothing is recorded."
        problem(context)?.let { return it }
        val waiting = pending(context).size
        val queued = if (waiting > 0) " $waiting ${if (waiting == 1) "hour waits" else "hours wait"} for the phone." else ""
        if (sources.any { runCatching { it.recording(context) }.getOrDefault(false) }) return "Recording.$queued"
        val p = prefs(context)
        val night = p.getString("sentNight", null)
        val lastNight = nightOf(now - END_HOUR * 3_600_000L).toString()
        val sent = if (night != null && night >= lastNight) {
            val minutes = p.getLong("sentMs", 0L) / 60_000L
            "Last night ${minutes / 60} h ${minutes % 60} min sent."
        } else "Records from $START_HOUR:00 to $END_HOUR:00 while worn."
        return sent + queued
    }

    private const val TAG = "GlucoBeats"
}
