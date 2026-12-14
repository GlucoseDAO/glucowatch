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
import java.time.Duration
import java.time.Instant
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Steps for Home's steps lane, from Health Connect while the dashboard is open (Android 14 and later). Health
 * Connect adds them up itself, so steps a watch and the phone both counted are not counted twice. Nothing is
 * kept, uploaded or relayed: each read asks again for the hours the chart shows.
 */
class StepsSource(private val context: Context) {
    @androidx.annotation.ChecksSdkIntAtLeast(api = 34)
    fun supported() = Build.VERSION.SDK_INT >= 34 && context.getSystemService(HealthConnectManager::class.java) != null

    @androidx.annotation.ChecksSdkIntAtLeast(api = 34)
    fun permitted() = Build.VERSION.SDK_INT >= 34 &&
        context.checkSelfPermission(HealthPermissions.READ_STEPS) == PackageManager.PERMISSION_GRANTED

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
