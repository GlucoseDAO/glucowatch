package glucowatch.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class OriginalFileTest {
    private val hour = 3_600_000L
    private val day = LocalDate.of(2026, 3, 1).toEpochDay() * 24 * hour
    private fun row(at: Double, kind: String, insulin: Double? = null, icr: Double? = null, source: String = ExportRow.SOURCE_CARELINK) =
        ExportRow(timeMillis = day + (at * hour).toLong(), kind = kind, source = source, insulinU = insulin, pumpIcrGPerU = icr)
    private fun history(vararg rows: ExportRow): (LocalDate) -> Set<String> = { asked ->
        rows.filter { LocalDate.ofEpochDay(Math.floorDiv(it.timeMillis, 24 * hour)) == asked }.map(OriginalFile::key).toSet()
    }

    private fun missing(file: List<ExportRow>, stored: (LocalDate) -> Set<String>) = OriginalFile.missing(file, stored).size

    @Test fun everyRowMustBeThere() {
        val a = row(1.0, ExportRow.KIND_BOLUS, 2.0); val b = row(23.9, ExportRow.KIND_BOLUS, 3.0); val c = row(24.1, ExportRow.KIND_BOLUS, 4.0)
        assertEquals(0, missing(listOf(a, b, c), history(a, b, c)))
        assertEquals(0, missing(listOf(a, a), history(a)), "a row written twice is one row")
        assertEquals(1, missing(listOf(a, b, c), history(a, b)), "the next day is looked at too")
        assertEquals(3, missing(listOf(a, b, c), history()))
        assertEquals(0, missing(emptyList(), history()))
    }

    @Test fun anotherValueAnotherSettingOrAnotherSourceIsAnotherRow() {
        val a = row(1.0, ExportRow.KIND_BOLUS, 2.0, icr = 10.0)
        assertEquals(1, missing(listOf(a.copy(insulinU = 2.5)), history(a)))
        assertEquals(1, missing(listOf(a.copy(pumpIcrGPerU = 9.0)), history(a)))
        assertEquals(1, missing(listOf(a.copy(source = ExportRow.SOURCE_DEXCOM_CLARITY)), history(a)))
    }

    private val head = "Index,Date,Time,Alarm,Suspend,Basal Rate (U/h),BWZ Carb Ratio (g/U),Raw-Type"
    private fun file(vararg lines: String) = HistoricalCsv.parse((listOf(head) + lines).joinToString("\n"), ExportRow.SOURCE_CARELINK, java.time.ZoneOffset.UTC, HistoricalCsv.DateOrder.DAY_FIRST, every = true)

    @Test fun theSameRowsInTwoDownloadsAreTheSameThoughTheirNumbersDiffer() {
        val first = file("1,01/03/2026,10:00:00,LOW BATTERY,,,,AlarmPump", "2,01/03/2026,10:05:00,,,0.8,,BasalProfileStart", "3,01/03/2026,10:06:00,,,,10,BolusWizard")
        val second = file("41,01/03/2026,10:00:00,LOW BATTERY,,,,AlarmPump", "42,01/03/2026,10:05:00,,,0.8,,BasalProfileStart", "43,01/03/2026,10:06:00,,,,10,BolusWizard")
        assertEquals(0, missing(first, history(*second.toTypedArray())))
    }

    @Test fun twoAlarmsOfOneSecondAreTwo() {
        val lines = arrayOf("1,01/03/2026,10:00:00,LOW BATTERY,,,,AlarmPump", "2,01/03/2026,10:00:00,NO DELIVERY,,,,AlarmPump")
        val every = file(*lines); assertEquals(2, every.size)
        val kept = HistoricalCsv.parse((listOf(head) + lines).joinToString("\n"), ExportRow.SOURCE_CARELINK, java.time.ZoneOffset.UTC)
        assertEquals(2, kept.size, "the history keeps both")
        assertEquals(0, missing(every, history(*kept.toTypedArray())))
        assertEquals(1, missing(every, history(kept.first())), "a history from before 0.1.52 may hold one of them")
    }

    @Test fun oneAlarmInTwoDownloadsIsKeptOnce() {
        val rows = file("1,01/03/2026,10:00:00,LOW BATTERY,,,,AlarmPump") + file("71,01/03/2026,10:00:00,LOW BATTERY,,,,AlarmPump") + file("2,01/03/2026,10:00:00,LOW BATTERY,,,,")
        assertEquals(2, rows.distinctBy { it.source + it.identity() }.size, "the third has no event type, so it is another kind of row")
    }

    @Test fun whatTheHistoryWritesAndReadsBackIsTheSame() {
        val rows = file("1,01/03/2026,10:00:00,LOW BATTERY,,,,AlarmPump", "2,01/03/2026,10:05:00,,,0.825,,BasalProfileStart", "3,01/03/2026,10:06:00,,,,9.5,BolusWizard")
        assertEquals(0, missing(rows, history(*ExportLog.decode(ExportLog.encode(rows)).toTypedArray())))
    }
}
