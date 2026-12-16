package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.content.pm.PackageManager
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.HealthPermissions
import android.health.connect.ReadRecordsRequestUsingFilters
import android.health.connect.ReadRecordsResponse
import android.health.connect.TimeInstantRangeFilter
import android.health.connect.datatypes.HeartRateVariabilityRmssdRecord
import android.health.connect.datatypes.InstantRecord
import android.health.connect.datatypes.RestingHeartRateRecord
import android.os.Build
import android.os.OutcomeReceiver
import glucowatch.core.store.ImportedTrack
import glucowatch.core.store.TrackImports
import glucowatch.core.store.TrackRow
import java.time.Instant
import java.time.ZoneOffset
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Health Connect's own night numbers for the morning card (D43): heart rate variability (RMSSD) and resting heart
 * rate, as the watch's or phone's health app wrote them. Read in the foreground and kept as body rows
 * (`hrv_rmssd`, `resting_heart_rate`), one member per app and UTC day; nothing is uploaded or relayed.
 * Each permission is apart: a person who allows one, or neither, keeps everything else.
 */
class NightHealthSource(private val context: Context) {
    @androidx.annotation.ChecksSdkIntAtLeast(api = 34)
    fun supported() = Build.VERSION.SDK_INT >= 34 && context.getSystemService(HealthConnectManager::class.java) != null

    fun hrvPermitted() = Build.VERSION.SDK_INT >= 34 &&
        context.checkSelfPermission(HealthPermissions.READ_HEART_RATE_VARIABILITY) == PackageManager.PERMISSION_GRANTED
    fun restingPermitted() = Build.VERSION.SDK_INT >= 34 &&
        context.checkSelfPermission(HealthPermissions.READ_RESTING_HEART_RATE) == PackageManager.PERMISSION_GRANTED

    /**
     * Reads what Health Connect has since the last read (14 days on the first) into the store. Each permission is
     * read on its own: its own last read, so one allowed later gets its 14 days, and its own failure, which leaves
     * the other's read alone. A permission taken back forgets its last read. Quiet on failure.
     */
    suspend fun sync(now: Long = System.currentTimeMillis()) {
        if (Build.VERSION.SDK_INT < 34 || !supported()) return
        val manager = context.getSystemService(HealthConnectManager::class.java) ?: return
        val prefs = context.getSharedPreferences("track-health", Context.MODE_PRIVATE)
        suspend fun read(key: String, permitted: Boolean, fetch: suspend (Long) -> Unit) {
            if (!permitted) { prefs.edit().remove(key).apply(); return }
            val synced = prefs.getLong(key, 0L).takeIf { it in 1..now }
            // Whole UTC days: a day's member is replaced as a whole, so it is always read whole.
            val start = since(now, synced)
            try {
                fetch(start)
                prefs.edit().putLong(key, now).apply()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { android.util.Log.w("GlucoPhone", "Health Connect night read failed ($key)", e) }
        }
        read("hrvSyncedAt", hrvPermitted()) { start ->
            keep("hrv_rmssd", records(manager, HeartRateVariabilityRmssdRecord::class.java, start, now), now) { it.heartRateVariabilityMillis }
        }
        read("restingSyncedAt", restingPermitted()) { start ->
            keep("resting_heart_rate", records(manager, RestingHeartRateRecord::class.java, start, now), now) { it.beatsPerMinute.toDouble() }
        }
    }

    private suspend fun <T : InstantRecord> records(manager: HealthConnectManager, type: Class<T>, from: Long, until: Long): List<T> {
        val out = ArrayList<T>()
        var token = -1L
        val seen = mutableSetOf<Long>()
        do {
            coroutineContext.ensureActive()
            val builder = ReadRecordsRequestUsingFilters.Builder(type)
                .setTimeRangeFilter(TimeInstantRangeFilter.Builder().setStartTime(Instant.ofEpochMilli(from)).setEndTime(Instant.ofEpochMilli(until)).build())
                .setPageSize(1000)
            if (token < 0) builder.setAscending(true) else builder.setPageToken(token)
            val request = builder.build()
            val response: ReadRecordsResponse<T> = suspendCancellableCoroutine { continuation ->
                manager.readRecords(request, context.mainExecutor, object : OutcomeReceiver<ReadRecordsResponse<T>, HealthConnectException> {
                    override fun onResult(result: ReadRecordsResponse<T>) { if (continuation.isActive) continuation.resume(result) }
                    override fun onError(error: HealthConnectException) { if (continuation.isActive) continuation.resumeWith(Result.failure(error)) }
                })
            }
            out += response.records
            token = response.nextPageToken
            check(token < 0 || seen.add(token)) { "Health Connect repeated a page token." }
        } while (token >= 0)
        return out
    }

    private suspend fun <T : InstantRecord> keep(signal: String, records: List<T>, now: Long, value: (T) -> Double) = withContext(Dispatchers.IO) {
        val tracks = PhoneTracks(context)
        records.groupBy { "health_connect:" + it.metadata.dataOrigin.packageName }.forEach { (source, mine) ->
            mine.groupBy { it.time.atOffset(ZoneOffset.UTC).toLocalDate() }.forEach { (day, onDay) ->
                val rows = onDay.map { r ->
                    TrackRow(r.time.toEpochMilli(), now, value(r), recordId = r.metadata.clientRecordId?.takeIf { it.isNotBlank() } ?: r.metadata.id,
                        offsetMinutes = r.zoneOffset?.totalSeconds?.div(60))
                }.filter { it.value?.isFinite() == true && it.value!! > 0 }.sortedBy { it.time }
                // The same records come again on every read: merged, so a record already kept keeps the time it first
                // arrived when another of the same day comes, and nothing is written when nothing changed.
                TrackImports(tracks.store).merge(PhoneTracks.BODY, source, "$signal-$day", source, ImportedTrack(signal, rows))
            }
        }
    }

    companion object {
        private const val DAY = 86_400_000L

        /**
         * Where a read starts: the start of the UTC day 14 days back on a first read, else of the day before the last
         * read (late changes), never before 14 days back.
         */
        fun since(now: Long, synced: Long?): Long = maxOf(now - 14L * DAY, synced?.minus(DAY) ?: 0L).let { it - Math.floorMod(it, DAY) }
        /** Asked with heart rate or steps, so the person sees one dialog. */
        val NIGHT_PERMISSIONS = arrayOf(HealthPermissions.READ_HEART_RATE_VARIABILITY, HealthPermissions.READ_RESTING_HEART_RATE)
    }
}
