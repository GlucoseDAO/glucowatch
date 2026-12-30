package glucowatch.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The report screen's words for days, gaps and what a report was made of. */
object DayWords {
    fun day(day: LocalDate, locale: Locale = Locale.getDefault()): String = day.format(DateTimeFormatter.ofPattern("d MMM", locale))
    fun range(dates: ExportDates, locale: Locale = Locale.getDefault()): String = when {
        dates.start == dates.end -> day(dates.start, locale)
        dates.start.month == dates.end.month && dates.start.year == dates.end.year -> "${dates.start.dayOfMonth}–${day(dates.end, locale)}"
        else -> "${day(dates.start, locale)} – ${day(dates.end, locale)}"
    }
    fun ranges(all: List<ExportDates>, locale: Locale = Locale.getDefault()) = all.sortedBy { it.start }.joinToString { range(it, locale) }

    /** A calendar day read aloud, for whom the colour says nothing. */
    fun spoken(day: DayCoverage, content: ExportContent): String = when (day.level(content)) {
        0 -> "nothing stored"; DayCoverage.FULL -> "complete"; else -> "${day.percent(content)}% there, " + day.missing(content).joinToString(" and ") { if (it == ExportPortal.CARELINK) "pump" else "sensor" } + " data missing"
    }

    /** What an incomplete day lacks, in the calendar's letters: P for the pump, S for the sensor (Livia, 2026-12-30). */
    fun lacks(day: DayCoverage, content: ExportContent): String =
        day.missing(content).joinToString(" ") { if (it == ExportPortal.CARELINK) "P" else "S" }

    /**
     * What the button will do, said before it is tapped: the days that are here from before, and what is fetched now with its dates
     * (Livia, 2026-12-30: "Even if I am missing 10 days you should make it clear"). Too many stretches to read become a count.
     */
    fun plan(days: List<DayCoverage>, content: ExportContent, downloads: Map<ExportPortal, List<ExportDates>>, locale: Locale = Locale.getDefault()): String {
        val here = days.filter { it.missing(content).isEmpty() }.map { it.day }
        val stretches = DayCoverage.stretches(here)
        val whole = if (days.isEmpty()) null else ExportDates(days.minOf { it.day }, days.maxOf { it.day })
        val all = if (days.size == 1) "the day" else "all ${days.size} days"
        fun dates(ranges: List<ExportDates>) = if (ranges.singleOrNull() == whole) "for $all" else ranges(ranges, locale)
        val fetched = listOfNotNull(
            downloads[ExportPortal.CLARITY]?.takeIf { it.isNotEmpty() }?.let { "Dexcom readings and notes ${dates(it)}" },
            downloads[ExportPortal.CARELINK]?.takeIf { it.isNotEmpty() }?.let { "pump data ${dates(it)}" })
        return listOf(
            when {
                here.isEmpty() -> "No day is complete on this phone yet."
                here.size == days.size -> "Already on this phone: $all."
                stretches.size > MOST_STRETCHES -> "Already on this phone: ${here.size} of ${days.size} days."
                else -> "Already on this phone: ${ranges(stretches, locale)}."
            },
            if (fetched.isEmpty()) "Nothing is downloaded." else "Downloaded now: ${fetched.joinToString("; ")}.",
        ).joinToString("\n")
    }
    private const val MOST_STRETCHES = 6

    fun share(source: SourceDay) = if (source.empty) "nothing stored" else "${source.percent}% of the day" + if (source.complete) ", complete" else ", not complete"

    fun gap(gap: CoverageGap, zone: ZoneId): String {
        val clock = DateTimeFormatter.ofPattern("HH:mm")
        fun at(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone)
        val end = at(gap.until)
        return "${at(gap.from).format(clock)} to ${if (end.toLocalTime() == java.time.LocalTime.MIDNIGHT) "24:00" else end.format(clock)}"
    }

    /** What a finished report rests on: how many days are complete by source. Which ones they are not is in the calendar (D57). */
    fun made(days: List<DayCoverage>, content: ExportContent): String {
        val lines = mutableListOf<String>()
        for (portal in DayCoverage.asked(content)) {
            val name = if (portal == ExportPortal.CARELINK) "Pump" else "Sensor"
            val short = days.filter { !it.of(portal).complete }
            lines += when {
                days.all { it.of(portal).empty } -> "$name: nothing is stored for these days."
                short.isEmpty() -> "$name: ${if (days.size == 1) "the day is" else "all ${days.size} days are"} complete."
                days.size == 1 -> "$name: ${days.single().of(portal).percent}% of the day is there."
                else -> "$name: ${days.size - short.size} of ${days.size} days are complete."
            }
        }
        return lines.joinToString("\n")
    }
}
