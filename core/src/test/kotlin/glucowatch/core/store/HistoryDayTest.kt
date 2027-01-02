package glucowatch.core.store

import glucowatch.core.ExportLog
import glucowatch.core.ExportRow
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HistoryDayTest {
    private val full = ExportRow(1_700_000_000_123, "carelink", "bolus", 110, "Flat", "state", 1.25, "BOLUS", true, "type", "DUAL", 0.1, 0.2, 0.3, 0.4, 12.5, 0.85, 120.0, 30.0, false, 2.1, 7.7, "mg/dL", "INSULIN", """{"a":"b, \"c\" Å"}""", 45.0, 9.5, "id-1")
    private val bare = ExportRow(1_700_000_000_000, "dexcom_share", "sensor_glucose")
    private fun bytes(rows: List<ExportRow>) = ByteArrayOutputStream().also { HistoryDay.write(rows, it) }.toByteArray()
    private fun rows(bytes: ByteArray) = ArrayList<ExportRow>().also { all -> HistoryDay.read(bytes.inputStream()) { all.add(it) } }

    @Test fun everyFieldComesBack() {
        // Every field is set, so a field of ExportRow that HistoryDay forgets fails here: meal alone is not stored.
        assertEquals(listOf("meal"), ExportRow::class.java.declaredFields.filter { f -> !java.lang.reflect.Modifier.isStatic(f.modifiers) && run { f.isAccessible = true; f.get(full) == null } }.map { it.name })
        // Times need not grow, and one day is longer than one record.
        val all = (0 until 1_700).map { i -> if (i % 7 == 0) full.copy(timeMillis = full.timeMillis - i * 1000L, detail = "d$i") else bare.copy(timeMillis = bare.timeMillis + i, glucoseMgdl = if (i < 900) null else i) }
        for (some in listOf(all, listOf(bare), listOf(full), emptyList())) { assertEquals(some, rows(bytes(some))); assertTrue(HistoryDay.holds(some, bytes(some).inputStream())) }
    }

    @Test fun anotherDayIsNotTheSame() {
        val day = listOf(bare, full)
        for (other in listOf(listOf(bare), day + bare, day.reversed(), listOf(bare, full.copy(iobU = 2.2)), emptyList())) assertFalse(HistoryDay.holds(day, bytes(other).inputStream()), "$other")
    }

    @Test fun aDamagedDayIsNeverAnEmptyOne() {
        val good = bytes(List(2_000) { full.copy(timeMillis = it.toLong(), detail = "d$it") })
        assertFailsWith<IOException> { rows(good.copyOf(good.size / 2)) }
        assertFailsWith<IOException> { rows(ByteArray(0)) }
        assertFailsWith<IOException> { rows(good.copyOf().also { b -> for (i in good.size / 2 until good.size / 2 + 40) b[i] = 0 }) }
    }

    @Test fun readingStopsWhenToldTo() {
        var seen = 0
        HistoryDay.read(bytes(List(1_200) { bare }).inputStream()) { ++seen < 3 }
        assertEquals(3, seen)
    }

    @Test fun rowsWithAFieldAreFoundWithoutTheRest() {
        val day = List(1_600) { if (it == 1_200) full else bare.copy(timeMillis = bare.timeMillis + it) }; val found = ArrayList<ExportRow>()
        HistoryDay.read(bytes(day).inputStream(), setOf("pumpIsfMgdlPerU")) { found.add(it) }
        assertEquals(day.subList(1_000, 1_500), found)
    }

    @Test fun onlyAWholeTextIsTakenOver() {
        val text = ExportLog.encode(listOf(bare, full))
        assertEquals(listOf(bare, full), ExportLog.decodeWhole(text)); assertEquals(emptyList(), ExportLog.decodeWhole("[]"))
        assertEquals(listOf(bare.copy(carbsG = 3.0)), ExportLog.decodeWhole("""[{"timeMillis":1700000000000,"source":"dexcom_share","kind":"sensor_glucose","carbsG":3}]"""))
        // Cut, not a list, a row without a kind, a field this version does not know.
        for (bad in listOf(text.dropLast(5), "", "{}", """[{"timeMillis":1,"source":"x"}]""", """[{"timeMillis":1,"source":"x","kind":"y","later":1}]""")) assertNull(ExportLog.decodeWhole(bad), bad)
    }
}
