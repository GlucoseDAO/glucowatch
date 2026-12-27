package glucowatch.core.store

import glucowatch.core.ExportRow
import glucowatch.core.Workout

/** Normalized numeric tracks beside the original provider records. Values never form record identity. */
object HealthTracks {
    fun recordId(row:ExportRow):String {
        val component=component(row)
        return "${row.timeMillis}:${row.bolusId.orEmpty()}"+if(component.isEmpty())""else":$component"
    }
    /** The two parts of a dual bolus rebuilt from the chart cache share their time and have no type: each is a record. */
    private fun component(row:ExportRow):String=if(signal(row)!="bolus")""
        else row.bolusType?:if(row.deliveredFastU==null&&row.deliveredExtendedU!=null)"extended" else ""
    const val PERCENT="percent"
    const val RATE="U/h"
    /** The number a row gives its track. A temporary basal gives its setting: percent of the schedule, or U/h.
     * A row without the flag is a pump's own percent, as in [ExportRow.basalFactor]. */
    fun value(row:ExportRow):Double?=when(signal(row)){
        "glucose"->row.glucoseMgdl?.toDouble();"carbs"->row.carbsG;"basal"->row.basalRateUPerH
        "temp_basal"->row.basalRateUPerH?:row.basalPercent?.let {if(row.percentOfProfile==false)100+it else it}
        null->null
        else->row.insulinU
    }?.takeIf {it.isFinite()}
    /**
     * The export rows of one source and time with the store's numbers (issue #41). A committed number replaces the
     * observation with the same record, so a scheduled rate and a temporary basal set in the same minute both come
     * back, each with its own fields, in either order. [originals] are the raw rows of [kind] at that time and
     * [temps] the raw temporary basals there: a store written before temporary basals had a track of their own
     * holds an absolute one as a "basal" number, which must not come back as a scheduled rate.
     */
    fun restore(signal:String,kind:String,time:Long,source:String,originals:List<ExportRow>,rows:List<TrackRow>,
                temps:List<ExportRow> = emptyList()):List<ExportRow> {
        val live=if(signal=="basal")rows.filterNot {r->temps.any {it.basalRateUPerH!=null&&it.basalRateUPerH==r.value}}else rows
        val legacy=live.size!=rows.size
        val taken=HashSet<ExportRow>()
        val restored=live.map {r->
            val original=(originals.firstOrNull {it !in taken&&recordId(it)==r.recordId}
                ?:originals.firstOrNull {it !in taken&&it.bolusType==r.label}?:originals.firstOrNull {it !in taken})?.also {taken+=it}
            val base=original?:ExportRow(time,source,kind)
            when(signal){
                "glucose"->base.copy(glucoseMgdl=r.value?.toInt())
                "basal"->base.copy(basalRateUPerH=r.value)
                // The setting is kept as its source wrote it; only a row with no original is rebuilt from the track.
                "temp_basal"->if(original!=null&&value(original)==r.value)original
                    else if(r.label==PERCENT)base.copy(basalPercent=r.value,basalRateUPerH=null,percentOfProfile=true,
                        durationMin=base.durationMin?:r.end?.let {(it-time)/60_000.0},insulinKind=glucowatch.core.InsulinKind.BASAL.name)
                    else base.copy(basalRateUPerH=r.value,basalPercent=null,percentOfProfile=false,
                        durationMin=base.durationMin?:r.end?.let {(it-time)/60_000.0},insulinKind=glucowatch.core.InsulinKind.BASAL.name)
                "carbs"->base.copy(carbsG=r.value)
                "long_acting"->base.copy(insulinU=r.value,insulinKind=glucowatch.core.InsulinKind.BASAL.name)
                else->base.copy(insulinU=r.value)
            }
        }
        // An original that never gave the track a number (a cancel, a temporary basal without an amount) has no row
        // to stand for it, so it stays as it is.
        return restored+originals.filter {it !in taken&&(legacy||value(it)==null)}
    }
    fun signal(row:ExportRow):String?=when(row.kind){
        ExportRow.KIND_GLUCOSE->"glucose";ExportRow.KIND_BOLUS->"bolus";ExportRow.KIND_MEAL->"carbs"
        ExportRow.KIND_BASAL_DELIVERY->if(row.source=="phone_log"&&row.insulinKind=="BASAL")"long_acting"else"basal_delivered"
        ExportRow.KIND_REPORTED_BASAL->"basal"
        ExportRow.KIND_TEMP_BASAL->"temp_basal"
        else->null
    }
    fun provider(rows: List<ExportRow>, arrived: Long): Map<String, List<ImportedTrack>> = rows.groupBy { it.source }.mapValues { (_, records) ->
        val channels = linkedMapOf<String, LinkedHashMap<String, TrackRow>>()
        records.forEach { row ->
            val signal = signal(row)?:return@forEach
            val value = value(row) ?: return@forEach
            val component = component(row)
            val id = recordId(row)
            // A temporary basal is an interval to its planned end; one of zero length (a cancel) is an instant.
            val temp = signal == "temp_basal"
            val track = TrackRow(row.timeMillis, arrived, value,
                end = if (temp) row.timeMillis + ((row.durationMin ?: 0.0).coerceAtLeast(0.0) * 60_000.0).toLong() else null,
                label = if (temp) (if (row.basalRateUPerH != null) RATE else PERCENT) else component.takeIf { it.isNotEmpty() }, recordId = id)
            channels.getOrPut(signal) { linkedMapOf() }.putIfAbsent(id, track)
        }
        channels.map { (signal, records) -> ImportedTrack(signal, records.values.sortedBy { it.time }) }
    }

    /** A workout is one replaceable member; all its channels retire together when its recording changes. */
    fun workout(workout: Workout, arrived: Long): List<ImportedTrack> = buildList {
        add(ImportedTrack("exercise", listOf(TrackRow(workout.startMillis, arrived, end = workout.endMillis,
            label = workout.sport, recordId = workout.id)),
            if (workout.endMillis > workout.startMillis) listOf(Span(workout.startMillis, workout.endMillis)) else emptyList()))
        fun samples(signal: String, value: (glucowatch.core.WorkoutSample) -> Double?) {
            val rows = workout.samples.mapNotNull { sample -> value(sample)?.takeIf { it.isFinite() }?.let {
                TrackRow(sample.timeMillis, arrived, it, recordId = "${workout.id}:${sample.timeMillis}")
            }}.distinctBy { it.recordId }.sortedBy { it.time }
            if (rows.isNotEmpty()) add(ImportedTrack(signal, rows))
        }
        samples("heartrate") { it.heartRate?.toDouble() }; samples("speed") { it.speedMps }
        samples("elevation") { it.elevationM }; samples("distance") { it.distanceM }
    }
}
