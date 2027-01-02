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
        for (rows in listOf(filed + live("14:10:20", 2.8), listOf(live("14:10:20", 2.8)) + filed)) near(2.8, units(rows))
        val one = ExportLog.doses(filed + live("14:10:20", 2.8)).single { (it.insulinU ?: 0.0) > 0 }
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

    private fun twice(rows: List<ExportRow>) = units(ExportLog.doses(ExportLog.doses(rows)))

    /** Both found by gluco-astra on 2027-01-02: each gave 1 U of 2. */
    @Test fun aSecondPassTakesNoRealDose() {
        for (later in listOf("14:11:00", "14:10:21")) { val rows = listOf(live("14:10:20", 1.0), live(later, 1.0)) + file("14:10:20;Normal;1,0;1,0;;7"); near(2.0, units(rows)); near(2.0, twice(rows)) }
        // The file goes on, so it must have both: the second has no twin in it and stays.
        val on = listOf(live("14:10:20", 1.0), live("14:11:00", 1.0)) + file("14:10:20;Normal;1,0;1,0;;7", "18:00:00;Normal;3,0;3,0;;8"); near(5.0, units(on)); near(5.0, twice(on))
        near(5.0, twice(file("14:10:20;Dual (normal part);2,0;2,0;;7", "14:10:20;Dual (square part);3,0;;1:00:00;7", "15:10:20;Dual (square part);;3,0;1:00:00;7") + live("14:10:20", 2.0, 3.0, 60.0)))
    }

    /** The third case of gluco-astra: a later file said nothing of the live dose, and yet it went (4 U of 5). */
    @Test fun aLaterFileTakesNoRealDose() {
        val before = file("14:10:20;Normal;1,0;1,0;;7") + live("14:11:05", 1.0); near(2.0, units(before))
        val after = before + file("18:00:00;Normal;3,0;3,0;;8"); near(5.0, units(after)); near(5.0, twice(after))
    }

    /** The fourth: a dual dose begun as another's slow part ends lost its own slow part (6 U of 7.5). */
    @Test fun aDoseBegunAsAnotherEndsIsItsOwn() {
        val dual = file("14:10:20;Dual (normal part);2,0;2,0;;7", "14:10:20;Dual (square part);3,0;;1:00:00;7", "15:10:20;Dual (square part);;3,0;1:00:00;7")
        val next = live("15:10:21", 1.0, 1.5, 30.0); near(5.0, units(dual)); near(2.5, units(listOf(next)))
        near(7.5, units(dual + next)); near(7.5, twice(dual + next)); near(7.5, twice(dual + live("14:10:20", 2.0, 3.0, 60.0) + next)); near(7.5, twice(dual + live("14:10:20", 2.0, 1.2, 60.0) + next))
    }

    /** The fifth: a report begins at midnight, and of a slow dose from before it the file has only the end (4 U of 5.5). */
    @Test fun anEndWithoutItsOrderTakesNoDose() {
        val order = HistoricalCsv.parse(head + "1,0;2026/12/04;23:10:20;Dual (square part);3,0;;1:00:00;7\n", ExportRow.SOURCE_CARELINK, berlin)
        val end = file("00:10:20;Dual (square part);;3,0;1:00:00;7"); val next = live("00:10:21", 1.0, 1.5, 30.0)
        for (rows in listOf(end + next, order + end + next)) { near(5.5, units(rows)); near(5.5, twice(rows)) }
        // The same of a normal dose whose order is a row of its own.
        val late = file("00:00:03;Normal;;1,0;;8"); near(2.0, units(late + live("00:00:03", 1.0)))
    }

    /** Whatever comes together, no more than the live doses can be taken away, and only where a file has the same amount at the same moment. */
    @Test fun noMixOfImportsLosesADose() {
        val chance = java.util.Random(1)
        repeat(400) {
            val doses = List(1 + chance.nextInt(6)) { Triple(chance.nextInt(40) * 7, (1 + chance.nextInt(3)) * 0.5, chance.nextInt(3)) }.distinctBy { it.first }
            val at0 = at("14:00:00")
            fun clock(s: Int) = "14:%02d:%02d".format(s / 60, s % 60)
            val rows = doses.withIndex().flatMap { (i, d) -> val (s, u, where) = d; (if (where != 1) listOf(live(clock(s), u)) else emptyList()) + (if (where != 0) file("${clock(s)};Normal;$u;$u;;${i + 1}") else emptyList()) }.shuffled(chance)
            near(doses.sumOf { it.second }, units(rows)); near(doses.sumOf { it.second }, twice(rows)); assertTrue(rows.all { it.timeMillis >= at0 })
        }
    }

    @Test fun anAutomaticDoseIsNotAManualOne() {
        val auto = live("14:11:00", 1.0).copy(automatic = true, activationType = "AUTOCORRECTION")
        for (clock in listOf("14:11:00", "14:10:20")) { val manual = file("$clock;Normal;1,0;1,0;;7").map { it.copy(automatic = false, activationType = "MANUAL") }; near(2.0, units(manual + auto)); near(2.0, twice(manual + auto)) }
        val told = HistoricalCsv.parse(head.trim() + ";Bolus Source\n1,0;2026/12/05;14:11:00;Normal;1,0;1,0;;7;BOLUS_WIZARD\n", ExportRow.SOURCE_CARELINK, berlin)
        near(2.0, units(told + auto)); near(1.0, units(told + live("14:11:00", 1.0)))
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
        assertEquals(rows, ExportLog.withoutCachedTwins(rows)); assertEquals(rows.size, rows.distinctRows().size); assertTrue(ExportLog.decode(ExportLog.encode(rows)).size == rows.size)
    }
}
