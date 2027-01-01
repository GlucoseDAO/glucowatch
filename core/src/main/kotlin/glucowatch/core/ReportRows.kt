package glucowatch.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * What a report keeps in memory of its days. A live CareLink read leaves its status rows and empty sensor places at every refresh, thousands a
 * day, and a month of them (287,000 rows on Livia's phone, 2027-01-02) did not fit into the 256 MB Android gives the app. The PDF only asks of them how many
 * there were and when the first and the last of a day came, so that is what stays. The CSV has every row: [ReportCsv] reads the days again.
 */
class ReportRows(private val zone: ZoneId) {
    private val held = ArrayList<ExportRow>()
    private val left = HashMap<String, Int>()
    /** All rows seen, and how many of each kind [rows] is without. */
    var seen = 0; private set
    val rows: List<ExportRow> get() = held
    val leftOut: Map<String, Int> get() = left

    private val kinds = HashMap<String, Int>()
    /** How many rows of each kind came, the most first: for the log, so that a full phone says what fills it. No value or time of a row is in it. */
    fun told(most: Int = 6): String = kinds.entries.sortedByDescending { it.value }.take(most).joinToString(", ") { "${it.key} ${it.value}" }

    private val times = ArrayList<LongArray>()
    /**
     * When the rows left out were written, of those that show contact with the pump: older versions kept "not suspended" of a
     * live read every few minutes, and without their times a watched stretch looks like a silence (astra's review, 2026-12-31). For [DayCoverage.pumpRecord].
     */
    val pumpTimes: LongArray get() = LongArray(times.sumOf { it.size }).also { all -> var at = 0; times.forEach { part -> part.copyInto(all, at); at += part.size } }

    /** One day's rows, each of them once. */
    fun add(day: List<ExportRow>) {
        seen += day.size
        day.forEach { kinds.merge("${it.source} ${it.kind}${if (it.isEmptySlot) " empty" else ""}", 1, Int::plus) }
        val first = HashMap<Triple<LocalDate, String, String>, ExportRow>(); val last = HashMap<Triple<LocalDate, String, String>, ExportRow>()
        fun key(row: ExportRow) = Triple(Instant.ofEpochMilli(row.timeMillis).atZone(zone).toLocalDate(), row.source, row.kind)
        day.forEach { row -> if (isStatus(row)) { val k = key(row)
            if (first[k].let { it == null || row.timeMillis < it.timeMillis }) first[k] = row
            if (last[k].let { it == null || row.timeMillis > it.timeMillis }) last[k] = row } }
        val contact = LongArray(day.size); var n = 0
        day.forEach { row ->
            if (!isStatus(row) || key(row).let { first[it] === row || last[it] === row }) held += row
            else { left[row.kind] = (left[row.kind] ?: 0) + 1; if (DayCoverage.isPump(row)) contact[n++] = row.timeMillis }
        }
        if (n > 0) times += contact.copyOf(n)
    }

    companion object {
        /** A row no calculation of a report reads: the pump's state at a refresh, not a dose, a reading, a setting or a line of a downloaded file. */
        fun isStatus(row: ExportRow) = !row.forAnalysis && row.pumpIsfMgdlPerU == null && row.pumpIcrGPerU == null &&
            row.detail.let { it == null || "\"Suspend\"" !in it && "\"Event Marker\"" !in it }
    }
}

/**
 * The CSV of a report, one day in memory at a time and byte for byte what [ExportCsv.writeFile] makes of all rows at once.
 * [context] and [estimates] are the few rows worked out for the whole report; [workouts] and [body] are what the phone holds beside the history.
 * A workout becomes up to four rows for each of its seconds: they are made for the day that is written, never for all workouts at once.
 */
class ReportCsv(private val zone: ZoneId, private val start: LocalDate, private val end: LocalDate, private val body: ReportBody,
                context: List<ExportRow>, private val workouts: List<Workout>, estimates: List<ExportRow>) {
    private val days = generateSequence(start) { it.plusDays(1) }.takeWhile { it <= end }.toList()
    // A night's values may begin on the evening before the first day: they are written with it, as before.
    private fun dayOf(time: Long) = Instant.ofEpochMilli(time).atZone(zone).toLocalDate().coerceIn(start, end)
    private val context = context.groupBy { dayOf(it.timeMillis) }
    private val from = start.atStartOfDay(zone).toInstant().toEpochMilli()
    private val until = end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    private val workoutDays = workouts.map { w -> w.samples.mapTo(mutableSetOf(dayOf(w.startMillis), dayOf(w.endMillis))) { dayOf(it.timeMillis) } }
    private fun workoutRows(day: LocalDate) = workouts.filterIndexed { i, _ -> day in workoutDays[i] }
        .flatMap { w -> w.exportRows(from, until).filter { dayOf(it.timeMillis) == day } }
    private val estimates = estimates.groupBy { dayOf(it.timeMillis) }
    private val measured = body.body.groupBy { dayOf(it.timeMillis) }
    private val meals = body.meals.groupBy { dayOf(it.timeMillis) }

    /** [read] gives one day's rows; [onDay] is told which day is written next, from 1, and of how many. */
    inline fun write(file: java.io.File, onDay: (Int, Int) -> Unit = { _, _ -> }, read: (LocalDate) -> List<ExportRow>) =
        file.outputStream().use { out ->
            val sheet = sheet(out)
            allDays().let { all -> all.forEachIndexed { i, day -> onDay(i + 1, all.size); sheet.add(rows(day, read(day))) } }
            sheet.finish()
        }

    @PublishedApi internal fun allDays() = days
    @PublishedApi internal fun sheet(out: java.io.OutputStream) = ExportCsv.Sheet(out, zone, body.heart)
    @PublishedApi internal fun rows(day: LocalDate, native: List<ExportRow>): List<ExportRow> {
        val union = (native + context[day].orEmpty() + workoutRows(day)).distinctRows() + estimates[day].orEmpty()
        return ReportBody(meals = meals[day].orEmpty(), body = measured[day].orEmpty()).mealRows(union.sortedWith(MergedHealthExport.ORDER))
    }
}
