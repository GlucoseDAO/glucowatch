package glucowatch.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Which offset from UTC the phone was on, from what was recorded at the time: [at] are moments with the offset noted then. Between two notes of one
 * offset it is known, between two different ones it is not: somewhere there the person travelled.
 */
class PhoneClock(at: Collection<Pair<Long, Int>>) {
    private val notes = java.util.TreeMap<Long, Int>().also { map -> at.forEach { (time, minutes) -> map[time] = minutes } }
    val isEmpty get() = notes.isEmpty()

    /** Minutes east of UTC, or null where no note says it. */
    fun offset(time: Long): Int? {
        val before = notes.floorEntry(time); val after = notes.ceilingEntry(time)
        return when {
            before != null && after != null -> before.value.takeIf { it == after.value && after.key - before.key <= GAP }
            before != null -> before.value.takeIf { time - before.key <= EDGE }
            after != null -> after.value.takeIf { after.key - time <= EDGE }
            else -> null
        }
    }
    /** The offset a local time was written in: the one the phone was on at that very moment. Null when none or two fit. */
    fun offsetOf(local: Long): Int? = notes.subMap(local - DAY, true, local + DAY, true).values.toSet().filter { offset(local - it * 60_000L) == it }.singleOrNull()

    companion object {
        private const val DAY = 86_400_000L
        private const val GAP = 2 * DAY
        private const val EDGE = 6 * 3_600_000L
    }
}

/**
 * Puts the rows of downloaded files at their real moment. Such a file has local times and names no time zone, and until 0.1.54 they were read in the
 * zone the phone was in on the day of the import: days in Germany imported in Romania came an hour early, and twice when they were imported in
 * both (Livia, 2027-01-02). Nothing stored is changed: a row keeps the file's own words, and from them its moment is worked out each time it is read.
 *
 * Dexcom's times follow the phone, so the phone's recorded offset decides ([How.RECORDED]), else the same readings collected live ([How.MATCHED]).
 * A pump has a clock of its own that does not follow the phone: there only the same doses read live decide. Where neither says anything the rows stay.
 */
object FileClock {
    enum class How { RECORDED, MATCHED, UNCONFIRMED }
    /** What was done with one local day of one source; [minutes] is how far its rows were moved, later being more; [some]: other rows of that day stayed where they were. */
    data class Placed(val source: String, val day: LocalDate, val how: How, val minutes: Int, val some: Boolean = false)
    class Result(val rows: List<ExportRow>, val days: List<Placed>)

    /** The local time a file wrote, for telling the same line of two imports; null as in [readIn]. */
    fun local(row: ExportRow): Long? = readIn(row)?.let { row.timeMillis + it * MINUTE }

    /** What a report says of the days whose times were put right, one sentence for each stretch of days. */
    fun words(days: List<Placed>, locale: java.util.Locale = java.util.Locale.getDefault()): List<String> {
        val runs = ArrayList<MutableList<Placed>>()
        days.sortedWith(compareBy({ it.source }, { it.day })).forEach { d -> val run = runs.lastOrNull()
            if (run != null && run.last().let { it.source == d.source && it.how == d.how && it.minutes == d.minutes && it.some == d.some && it.day.plusDays(1) == d.day }) run += d else runs += mutableListOf(d) }
        return runs.map { run -> val d = run.first(); val name = if (d.source == ExportRow.SOURCE_CARELINK) "CareLink" else "Dexcom"
            "${DayWords.range(ExportDates(d.day, run.last().day), locale)}: " + if (d.how == How.UNCONFIRMED) "imported $name files, time difference unconfirmed. No adjustment made."
            else "imported $name times moved ${span(abs(d.minutes))} ${if (d.minutes > 0) "later" else "earlier"}, " + when { d.how == How.RECORDED -> "to the time zone the phone was on."
                d.source == ExportRow.SOURCE_CARELINK -> "to match the doses read live."; else -> "to match the readings collected live." } + if (d.some) " Some times are unconfirmed and were not moved." else "" }
    }
    private fun span(minutes: Int) = when { minutes == 60 -> "1 hour"; minutes % 60 == 0 -> "${minutes / 60} hours"; minutes < 60 -> "$minutes minutes"; else -> "${minutes / 60} h ${minutes % 60} min" }

    private val CLARITY = Regex("\"Timestamp \\([^\"]*\\)\":\\s*\"([^\"]+)\"")
    private val DATE = Regex("\"Date\":\\s*\"([^\"]+)\"")
    private val TIME = Regex("\"Time\":\\s*\"([^\"]+)\"")
    private const val MINUTE = 60_000L

    /** The offset in minutes the row of a file was read in, or null for a row that is not from a file or whose file named its offset. */
    fun readIn(row: ExportRow): Int? {
        val words = row.detail ?: return null
        val clock = when (row.source) {
            ExportRow.SOURCE_DEXCOM_CLARITY -> CLARITY.find(words)?.groupValues?.get(1)?.takeIf { it.length >= 16 && !it.endsWith("Z") && it.lastIndexOf('+') < 0 && it.lastIndexOf('-') < 10 }?.let(::timeOfDay)
            ExportRow.SOURCE_CARELINK -> if (DATE.containsMatchIn(words)) TIME.find(words)?.groupValues?.get(1)?.let(::timeOfDay) else null
            else -> null
        } ?: return null
        // The order of day and month in the file does not matter: the time of day alone gives the offset, from -12 to +14 hours.
        val minutes = Math.floorMod(clock - Math.floorMod(row.timeMillis, 86_400_000L), 86_400_000L) / MINUTE.toDouble()
        val whole = minutes.roundToInt()
        if (abs(minutes - whole) > 0.02 || whole % 15 != 0) return null
        return if (whole > 14 * 60) whole - 24 * 60 else whole
    }
    private fun timeOfDay(text: String): Long? {
        val parts = text.substringAfter('T', text.substringAfter(' ', text)).trim().split(':', ' ')
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return null; val m = parts.getOrNull(1)?.toIntOrNull() ?: return null
        val s = parts.getOrNull(2)?.toDoubleOrNull() ?: 0.0
        val hour = when (parts.lastOrNull()?.uppercase()) { "AM" -> h % 12; "PM" -> h % 12 + 12; else -> h }
        return if (hour in 0..23 && m in 0..59 && s < 60) hour * 3_600_000L + m * 60_000L + (s * 1000).toLong() else null
    }

    fun place(rows: List<ExportRow>, phone: PhoneClock): Result {
        class Filed(val index: Int, val row: ExportRow, val readIn: Int) { val local get() = row.timeMillis + readIn * MINUTE }
        val filed = ArrayList<Filed>()
        rows.forEachIndexed { i, row -> if (row.source == ExportRow.SOURCE_DEXCOM_CLARITY || row.source == ExportRow.SOURCE_CARELINK) readIn(row)?.let { filed += Filed(i, row, it) } }
        if (filed.isEmpty()) return Result(rows, emptyList())
        val isFiled = filed.mapTo(HashSet()) { it.index }
        val readings = java.util.TreeMap<Long, Int>(); val doses = java.util.TreeMap<Long, Double>()
        rows.forEachIndexed { i, row -> if (i !in isFiled) {
            if (row.source != ExportRow.SOURCE_CARELINK && row.source != ExportRow.SOURCE_DEXCOM_CLARITY) row.toReading()?.let { readings[it.timeMillis] = it.mgdl }
            if (row.source == ExportRow.SOURCE_CARELINK && row.kind == ExportRow.KIND_BOLUS) row.insulinU?.takeIf { it > 0 }?.let { doses[row.timeMillis] = it }
        } }
        val offsets = IntArray(rows.size) { Int.MIN_VALUE }; val told = ArrayList<Placed>()
        fun dayOf(local: Long) = Instant.ofEpochMilli(local).atOffset(ZoneOffset.UTC).toLocalDate()
        filed.groupBy { it.row.source to dayOf(it.local) }.toSortedMap(compareBy({ it.first }, { it.second })).forEach { (key, all) ->
            val (source, day) = key; val dexcom = source == ExportRow.SOURCE_DEXCOM_CLARITY
            val was = all.map { it.readIn }.toSet()
            val matched by lazy(LazyThreadSafetyMode.NONE) { if (dexcom) along(all.mapNotNull { f -> f.row.toReading()?.let { f.local to it.mgdl.toDouble() } }.distinct().sortedBy { it.first }, readings.mapValuesTo(java.util.TreeMap()) { it.value.toDouble() })
                else match(all.filter { it.row.kind == ExportRow.KIND_BOLUS && (it.row.insulinU ?: 0.0) > 0 }.map { it.local to it.row.insulinU!! }.distinct(), doses, 2_000L, 0.011, 3, 0.6).let { one -> { _: Long -> one } } }
            var how: How? = null; var unsure = 0; val moved = HashMap<Int, Int>()
            all.forEach { f ->
                val recorded = if (dexcom) phone.offsetOf(f.local) else null
                val to = recorded ?: matched(f.local)
                if (to == null) unsure++ else { offsets[f.index] = to; if (how == null || how == How.RECORDED && recorded == null) how = if (recorded != null) How.RECORDED else How.MATCHED
                    moved.merge(f.readIn - to, 1, Int::plus) }
            }
            val by = moved.filterKeys { it != 0 }.maxByOrNull { it.value }?.key ?: 0
            if (by == 0 && unsure > 0) how = How.UNCONFIRMED
            // Days on which everything was right, and days nobody can say anything about that came once, are not worth a word.
            if (by != 0 || how == How.UNCONFIRMED && was.size > 1) told += Placed(source, day, how!!, by, by != 0 && unsure > 0)
        }
        val placed = rows.mapIndexed { i, row -> if (offsets[i] == Int.MIN_VALUE) row else { val now = readIn(row)!!; if (now == offsets[i]) row else row.copy(timeMillis = row.timeMillis + (now - offsets[i]) * MINUTE) } }
        // Two copies of one line of a file are one row. Two lines never are, though one may have come to lie on the other on the day of a journey.
        val local = arrayOfNulls<Long>(rows.size); filed.forEach { local[it.index] = it.local }
        val seen = HashSet<String>()
        return Result(placed.filterIndexed { i, row -> local[i]?.let { seen.add("${row.source}|$it|${row.identity()}") } ?: true }.sortedBy { it.timeMillis }, told)
    }

    private const val NEAR = 150_000L
    private const val SAME = 2.0

    /**
     * The offset of each local time of one day of [file], in order. Mostly it is one for the whole day. On the day of a journey it changes: the offsets
     * that fit some three hours of it are the ones to choose from, and each reading takes the one its neighbours fit best, a tie going with the reading before.
     */
    private fun along(file: List<Pair<Long, Double>>, live: java.util.TreeMap<Long, Double>): (Long) -> Int? {
        fun fits(line: Pair<Long, Double>, offset: Int): Boolean? = live.subMap(line.first - offset * MINUTE - NEAR, true, line.first - offset * MINUTE + NEAR, true).values.takeIf { it.isNotEmpty() }?.any { abs(it - line.second) <= SAME }
        val whole = match(file, live, NEAR, SAME, 24, 0.8)
        if (whole != null && file.count { fits(it, whole) == false } <= 2) return { whole }
        val parts = file.groupBy { Math.floorDiv(it.first, 3 * 3_600_000L) }.values.mapNotNull { match(it, live, NEAR, SAME, 12, 0.8) }.distinct()
        val choice = (parts + listOfNotNull(whole)).distinct()
        if (choice.size < 2) return { choice.singleOrNull() }
        val found = arrayOfNulls<Int>(file.size)
        file.indices.forEach { i ->
            val near = file.subList(maxOf(0, i - 4), minOf(file.size, i + 5)); val hits = choice.associateWith { o -> near.count { fits(it, o) == true } }
            val most = hits.values.max(); val best = hits.filterValues { it == most }.keys; val before = if (i > 0) found[i - 1] else null
            found[i] = if (most * 2 <= near.size) null else best.singleOrNull() ?: before?.takeIf { it in best } ?: best.filter { fits(file[i], it) == true }.singleOrNull()
        }
        // Where nothing was collected live, between two readings of one offset it was that one.
        var last: Int? = null
        file.indices.forEach { i -> if (found[i] != null) last = found[i] else { val next = (i + 1 until file.size).firstOrNull { found[it] != null }; if (last != null && next != null && found[next] == last) found[i] = last } }
        val at = HashMap<Long, Int?>(); file.forEachIndexed { i, (local, _) -> at[local] = if (local in at && at[local] != found[i]) null else found[i] }
        return { at[it] }
    }

    /** The one offset at which the file's values lie on the live ones, or null when too few do or a second offset fits nearly as well. */
    private fun match(file: List<Pair<Long, Double>>, live: java.util.TreeMap<Long, Double>, near: Long, same: Double, least: Int, share: Double): Int? {
        if (file.size < least || live.isEmpty()) return null
        fun score(offset: Int): Pair<Int, Int> { var hit = 0; var seen = 0
            for ((local, value) in file) { val at = local - offset * MINUTE; val close = live.subMap(at - near, true, at + near, true); if (close.isNotEmpty()) { seen++; if (close.values.any { abs(it - value) <= same }) hit++ } }
            return hit to seen }
        val scores = (-12 * 60..14 * 60 step 15).map { it to score(it) }.filter { (_, s) -> s.first >= least && s.first >= s.second * share }.sortedByDescending { it.second.first }
        val best = scores.firstOrNull() ?: return null
        return best.first.takeIf { scores.size == 1 || scores[1].second.first <= best.second.first * 0.7 }
    }
}
