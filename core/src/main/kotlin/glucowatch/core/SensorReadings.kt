package glucowatch.core

/**
 * The readings a report counts, each measurement once. A sensor's value comes from Dexcom's file, from Dexcom Share and from the phone's own notification,
 * some seconds apart: counted each time, a day had more than twice the 288 samples of one sensor, and its mean leaned to the hours seen twice (Livia, 2027-01-02).
 * The better source wins where it has a reading, and the others fill its gaps. Nothing stored changes, and the CSV keeps every row.
 */
object SensorReadings {
    /** Half of the five minutes between two values. */
    private const val NEAR = 150_000L
    private fun rank(source: String) = when (source) { ExportRow.SOURCE_DEXCOM_CLARITY -> 0; ExportRow.SOURCE_DEXCOM_SHARE -> 1; else -> 2 }

    fun once(rows: List<ExportRow>): List<GlucoseReading> {
        val kept = java.util.TreeMap<Long, GlucoseReading>()
        rows.groupBy { it.source }.entries.sortedWith(compareBy({ rank(it.key) }, { it.key })).forEach { (source, own) ->
            val better = java.util.TreeMap(kept); var last = Long.MIN_VALUE / 2
            own.mapNotNull(ExportRow::toReading).sortedBy { it.timeMillis }.forEach { r ->
                val near = better.subMap(r.timeMillis - NEAR, false, r.timeMillis + NEAR, false).isNotEmpty()
                // Dexcom posts its notification again with an alert. A source of its own pace, such as a reading each minute, stays as it is.
                val again = source == ExportRow.SOURCE_DEXCOM_NOTIFICATIONS && r.timeMillis - last < NEAR
                if (!near && !again && r.timeMillis !in kept) { kept[r.timeMillis] = r; last = r.timeMillis }
            }
        }
        return kept.values.toList()
    }
}
