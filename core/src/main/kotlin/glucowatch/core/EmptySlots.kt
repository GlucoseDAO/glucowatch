package glucowatch.core

/**
 * The sensor places without a value that live CareLink reads left behind ([ExportRow.isEmptySlot]): until 0.1.54 each read stored some 280 of them, at
 * times counted from its own moment, and on Livia's phone they were four of five stored rows (2027-01-02). Of one hour and one sensor state the first
 * stays, which still says that the pump had no sensor then, and why. No row with a value, a dose or anything else is touched, nor one of a file.
 */
object EmptySlots {
    private const val HOUR = 3_600_000L
    private fun spare(row: ExportRow) = row.isEmptySlot && row.source == ExportRow.SOURCE_CARELINK && row.markerType == "SG"

    /** [rows] themselves when none is too many. Doing it again, or after more rows came, keeps the same ones or earlier ones of the same hours. */
    fun thin(rows: List<ExportRow>): List<ExportRow> {
        val first = HashMap<Pair<Long, String?>, Long>(); var n = 0
        rows.forEach { if (spare(it)) { n++; first.merge(Math.floorDiv(it.timeMillis, HOUR) to it.sensorState, it.timeMillis, ::minOf) } }
        if (n == first.size) return rows
        val kept = HashSet<Pair<Long, String?>>()
        return rows.filter { row -> !spare(row) || (Math.floorDiv(row.timeMillis, HOUR) to row.sensorState).let { first[it] == row.timeMillis && kept.add(it) } }
    }
}
