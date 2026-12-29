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

    /** The mark in a calendar cell: complete, nothing stored, or which source is short. */
    fun mark(day: DayCoverage, content: ExportContent): String = when {
        day.empty(content) -> "–"
        day.missing(content).isEmpty() -> "✓"
        else -> day.missing(content).joinToString(" ") { if (it == ExportPortal.CARELINK) "P" else "S" }
    }

    fun share(source: SourceDay) = if (source.empty) "nothing stored" else "${source.percent}% of the day" + if (source.complete) ", complete" else ", not complete"

    fun gap(gap: CoverageGap, zone: ZoneId): String {
        val clock = DateTimeFormatter.ofPattern("HH:mm")
        fun at(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone)
        val end = at(gap.until)
        return "${at(gap.from).format(clock)} to ${if (end.toLocalTime() == java.time.LocalTime.MIDNIGHT) "24:00" else end.format(clock)}"
    }

    /** What a finished report rests on: how many days are complete by source, and the sensor gaps that are left. */
    fun made(days: List<DayCoverage>, content: ExportContent, zone: ZoneId, locale: Locale = Locale.getDefault()): String {
        val lines = mutableListOf<String>()
        for (portal in DayCoverage.asked(content)) {
            val name = if (portal == ExportPortal.CARELINK) "Pump" else "Sensor"
            val short = days.filter { !it.of(portal).complete }
            lines += when {
                days.all { it.of(portal).empty } -> "$name: nothing is stored for these days."
                short.isEmpty() -> "$name: ${if (days.size == 1) "the day is" else "all ${days.size} days are"} complete."
                else -> "$name: ${days.size - short.size} of ${days.size} days complete. Not complete: " +
                    short.take(NAMED).joinToString { "${day(it.day, locale)} (${it.of(portal).percent}%)" } + more(short.size)
            }
        }
        if (content.sensor) {
            val gaps = days.filter { !it.sensor.empty }.flatMap { d -> d.sensor.gaps.map { d.day to it } }
            if (gaps.isNotEmpty()) lines += "Sensor gaps over 30 minutes: " + gaps.take(NAMED).joinToString { (day, gap) -> "${day(day, locale)}, ${gap(gap, zone)}" } + more(gaps.size)
        }
        return lines.joinToString("\n")
    }
    private fun more(count: Int) = if (count > NAMED) " and ${count - NAMED} more." else "."
    private const val NAMED = 4
}
