package glucowatch.core

import java.time.Instant
import java.time.ZoneId

/**
 * A long time of steps asked for in pieces. Health Connect refused a whole month of quarter hours on a real phone while Home's few hours were answered
 * (Livia's log, 2027-01-02), and one refusal cost the report all its steps. On an emulator 52 days failed because the answer was too large for Android to
 * hand over (TransactionTooLargeException, 559 KB), which may be the reason there too, and over 5,000 quarter hours it refuses the question itself.
 * A week that is refused is asked for day by day, and only the days refused again are left to what the phone kept.
 */
object StepPieces {
    const val WEEK = 7

    /** [refused]: the calendar days nothing was answered for, each from its start to its end, 23 to 25 hours. */
    class Read(val bins: List<StepBin>, val refused: List<LongRange>)

    /** The calendar days from [from] until [until] in [zone], the first and the last cut to those times. */
    fun days(from: Long, until: Long, zone: ZoneId): List<LongRange> = if (until <= from) emptyList() else
        generateSequence(Instant.ofEpochMilli(from).atZone(zone).toLocalDate()) { it.plusDays(1) }
            .map { maxOf(from, it.atStartOfDay(zone).toInstant().toEpochMilli()) until minOf(until, it.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()) }
            .takeWhile { it.first < until }.filter { !it.isEmpty() }.toList()

    /** [ask] gives the bins from a time until another, or null when it was refused. Every day is asked for, whatever came of the others: 90 days are at most 103 questions. */
    inline fun read(from: Long, until: Long, zone: ZoneId, ask: (Long, Long) -> List<StepBin>?): Read {
        val bins = ArrayList<StepBin>(); val refused = ArrayList<LongRange>()
        for (week in days(from, until, zone).chunked(WEEK)) {
            val whole = ask(week.first().first, week.last().last + 1)
            if (whole != null) bins += whole
            else for (day in week) { val one = if (week.size == 1) null else ask(day.first, day.last + 1); if (one != null) bins += one else refused += day }
        }
        return Read(bins.distinctBy { it.startMillis }, refused)
    }

    /** What the finished report says of the days Health Connect did not answer for; empty when it answered. [kept]: steps an import had stored fill some of them. */
    fun words(refused: List<LongRange>, kept: Boolean): String {
        val days = refused.size; if (days == 0) return ""
        return "Steps: Health Connect did not answer for $days ${if (days == 1) "day" else "days"}. " + if (kept) "Steps stored earlier were used where there are any." else "${if (days == 1) "That day has" else "Those days have"} no steps in the CSV."
    }
}
