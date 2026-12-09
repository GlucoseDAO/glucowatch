package glucowatch.core

import java.time.*
import kotlin.test.*

class StoredExportPlanTest {
    @Test fun onlyMissingSourceDatesAreRequestedWithoutTreatingObservationsAsFullCoverage() {
        val day=LocalDate.of(2026,12,1);val zone=ZoneOffset.UTC
        val window=ExportWindow(LatestDevice.MINIMED_PUMP,day,day,day.plusDays(4),day)
        fun time(n:Long)=day.plusDays(n).atTime(12,0).toInstant(zone).toEpochMilli()
        val rows=listOf(ExportRow(time(0),ExportRow.SOURCE_DEXCOM_CLARITY,ExportRow.KIND_GLUCOSE,glucoseMgdl=110),
            ExportRow(time(2),ExportRow.SOURCE_DEXCOM_SHARE,ExportRow.KIND_GLUCOSE,glucoseMgdl=120),
            ExportRow(time(0),ExportRow.SOURCE_CARELINK,ExportRow.KIND_BOLUS,insulinU=1.0),
            ExportRow(time(4),ExportRow.SOURCE_CARELINK,ExportRow.KIND_GLUCOSE,glucoseMgdl=130))
        val plan=StoredExportPlan.build(rows+rows,window,zone)
        assertEquals(4,plan.rows.size)
        assertEquals(setOf(day,day.plusDays(2)),plan.available[ExportPortal.CLARITY])
        assertEquals(listOf(ExportDates(day.plusDays(3),day.plusDays(4)),ExportDates(day.plusDays(1),day.plusDays(1))),plan.missing[ExportPortal.CLARITY])
        val collection=ExportCollection(window.content,window.device,window,plan.missing)
        assertEquals(plan.missing.getValue(ExportPortal.CLARITY).size,collection.count(ExportPortal.CLARITY))
        val complete=ExportCollection(window.content,window.device,window,ExportPortal.entries.associateWith {emptyList()})
        assertTrue(complete.ready);assertNull(complete.next)
    }
}
