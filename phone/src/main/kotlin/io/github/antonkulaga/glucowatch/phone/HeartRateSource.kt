package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.content.pm.PackageManager
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.HealthPermissions
import android.health.connect.ReadRecordsRequestUsingFilters
import android.health.connect.ReadRecordsResponse
import android.health.connect.TimeInstantRangeFilter
import android.health.connect.datatypes.HeartRateRecord
import android.os.Build
import android.os.OutcomeReceiver
import glucowatch.core.HeartSample
import java.time.Instant
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import glucowatch.core.store.TrackRow
import glucowatch.core.store.Span
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

data class HeartRateSummary(val bpm: Long, val ageMinutes: Long, val change30Minutes: Long?)

/** Reads optional phone Health Connect data in the foreground; nothing is uploaded or relayed. */
class HeartRateSource(private val context: Context) {
    private var backfilled=false
    @androidx.annotation.ChecksSdkIntAtLeast(api = 34)
    fun supported() = Build.VERSION.SDK_INT >= 34 && context.getSystemService(HealthConnectManager::class.java) != null

    @androidx.annotation.ChecksSdkIntAtLeast(api = 34)
    fun permitted() = Build.VERSION.SDK_INT >= 34 &&
        context.checkSelfPermission(HealthPermissions.READ_HEART_RATE) == PackageManager.PERMISSION_GRANTED

    suspend fun recent(): HeartRateSummary? = summarize(samples(System.currentTimeMillis() - 2 * 3_600_000L))

    /**
     * Heart-rate samples since [fromMillis], averaged into one-minute buckets so a day of a
     * watch's high-rate samples stays small enough to draw. Previously retained data stays readable without permission.
     */
    /** What this phone already keeps since [fromMillis], with no read of Health Connect: shown first, while [samples] reads. */
    suspend fun saved(fromMillis: Long): List<HeartSample> =
        withContext(Dispatchers.IO){PhoneTracks(context).heartSamples(fromMillis,System.currentTimeMillis()+1)}

    /** [live]: only what Health Connect or the paired watch measured, for a trial ([PhoneTracks.heartSamples]). */
    suspend fun samples(fromMillis: Long, live: Boolean = false): List<HeartSample> {
        val tracks=PhoneTracks(context)
        if (!supported() || !permitted()) return withContext(Dispatchers.IO){tracks.heartSamples(fromMillis,System.currentTimeMillis()+1,live)}
        val manager = context.getSystemService(HealthConnectManager::class.java) ?: return withContext(Dispatchers.IO){tracks.heartSamples(fromMillis,System.currentTimeMillis()+1,live)}
        val now = Instant.now()
        // The first read of an install looks back 14 days. Later ones start a day before the last finished read (late
        // changes), and two hours before it once this screen has read: Home asks again every few minutes.
        val health=context.getSharedPreferences("track-health",Context.MODE_PRIVATE)
        val synced=health.getLong("syncedAt",0L).takeIf {it in 1..now.toEpochMilli()}
        val overlap=if(backfilled)2*3_600_000L else 86_400_000L
        // Where Health Connect is read from is apart from [fromMillis], which only says how much kept history is returned.
        val from=maxOf(now.toEpochMilli()-14L*86_400_000,synced?.minus(overlap)?:0L)
        var token=-1L
        val seen=mutableSetOf<Long>()
        try {
        do {
        coroutineContext.ensureActive()
        val builder=ReadRecordsRequestUsingFilters.Builder(HeartRateRecord::class.java)
            .setTimeRangeFilter(TimeInstantRangeFilter.Builder().setStartTime(Instant.ofEpochMilli(from)).setEndTime(now).build()).setPageSize(1000)
        if(token<0)builder.setAscending(true)else builder.setPageToken(token)
        val request=builder.build()
        val response: ReadRecordsResponse<HeartRateRecord> = suspendCancellableCoroutine { continuation ->
            manager.readRecords(request, context.mainExecutor,
                object : OutcomeReceiver<ReadRecordsResponse<HeartRateRecord>, HealthConnectException> {
                    override fun onResult(result: ReadRecordsResponse<HeartRateRecord>) {
                        if (continuation.isActive) continuation.resume(result)
                    }
                    override fun onError(error: HealthConnectException) {
                        if (continuation.isActive) continuation.resumeWith(Result.failure(error))
                    }
                })
        }
        withContext(Dispatchers.IO){tracks.heartRecords(response.records.asSequence().map {record->
            ensureActive()
            val source="health_connect:"+record.metadata.dataOrigin.packageName
            val member=record.metadata.clientRecordId?.takeIf {it.isNotBlank()}?:record.metadata.id
            val rows=record.samples.map {sample->TrackRow(sample.time.toEpochMilli(),now.toEpochMilli(),sample.beatsPerMinute.toDouble(),
                recordId="$member:${sample.time.toEpochMilli()}",offsetMinutes=record.startZoneOffset?.totalSeconds?.div(60))}.sortedBy {it.time}
            PhoneTracks.HeartRecord(source,member,rows,listOf(Span(record.startTime.toEpochMilli(),record.endTime.toEpochMilli())))
        })}
        token=response.nextPageToken
        check(token<0||seen.add(token)){"Health Connect repeated a page token."}
        }while(token>=0)
        backfilled=true
        health.edit().remove("error").putLong("syncedAt",now.toEpochMilli()).apply()
        }catch(e:kotlinx.coroutines.CancellationException){throw e}
        catch(e:Exception){context.getSharedPreferences("track-health",Context.MODE_PRIVATE).edit().putString("error","Collection paused (${e.javaClass.simpleName}); existing history is retained.").apply()}
        return withContext(Dispatchers.IO){tracks.heartSamples(fromMillis,now.toEpochMilli()+1,live)}
    }

    companion object {
        /** The latest value, how old it is, and its change over about 30 minutes. */
        fun summarize(samples: List<HeartSample>, now: Long = System.currentTimeMillis()): HeartRateSummary? {
            val latest = samples.lastOrNull() ?: return null
            val earlier = samples.lastOrNull { it.timeMillis <= latest.timeMillis - 25 * 60_000L }
            return HeartRateSummary(latest.bpm.toLong(), (now - latest.timeMillis) / 60_000L,
                earlier?.let { (latest.bpm - it.bpm).toLong() })
        }
    }
}
