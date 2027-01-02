package glucowatch.core

import kotlin.math.abs

/**
 * One dose that CareLink told twice: live, and later in a downloaded file. Counted as two it doubled the bolus totals and what is estimated from them
 * (Livia's report, 2027-01-02). The file's row stays, with what only the live one knows; the stored rows and the CSV keep both.
 *
 * A part of a live dose is paired with one part of the file and no part twice, also when the rows come through here again ([ExportRow.paired]), so two
 * equal doses a minute apart are two in both and stay two (gluco-astra, 2027-01-02). In doubt two rows are two doses.
 */
internal object DoseTwins {
    /** Both carry the pump's own seconds. */
    private const val SAME_MOMENT = 2_000L
    /** Where a time was cut to the minute. Only for a dose the file must have, because it goes on after it. */
    private const val NEAR = 60_000L
    private const val SAME = 0.011

    private fun dose(r: ExportRow) = r.source == ExportRow.SOURCE_CARELINK && r.kind == ExportRow.KIND_BOLUS
    /** A downloaded file's row keeps the file's own columns. */
    private fun filed(r: ExportRow) = r.bolusId != null || r.detail?.let { "\"Bolus Volume" in it } == true
    /** Whether the pump gave it by itself, where the row says so: a file does in its "Bolus Source". */
    private fun own(r: ExportRow): Boolean? = r.automatic ?: r.detail?.let { SOURCE.find(it) }?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.contains("AUTO", true)
    private val SOURCE = Regex("\"Bolus Source\":\"([^\"]*)\"")
    private fun slow(r: ExportRow) = r.deliveredExtendedU ?: 0.0
    private fun fast(r: ExportRow) = r.deliveredFastU ?: ((r.insulinU ?: 0.0) - slow(r)).coerceAtLeast(0.0)

    fun without(rows: List<ExportRow>): List<ExportRow> {
        val live = rows.filter { dose(it) && !filed(it) && (it.insulinU ?: 0.0) > 0 }.sortedBy { it.timeMillis }
        if (live.isEmpty()) return rows
        val file = rows.filter { dose(it) && filed(it) }
        val given = file.filter { (it.insulinU ?: 0.0) > 0 }
        if (given.isEmpty()) return rows
        // A file writes the order and the delivery as two rows of one number, and the live dose carries the time of the order.
        val orders = file.filter { it.insulinU == null && it.bolusId != null }.groupBy { it.bolusId }
        class Part(val row: ExportRow, val slow: Boolean, val units: Double) {
            val times = listOf(row.timeMillis) + orders[row.bolusId].orEmpty().filter { BolusLedger.extended(it) == BolusLedger.extended(row) &&
                row.timeMillis - it.timeMillis in 0..43_200_000L }.map { it.timeMillis }
            fun away(time: Long) = times.minOf { abs(it - time) }
            var taken = row.paired
        }
        val parts = given.flatMap { r -> listOf(Part(r, false, fast(r)), Part(r, true, slow(r))).filter { it.units > 0 } }
        val at = java.util.TreeMap<Long, MutableList<Part>>()
        parts.forEach { part -> part.times.forEach { at.getOrPut(it) { ArrayList() }.add(part) } }
        val fileEnds by lazy(LazyThreadSafetyMode.NONE) { rows.maxOf { r -> if (r.source == ExportRow.SOURCE_CARELINK && r.detail?.contains("\"Date\":") == true) r.timeMillis else Long.MIN_VALUE } }
        val gone = java.util.IdentityHashMap<ExportRow, ExportRow?>(); val fuller = java.util.IdentityHashMap<ExportRow, ExportRow>()
        // The doses of the same moment first: none of them may lose its twin to a neighbour.
        for (within in listOf(SAME_MOMENT, NEAR)) for (r in live) {
            if (gone.containsKey(r)) continue
            val near = at.subMap(r.timeMillis - within, true, r.timeMillis + within, true).values.flatten()
            if (near.isEmpty() || within == NEAR && fileEnds <= r.timeMillis + NEAR) continue
            fun twin(isSlow: Boolean, units: Double): Part? = if (units <= 0) null else near.filter { !it.taken && it.slow == isSlow && (own(it.row) == null || own(r) == null || own(it.row) == own(r)) &&
                // A live slow part may have been read while it ran: less than the file's whole, never more.
                (abs(it.units - units) <= SAME || isSlow && units < it.units) }.minByOrNull { it.away(r.timeMillis) }
            val a = twin(false, fast(r)); val b = twin(true, slow(r))
            listOfNotNull(a, b).forEach { part -> part.taken = true
                fuller[part.row] = (fuller[part.row] ?: part.row).let { it.copy(paired = true, automatic = it.automatic ?: r.automatic, activationType = it.activationType ?: r.activationType,
                    durationMin = it.durationMin ?: r.durationMin.takeIf { part.slow }) } }
            val restFast = if (a == null) fast(r) else 0.0; val restSlow = if (b == null) slow(r) else 0.0
            if (a != null || b != null) gone[r] = if (restFast + restSlow <= 0) null else r.copy(insulinU = restFast + restSlow, deliveredFastU = restFast, deliveredExtendedU = restSlow.takeIf { it > 0 })
        }
        if (gone.isEmpty()) return rows
        return rows.mapNotNull { if (gone.containsKey(it)) gone[it] else fuller[it] ?: it }
    }
}
