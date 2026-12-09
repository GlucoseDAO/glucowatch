package glucowatch.core.store

import glucowatch.core.ExportRow
import glucowatch.core.Workout

/** Normalized numeric tracks beside the original provider records. Values never form record identity. */
object HealthTracks {
    fun recordId(row:ExportRow):String {
        val component=if(signal(row)=="bolus")row.bolusType.orEmpty()else""
        return "${row.timeMillis}:${row.bolusId.orEmpty()}"+if(component.isEmpty())""else":$component"
    }
    fun signal(row:ExportRow):String?=when(row.kind){
        ExportRow.KIND_GLUCOSE->"glucose";ExportRow.KIND_BOLUS->"bolus";ExportRow.KIND_MEAL->"carbs"
        ExportRow.KIND_BASAL_DELIVERY->if(row.source=="phone_log"&&row.insulinKind=="BASAL")"long_acting"else"basal_delivered"
        ExportRow.KIND_REPORTED_BASAL,ExportRow.KIND_TEMP_BASAL->"basal"
        else->null
    }
    fun provider(rows: List<ExportRow>, arrived: Long): Map<String, List<ImportedTrack>> = rows.groupBy { it.source }.mapValues { (_, records) ->
        val channels = linkedMapOf<String, LinkedHashMap<String, TrackRow>>()
        records.forEach { row ->
            val signal = signal(row)?:return@forEach
            val value = when (signal) {
                "glucose" -> row.glucoseMgdl?.toDouble()
                "carbs" -> row.carbsG
                "basal" -> row.basalRateUPerH
                else -> row.insulinU
            }?.takeIf { it.isFinite() } ?: return@forEach
            val component = if (signal == "bolus") row.bolusType.orEmpty() else ""
            val id = recordId(row)
            val track = TrackRow(row.timeMillis, arrived, value, label = component.takeIf { it.isNotEmpty() }, recordId = id)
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
