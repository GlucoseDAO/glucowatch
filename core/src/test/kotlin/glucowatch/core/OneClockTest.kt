package glucowatch.core

import java.time.ZoneId
import kotlin.test.Test

class OneClockTest {
    private val berlin = ZoneId.of("Europe/Berlin"); private val bucharest = ZoneId.of("Europe/Bucharest")

    @Test fun probe() {
        val clarity = "Index,Timestamp (YYYY-MM-DDThh:mm:ss),Event Type,Glucose Value (mg/dL)\n" +
            (0 until 288).joinToString("\n") { "${it + 1},2026-12-05T%02d:%02d:07,EGV,${100 + it % 90}".format(it / 12, it % 12 * 5) }
        val a = HistoricalCsv.parse(clarity, ExportRow.SOURCE_DEXCOM_CLARITY, berlin); val b = HistoricalCsv.parse(clarity, ExportRow.SOURCE_DEXCOM_CLARITY, bucharest)
        println("PROBE one file in two zones: ${(a + b).distinctRows().size} rows of ${a.size}; first times apart ${(a[0].timeMillis - b[0].timeMillis) / 60000} min; detail ${a[0].detail}")
        val pump = "Index;Date;Time;Bolus Type;Bolus Volume Selected (U);Bolus Volume Delivered (U);Bolus Number\n1,0;2026/12/05;14:10:20;Normal;2,8;2,8;7\n"
        val csv = HistoricalCsv.parse(pump, ExportRow.SOURCE_CARELINK, berlin)
        val live = ExportRow(csv.first { it.insulinU != null }.timeMillis, ExportRow.SOURCE_CARELINK, ExportRow.KIND_BOLUS, insulinU = 2.8, insulinKind = "BOLUS",
            activationType = "MANUAL", bolusType = "FAST", programmedFastU = 2.8, deliveredFastU = 2.8)
        for (shift in listOf(0L, 1_000L, 3_600_000L)) { val rows = csv + live.copy(timeMillis = live.timeMillis + shift)
            println("PROBE dose 2.8 live and in the file, $shift ms apart: ledger ${BolusLedger.records(rows).sumOf { it.insulinU ?: 0.0 }} U") }
    }
}
