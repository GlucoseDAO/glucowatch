package glucowatch.core

/**
 * The saved history under the home chart (Livia, 2026-12-29: "would it be shown in graphic?"). What was downloaded fills the holes the
 * live source left. It only ever adds: what the live source said stays as it is, and the forecast, the alarms and the watch are not given it.
 */
data class ChartHistory(val readings: List<GlucoseReading> = emptyList(), val treatments: List<Treatment> = emptyList()) {

    /** The live readings with a stored one wherever none is near. */
    fun fill(live: List<GlucoseReading>): List<GlucoseReading> {
        if (readings.isEmpty()) return live
        val times = LongArray(live.size) { live[it].timeMillis }.also { it.sort() }
        val added = readings.filter { !near(times, it.timeMillis, READING_NEAR_MS) }
        return if (added.isEmpty()) live else (live + added).sortedBy { it.timeMillis }
    }

    /**
     * The live treatments with the stored ones they lack. A dose or a meal the source already told of is the same one when it is of the
     * same amount within [SAME_EVENT_MS]: a pump's own report and its later file differ by some seconds.
     */
    fun fillTreatments(live: List<Treatment>): List<Treatment> {
        if (treatments.isEmpty()) return live
        val told = live.sortedBy { it.timeMillis }; val used = BooleanArray(told.size); var first = 0
        val added = treatments.filter { t ->
            while (first < told.size && told[first].timeMillis < t.timeMillis - SAME_EVENT_MS) first++
            var i = first
            while (i < told.size && told[i].timeMillis <= t.timeMillis + SAME_EVENT_MS) {
                val one = told[i]
                if (!used[i] && one.isBasal == t.isBasal && one.isExtended == t.isExtended && same(one.insulin, t.insulin) && same(one.carbs, t.carbs)) { used[i] = true; return@filter false }
                i++
            }
            true
        }
        return if (added.isEmpty()) live else (live + added).sortedBy { it.timeMillis }
    }

    companion object {
        /** Half of a sensor's five minutes, so a stored copy of a live reading, a few seconds off, is not drawn beside it. */
        const val READING_NEAR_MS = 150_000L
        const val SAME_EVENT_MS = 5 * 60_000L
        private fun same(a: Double, b: Double) = kotlin.math.abs(a - b) < 0.051
        private fun near(sorted: LongArray, at: Long, within: Long): Boolean {
            val i = sorted.binarySearch(at).let { if (it >= 0) return true else -it - 1 }
            return i < sorted.size && sorted[i] - at < within || i > 0 && at - sorted[i - 1] < within
        }

        /** From stored rows: one reading a moment, the sensor's own before the pump's copy of it, and the doses and meals. */
        fun of(rows: List<ExportRow>): ChartHistory {
            val own = rows.filter { it.source != ExportRow.SOURCE_CARELINK }.mapNotNull(ExportRow::toReading).sortedBy { it.timeMillis }
            val pump = rows.filter { it.source == ExportRow.SOURCE_CARELINK }.mapNotNull(ExportRow::toReading)
            val readings = mutableListOf<GlucoseReading>()
            // The same reading from two services is a few seconds apart.
            for (r in own) if (readings.isEmpty() || r.timeMillis - readings.last().timeMillis >= READING_NEAR_MS) readings += r
            val told = ExportLog.withoutCachedTwins(rows).filter { it.kind == ExportRow.KIND_BOLUS || it.kind == ExportRow.KIND_MEAL }.sortedBy { it.timeMillis }.flatMap { row ->
                val extended = row.deliveredExtendedU ?: 0.0
                when {
                    row.kind == ExportRow.KIND_MEAL -> listOfNotNull(row.carbsG?.takeIf { it > 0 }?.let { Treatment(row.timeMillis, carbs = it) })
                    extended > 0 -> ExtendedBolus.parts(row.timeMillis, row.deliveredFastU, extended, row.programmedExtendedU, row.durationMin, null, null, null, row.automatic == true)
                    else -> listOfNotNull(row.insulinU?.takeIf { it > 0 }?.let { Treatment(row.timeMillis, insulin = it, automatic = row.automatic == true) })
                }.map { row.source to it }
            }
            // One dose told by two services is one.
            val single = mutableListOf<Pair<String, Treatment>>()
            for ((source, t) in told) {
                val twin = single.asReversed().asSequence().takeWhile { t.timeMillis - it.second.timeMillis <= SAME_EVENT_MS }
                    .any { (of, s) -> of != source && s.isExtended == t.isExtended && same(s.insulin, t.insulin) && same(s.carbs, t.carbs) }
                if (!twin) single += source to t
            }
            return ChartHistory(ChartHistory(pump.sortedBy { it.timeMillis }).fill(readings), single.map { it.second })
        }
    }
}
