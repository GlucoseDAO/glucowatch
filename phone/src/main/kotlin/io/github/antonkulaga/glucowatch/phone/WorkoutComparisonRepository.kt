package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** In-process invalidation only. The existing index, history and live cache remain authoritative. */
internal object WorkoutUpdates {
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()
    fun changed() { revision.update { it + 1 } }
}

internal data class WorkoutComparisonData(val workout: Workout, val rows: List<ExportRow>, val glucose: List<GlucoseReading>,
    val comparison: ExerciseComparison.Activity, val zone: ZoneId, val unit: GlucoseUnit, val account: String)

/** One account-guarded join for the interactive viewer. No derived chart data is persisted. */
internal class WorkoutComparisonRepository(private val context: Context) {
    private val history = ExerciseHistoryStore(context)
    fun account() = history.accountKey(PhoneSettingsStore(context).load())
    suspend fun load(id: String, date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): WorkoutComparisonData = withContext(Dispatchers.IO) {
        val settings = PhoneSettingsStore(context).load()
        val account = history.accountKey(settings)
        val workout = WorkoutStore(context).load(id)
        val first = Instant.ofEpochMilli(workout.startMillis).atZone(zone).toLocalDate()
        val last = Instant.ofEpochMilli(workout.endMillis).atZone(zone).toLocalDate()
        val from = first.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val until = last.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
        val shared = HealthHistoryRepository(context)
        val rows = WorkoutAnnotations.add(shared.rows(from,until), listOf(workout))
        val glucose = shared.glucose(rows)
        val comparison = ExerciseComparison.activity(workout, glucose, rows, zone, date, WorkoutZones.read(context), WorkoutZones.pace(context), asOf = System.currentTimeMillis())
        check(account() == account) { "Source changed. Refresh the selected day." }
        WorkoutComparisonData(workout, rows, glucose, comparison, zone, settings.unit, account)
    }
}
