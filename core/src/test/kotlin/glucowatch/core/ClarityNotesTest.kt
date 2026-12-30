package glucowatch.core

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.*

class ClarityNotesTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val head = "Index,Timestamp (YYYY-MM-DDThh:mm:ss),Event Type,Event Subtype,Glucose Value (mg/dL),Insulin Value (u),Carb Value (grams),Duration (hh:mm:ss)"
    private fun file(vararg lines: String) = HistoricalCsv.parse((listOf(head) + lines).joinToString("\n"), ExportRow.SOURCE_DEXCOM_CLARITY, zone)
    private val from = "1,2026-12-01T00:02:00,EGV,,120,,,"; private val until = "9,2026-12-03T23:57:00,EGV,,130,,,"
    private val food = "2,2026-12-02T12:00:00,Carbs,,,,30,"; private val ill = "3,2026-12-02T18:00:00,Health,Illness,,,,"; private val dose = "4,2026-12-03T08:00:00,Insulin,Fast-Acting,,4,,"

    @Test fun aLateNoteIsAddedOnceAndARepeatAddsNothing() {
        val first = file(from, food, until)
        assertEquals(1, ClarityNotes.compare(emptyList(), first).added.size)
        val late = ClarityNotes.compare(first, file(from, food, ill, dose, until))
        assertEquals(listOf("Health", "Insulin"), late.added.map { it.markerType }); assertTrue(late.gone.isEmpty())
        assertEquals("Dexcom notes: 2 new.", ClarityNotes.words(late))
        assertEquals("Dexcom notes: nothing new.", ClarityNotes.words(ClarityNotes.compare(file(from, food, ill, until), file(from, food, ill, until))))
    }

    @Test fun aNoteClarityNoLongerHasIsNamedOnlyInsideTheFilesTime() {
        val stored = file(from, food, ill, until)
        val change = ClarityNotes.compare(stored, file(from, food, until))
        assertEquals(listOf("Health"), change.gone.map { it.markerType })
        assertEquals("Dexcom notes: nothing new. 1 note stored earlier is not in the file Clarity gave now: kept, and marked in the CSV.", ClarityNotes.words(change))
        assertEquals("Dexcom notes: nothing new.", ClarityNotes.words(change, fromSite = false), "an old file shared by hand takes nothing back")
        assertTrue(ClarityNotes.compare(stored, file("1,2026-12-03T00:02:00,EGV,,120,,,", until)).gone.isEmpty(), "a file of other days says nothing of this one")
        val marked = ClarityNotes.marked(change.gone.single(), LocalDate.of(2026, 12, 30))
        assertTrue("not in the file Clarity gave on 2026-12-30" in marked.detail!! && "Illness" in marked.detail!!); assertEquals(change.gone.single().identity(), marked.identity())
    }

    /** Astra's review, 2026-12-30 (656763734): two notes of the same second, with a column for the text. */
    @Test fun notesOfTheSameSecondAreToldApartByTheirKindAndWords() {
        fun csv(vararg lines: String) = HistoricalCsv.parse(("$head,Notes\n1,2026-12-01T00:02:00,EGV,,120,,,,\n" + lines.joinToString("\n") + "\n9,2026-12-03T23:57:00,EGV,,130,,,,"), ExportRow.SOURCE_DEXCOM_CLARITY, zone)
        fun note(index: Int, kind: String, text: String) = "$index,2026-12-02T18:00:00,Health,$kind,,,,,$text"
        val both = csv(note(2, "Illness", "a cold"), note(3, "Stress", "exam"))
        assertEquals(listOf("Illness", "Stress"), both.filter(ClarityNotes::isNote).map { Regex("Subtype\":\"(\\w+)").find(it.detail!!)!!.groupValues[1] })
        assertEquals(2, ClarityNotes.compare(emptyList(), both).added.size)
        // Stored and read back, the same file numbered anew adds nothing.
        val stored = ExportLog.decode(ExportLog.encode(both))
        val again = csv(note(7, "Illness", "a cold"), note(8, "Stress", "exam"))
        assertEquals("Dexcom notes: nothing new.", ClarityNotes.words(ClarityNotes.compare(stored, again)))
        assertEquals(both.size, (again + stored).distinctBy { it.source + it.identity() }.size)
        // Illness became stress, and a text was edited: the new one is new, the old one is kept and said.
        val kind = ClarityNotes.compare(csv(note(2, "Illness", "")), csv(note(2, "Stress", "")))
        assertEquals(1 to 1, kind.added.size to kind.gone.size)
        val text = ClarityNotes.compare(stored, csv(note(2, "Illness", "a cold"), note(3, "Stress", "exam passed")))
        assertEquals(1 to 1, text.added.size to text.gone.size); assertTrue("exam passed" in text.added.single().detail!!)
        val written = ExportCsv.write(both + text.added, zone); assertTrue(listOf("a cold", "exam", "exam passed").all { it in written })
    }

    @Test fun readingsAreNoNotes() {
        assertTrue(file(from, "2,2026-12-02T01:00:00,EGV,,Low,,,", "3,2026-12-02T01:05:00,Calibration,,110,,,", until).none(ClarityNotes::isNote))
        assertFalse(ClarityNotes.isNote(ExportRow(0, "phone_log", ExportRow.KIND_MEAL, carbsG = 30.0, markerType = "Carbs")), "a meal logged here is not Dexcom's")
    }
}
