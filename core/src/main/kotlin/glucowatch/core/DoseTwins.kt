package glucowatch.core

import kotlin.math.abs

/**
 * One dose that CareLink told twice: live, and later in a downloaded file. Counted as two it doubled the bolus totals and what is estimated from them
 * (Livia's report, 2027-01-02). The file's row stays, with what only the live one knows; the stored rows and the CSV keep both.
 *
 * A part of a live dose is paired with one part of the file and no part twice, so two equal doses a minute apart are two in both and stay two.
 */
internal object DoseTwins {
    /** The pump's own seconds are in both; some are cut to the minute. */
    private const val NEAR = 90_000L
    private const val SAME = 0.011

    private fun dose(r: ExportRow) = r.source == ExportRow.SOURCE_CARELINK && r.kind == ExportRow.KIND_BOLUS
    /** A downloaded file's row keeps the file's own columns. */
    private fun filed(r: ExportRow) = r.bolusId != null || r.detail?.let { "\"Bolus Volume" in it } == true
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
            var taken = false
        }
        val parts = given.flatMap { r -> listOf(Part(r, false, fast(r)), Part(r, true, slow(r))).filter { it.units > 0 } }
        val at = java.util.TreeMap<Long, MutableList<Part>>()
        parts.forEach { part -> part.times.forEach { at.getOrPut(it) { ArrayList() }.add(part) } }
        val gone = java.util.IdentityHashMap<ExportRow, ExportRow?>(); val fuller = java.util.IdentityHashMap<ExportRow, ExportRow>()
        for (r in live) {
            val near = at.subMap(r.timeMillis - NEAR, true, r.timeMillis + NEAR, true).values.flatten()
            fun twin(isSlow: Boolean, units: Double): Part? = if (units <= 0) null else near.filter { !it.taken && it.slow == isSlow &&
                // A live slow part may have been read while it ran: less than the file's whole, never more.
                (abs(it.units - units) <= SAME || isSlow && units < it.units) }.minByOrNull { it.away(r.timeMillis) }
            val a = twin(false, fast(r)); val b = twin(true, slow(r))
            listOfNotNull(a, b).forEach { part -> part.taken = true
                fuller[part.row] = (fuller[part.row] ?: part.row).let { it.copy(automatic = it.automatic ?: r.automatic, activationType = it.activationType ?: r.activationType,
                    durationMin = it.durationMin ?: r.durationMin.takeIf { part.slow }) } }
            val restFast = if (a == null) fast(r) else 0.0; val restSlow = if (b == null) slow(r) else 0.0
            if (a != null || b != null) gone[r] = if (restFast + restSlow <= 0) null else r.copy(insulinU = restFast + restSlow, deliveredFastU = restFast, deliveredExtendedU = restSlow.takeIf { it > 0 })
        }
        if (gone.isEmpty()) return rows
        return rows.mapNotNull { if (gone.containsKey(it)) gone[it] else fuller[it] ?: it }
    }
}
