package glucowatch.core

/**
 * A long time of steps asked for in pieces. Health Connect refused a whole month of quarter hours on a real phone while Home's few hours were answered
 * (Livia's log, 2027-01-02), and one refusal cost the report all its steps. On an emulator 52 days failed because the answer was too large for Android to
 * hand over (TransactionTooLargeException, 559 KB), which is likely the reason there too, and over 5,000 quarter hours it refuses the question itself. A week that is refused is asked for day by day, and only the days that are
 * refused again are left to what the phone kept.
 */
object StepPieces {
    const val WEEK = 7 * 86_400_000L
    const val DAY = 86_400_000L
    /** So many refusals of single days in a row, and the rest is not asked for: the reason is not the length. */
    const val ENOUGH = 3

    class Read(val bins: List<StepBin>, /** The times nothing was answered for, in order. */ val refused: List<LongRange>)

    /** [ask] gives the bins from a time until another, or null when it was refused. */
    inline fun read(from: Long, until: Long, ask: (Long, Long) -> List<StepBin>?): Read {
        val bins = ArrayList<StepBin>(); val refused = ArrayList<LongRange>(); var at = from; var days = 0
        while (at < until) {
            val end = minOf(at + WEEK, until)
            val whole = if (days >= ENOUGH) null else ask(at, end)
            if (whole != null) { bins += whole; days = 0 }
            else while (at < end) {
                val to = minOf(at + DAY, end)
                val one = if (days >= ENOUGH) null else ask(at, to)
                if (one != null) { bins += one; days = 0 } else { days++; refused += at until to }
                at = to
            }
            at = end
        }
        return Read(bins.distinctBy { it.startMillis }, refused)
    }

    /** What the finished report says of the time Health Connect did not answer for; empty when it answered. [kept]: steps an import had stored fill some of it. */
    fun words(refused: List<LongRange>, kept: Boolean): String {
        if (refused.isEmpty()) return ""
        val days = refused.sumOf { (it.last + 1 - it.first + DAY - 1) / DAY }
        return "Steps: Health Connect did not answer for $days ${if (days == 1L) "day" else "days"}. " + if (kept) "Steps stored earlier were used where there are any." else "${if (days == 1L) "That day has" else "Those days have"} no steps in the CSV."
    }
}
