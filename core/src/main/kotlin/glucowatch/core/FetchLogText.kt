package glucowatch.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The refresh log's text, shared by the watch and the phone: one CSV line per refresh, kept for a week, to find why
 * a device misses readings (Livia, 2026-12-23). Each device writes its own lines; this object only reads, trims and
 * judges them, so both show the same kinds of trouble in the same words.
 *
 * Times are local wall-clock text (`yyyy-MM-dd HH:mm:ss`), so a line sorts by its first field.
 */
object FetchLogText {
    const val HEADER = "time,trigger,source,result,reading_age_min,network,battery_pct,charging,doze,power_save,due,late_min,reading_time,extras,forecast,link_failures,fetch_s,link"
    const val MAX_BYTES = 400_000L
    const val KEEP_MS = 7L * 24 * 3600 * 1000

    /** A reading older than this is not fresh. */
    const val STALE_MIN = 15L

    /** At most this much of a log goes over the phone link in one request. */
    const val SEND_MAX_BYTES = 128 * 1024

    fun formatter(zone: ZoneId = ZoneId.systemDefault()): DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(zone)

    fun format(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String = formatter(zone).format(Instant.ofEpochMilli(millis))

    fun millis(text: String?, zone: ZoneId = ZoneId.systemDefault()): Long? =
        text?.takeIf { it.isNotEmpty() }?.let { runCatching { Instant.from(formatter(zone).parse(it)).toEpochMilli() }.getOrNull() }

    /** Text for one CSV field: no comma or line break, at most [max] characters. */
    fun field(text: String, max: Int = 120) = text.replace(',', ';').replace('\n', ' ').replace('\r', ' ').take(max)

    /** The data lines of a log file's [lines], header dropped. */
    fun body(lines: List<String>): List<String> = if (lines.firstOrNull()?.startsWith("time,") == true) lines.drop(1) else lines

    fun rows(lines: List<String>): List<Map<String, String>> {
        val head = lines.firstOrNull()?.takeIf { it.startsWith("time,") }?.split(',') ?: HEADER.split(',')
        return body(lines).filter { it.isNotBlank() }.map { line -> head.zip(line.split(',')).toMap() }
    }

    /** [lines] with only the rows of the last week ([KEEP_MS]) before [now], header first. What is shown and sent. */
    fun recent(lines: List<String>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<String> {
        val since = format(now - KEEP_MS, zone)
        return listOf(HEADER) + body(lines).filter { it.isNotBlank() && it >= since }
    }

    /** Whether a file whose first data line is [firstLine] and whose size is [bytes] must be trimmed before [now]. */
    fun needsTrim(firstLine: String?, bytes: Long, now: Long, zone: ZoneId = ZoneId.systemDefault(), maxBytes: Long = MAX_BYTES): Boolean =
        bytes > maxBytes || (firstLine != null && firstLine.isNotBlank() && firstLine < format(now - KEEP_MS, zone))

    /**
     * Writes a copy of the log [source] to [dest] as it is at [now], last week's rows only: what a share hands out, so
     * lines written later never reach the recipient. False when the copy has no row.
     */
    fun snapshot(source: java.io.File, dest: java.io.File, now: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val lines = if (source.isFile) recent(source.readLines(), now, zone) else listOf(HEADER)
        dest.parentFile?.mkdirs()
        dest.writeText(lines.joinToString("\n", postfix = "\n"))
        return lines.size > 1
    }

    /** How long a share's copies stay readable before a later share deletes them. */
    const val SHARE_KEEP_MS = 24L * 60 * 60 * 1000

    /**
     * A new folder under [root] for one share's copies, so a second share never replaces the files a first recipient
     * may still read (gluco-astra, 2026-12-24). Folders of earlier shares older than [SHARE_KEEP_MS] are deleted.
     */
    fun shareFolder(root: java.io.File, now: Long): java.io.File {
        root.mkdirs()
        root.listFiles()?.filter { it.isDirectory && (it.name.substringBefore('-').toLongOrNull() ?: 0L) < now - SHARE_KEEP_MS }
            ?.forEach { it.deleteRecursively() }
        for (n in 0 until 100) {
            val folder = java.io.File(root, "$now-$n")
            if (folder.mkdir()) return folder
            if (!folder.exists()) break
        }
        throw java.io.IOException("Could not make a folder for the shared logs in $root")
    }

    /** The lines to keep: the last week, and at most half the size cap, so a file never grows past [MAX_BYTES]. */
    fun trimmed(lines: List<String>, now: Long, zone: ZoneId = ZoneId.systemDefault(), maxBytes: Long = MAX_BYTES): List<String> {
        val since = format(now - KEEP_MS, zone)
        var kept = body(lines).filter { it.isNotBlank() && it >= since }
        while (kept.sumOf { it.length + 1 } > maxBytes / 2) kept = kept.drop(kept.size / 4 + 1)
        return listOf(HEADER) + kept
    }

    /**
     * The lines of [lines] written after [mark] (a line's time; null sends everything), the newest that fit in
     * [maxBytes], oldest first. What the watch sends the phone.
     */
    fun newerThan(lines: List<String>, mark: String?, maxBytes: Int = SEND_MAX_BYTES): List<String> {
        val newer = body(lines).filter { it.isNotBlank() && (mark == null || it.take(19) > mark) }
        val out = ArrayDeque<String>(); var size = 0
        for (line in newer.asReversed()) {
            if (size + line.length + 1 > maxBytes) break
            out.addFirst(line); size += line.length + 1
        }
        return out.toList()
    }

    /** [old] and [added] lines as one log, each line once, in time order. What the phone keeps of a watch's log. */
    fun merged(old: List<String>, added: List<String>): List<String> =
        listOf(HEADER) + (body(old) + body(added)).filter { it.isNotBlank() && it.startsWith("20") }.distinct().sorted()

    /**
     * Two kinds of trouble, newest first, each as (when, what the log says about it) (gluco-astra, 2026-12-23):
     * - **No refresh** for [minutes] or more between two refresh attempts. The line after the gap says what started
     *   the next refresh; that does not prove the alarm never ran, only that no refresh was recorded.
     * - **No fresh reading** for [minutes] or more while refreshes did run: every refresh in the stretch failed, or
     *   fetched a reading older than [STALE_MIN]. A stretch still open at the last line is listed as ongoing.
     * [system] names the device's system in the Doze note ("Wear OS", "Android").
     */
    fun gaps(lines: List<String>, minutes: Long = 12, system: String = "Wear OS", zone: ZoneId = ZoneId.systemDefault()): List<Pair<String, String>> {
        val rows = rows(lines).filter { millis(it["time"], zone) != null }
        val out = mutableListOf<Pair<Long, Pair<String, String>>>()
        rows.zipWithNext().forEach { (a, b) ->
            val from = millis(a["time"], zone)!!; val to = millis(b["time"], zone)!!
            val gap = (to - from) / 60_000
            if (gap < minutes) return@forEach
            val late = b["late_min"]?.toLongOrNull()
            val why = listOfNotNull(
                "the next refresh came from ${b["trigger"]}" + (if (b["doze"] == "true") ", with $system in Doze" else ""),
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
            val begin = millis(s["reading_time"], zone) ?: millis(s["time"], zone) ?: 0
            val length = ((millis(e["time"], zone) ?: 0) - begin) / 60_000
            val beginText = format(begin, zone)
            if (length >= minutes) {
                val failed = last?.get("result")?.takeIf { it.startsWith("error") }
                val why = failed?.let { "refreshes ran but failed: ${it.removePrefix("error: ")}" }
                    ?: "refreshes ran and worked, but the source had no reading newer than $STALE_MIN min"
                val label = if (ongoing) "No fresh reading since ${beginText.drop(5).dropLast(3)}, ongoing"
                    else "No fresh reading ${span(beginText, e["time"])} ($length min)"
                out += (millis(e["time"], zone) ?: 0) to (label to "${e["source"]} · ${e["network"]} · $why")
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

    private fun span(a: String?, b: String?) = "${a.orEmpty().drop(5).dropLast(3)} → ${b.orEmpty().drop(11).dropLast(3)}"

    /** Average battery percentage points lost per hour while off the charger, and the hours that average covers. */
    fun drainPerHour(lines: List<String>, zone: ZoneId = ZoneId.systemDefault()): Pair<Double, Double>? {
        var lost = 0.0; var hours = 0.0
        rows(lines).zipWithNext().forEach { (a, b) ->
            if (a["charging"] != "false" || b["charging"] != "false") return@forEach
            val ta = millis(a["time"], zone) ?: return@forEach; val tb = millis(b["time"], zone) ?: return@forEach
            val la = a["battery_pct"]?.toDoubleOrNull() ?: return@forEach; val lb = b["battery_pct"]?.toDoubleOrNull() ?: return@forEach
            if (tb - ta > 3 * 3600_000 || lb > la) return@forEach
            lost += la - lb; hours += (tb - ta) / 3600_000.0
        }
        return if (hours >= 0.5) lost / hours to hours else null
    }
}
