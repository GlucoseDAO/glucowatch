package glucowatch.core

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Calendar projection of the existing archive index; no recordings or health rows are copied. */
object WorkoutCalendar {
    interface Entry { val id: String; val start: Long; val end: Long; val sport: String }
    fun sportLabel(value: String) = value.trim().ifEmpty { "Other" }
    fun sports(entries: List<Entry>): List<String> = entries.map { sportLabel(it.sport) }
        .distinctBy { it.lowercase(java.util.Locale.ROOT) }.sortedWith(String.CASE_INSENSITIVE_ORDER)

    fun <T : Entry> month(entries: List<T>, month: YearMonth, zone: ZoneId, sport: String? = null): Map<LocalDate, List<T>> {
        val result = sortedMapOf<LocalDate, MutableList<T>>()
        val first = month.atDay(1); val last = month.atEndOfMonth()
        entries.distinctBy { it.id }.filter { sport == null || sportLabel(it.sport).equals(sport.trim(), true) }
            .sortedBy { it.start }.forEach { entry ->
                if (entry.end < entry.start) return@forEach
                var date = maxOf(first, Instant.ofEpochMilli(entry.start).atZone(zone).toLocalDate())
                // A zero-duration summary is still an activity on its native start date.
                val end = minOf(last, Instant.ofEpochMilli(if (entry.end > entry.start) entry.end - 1 else entry.start).atZone(zone).toLocalDate())
                while (date <= end) { result.getOrPut(date) { mutableListOf() }.add(entry); date = date.plusDays(1) }
            }
        return result
    }
}
