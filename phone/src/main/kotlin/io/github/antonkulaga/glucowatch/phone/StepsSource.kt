package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.content.pm.PackageManager
import android.health.connect.AggregateRecordsGroupedByDurationResponse
import android.health.connect.AggregateRecordsRequest
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.HealthPermissions
import android.health.connect.TimeInstantRangeFilter
import android.health.connect.datatypes.StepsRecord
import android.os.Build
import android.os.OutcomeReceiver
import glucowatch.core.MyViewSeries
import glucowatch.core.StepBin
import glucowatch.core.StepPieces
import java.time.Duration
import java.time.Instant
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Steps for Home's steps lane, from Health Connect while the dashboard is open (Android 14 and later). Health
 * Connect adds them up itself, so steps a watch and the phone both counted are not counted twice. Nothing is
 * kept, uploaded or relayed: each read asks again for the hours the chart shows. A report asks for its own days ([report]).
 */
class StepsSource(private val context: Context) {
    @androidx.annotation.ChecksSdkIntAtLeast(api = 34)
    fun supported() = Build.VERSION.SDK_INT >= 34 && context.getSystemService(HealthConnectManager::class.java) != null

    @androidx.annotation.ChecksSdkIntAtLeast(api = 34)
    fun permitted() = Build.VERSION.SDK_INT >= 34 &&
        context.checkSelfPermission(HealthPermissions.READ_STEPS) == PackageManager.PERMISSION_GRANTED

    class Report(val rows: List<glucowatch.core.ExportRow>, /** What was not answered, for the person; empty when all was. */ val words: String)

    /** The steps of a report's days, a week at a time ([StepPieces]), and for the days Health Connect refused or has none of, what an import kept. */
    suspend fun report(fromMillis: Long, untilMillis: Long): Report {
        val until = minOf(untilMillis, System.currentTimeMillis())
        var noted = 0
        val read = StepPieces.read(fromMillis, until, java.time.ZoneId.systemDefault()) { a, b ->
            try { bins(a, b) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                val code = if (Build.VERSION.SDK_INT >= 34 && e is HealthConnectException) "Health Connect error ${e.errorCode}, " else ""
                if (noted++ < 4) ExportDiagnostics.event(context, "steps_unread", stage = "$code${(b - a) / 3_600_000L} hours", error = e)
                null
            }
        }
        val live = glucowatch.core.BodyRows.steps(read.bins)
        if (read.refused.isEmpty() && live.isNotEmpty()) return Report(live, "")
        val kept = kept(fromMillis, untilMillis).filter { row -> live.isEmpty() || read.refused.any { row.timeMillis in it } }
        return Report((live + kept).sortedBy { it.timeMillis }, StepPieces.words(read.refused, kept.isNotEmpty()))
    }

    private suspend fun kept(fromMillis: Long, untilMillis: Long) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val tracks = PhoneTracks(context); val settings = PhoneSettingsStore(context).load(); val source = tracks.source(settings, fromMillis, untilMillis)
        tracks.sourcesOf(settings, "steps").flatMap { src ->
            glucowatch.core.BodyRows.steps(MyViewSeries.stepBins(source.read("steps", fromMillis, untilMillis, source = src).rows.mapNotNull { r ->
                r.value?.let { glucowatch.core.StepInterval(r.time, r.end ?: r.time, it) } }, fromMillis, untilMillis), src)
        }
    }

    /** Steps per quarter hour from [fromMillis] until [untilMillis], on the lane's own grid; empty without access. */
    suspend fun bins(fromMillis: Long, untilMillis: Long): List<StepBin> {
        if (Build.VERSION.SDK_INT < 34 || !supported() || !permitted()) return emptyList()
        val manager = context.getSystemService(HealthConnectManager::class.java) ?: return emptyList()
        val first = fromMillis - Math.floorMod(fromMillis, MyViewSeries.BIN_MS)
        if (untilMillis <= first) return emptyList()
        val request = AggregateRecordsRequest.Builder<Long>(TimeInstantRangeFilter.Builder()
            .setStartTime(Instant.ofEpochMilli(first)).setEndTime(Instant.ofEpochMilli(untilMillis)).build())
            .addAggregationType(StepsRecord.STEPS_COUNT_TOTAL).build()
        val groups: List<AggregateRecordsGroupedByDurationResponse<Long>> = suspendCancellableCoroutine { continuation ->
            manager.aggregateGroupByDuration(request, Duration.ofMillis(MyViewSeries.BIN_MS), context.mainExecutor,
                object : OutcomeReceiver<List<AggregateRecordsGroupedByDurationResponse<Long>>, HealthConnectException> {
                    override fun onResult(result: List<AggregateRecordsGroupedByDurationResponse<Long>>) {
                        if (continuation.isActive) continuation.resume(result)
                    }
                    override fun onError(error: HealthConnectException) {
                        if (continuation.isActive) continuation.resumeWith(Result.failure(error))
                    }
                })
        }
        return groups.mapNotNull { group ->
            val count = group.get(StepsRecord.STEPS_COUNT_TOTAL) ?: return@mapNotNull null
            if (count <= 0) null else StepBin(group.startTime.toEpochMilli(), count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }
    }
}
