package glucowatch.core

import kotlin.math.abs

/**
 * Whether a downloaded file can be of the person whose history is on the phone (D63): files that are added without a question must not mix
 * two people. A file carries no proof of whose it is that the app could check, so its values are compared with the stored ones of its time.
 */
object FileOwner {
    /** [SAME]: enough values agree. [OTHER]: they contradict each other. [UNKNOWN]: too little to compare, or neither is clear. */
    enum class Match { SAME, OTHER, UNKNOWN }

    private const val NEAR_MS = 150_000L
    private const val READINGS = 24
    private const val BOLUSES = 3

    fun match(file: List<ExportRow>, stored: List<ExportRow>): Match {
        val answers = listOf(glucose(file, stored), boluses(file, stored))
        return when { Match.OTHER in answers -> Match.OTHER; Match.SAME in answers -> Match.SAME; else -> Match.UNKNOWN }
    }

    /** Only one sensor with itself: a pump's own sensor and a Dexcom on the same body differ by more than two people sometimes do. */
    private fun sensor(row: ExportRow) = row.kind == ExportRow.KIND_GLUCOSE && row.glucoseMgdl != null
    private fun pump(row: ExportRow) = row.source == ExportRow.SOURCE_CARELINK

    private fun glucose(file: List<ExportRow>, stored: List<ExportRow>): Match {
        var pairs = 0; var agree = 0
        for (side in listOf(true, false)) {
            val kept = stored.filter { sensor(it) && pump(it) == side }.sortedBy { it.timeMillis }; if (kept.isEmpty()) continue
            val times = LongArray(kept.size) { kept[it].timeMillis }
            for (row in file) if (sensor(row) && pump(row) == side) {
                val at = times.binarySearch(row.timeMillis).let { if (it >= 0) it else -it - 1 }
                val near = listOf(at - 1, at).filter { it in kept.indices }.minByOrNull { abs(times[it] - row.timeMillis) } ?: continue
                if (abs(times[near] - row.timeMillis) > NEAR_MS) continue
                pairs++; if (abs(kept[near].glucoseMgdl!! - row.glucoseMgdl!!) <= 10) agree++
            }
        }
        return when { pairs < READINGS -> Match.UNKNOWN; agree >= pairs * .8 -> Match.SAME; agree <= pairs * .5 -> Match.OTHER; else -> Match.UNKNOWN }
    }

    /** The pump's own boluses, in the time that both have. */
    private fun boluses(file: List<ExportRow>, stored: List<ExportRow>): Match {
        fun of(rows: List<ExportRow>) = rows.filter { it.kind == ExportRow.KIND_BOLUS && pump(it) && it.automatic != true && (it.insulinU ?: 0.0) > 0 }.sortedBy { it.timeMillis }
        var a = of(file); var b = of(stored); if (a.isEmpty() || b.isEmpty()) return Match.UNKNOWN
        val from = maxOf(a.first().timeMillis, b.first().timeMillis) - NEAR_MS; val until = minOf(a.last().timeMillis, b.last().timeMillis) + NEAR_MS
        a = a.filter { it.timeMillis in from..until }; b = b.filter { it.timeMillis in from..until }
        val least = minOf(a.size, b.size); if (least < BOLUSES) return Match.UNKNOWN
        val (few, many) = if (a.size <= b.size) a to b else b to a
        val same = few.count { one -> many.any { abs(it.timeMillis - one.timeMillis) <= NEAR_MS && abs(it.insulinU!! - one.insulinU!!) <= .051 } }
        return when { same >= least * .8 -> Match.SAME; same == 0 -> Match.OTHER; else -> Match.UNKNOWN }
    }
}
