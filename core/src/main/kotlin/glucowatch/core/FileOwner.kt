package glucowatch.core

import java.time.LocalDate
import kotlin.math.abs

/**
 * Whether a downloaded file can be of the person whose history is on the phone (D63): files that are added without a question must not mix
 * two people. A file carries no proof of whose it is that the app could check, so its values are compared with the stored ones of its time.
 */
object FileOwner {
    /** [SAME]: enough values agree. [OTHER]: they contradict each other. [NOTHING]: no value of both to compare. [UNCLEAR]: some, but too few or not telling. */
    enum class Match { SAME, OTHER, NOTHING, UNCLEAR }

    private const val NEAR_MS = 150_000L
    private const val READINGS = 24
    private const val VALUES = 5
    private const val BOLUSES = 3

    fun match(file: List<ExportRow>, stored: List<ExportRow>): Match {
        val answers = listOf(glucose(file, stored), boluses(file, stored))
        return listOf(Match.OTHER, Match.SAME, Match.UNCLEAR).firstOrNull { it in answers } ?: Match.NOTHING
    }

    /**
     * [file] against every day (UTC) that the history has too, which [stored] gives. One day that contradicts is enough, however well the others
     * agree; what is too little on each day may still tell over all of them.
     */
    fun match(file: List<ExportRow>, days: Set<LocalDate>, stored: (LocalDate) -> List<ExportRow>): Match {
        val shared = file.filter(::telling).groupBy(OriginalFile::day).filterKeys { it in days }.toSortedMap()
        val kept = ArrayList<ExportRow>()
        for ((day, rows) in shared) {
            val known = stored(day).filter(::telling)
            if (match(rows, known) == Match.OTHER) return Match.OTHER
            kept += known
        }
        return match(shared.values.flatten(), kept)
    }

    /** The rows a comparison reads. */
    fun telling(row: ExportRow) = row.kind == ExportRow.KIND_GLUCOSE || row.kind == ExportRow.KIND_BOLUS
    private fun pump(row: ExportRow) = row.source == ExportRow.SOURCE_CARELINK

    /** Each row of [file] with the nearest one of [stored] that no other row has taken. Both in order of time. */
    private fun pairs(file: List<ExportRow>, stored: List<ExportRow>, fits: (ExportRow, ExportRow) -> Boolean = { _, _ -> true }): List<Pair<ExportRow, ExportRow>> {
        val taken = BooleanArray(stored.size); var from = 0
        return file.mapNotNull { row ->
            while (from < stored.size && stored[from].timeMillis < row.timeMillis - NEAR_MS) from++
            var best = -1; var at = from
            while (at < stored.size && stored[at].timeMillis <= row.timeMillis + NEAR_MS) {
                if (!taken[at] && fits(row, stored[at]) && (best < 0 || abs(stored[at].timeMillis - row.timeMillis) < abs(stored[best].timeMillis - row.timeMillis))) best = at
                at++
            }
            if (best < 0) null else { taken[best] = true; row to stored[best] }
        }
    }

    /** Only one sensor with itself, whose values two downloads repeat: a pump's own sensor and a Dexcom on the same body can differ as much as two people. */
    private fun glucose(file: List<ExportRow>, stored: List<ExportRow>): Match {
        val pairs = listOf(true, false).flatMap { side ->
            fun of(rows: List<ExportRow>) = rows.filter { it.kind == ExportRow.KIND_GLUCOSE && it.glucoseMgdl != null && pump(it) == side }.sortedBy { it.timeMillis }
            pairs(of(file), of(stored))
        }
        fun off(pair: Pair<ExportRow, ExportRow>) = abs(pair.first.glucoseMgdl!! - pair.second.glucoseMgdl!!)
        val same = pairs.filter { off(it) <= 2 }
        return when {
            pairs.isEmpty() -> Match.NOTHING
            pairs.size < READINGS -> Match.UNCLEAR
            pairs.count { off(it) <= 10 } <= pairs.size * .5 -> Match.OTHER
            // Two flat lines at one height say little.
            same.size >= pairs.size * .8 && same.distinctBy { it.second.glucoseMgdl }.size >= VALUES -> Match.SAME
            else -> Match.UNCLEAR
        }
    }

    /** The boluses given by hand, in the time that both have. */
    private fun boluses(file: List<ExportRow>, stored: List<ExportRow>): Match {
        fun of(rows: List<ExportRow>) = rows.filter { it.kind == ExportRow.KIND_BOLUS && pump(it) && it.automatic != true && (it.insulinU ?: 0.0) > 0 }.sortedBy { it.timeMillis }
        var a = of(file); var b = of(stored); if (a.isEmpty() || b.isEmpty()) return Match.NOTHING
        val from = maxOf(a.first().timeMillis, b.first().timeMillis) - NEAR_MS; val until = minOf(a.last().timeMillis, b.last().timeMillis) + NEAR_MS
        a = a.filter { it.timeMillis in from..until }; b = b.filter { it.timeMillis in from..until }
        if (a.isEmpty() && b.isEmpty()) return Match.NOTHING
        val least = minOf(a.size, b.size); if (least < BOLUSES) return Match.UNCLEAR
        val same = pairs(a, b) { one, other -> abs(one.insulinU!! - other.insulinU!!) <= .051 }.size
        return when { same >= least * .8 -> Match.SAME; same == 0 -> Match.OTHER; else -> Match.UNCLEAR }
    }
}
