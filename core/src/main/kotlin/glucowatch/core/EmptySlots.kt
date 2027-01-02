package glucowatch.core

/**
 * The sensor places without a value that live CareLink reads left behind ([ExportRow.isEmptySlot]): until 0.1.54 each read stored some 280 of them, at
 * times counted from its own moment, and on Livia's phone they were four of five stored rows (2027-01-02). Of one hour and one sensor state the first
 * stays, which still says that the pump had no sensor then, and why. Only a row that says nothing more may go: one with a value, a dose, or a field
 * that is not known to be only its place in the answer stays (gluco-astra, 2027-01-02), and so does every row of a file.
 */
object EmptySlots {
    private const val HOUR = 3_600_000L
    /** Where the place stood in the answer, and that the pump's clock had not changed. Whatever else CareLink may write is kept. */
    private val PLACE = Regex("""\{(?:"(?:(?:version|relativeOffset|index)":\s*"?-?\d{1,9}"?|timeChange":\s*"?false"?)(?:,\s*(?="))?)*\}""")
    private val FIELD = Regex("\"([A-Za-z][A-Za-z0-9_.]{0,39})\":")

    /** An empty place of a live read that says nothing but its time and the sensor's state. */
    fun isPlain(row: ExportRow): Boolean = row.isEmptySlot && row.source == ExportRow.SOURCE_CARELINK && row.markerType == "SG" && (row.detail?.let(PLACE::matches) ?: true) &&
        row == ExportRow(row.timeMillis, row.source, row.kind, sensorState = row.sensorState, value = row.value, valueUnit = row.valueUnit, markerType = row.markerType, detail = row.detail)

    /** The names of the fields, never their values, for which empty places of live reads were kept: for the log, should a pump write some not known here. */
    fun keptFor(rows: List<ExportRow>): Set<String> = rows.asSequence().filter { it.isEmptySlot && it.source == ExportRow.SOURCE_CARELINK && it.markerType == "SG" && !isPlain(it) }.take(300)
        .flatMap { FIELD.findAll(it.detail.orEmpty()).map { m -> m.groupValues[1] } }.filter { it !in setOf("version", "relativeOffset", "index") }.take(900).toSortedSet().take(6).toSet()

    /** [rows] themselves when none is too many. Doing it again, or after more rows came, keeps the same ones or earlier ones of the same hours. */
    fun thin(rows: List<ExportRow>): List<ExportRow> {
        val first = HashMap<Pair<Long, String?>, Long>(); var n = 0
        val plain = BooleanArray(rows.size) { isPlain(rows[it]) }
        rows.forEachIndexed { i, it -> if (plain[i]) { n++; first.merge(Math.floorDiv(it.timeMillis, HOUR) to it.sensorState, it.timeMillis, ::minOf) } }
        if (n == first.size) return rows
        val kept = HashSet<Pair<Long, String?>>()
        return rows.filterIndexed { i, row -> !plain[i] || (Math.floorDiv(row.timeMillis, HOUR) to row.sensorState).let { first[it] == row.timeMillis && kept.add(it) } }
    }
}
