package glucowatch.core.samsung

import glucowatch.core.store.ImportedTrack
import glucowatch.core.store.TrackImports
import glucowatch.core.store.Signals
import glucowatch.core.store.Span
import glucowatch.core.store.Shape
import glucowatch.core.store.TrackRow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.zip.ZipInputStream

/**
 * The zip Samsung Health writes under Settings, "Download personal data", read on the device in one pass.
 *
 * The zip holds a folder `samsunghealth_<name>_<stamp>/` with one CSV per table (`com.samsung.<table>.<stamp>.csv`:
 * a metadata line, the header, then rows, each with one trailing comma) and a `jsons/<table>/<c>/<file>` tree of
 * per-row details that a CSV column names. Times in the CSVs are UTC as `yyyy-MM-dd HH:mm:ss.SSS`, in the JSON files
 * epoch milliseconds. The order of the entries is the exporter's, so anything that joins a JSON file to its CSV row
 * is resolved at the end; the many heart-rate and HRV files are read one at a time and need no row.
 *
 * What it keeps, as body rows of the source [SOURCE]: heart rate (the per-minute bins, else the row's own value),
 * steps (Samsung's merged daily trend in ten-minute bins, which counts a step taken with the phone and the watch
 * once; a day it lacks, from that day's pedometer counts), RMSSD and SDNN (one five-minute window in five minutes), the beat intervals the watch kept for a night,
 * sleep sessions (`sleep_stage`, labelled "sleep") and workouts (`exercise`, labelled by sport), with the heart rate
 * the watch kept inside each workout. Samsung's tables and codes follow GlucoseDAO's samsung_health_extractor.
 * Nothing leaves the device; nothing is unpacked to disk.
 */
class SamsungHealthExport private constructor(
    private val series: Map<String, Series>,
    private val events: Map<String, List<TrackRow>>,
    /** The UTC stretches of the days the merged step trend gives, in order: stored pedometer counts inside them go (D19 aside). */
    private val trendSpans: List<Span>,
    /** Nights that had beat intervals. */
    val beatNights: Int,
    /** What was in the file but could not be read, for the person. */
    val notes: List<String>,
) {
    /**
     * One unit of the import: one signal and one UTC month. It is added to what the phone keeps of that month,
     * never put in its place ([keep]).
     */
    class Member(val id: String, val signal: String, val input: String, val tracks: List<ImportedTrack>)

    /** Rows per signal, after thinning and duplicates dropped. */
    val counts: Map<String, Int> get() = (series.mapValues { it.value.size } + events.mapValues { it.value.size }).filterValues { it > 0 }

    /** The first and last time of a signal, epoch milliseconds, or null when it has no rows. */
    fun span(signal: String): Pair<Long, Long>? = series[signal]?.span() ?: events[signal]?.takeIf { it.isNotEmpty() }
        ?.let { rows -> rows.minOf { it.time } to rows.maxOf { it.end ?: it.time } }

    val isEmpty get() = counts.isEmpty()

    /**
     * The import in members of one signal and one UTC month, made only when asked for, so a phone holds one month
     * of one signal at a time. The member id and the rows' digest make a second import of the same export a no-op.
     * [arrived] is when the device learned of the rows.
     */
    fun members(arrived: Long): Sequence<Member> = sequence {
        for ((signal, s) in series.toSortedMap()) for ((month, indices) in s.months()) {
            val rows = s.rows(indices, arrived)
            val track = if (signal == "steps") ImportedTrack(signal, rows, supersedes = ::pedometerInTrendDay) else ImportedTrack(signal, rows)
            yield(Member("$signal-$month", signal, digest(signal, rows), listOf(track)))
        }
        for ((signal, rows) in events.toSortedMap()) rows.groupBy { month(it.time) }.toSortedMap().forEach { (month, part) ->
            val sorted = part.sortedWith(compareBy({ it.time }, { it.recordId })).map { it.copy(arrived = arrived) }
            yield(Member("$signal-$month", signal, digest(signal, sorted), listOf(ImportedTrack(signal, sorted))))
        }
    }

    /**
     * A stored step row that an earlier import took from the pedometer for a day this export has the merged trend of:
     * the trend counts that day, so the pedometer row would count its steps twice. A trend row is ten minutes long, a
     * pedometer row (about a minute) is not.
     */
    private fun pedometerInTrendDay(row: TrackRow): Boolean {
        if ((row.end ?: row.time) - row.time == TEN_MINUTES) return false
        var lo = 0; var hi = trendSpans.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (trendSpans[mid].until <= row.time) lo = mid + 1 else hi = mid }
        return lo < trendSpans.size && trendSpans[lo].from <= row.time
    }

    /** One line per kind of data, for the person, e.g. "Heart rate: 1,234 readings, 2021-03-02 to 2026-10-24". */
    fun summary(): List<String> = buildList {
        fun day(t: Long) = Instant.ofEpochMilli(t).atOffset(ZoneOffset.UTC).toLocalDate().toString()
        fun line(signal: String, label: String, unit: String) {
            val n = counts[signal] ?: return
            val (from, until) = span(signal) ?: return
            add("$label: ${"%,d".format(n)} $unit, ${day(from)} to ${day(until)}")
        }
        line("heartrate", "Heart rate", "readings")
        line("hrv_rmssd", "Heart rate variability", "five-minute values")
        counts["beat_interval"]?.let { add("Beat intervals: $beatNights ${if (beatNights == 1) "night" else "nights"}, ${"%,d".format(it)} beats") }
        line("steps", "Steps", "ten-minute counts")
        line("sleep_stage", "Sleep", "sessions")
        line("exercise", "Workouts", "sessions")
    }

    /** Numbers kept as columns, so years of per-minute heart rate fit in a phone's memory. */
    internal class Series(val withEnd: Boolean = false, val withConfidence: Boolean = false) {
        var size = 0; private set
        private var time = LongArray(1024)
        private var end = if (withEnd) LongArray(1024) else LongArray(0)
        private var value = DoubleArray(1024)
        private var confidence = if (withConfidence) FloatArray(1024) else FloatArray(0)
        private var offset = IntArray(1024)

        fun add(t: Long, v: Double, e: Long = t, c: Float = Float.NaN, offsetMinutes: Int = NO_OFFSET) {
            if (size == time.size) {
                val n = size * 2
                time = time.copyOf(n); value = value.copyOf(n); offset = offset.copyOf(n)
                if (withEnd) end = end.copyOf(n)
                if (withConfidence) confidence = confidence.copyOf(n)
            }
            time[size] = t; value[size] = v; offset[size] = offsetMinutes
            if (withEnd) end[size] = e
            if (withConfidence) confidence[size] = c
            size++
        }

        fun span(): Pair<Long, Long>? = if (size == 0) null else {
            var a = Long.MAX_VALUE; var b = Long.MIN_VALUE
            for (i in 0 until size) { a = minOf(a, time[i]); b = maxOf(b, if (withEnd) end[i] else time[i]) }
            a to b
        }

        fun months(): Map<String, IntArray> {
            val out = sortedMapOf<String, IntArrayList>()
            for (i in 0 until size) out.getOrPut(month(time[i])) { IntArrayList() }.add(i)
            return out.mapValues { it.value.toArray() }
        }

        fun time(i: Int) = time[i]
        fun value(i: Int) = value[i]
        fun end(i: Int) = if (withEnd) end[i] else time[i]
        fun offset(i: Int): Int? = offset[i].takeIf { it != NO_OFFSET }

        /** The rows at [indices] (ascending), by time, one per time (the first kept when two devices gave the same time). */
        fun rows(indices: IntArray, arrived: Long): List<TrackRow> {
            val sorted = byTime(indices, time)
            val out = ArrayList<TrackRow>(sorted.size)
            var last = Long.MIN_VALUE
            for (i in sorted) {
                if (time[i] == last) continue
                last = time[i]
                out += TrackRow(time[i], arrived, value[i], end = if (withEnd) end[i] else null,
                    offsetMinutes = offset[i].takeIf { it != NO_OFFSET },
                    confidence = if (withConfidence) confidence[i].takeIf { !it.isNaN() } else null)
            }
            return out
        }

        /** Drops all but one row per time, before counting. */
        fun distinct(): Series {
            val keep = Series(withEnd, withConfidence)
            val sorted = byTime(IntArray(size) { it }, time)
            var last = Long.MIN_VALUE
            for (i in sorted) {
                if (time[i] == last) continue
                last = time[i]
                keep.add(time[i], value[i], if (withEnd) end[i] else time[i], if (withConfidence) confidence[i] else Float.NaN, offset[i])
            }
            return keep
        }
    }

    internal class IntArrayList {
        private var a = IntArray(64); private var n = 0
        val size get() = n
        fun add(v: Int) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
        fun toArray() = a.copyOf(n)
    }

    /** A night's beat intervals as Samsung kept them, in primitive arrays: epoch `e` holds beats `start[e]` until `start[e + 1]`. */
    internal class RawBeats(val start: IntArray, val rr: DoubleArray, val confidence: FloatArray)

    /** What a picked zip is, before anything of it may be written where other apps can read it. */
    enum class Detected {
        /** A Samsung Health export: it goes to the Samsung import, never to Downloads. */
        EXPORT,
        /** Readable, with nothing of Samsung Health in it: another importer (Strava) may take it. */
        OTHER,
        /**
         * Unreadable, or named like a Samsung Health export (`samsunghealth_...`) without being read as one: it may be
         * a damaged health export, so it is refused and never published.
         */
        UNSURE,
    }

    companion object {
        /** The store's source for everything this import brings. */
        const val SOURCE = "samsung_health"
        private const val NO_OFFSET = Int.MIN_VALUE
        /** A JSON file larger than this is not a per-row detail; it is passed over with a note. */
        private const val MAX_JSON_BYTES = 32L * 1024 * 1024
        private const val TEN_MINUTES = 600_000L
        private const val DAY = 86_400_000L
        private const val FIVE_MINUTES = 300_000L
        private const val EPOCH = 30_000L
        /** A row that said its clock this close to a time gives that time's offset; farther, the zone's rules do. */
        private const val NEAR = 3 * 3_600_000L
        private val json = Json { ignoreUnknownKeys = true }

        private const val HEART = "com.samsung.shealth.tracker.heart_rate"
        private const val HRV = "com.samsung.health.hrv"
        private const val TREND = "com.samsung.shealth.step_daily_trend"
        private const val STEPS = "com.samsung.shealth.tracker.pedometer_step_count"
        private const val EXERCISE = "com.samsung.shealth.exercise"
        private const val SLEEP = "com.samsung.shealth.sleep"
        private const val RAW = "com.samsung.shealth.sleep_raw_data"

        /**
         * Samsung's exercise codes (the Samsung Health SDK's EXERCISE_TYPE, as GlucoseDAO's samsung_health_extractor
         * lists them). The sports the app names elsewhere keep StravaArchive's labels.
         */
        private val SPORTS = mapOf(
            0 to "Workout", 1001 to "Walk", 1002 to "Run", 2001 to "Baseball", 2002 to "Softball", 2003 to "Cricket",
            3001 to "Golf", 3002 to "Billiards", 3003 to "Bowling", 4001 to "Hockey", 4002 to "Rugby", 4003 to "Basketball",
            4004 to "Football", 4005 to "Handball", 4006 to "American football", 5001 to "Volleyball", 5002 to "Beach volleyball",
            6001 to "Squash", 6002 to "Tennis", 6003 to "Badminton", 6004 to "Table tennis", 6005 to "Racquetball",
            7001 to "Tai chi", 7002 to "Boxing", 7003 to "Martial arts", 8001 to "Ballet", 8002 to "Dancing", 8003 to "Ballroom dancing",
            9001 to "Pilates", 9002 to "Yoga", 10001 to "Stretching", 10002 to "Jump rope", 10003 to "Hula-hooping",
            10004 to "Push-ups", 10005 to "Pull-ups", 10006 to "Sit-ups", 10007 to "Circuit training", 10008 to "Mountain climbers",
            10009 to "Jumping jacks", 10010 to "Burpee", 10011 to "Bench press", 10012 to "Squats", 10013 to "Lunges",
            10014 to "Leg presses", 10015 to "Leg extensions", 10016 to "Leg curls", 10017 to "Back extensions",
            10018 to "Lat pull-downs", 10019 to "Deadlifts", 10020 to "Shoulder presses", 10021 to "Front raises",
            10022 to "Lateral raises", 10023 to "Crunches", 10024 to "Leg raises", 10025 to "Plank", 10026 to "Arm curls",
            10027 to "Arm extensions", 11001 to "Inline skating", 11002 to "Hang gliding", 11003 to "Pistol shooting",
            11004 to "Archery", 11005 to "Horseback riding", 11007 to "Ride", 11008 to "Flying disc", 11009 to "Roller skating",
            12001 to "Aerobics", 13001 to "Hike", 13002 to "Rock climbing", 13003 to "Backpacking", 13004 to "Mountain biking",
            13005 to "Orienteering", 14001 to "Swim", 14002 to "Aquarobics", 14003 to "Canoeing", 14004 to "Sailing",
            14005 to "Scuba diving", 14006 to "Snorkeling", 14007 to "Kayaking", 14008 to "Kitesurfing", 14009 to "Rafting",
            14010 to "Rowing machine", 14011 to "Windsurfing", 14012 to "Yachting", 14013 to "Water skiing",
            15001 to "Step machine", 15002 to "Weight machine", 15003 to "Exercise bike", 15004 to "Rowing machine",
            15005 to "Treadmill", 15006 to "Elliptical trainer", 16001 to "Cross-country skiing", 16002 to "Skiing",
            16003 to "Ice dancing", 16004 to "Ice skating", 16006 to "Ice hockey", 16007 to "Snowboarding",
            16008 to "Alpine skiing", 16009 to "Snowshoeing",
        )
        /** Heart rates outside this range are sensor errors, not physiology. */
        private val HEART_RANGE = 25.0..230.0

        /**
         * The rules of a zone that gives every offset in [clock] (UTC time, minutes ahead), or null when none does (the
         * person travelled) or there is nothing to go by. Only the changes of offset and the ends are compared, at most a
         * few hundred, so a long record costs little. The device's own zone is preferred when it fits.
         */
        internal fun zoneOf(clock: List<Pair<Long, Int>>): java.time.zone.ZoneRules? {
            if (clock.isEmpty()) return null
            val seen = ArrayList<Pair<Long, Int>>()
            for (k in clock.indices) if (k == 0 || k == clock.size - 1 || clock[k].second != clock[k - 1].second || clock[k + 1].second != clock[k].second) seen += clock[k]
            if (seen.size > 400) return null
            fun fits(rules: java.time.zone.ZoneRules) = seen.all { (t, minutes) -> rules.getOffset(Instant.ofEpochMilli(t)).totalSeconds == minutes * 60 }
            val own = java.time.ZoneId.systemDefault().rules
            if (fits(own)) return own
            return java.time.ZoneId.getAvailableZoneIds().sorted().asSequence().map { java.time.ZoneId.of(it).rules }.firstOrNull(::fits)
        }

        fun sport(code: Int?): String = SPORTS[code] ?: "Workout"

        internal fun month(t: Long): String = Instant.ofEpochMilli(t).atOffset(ZoneOffset.UTC).let { "%04d-%02d".format(it.year, it.monthValue) }

        /** A table's name from its CSV file name: `com.samsung.x.y.20261024134437.csv` is `com.samsung.x.y`. */
        internal fun tableOf(file: String): String? {
            if (!file.endsWith(".csv", true)) return null
            val stem = file.dropLast(4)
            val last = stem.substringAfterLast('.', "")
            return if (last.length >= 8 && last.all { it.isDigit() }) stem.substringBeforeLast('.') else stem
        }

        /** UTC `yyyy-MM-dd HH:mm:ss.SSS`, or epoch milliseconds. */
        internal fun time(text: String?): Long? {
            val s = text?.trim().orEmpty()
            if (s.isEmpty()) return null
            if (s.all { it.isDigit() }) return s.toLongOrNull()
            return runCatching { LocalDateTime.parse(s.replace(' ', 'T')).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
        }

        /** `UTC+0300` is 180 minutes. */
        internal fun offset(text: String?): Int? {
            val m = Regex("""UTC([+-])(\d{2}):?(\d{2})""").find(text?.trim().orEmpty()) ?: return null
            val minutes = m.groupValues[2].toInt() * 60 + m.groupValues[3].toInt()
            return if (m.groupValues[1] == "-") -minutes else minutes
        }

        private fun digest(signal: String, rows: List<TrackRow>): String = TrackImports.rowsDigest(signal, rows)

        /**
         * Keeps one member for [owner] (D19): the month's rows already kept stay, and the export's are added to them,
         * so an older or partial export never takes away what a newer one brought. True when it wrote.
         */
        fun keep(imports: TrackImports, owner: String, member: Member, guard: () -> Boolean = { true }): Boolean =
            imports.merge(owner, SOURCE, member.id, SOURCE, member.tracks.single(), guard)

        /**
         * [indices] ordered by [time], an earlier position first at equal times: a merge sort on primitive arrays,
         * so a month of a million beats is not boxed to be sorted.
         */
        internal fun byTime(indices: IntArray, time: LongArray): IntArray {
            var a = indices.copyOf(); var b = IntArray(a.size)
            var width = 1
            while (width < a.size) {
                var lo = 0
                while (lo < a.size) {
                    val mid = minOf(lo + width, a.size); val hi = minOf(lo + 2 * width, a.size)
                    var i = lo; var j = mid; var k = lo
                    while (i < mid && j < hi) b[k++] = if (time[a[j]] < time[a[i]]) a[j++] else a[i++]
                    while (i < mid) b[k++] = a[i++]
                    while (j < hi) b[k++] = a[j++]
                    lo = hi
                }
                val swap = a; a = b; b = swap
                width *= 2
            }
            return a
        }

        /**
         * Reads the export from [input], a stream of the zip, without closing it. [cancelled] is asked between entries;
         * [progress] is told what is being read. A stream cannot read every zip: Samsung Health's own export of
         * 2026-12 stores entries uncompressed with a trailing size record, which only [read] of a file can open.
         */
        fun read(input: InputStream, cancelled: () -> Boolean = { false }, progress: (String) -> Unit = {}): SamsungHealthExport {
            val zip = ZipInputStream(input)
            return collect(generateSequence { zip.nextEntry }.map { it to zip }, cancelled, progress)
        }

        /**
         * Whether a zip file is a Samsung Health export, whatever its name: an entry under a `samsunghealth_` folder or
         * a `com.samsung.` table, found in the central directory (which opens every way an entry is stored, unlike a
         * stream). False for a zip that cannot be opened.
         */
        fun isExport(file: java.io.File): Boolean = detect(file, null) == Detected.EXPORT

        /** [file] judged by its entries, and [name] (the file's name as the person picked it) for a damaged one. */
        fun detect(file: java.io.File, name: String?): Detected {
            val export = runCatching {
                java.util.zip.ZipFile(file).use { zip ->
                    zip.entries().asSequence().any { entry ->
                        val path = entry.name.replace('\\', '/').trimStart('/')
                        path.startsWith("samsunghealth_", true) || tableOf(path.substringAfterLast('/'))?.startsWith("com.samsung.") == true
                    }
                }
            }.getOrElse { return Detected.UNSURE }
            return when {
                export -> Detected.EXPORT
                name.orEmpty().substringAfterLast('/').startsWith("samsunghealth", true) -> Detected.UNSURE
                else -> Detected.OTHER
            }
        }

        /** Reads the export from a zip file through its central directory, which opens every way an entry is stored. */
        fun read(file: java.io.File, cancelled: () -> Boolean = { false }, progress: (String) -> Unit = {}): SamsungHealthExport =
            java.util.zip.ZipFile(file).use { zip ->
                collect(zip.entries().asSequence().map { entry -> entry to zip.getInputStream(entry) }, cancelled, progress)
            }

        private fun collect(entries: Sequence<Pair<java.util.zip.ZipEntry, InputStream>>, cancelled: () -> Boolean,
                            progress: (String) -> Unit): SamsungHealthExport =
            Collector().also { reader ->
                var count = 0
                for ((entry, stream) in entries) {
                    if (cancelled()) throw java.util.concurrent.CancellationException("Import cancelled")
                    count++
                    if (!entry.isDirectory) reader.entry(entry.name, stream)
                    if (count % 500 == 0) progress("Reading the export: ${"%,d".format(count)} files")
                }
                require(reader.sawExport) { "This zip is not a Samsung Health export: it has no com.samsung tables." }
            }.finish()

        /** Reads quoted CSV records from a reader: quotes may hold commas, doubled quotes and line breaks. */
        internal fun records(reader: Reader): Sequence<List<String>> = sequence {
            val fields = ArrayList<String>(); val field = StringBuilder()
            var quoted = false; var any = false
            val buffer = CharArray(64 * 1024)
            var pending = -1 // a quote inside a quoted field, waiting to see if it is doubled
            while (true) {
                val n = reader.read(buffer)
                if (n < 0) break
                for (k in 0 until n) {
                    val c = buffer[k]
                    if (pending >= 0) {
                        pending = -1
                        if (c == '"') { field.append('"'); continue }
                        quoted = false
                    }
                    if (quoted) { if (c == '"') pending = 0 else field.append(c); continue }
                    when (c) {
                        '"' -> { quoted = true; any = true }
                        ',' -> { fields += field.toString(); field.setLength(0); any = true }
                        '\r' -> {}
                        '\n' -> {
                            if (any || field.isNotEmpty()) { fields += field.toString(); yield(ArrayList(fields)) }
                            fields.clear(); field.setLength(0); any = false
                        }
                        else -> { field.append(c); any = true }
                    }
                }
            }
            if (any || field.isNotEmpty()) { fields += field.toString(); yield(ArrayList(fields)) }
        }
    }

    /** One table's header: a column found by its name, or by the name after the table's own prefix. */
    internal class Header(names: List<String>) {
        private val names = names.map { it.trim().removePrefix("﻿") }
        fun index(name: String): Int {
            val prefixed = names.indices.filter { names[it].endsWith(".$name") }
            if (prefixed.size == 1) return prefixed[0]
            val exact = names.indexOf(name)
            return if (exact >= 0) exact else prefixed.firstOrNull() ?: -1
        }
    }

    private class Row(private val header: Header, private val fields: List<String>) {
        operator fun get(name: String): String? = header.index(name).takeIf { it >= 0 }?.let { fields.getOrNull(it) }?.takeIf { it.isNotEmpty() }
        fun time(name: String) = time(get(name))
        fun number(name: String) = get(name)?.trim()?.toDoubleOrNull()
    }

    private class RawNight(val sleep: String, val file: String)
    private class TrendDay(val day: Long, val updated: Long, val file: String)

    private class Collector {
        var sawExport = false
        val heart = Series()
        val rmssd = Series()
        val sdnn = Series()
        val beats = Series(withConfidence = true)
        val steps = Series(withEnd = true)
        val exercise = ArrayList<TrackRow>()
        val sleep = ArrayList<TrackRow>()
        val notes = ArrayList<String>()
        /** A heart-rate row's own value, kept until its bins are found, by the bins' file name. */
        val heartFallback = HashMap<String, Pair<Long, Double>>()
        val heartFiles = HashSet<String>()
        /** Where the person's clock stood: (UTC time, minutes ahead of UTC), from every row that says. */
        val offsets = ArrayList<Pair<Long, Int>>()
        val sleepStarts = HashMap<String, Long>()
        val rawNights = ArrayList<RawNight>()
        val rawFiles = HashMap<String, RawBeats>()
        val trendDays = HashMap<Long, TrendDay>()
        val trendFiles = HashMap<String, IntArray>()
        /** Pedometer counts by device, for the days the merged trend does not give. */
        val pedometer = HashMap<String, Series>()
        /** HRV bins are thinned to one window starting in each five minutes, per metric: a bin without a value reserves nothing. */
        val rmssdBuckets = HashSet<Long>()
        val sdnnBuckets = HashSet<Long>()

        fun entry(path: String, zip: InputStream) {
            val parts = path.replace('\\', '/').split('/').filter { it.isNotEmpty() }
            val file = parts.lastOrNull() ?: return
            val jsons = parts.indexOf("jsons")
            if (jsons >= 0 && jsons + 1 < parts.size - 1) {
                if (!file.endsWith(".json", true)) return
                when (parts[jsons + 1]) {
                    HEART -> readJson(path, zip)?.let { heartBins(file, it) }
                    HRV -> readJson(path, zip)?.let { hrvBins(it) }
                    TREND -> readJson(path, zip)?.let { trendBins(file, it) }
                    RAW -> readJson(path, zip)?.let { rawEpochs(file, it) }
                    // A workout's own samples, about a second apart; its location is not read.
                    EXERCISE -> if (file.endsWith(".live_data.json")) readJson(path, zip)?.let { workoutHeart(it) }
                }
                return
            }
            val table = tableOf(file) ?: return
            if (table.startsWith("com.samsung.")) sawExport = true
            if (table !in setOf(HEART, TREND, STEPS, EXERCISE, SLEEP, RAW)) return
            val records = records(InputStreamReader(zip, Charsets.UTF_8)).iterator()
            if (!records.hasNext()) return
            records.next() // the table's metadata line
            if (!records.hasNext()) return
            val header = Header(records.next())
            records.forEach { fields -> runCatching { row(table, Row(header, fields)) } }
        }

        private fun readJson(path: String, zip: InputStream): JsonElement? {
            val bytes = bounded(zip) ?: run { notes += "Passed over a file too large to be a detail: ${path.substringAfterLast('/')}"; return null }
            return runCatching { json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) }.getOrNull()
        }

        private fun bounded(input: InputStream): ByteArray? {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > MAX_JSON_BYTES) return null
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }

        private fun row(table: String, row: Row) {
            val start = row.time("start_time")
            val offset = offset(row["time_offset"])
            if (start != null && offset != null) offsets += start to offset
            when (table) {
                HEART -> {
                    val value = row.number("heart_rate")?.takeIf { it in HEART_RANGE } ?: return
                    start ?: return
                    val bins = row["binning_data"]
                    if (bins == null) heart.add(start, value, offsetMinutes = offset ?: NO_OFFSET)
                    else heartFallback[bins.substringAfterLast('/')] = start to value
                }
                TREND -> {
                    if (row["source_type"]?.trim() != "-2") return
                    val day = row.time("day_time") ?: return
                    val file = row["binning_data"]?.substringAfterLast('/') ?: return
                    val updated = row.time("update_time") ?: 0L
                    val known = trendDays[day]
                    if (known == null || updated > known.updated) trendDays[day] = TrendDay(day, updated, file)
                }
                STEPS -> {
                    val count = row.number("count")?.takeIf { it > 0 } ?: return
                    start ?: return
                    pedometer.getOrPut(row["deviceuuid"].orEmpty()) { Series(withEnd = true) }
                        .add(start, count, row.time("end_time") ?: start, offsetMinutes = offset ?: NO_OFFSET)
                }
                EXERCISE -> {
                    start ?: return
                    val code = row.number("exercise_type")?.toInt()
                    val end = row.time("end_time") ?: row.number("duration")?.let { start + it.toLong() } ?: start
                    if (end < start) return
                    exercise += TrackRow(start, 0, end = end, label = sport(code), recordId = row["datauuid"], offsetMinutes = offset)
                }
                SLEEP -> {
                    start ?: return
                    val id = row["datauuid"]
                    id?.let { sleepStarts[it] = start }
                    val end = row.time("end_time") ?: return
                    if (end <= start) return
                    sleep += TrackRow(start, 0, end = end, label = "sleep", recordId = id, offsetMinutes = offset)
                }
                RAW -> {
                    val night = row["sleep_uuid"] ?: return
                    val file = row["data"]?.substringAfterLast('/') ?: return
                    rawNights += RawNight(night, file)
                }
            }
        }

        private fun JsonElement.objects(): List<JsonObject> = (this as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        private fun JsonObject.long(key: String) = (get(key) as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
        private fun JsonObject.double(key: String) = (get(key) as? JsonPrimitive)?.doubleOrNull

        private fun heartBins(file: String, root: JsonElement) {
            var any = false
            for (bin in root.objects()) {
                val t = bin.long("start_time") ?: continue
                val v = (bin.double("heart_rate") ?: bin.double("heart_rate_mean") ?: bin.double("mean"))?.takeIf { it in HEART_RANGE } ?: continue
                heart.add(t, v); any = true
            }
            if (any) heartFiles += file
        }

        /** A workout's heart rate, its samples averaged per minute and kept at the minute's start, like the bins. */
        private fun workoutHeart(root: JsonElement) {
            val minutes = sortedMapOf<Long, DoubleArray>()
            for (sample in root.objects()) {
                val t = sample.long("start_time") ?: continue
                val v = sample.double("heart_rate")?.takeIf { it in HEART_RANGE } ?: continue
                val sum = minutes.getOrPut(Math.floorDiv(t, 60_000L)) { DoubleArray(2) }
                sum[0] += v; sum[1] += 1.0
            }
            for ((minute, sum) in minutes) heart.add(minute * 60_000L, sum[0] / sum[1])
        }

        private fun hrvBins(root: JsonElement) {
            for (bin in root.objects()) {
                val from = bin.long("start_time") ?: continue
                val bucket = Math.floorDiv(from, FIVE_MINUTES)
                // Kept at the bucket's middle, whatever the bin's own start: the same five minutes exported again, its
                // window shifted by seconds, is the same row and replaces the first rather than joining it.
                val middle = bucket * FIVE_MINUTES + FIVE_MINUTES / 2
                // A bucket is taken only by a value kept: a bin with no RMSSD (or only SDNN) leaves it to the next.
                bin.double("rmssd")?.takeIf { it > 0 && it.isFinite() }?.let { if (rmssdBuckets.add(bucket)) rmssd.add(middle, it) }
                bin.double("sdnn")?.takeIf { it > 0 && it.isFinite() }?.let { if (sdnnBuckets.add(bucket)) sdnn.add(middle, it) }
            }
        }

        private fun trendBins(file: String, root: JsonElement) {
            val bins = root.objects()
            trendFiles[file] = IntArray(bins.size) { (bins[it].double("count") ?: 0.0).toInt() }
        }

        private fun rawEpochs(file: String, root: JsonElement) {
            val data = ((root as? JsonObject)?.get("data") as? JsonArray) ?: return
            val epochs = data.map { ((it as? JsonObject)?.get("rri_info") as? JsonArray).orEmpty() }
            val total = epochs.sumOf { it.size }
            val start = IntArray(epochs.size + 1)
            val rr = DoubleArray(total); val confidence = FloatArray(total)
            var n = 0
            epochs.forEachIndexed { e, beatsOfEpoch ->
                start[e] = n
                for (beat in beatsOfEpoch) {
                    val b = beat as? JsonArray ?: continue
                    rr[n] = (b.getOrNull(2) as? JsonPrimitive)?.doubleOrNull ?: continue
                    confidence[n] = (b.getOrNull(1) as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: Float.NaN
                    n++
                }
            }
            start[epochs.size] = n
            rawFiles[file] = RawBeats(start, rr.copyOf(n), confidence.copyOf(n))
        }

        /** The zone whose rules give every offset the rows said, or null when none does (travel) or none was said. */
        private var zone: java.time.zone.ZoneRules? = null

        /**
         * Minutes ahead of UTC at [t]: from the nearest row that said, when one is within [NEAR] of it; else from the rules of
         * the zone those rows fit ([zoneOf]), so a sparse record does not carry summer time across a change of clock; else
         * the nearest row's, or 0 when none said.
         */
        private fun offsetAt(sorted: List<Pair<Long, Int>>, t: Long): Int {
            if (sorted.isEmpty()) return 0
            val nearest = nearestOffset(sorted, t)
            if (kotlin.math.abs(nearest.first - t) <= NEAR) return nearest.second
            return zone?.getOffset(Instant.ofEpochMilli(t))?.totalSeconds?.div(60) ?: nearest.second
        }

        private fun nearestOffset(sorted: List<Pair<Long, Int>>, t: Long): Pair<Long, Int> {
            var lo = 0; var hi = sorted.size - 1
            while (lo < hi) { val mid = (lo + hi) / 2; if (sorted[mid].first < t) lo = mid + 1 else hi = mid }
            val after = sorted[lo]; val before = sorted.getOrNull(lo - 1)
            return if (before != null && t - before.first < after.first - t) before else after
        }

        fun finish(): SamsungHealthExport {
            for ((file, fallback) in heartFallback) if (file !in heartFiles) heart.add(fallback.first, fallback.second)
            val clock = offsets.sortedBy { it.first }
            zone = zoneOf(clock)
            val trendSpans = ArrayList<Span>()
            // The merged trend counts the day of the person's clock: day_time is that date at 00:00 UTC.
            val trendCovered = HashSet<Long>()
            for (day in trendDays.values) {
                // An empty trend (`[]`) says nothing of the day: its pedometer counts stay.
                val bins = trendFiles[day.file]?.takeIf { it.isNotEmpty() } ?: continue
                trendCovered += day.day
                val noon = offsetAt(clock, day.day + 12 * 3_600_000L)
                fun utc(local: Long) = local - offsetAt(clock, local - noon * 60_000L) * 60_000L
                trendSpans += Span(utc(day.day), utc(day.day + DAY))
                // 144 bins of ten minutes on every export seen; the width follows the count all the same.
                val width = DAY / bins.size
                // Two bins the change of clock puts at the same time are one, their steps added, so none is lost.
                val placed = java.util.TreeMap<Long, Pair<Int, Int>>()
                for (i in bins.indices) if (bins[i] > 0) {
                    val local = day.day + i * width
                    // The clock at the bin's own time: a day that goes to or from summer time has two offsets.
                    val shift = offsetAt(clock, local - noon * 60_000L)
                    val t = local - shift * 60_000L
                    placed[t] = placed[t]?.let { (it.first + bins[i]) to it.second } ?: (bins[i] to shift)
                }
                for ((t, counted) in placed) steps.add(t, counted.first.toDouble(), t + width, offsetMinutes = counted.second)
            }
            // A day the merged trend does not give takes that day's pedometer counts, from the device that counted most
            // rows that day, so a step the phone and the watch both counted is counted once.
            val fallback = HashMap<Long, HashMap<String, IntArrayList>>()
            for ((device, counts) in pedometer) for (i in 0 until counts.size) {
                val shift = counts.offset(i) ?: offsetAt(clock, counts.time(i))
                val day = Math.floorDiv(counts.time(i) + shift * 60_000L, DAY) * DAY
                if (day in trendCovered) continue
                fallback.getOrPut(day) { HashMap() }.getOrPut(device) { IntArrayList() }.add(i)
            }
            for (devices in fallback.values) {
                val (device, rows) = devices.entries.maxWithOrNull(compareBy<Map.Entry<String, IntArrayList>>({ it.value.size }, { it.key }))!!
                val counts = pedometer.getValue(device)
                for (i in rows.toArray()) steps.add(counts.time(i), counts.value(i), counts.end(i), offsetMinutes = counts.offset(i) ?: NO_OFFSET)
            }
            var nights = 0
            for (night in rawNights) {
                val raw = rawFiles[night.file] ?: continue
                val start = sleepStarts[night.sleep] ?: run { notes += "Beat intervals of a night whose sleep is not in the export were passed over."; continue }
                var kept = 0
                for (e in 0 until raw.start.size - 1) {
                    var t = start + e * EPOCH
                    for (k in raw.start[e] until raw.start[e + 1]) {
                        val rr = raw.rr[k]
                        if (!rr.isFinite() || rr <= 0) continue
                        t += rr.toLong()
                        if (rr in 200.0..3000.0) { beats.add(t, rr, c = raw.confidence[k]); kept++ }
                    }
                }
                if (kept > 0) nights++
            }
            rawFiles.clear()
            val series = mapOf("heartrate" to heart, "hrv_rmssd" to rmssd, "hrv_sdnn" to sdnn, "beat_interval" to beats, "steps" to steps)
                .mapValues { it.value.distinct() }.filterValues { it.size > 0 }
            // The same workout or sleep written twice (two devices, an edit) is one.
            val events = mapOf("exercise" to exercise.distinctBy { "${it.time}:${it.end}:${it.label}" },
                "sleep_stage" to sleep.distinctBy { "${it.time}:${it.end}" }).filterValues { it.isNotEmpty() }
            check((series.keys + events.keys).all { Signals[it].shape in setOf(Shape.SAMPLE, Shape.INTERVAL) })
            return SamsungHealthExport(series, events, Span.merge(trendSpans), nights, notes.distinct())
        }
    }
}
