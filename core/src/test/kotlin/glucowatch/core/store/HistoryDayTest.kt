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
        for (some in listOf(all, listOf(bare), listOf(full), emptyList())) assertEquals(some, rows(bytes(some)))
    }

    @Test fun aCopyOfAnotherTextGivesNoRow() {
        val file = ByteArrayOutputStream().also { HistoryDay.write(listOf(bare, full), it, "text 1") }.toByteArray(); val seen = ArrayList<ExportRow>()
        assertFalse(HistoryDay.read(file.inputStream(), of = "text 2") { seen.add(it) }); assertEquals(emptyList(), seen)
        assertTrue(HistoryDay.read(file.inputStream(), of = "text 1") { seen.add(it) }); assertEquals(listOf(bare, full), seen)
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

    @Test fun noChangedByteIsReadAsAnotherDay() {
        val day = List(1_100) { if (it % 50 == 0) full.copy(timeMillis = full.timeMillis + it, detail = "d$it") else bare.copy(timeMillis = bare.timeMillis + it, glucoseMgdl = 90 + it % 60) }
        val good = bytes(day); val random = kotlin.random.Random(1)
        // Every byte of the head and 3,000 others: the day is refused, or it is the day that was written. What is given before that is its beginning.
        for (at in (0 until minOf(good.size, 3_000)) + List(3_000) { random.nextInt(good.size) }) {
            val bad = good.copyOf().also { it[at] = (it[at].toInt() xor (1 shl random.nextInt(8))).toByte() }; val seen = ArrayList<ExportRow>()
            val whole = try { HistoryDay.read(bad.inputStream()) { seen.add(it) }; true } catch (e: IOException) { false }
            assertEquals(if (whole) day else day.take(seen.size), seen, "byte $at")
        }
        for (size in good.indices step 7) assertFailsWith<IOException>("cut at $size") { rows(good.copyOf(size)) }
    }

    @Test fun aCutBetweenTwoBlocksIsNoticed() {
        // Such a file looks whole to Avro, checksums and all: the number of rows tells.
        val good = bytes(List(25_000) { full.copy(timeMillis = full.timeMillis + it, detail = "d$it") }); val sync = good.copyOfRange(good.size - 16, good.size)
        val ends = (0..good.size - 16).filter { at -> sync.indices.all { good[at + it] == sync[it] } }.map { it + 16 }
        // The first is the head's own, the last the end of the file.
        assertTrue(ends.size > 3, "${ends.size}"); assertEquals(good.size, ends.last())
        ends.dropLast(1).forEach { end -> assertFailsWith<IOException>("cut at $end") { rows(good.copyOf(end)) } }
    }

    @Test fun onlyAWholeTextIsTakenOver() {
        val text = ExportLog.encode(listOf(bare, full))
        assertEquals(listOf(bare, full) to true, ExportLog.decodeStored(text)); assertEquals(emptyList<ExportRow>() to true, ExportLog.decodeStored("[]"))
        assertEquals(listOf(bare.copy(carbsG = 3.0)) to true, ExportLog.decodeStored("""[{"timeMillis":1700000000000,"source":"dexcom_share","kind":"sensor_glucose","carbsG":3}]"""))
        // Cut, not a list, a row without a kind, a field this version does not know: what can be read is given, and it is not whole.
        val x = ExportRow(1, "x", "y")
        for ((bad, rows) in listOf(text.dropLast(5) to listOf(bare), "" to emptyList(), "{}" to emptyList(), """[{"timeMillis":1,"source":"x"},{"timeMillis":1,"source":"x","kind":"y"}]""" to listOf(x),
            """[{"timeMillis":1,"source":"x","kind":"y","later":1}]""" to listOf(x),
            // One name twice, and a number that would be rounded.
            """[{"timeMillis":1,"source":"x","kind":"y","glucoseMgdl":99,"glucoseMgdl":110}]""" to listOf(x.copy(glucoseMgdl = 110)),
            """[{"timeMillis":1,"source":"x","kind":"y","carbsG":3.00000000000000001}]""" to listOf(x.copy(carbsG = 3.0)))) assertEquals(rows to false, ExportLog.decodeStored(bad), bad)
    }
}
