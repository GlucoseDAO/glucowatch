package glucowatch.core

import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What is told twice is counted once (Livia's first report of 0.1.54, 2027-01-02). All amounts and times are invented. */
class OneClockTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val head = "Index;Date;Time;Bolus Type;Bolus Volume Selected (U);Bolus Volume Delivered (U);Bolus Duration (h:mm:ss);Bolus Number\n"
    private fun file(vararg lines: String) = HistoricalCsv.parse(head + lines.mapIndexed { i, l -> "${i + 1},0;2026/12/05;$l" }.joinToString("\n") + "\n", ExportRow.SOURCE_CARELINK, berlin)
    private fun at(clock: String) = java.time.LocalDateTime.parse("2026-12-05T$clock").atZone(berlin).toInstant().toEpochMilli()
    private fun live(clock: String, fast: Double, slow: Double? = null, minutes: Double? = null) = ExportRow(at(clock), ExportRow.SOURCE_CARELINK, ExportRow.KIND_BOLUS,
        insulinU = fast + (slow ?: 0.0), insulinKind = "BOLUS", automatic = false, activationType = "MANUAL", bolusType = if (slow == null) "FAST" else "DUAL", programmedFastU = fast,
        deliveredFastU = fast, programmedExtendedU = slow, deliveredExtendedU = slow, durationMin = minutes)
    private fun units(rows: List<ExportRow>) = BolusLedger.records(rows).sumOf { it.insulinU ?: 0.0 }
    private fun near(a: Double, b: Double) = assertEquals(a, b, 0.0001)

    @Test fun aDoseReadLiveAndFromAFileIsOneDose() {
        val filed = file("14:10:20;Normal;2,8;2,8;;7")
        for (clock in listOf("14:10:20", "14:10:00", "14:11:05")) for (rows in listOf(filed + live(clock, 2.8), listOf(live(clock, 2.8)) + filed)) near(2.8, units(rows))
        val one = ExportLog.withoutCachedTwins(filed + live("14:10:20", 2.8)).single { (it.insulinU ?: 0.0) > 0 }
        assertEquals("7", one.bolusId); assertEquals(false, one.automatic)
        // Importing the file once more changes nothing.
        near(2.8, units((filed + filed + live("14:10:20", 2.8)).distinctRows()))
    }

    @Test fun twoRealDosesStayTwo() {
        near(2.0, units(listOf(live("14:10:20", 1.0), live("14:11:00", 1.0)) + file("14:10:20;Normal;1,0;1,0;;7", "14:11:00;Normal;1,0;1,0;;8")))
        // The file has the first only, as when it was downloaded between them.
        near(2.0, units(listOf(live("14:10:20", 1.0), live("14:11:00", 1.0)) + file("14:10:20;Normal;1,0;1,0;;7")))
        near(3.8, units(listOf(live("14:10:20", 1.0)) + file("14:10:20;Normal;2,8;2,8;;7")))
        near(2.0, units(listOf(live("14:10:20", 1.0)) + file("14:20:20;Normal;1,0;1,0;;7")))
    }

    @Test fun aDualBolusIsPairedPartByPart() {
        // The order at 14:10, the slow part written when it ended.
        val filed = file("14:10:20;Dual (normal part);2,0;2,0;;7", "14:10:20;Dual (square part);3,0;;1:00:00;7", "15:10:20;Dual (square part);;3,0;1:00:00;7")
        near(5.0, units(filed)); near(5.0, units(filed + live("14:10:20", 2.0, 3.0, 60.0)))
        // Read live while the slow part ran.
        near(5.0, units(filed + live("14:10:20", 2.0, 1.2, 24.0)))
        // The file ends before the slow part does: that part is known from the live reading only.
        near(5.0, units(file("14:10:20;Dual (normal part);2,0;2,0;;7") + live("14:10:20", 2.0, 3.0, 60.0)))
    }

    @Test fun theStoredRowsStay() {
        val rows = file("14:10:20;Normal;2,8;2,8;;7") + live("14:10:20", 2.8)
        assertEquals(rows.size, rows.distinctRows().size); assertTrue(ExportLog.decode(ExportLog.encode(rows)).size == rows.size)
    }
}
