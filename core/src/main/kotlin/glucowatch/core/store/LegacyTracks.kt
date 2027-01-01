package glucowatch.core.store

import glucowatch.core.ExportRow
import glucowatch.core.Workout

/**
 * The history the phone already keeps, presented as tracks without moving it: the retained health
 * history (rows of [ExportRow]) and the imported workouts. The two loaders are the phone's own; this
 * class only says which signal each row is.
 *
 * Two things the older files do not record, and so this cannot give: when a row arrived (it is taken to
 * be the time it happened, so "as of" hides nothing here), and coverage (a step with no bolus or carbs
 * reads as missing, never as zero).
 */
class LegacyTracks(
    private val history: (from: Long, until: Long) -> List<ExportRow>,
    private val workouts: (from: Long, until: Long) -> List<Workout>,
) : TrackSource {
    override fun read(signal: String, from: Long, until: Long, asOf: Long, source: String?): TrackRead {
        val rows = when (signal) {
            "glucose" -> events(from, until, ExportRow.KIND_GLUCOSE) { it.glucoseMgdl?.toDouble() }
            "bolus" -> events(from, until, ExportRow.KIND_BOLUS) { it.insulinU }
            "carbs" -> events(from, until, ExportRow.KIND_MEAL) { it.carbsG }
            "basal_delivered" -> events(from, until, ExportRow.KIND_BASAL_DELIVERY) { it.insulinU }
            "basal" -> events(from, until, ExportRow.KIND_TEMP_BASAL, ExportRow.KIND_REPORTED_BASAL) { it.basalRateUPerH }
            "heartrate" -> samples(from, until) { it.heartRate?.toDouble() }
            "speed" -> samples(from, until) { it.speedMps }
            "elevation" -> samples(from, until) { it.elevationM }
            "distance" -> samples(from, until) { it.distanceM }
            "exercise" -> workouts(from, until).filter { it.startMillis < until && it.endMillis >= from }.distinctBy { it.id }
                .map { Sourced(WORKOUT, TrackRow(it.startMillis, it.startMillis, end = it.endMillis, label = it.sport, recordId = it.id)) }
            else -> emptyList()
        }
        return TrackRead(rows.filter { (source == null || it.source == source) && it.row.arrived <= asOf }
            .map { it.row }.sortedBy { it.time }, emptyList(), emptyList())
    }

    private class Sourced(val source: String, val row: TrackRow)

    private fun events(from: Long, until: Long, vararg kinds: String, value: (ExportRow) -> Double?): List<Sourced> =
        history(from, until).filter { it.kind in kinds && it.timeMillis >= from && it.timeMillis < until }.mapNotNull { row ->
            value(row)?.let { Sourced(row.source, TrackRow(row.timeMillis, row.timeMillis, value = it, recordId = row.bolusId)) }
        }

    private fun samples(from: Long, until: Long, value: (glucowatch.core.WorkoutSample) -> Double?): List<Sourced> =
        workouts(from, until).distinctBy { it.id }.flatMap { workout ->
            workout.samples.filter { it.timeMillis >= from && it.timeMillis < until }
                .mapNotNull { sample -> value(sample)?.let { Sourced(WORKOUT, TrackRow(sample.timeMillis, sample.timeMillis, value = it)) } }
        }

    companion object {
        const val WORKOUT = "workout"
        /** The signals read from history rows; for any other the history is not asked. */
        val ROW_SIGNALS = setOf("glucose", "bolus", "carbs", "basal_delivered", "basal")
    }
}
