package glucowatch.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Observations present on a date are not proof of continuous coverage or of zero unrecorded insulin. */
data class StoredExportPlan(val rows: List<ExportRow>, val available: Map<ExportPortal,Set<LocalDate>>,
    val missing: Map<ExportPortal,List<ExportDates>>) {
    val hasData get()=rows.isNotEmpty()
    companion object {
        fun build(rows: List<ExportRow>,window: ExportWindow,zone: ZoneId):StoredExportPlan {
            val chosen=rows.filter {window.contains(it.timeMillis,zone)}.distinctBy {it.source+it.identity()}.sortedBy {it.timeMillis}
            val days=ExportPortal.entries.associateWith {portal->chosen.filter {row->
                if(portal==ExportPortal.CARELINK)ExportContent.PUMP.includes(row)
                else row.kind==ExportRow.KIND_GLUCOSE&&row.glucoseMgdl!=null&&row.source in setOf(
                    ExportRow.SOURCE_DEXCOM_CLARITY,ExportRow.SOURCE_DEXCOM_SHARE,ExportRow.SOURCE_DEXCOM_NOTIFICATIONS)
            }.map {Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDate()}.toSet()}
            val missing=ExportPortal.entries.associateWith {portal->
                if(portal==ExportPortal.CARELINK&&!window.content.pump||portal==ExportPortal.CLARITY&&!window.content.sensor)emptyList()
                else buildList {
                    var end=window.end
                    while(end>=window.start){
                        if(end in days.getValue(portal)){end=end.minusDays(1);continue}
                        var start=end
                        val limit=if(portal==ExportPortal.CARELINK)30 else ExportWindow.MAX_DAYS
                        while(start>window.start&&start.minusDays(1) !in days.getValue(portal)&&
                            java.time.temporal.ChronoUnit.DAYS.between(start,end)+1<limit)start=start.minusDays(1)
                        add(ExportDates(start,end));end=start.minusDays(1)
                    }
                }
            }
            return StoredExportPlan(chosen,days,missing)
        }
    }
}
