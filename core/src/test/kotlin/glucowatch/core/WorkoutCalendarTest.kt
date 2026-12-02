package glucowatch.core

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.*

class WorkoutCalendarTest {
    private data class Entry(override val id: String, override val start: Long, override val end: Long,
                             override val sport: String) : WorkoutCalendar.Entry
    private fun ms(t: String) = Instant.parse(t).toEpochMilli()
    private val utc = ZoneId.of("UTC")

    @Test fun duplicatesAreCountedOnceButDifferentRecordingsAreRetained() {
        val run = Entry("a", ms("2026-11-03T10:00:00Z"), ms("2026-11-03T11:00:00Z"), "Run")
        val ride = run.copy(id = "b", sport = "Ride")
        val other = run.copy(id = "c", sport = "")
        val entries = listOf(run, run, ride, other)
        val date = LocalDate.of(2026, 11, 3)
        assertEquals(3, WorkoutCalendar.month(entries, YearMonth.of(2026, 11), utc).getValue(date).size)
        assertEquals(listOf("a"), WorkoutCalendar.month(entries, YearMonth.of(2026, 11), utc, " run ").getValue(date).map { it.id })
        assertEquals(listOf("Other", "Ride", "Run"), WorkoutCalendar.sports(entries))
        assertEquals("c", WorkoutCalendar.month(entries, YearMonth.of(2026, 11), utc, "Other").getValue(date).single().id)
    }

    @Test fun midnightEndIsExclusiveAndSummaryOnlyActivityStillMarksItsDay() {
        val start = ms("2026-11-03T23:00:00Z")
        val midnight = ms("2026-11-04T00:00:00Z")
        val entries = listOf(Entry("a", start, midnight, "Run"), Entry("b", midnight, midnight, "Yoga"))
        val days = WorkoutCalendar.month(entries, YearMonth.of(2026, 11), utc)
        assertEquals(listOf("a"), days.getValue(LocalDate.of(2026, 11, 3)).map { it.id })
        assertEquals(listOf("b"), days.getValue(LocalDate.of(2026, 11, 4)).map { it.id })
        val crossing = WorkoutCalendar.month(listOf(entries.first().copy(end = midnight + 1)), YearMonth.of(2026, 11), utc)
        assertEquals(2, crossing.size)
    }

    @Test fun calendarUsesLocalDatesAcrossDstAndClipsToRequestedMonth() {
        val entry = Entry("a", ms("2026-03-08T04:30:00Z"), ms("2026-03-09T04:00:00Z"), "Hike")
        val days = WorkoutCalendar.month(listOf(entry), YearMonth.of(2026, 3), ZoneId.of("America/New_York"))
        assertEquals(setOf(LocalDate.of(2026, 3, 7), LocalDate.of(2026, 3, 8)), days.keys)
        val multiDay = entry.copy(start = ms("2026-02-28T23:00:00Z"), end = ms("2026-03-02T00:00:00Z"))
        assertEquals(setOf(LocalDate.of(2026, 3, 1)), WorkoutCalendar.month(listOf(multiDay), YearMonth.of(2026, 3), utc).keys)
        assertTrue(WorkoutCalendar.month(emptyList<Entry>(), YearMonth.of(2026, 3), utc).isEmpty())
    }

    @Test fun typeLabelsIgnoreCaseAndWhitespaceWithoutMutatingNativeSport() {
        val entries = listOf(Entry("a", 0, 1, "Run"), Entry("b", 0, 1, " run "), Entry("c", 0, 1, "Ride"))
        assertEquals(listOf("Ride", "Run"), WorkoutCalendar.sports(entries))
        assertEquals(" run ", entries[1].sport)
    }
}
