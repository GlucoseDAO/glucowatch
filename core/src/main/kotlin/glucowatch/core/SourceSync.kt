package glucowatch.core

/** An account to fetch from. Demo data needs none. */
sealed interface SourceAccount {
    data class Share(val region: Region, val username: String, val password: String) : SourceAccount

    data class Nightscout(val url: String, val token: String, val api: NightscoutApi) : SourceAccount

    /** Medtronic CareLink, signed in once in a browser; [login] keeps the rotating tokens. */
    data class CareLink(val login: CareLinkLogin) : SourceAccount
}

/**
 * The cache [SourceSync] reads and writes, kept per account by the app that owns it. [get] returns
 * null for a missing key and for data of another account. [put] drops the write once the user has
 * moved to another account, so a fetch that finishes late cannot mix old data into the new one.
 * A null value removes the key.
 */
interface SyncCache {
    fun get(key: String): String?

    fun put(values: Map<String, String?>)
}

/**
 * Fetches from Dexcom Share, Nightscout or CareLink and merges the result into a [SyncCache], under
 * the keys [READINGS], [TREATMENTS] and [LOOP] in [CacheFormat]. The watch app and the phone app
 * both use it.
 *
 * A second source that only adds insulin, carbs and active insulin (a pump on CareLink next to a
 * Dexcom sensor) is fetched with `glucose = false` into a cache of its own: readings always come
 * from one source, since two sensors never agree closely enough to share a chart.
 *
 * [retainMs] is how far back the cache keeps readings and treatments. The watch keeps a day. The
 * phone keeps longer so the user can drag back through history: Dexcom Share only ever serves the
 * last 24 hours, so a longer phone history is built up fetch by fetch, while Nightscout's first run
 * backfills as far as one request allows.
 */
class SourceSync(
    private val cache: SyncCache,
    private val transport: HttpTransport = UrlConnectionTransport(),
    private val retainMs: Long = DAY_MS,
    private val includeProfiles: Boolean = false,
) {
    init {
        require(retainMs >= DAY_MS) { "Keep at least a day, the most Dexcom Share returns" }
    }

    fun fetch(account: SourceAccount, chartHours: Int, now: Long = System.currentTimeMillis(), glucose: Boolean = true) = when (account) {
        is SourceAccount.Share -> if (glucose) fetchShare(account, now) else Unit
        is SourceAccount.Nightscout -> fetchNightscout(account, chartHours, now, glucose)
        is SourceAccount.CareLink -> fetchCareLink(account, now, glucose)
    }

    private fun fetchShare(account: SourceAccount.Share, now: Long) {
        val old = CacheFormat.decodeReadings(cache.get(READINGS).orEmpty())
        val ask = askFrom(old, now, DexcomShareClient.MAX_MINUTES * 60_000L)
        val since = ask.from ?: old.lastOrNull()?.timeMillis
        // Full day on first run. Later, from the last reading, or from before a hole so a
        // transmitter outage that Dexcom fills in afterwards shows up on the chart.
        val minutes = if (since == null) DexcomShareClient.MAX_MINUTES
        else (((now - since) / 60_000) + 15).toInt().coerceIn(15, DexcomShareClient.MAX_MINUTES)
        val maxCount = (minutes / 5 + 2).coerceAtMost(DexcomShareClient.MAX_COUNT)

        val sessionKey = "session:${account.region}:${account.username}"
        val client = DexcomShareClient(account.region, account.username, account.password, cache.get(sessionKey), transport)
        val fresh = client.readings(minutes, maxCount)
        cache.put(mapOf(READINGS to CacheFormat.encodeReadings(merge(old, fresh, now, retainMs)), sessionKey to client.sessionId))
        markAsked(ask, now)
    }

    /**
     * Readings: the whole day on first run, then only new ones (with a margin for late uploads).
     * Treatments: the chart's window again on every run, since carbs are often entered late or
     * corrected. Loop status: only documents since the last report, merged onto the cached one.
     * The server returns the newest documents first, so the count limit keeps the latest ones.
     */
    private fun fetchNightscout(account: SourceAccount.Nightscout, chartHours: Int, now: Long, glucose: Boolean) {
        val jwtKey = "jwt:${account.token.hashCode()}"
        val client = NightscoutClient(account.url, account.token, account.api, cache.get(jwtKey), transport)
        val firstRun = cache.get(TREATMENTS) == null
        try {
            if (glucose) {
                val old = CacheFormat.decodeReadings(cache.get(READINGS).orEmpty())
                val ask = askFrom(old, now, firstRunMs())
                val anchor = ask.from ?: old.lastOrNull()?.timeMillis
                val since = anchor?.minus(15 * 60_000L) ?: (now - firstRunMs())
                val readings = merge(old, client.readings(since), now, retainMs)
                cache.put(mapOf(READINGS to CacheFormat.encodeReadings(readings)))
                markAsked(ask, now)
            }

            val oldTreatments = CacheFormat.decodeTreatments(cache.get(TREATMENTS).orEmpty())
            // The chart's hours again, since carbs are often entered late, and further back to the last fetch that
            // succeeded: after a day offline its boluses are asked for, as its readings are.
            // An end in the future was written while the clock was ahead: when that fetch really was is unknown.
            val seen = ForecastTherapy.read(listOf(cache)).ranges.maxOfOrNull { if (it.end <= now + CLOCK_AHEAD_MS) it.end else it.start }
            val window = if (firstRun) firstRunMs()
                else maxOf(maxOf(chartHours, 3) * 3_600_000L, seen?.let { now - it + LATE_ENTRY_MS } ?: 0L).coerceAtMost(firstRunMs())
            val page = client.treatmentPage(now - window)
            val freshTreatments = page.treatments
            // A full answer holds only the newest part: what was kept from before it stays, and it covers no more than it holds.
            val start = if (page.full) freshTreatments.firstOrNull()?.timeMillis ?: now else now - window
            val treatments = oldTreatments.filter { it.timeMillis in (now - retainMs) until start } + freshTreatments
            // Kept before the loop's report is asked for: when that request fails, these need not be fetched again.
            cache.put(mapOf(TREATMENTS to CacheFormat.encodeTreatments(treatments.sortedBy { it.timeMillis }), THERAPY_COVERAGE to coverage(start, now)))

            val oldLoop = CacheFormat.decodeLoop(cache.get(LOOP).orEmpty())
            // First run looks back a few hours, so a loop that went quiet still shows when it last reported.
            val loopSince = oldLoop?.timeMillis?.minus(60_000L) ?: (now - 6 * 3_600_000L)
            val loop = client.loopStatus(loopSince)?.mergedOnto(oldLoop) ?: oldLoop
            cache.put(mapOf(LOOP to CacheFormat.encodeLoop(loop?.takeIf { now - it.timeMillis <= DAY_MS })))
            if (includeProfiles) runCatching { client.basalProfiles() }.onSuccess { cache.put(mapOf(BASAL_PROFILES to it)) }
        } finally {
            cache.put(mapOf(jwtKey to client.jwt))
        }
    }

    /**
     * CareLink answers with the pump's whole last day in one request. Readings merge onto the
     * cache like Share's; boluses and carbs of that day replace the cached ones, older ones stay.
     */
    private fun fetchCareLink(account: SourceAccount.CareLink, now: Long, glucose: Boolean) {
        val client = CareLinkClient(account.login, cache.get(CARELINK_CONFIG), cache.get(CARELINK_SESSION), transport)
        try {
            val data = client.recent(now)
            val values = mutableMapOf<String, String?>()
            if (glucose) {
                val old = CacheFormat.decodeReadings(cache.get(READINGS).orEmpty())
                values[READINGS] = CacheFormat.encodeReadings(merge(old, data.readings, now, retainMs))
            }
            val covered = now - DAY_MS
            val oldTreatments = CacheFormat.decodeTreatments(cache.get(TREATMENTS).orEmpty())
            // The day is replaced, except a temporary basal CareLink showed only while it ran: a later answer without
            // it must not erase it, and a suspend in this answer ends it (issue #41).
            // A suspend is remembered for the day by itself: the temporary basal it ended may arrive in a later answer
            // that no longer shows the suspend.
            val suspends = (cache.get(CARELINK_SUSPENDS).orEmpty().split(',').mapNotNull { it.toLongOrNull() } +
                data.exportRows.filter { it.isSuspend }.map { it.timeMillis }).filter { it >= covered }.distinct().sorted()
            values[CARELINK_SUSPENDS] = suspends.joinToString(",").ifEmpty { null }
            val replaced = TempBasals.replaceDay(oldTreatments.filter { it.timeMillis >= covered }, ExtendedBolus.seen(oldTreatments, data.treatments, data.lastUploadMillis).filter { it.timeMillis >= covered }, suspends)
            // An answer that says none runs ends the one that was running, even when it shows no cancel.
            val ended = data.noTempAt?.let { TempBasals.endedEarly(replaced, it) }
            val treatments = oldTreatments.filter { it.timeMillis in (now - retainMs) until covered } + replaced + listOfNotNull(ended)
            values[TREATMENTS] = CacheFormat.encodeTreatments(treatments.sortedBy { it.timeMillis })
            data.lastUploadMillis?.let { end -> values[THERAPY_COVERAGE] = coverage(end - DAY_MS, minOf(end, now)) }
            val loop = data.loop?.mergedOnto(CacheFormat.decodeLoop(cache.get(LOOP).orEmpty())) ?: CacheFormat.decodeLoop(cache.get(LOOP).orEmpty())
            values[LOOP] = CacheFormat.encodeLoop(loop?.takeIf { now - it.timeMillis <= DAY_MS })
            // The watch keeps a day and does not export. The phone keeps the richer rows, because
            // each CareLink answer replaces only its last day and older days would otherwise be lost.
            if (retainMs > DAY_MS) {
                // This answer's notes only: the phone adds them to its CareLink log after the fetch.
                values[CARELINK_NOTES] = CareLinkLog.encode(data.notes)
                val before = ExportRow.decodeJson(cache.get(CARELINK_EXPORT).orEmpty())
                // "Not suspended" is news only after a stop; otherwise every refresh would add a row.
                val stopped = before.filter { it.markerType == ExportRow.PUMP_STATE }.maxByOrNull { it.timeMillis }?.isSuspend == true
                val fresh = data.exportRows.filter { stopped || !(it.markerType == ExportRow.PUMP_STATE && it.isResume) }
                val rolled = ExportLog.roll(before, fresh + listOfNotNull(ended?.let { with(CareLinkRows) { it.toTempRow() } }), now, retainMs)
                values[CARELINK_EXPORT] = ExportRow.encodeJson(rolled)
                data.exportRows.lastOrNull { it.kind == ExportRow.KIND_DEVICE }?.let {
                    values[CARELINK_DEVICE] = ExportRow.encodeJson(listOf(it))
                }
            }
            cache.put(values)
        } finally {
            cache.put(mapOf(CARELINK_CONFIG to client.config, CARELINK_SESSION to client.session))
        }
    }

    /**
     * How far a Nightscout first run looks back. One request returns at most
     * [NightscoutClient.MAX_COUNT] readings, about five days of five-minute data, so asking for
     * more would silently return only the newest part.
     */
    private fun firstRunMs() = minOf(retainMs, NIGHTSCOUT_BACKFILL_MS)

    /** Where a fetch asks from, and the holes that fetch covers: they are marked as asked about only once it succeeded. */
    private class Ask(val from: Long?, val covered: List<Long>)

    /**
     * [refetchFrom], with a memory of the holes already asked about. A hole the source never fills (a sensor change,
     * an hour out of range) stays in the kept history for weeks, and until 0.1.38 every refresh asked again for
     * everything since the oldest one: a day from Share, up to five from Nightscout, each minute Home was open.
     * A hole is asked about again only after a wait that grows with its age, and not once all of it is older than the
     * source can return ([reachMs]); one that only begins before that is asked for from the source's limit. The
     * newest reading falling behind is no hole and is always asked from.
     */
    private fun askFrom(old: List<GlucoseReading>, now: Long, reachMs: Long): Ask {
        val asked = askedHoles()
        val limit = now - reachMs
        val due = holes(old, now).filter { (start, end) -> end > limit && !holeWaits(start, asked[start], now) }
        val first = due.firstOrNull() ?: return Ask(null, emptyList())
        // One request from the oldest due hole reaches every later one too.
        return Ask(maxOf(first.first, limit), holes(old, now).filter { it.first >= first.first }.map { it.first })
    }

    private fun askedHoles(): Map<Long, Long> = cache.get(HOLES_ASKED).orEmpty().split(';').mapNotNull { part ->
        val fields = part.split(',')
        val start = fields.getOrNull(0)?.toLongOrNull(); val at = fields.getOrNull(1)?.toLongOrNull()
        if (fields.size == 2 && start != null && at != null) start to at else null
    }.toMap()

    /** After the readings of a fetch were kept: a failed request marks nothing, and its holes are asked about next time. */
    private fun markAsked(ask: Ask, now: Long) {
        if (ask.covered.isEmpty()) return
        cache.put(mapOf(HOLES_ASKED to (askedHoles().filterKeys { now - it <= retainMs } + ask.covered.associateWith { now })
            .entries.joinToString(";") { "${it.key},${it.value}" }))
    }

    private fun coverage(start: Long, end: Long): String {
        val ranges = ForecastTherapy.read(listOf(cache)).ranges + TherapyRange(start, end)
        val kept = mutableListOf<TherapyRange>()
        ranges.filter { it.end >= end - retainMs && it.end <= end + CLOCK_AHEAD_MS }.sortedBy { it.start }.forEach { range ->
            val last = kept.lastOrNull()
            if (last != null && range.start <= last.end) kept[kept.lastIndex] = TherapyRange(last.start, maxOf(last.end, range.end))
            else kept += range
        }
        return kept.joinToString(";") { "${maxOf(it.start, end - retainMs)},${it.end}" }
    }

    companion object {
        const val READINGS = "readings"
        const val TREATMENTS = "treatments"
        const val LOOP = "loop"
        const val THERAPY_COVERAGE = "therapy:coverage"
        const val BASAL_PROFILES = "therapy:profiles"
        const val CARELINK_EXPORT = "carelink:export"
        const val CARELINK_DEVICE = "carelink:device"
        const val CARELINK_NOTES = "carelink:notes"
        // A new name since 0.1.48: the old list held suspends that were none, and one answer fills this again.
        const val CARELINK_SUSPENDS = "carelink:stops"
        private const val CARELINK_CONFIG = "carelink:config"
        private const val CARELINK_SESSION = "carelink:session"
        const val DAY_MS = 24 * 3_600_000L
        private const val CLOCK_AHEAD_MS = 5 * 60_000L
        /** How long after a meal its carbs may still be entered: a fetch after a gap looks this much further back. */
        private const val LATE_ENTRY_MS = 3 * 3_600_000L
        private const val NIGHTSCOUT_BACKFILL_MS = 5 * DAY_MS
        /** Hole starts already asked about, with when: "start,askedAt;…". */
        const val HOLES_ASKED = "holes:asked"
        private const val HOLE_RETRY_MS = 30 * 60_000L

        /**
         * Whether a hole that starts at [start] is left alone this time: it was asked about at [askedAt] and less
         * than a quarter of its age (at least half an hour) has passed since. A two-hour-old hole is tried every
         * half hour, a day-old one every six hours.
         */
        fun holeWaits(start: Long, askedAt: Long?, now: Long): Boolean =
            askedAt != null && now - askedAt < maxOf(HOLE_RETRY_MS, (now - start) / 4)

        /** The holes inside the kept readings, oldest first, as (last reading before, first reading after). */
        fun holes(readings: List<GlucoseReading>, now: Long): List<Pair<Long, Long>> =
            readings.map { it.timeMillis }.filter { it <= now }.distinct().sorted().zipWithNext()
                .filter { (before, after) -> after - before > GlucoseHistory.GAP_MS }

        /**
         * Where to ask again from when the cache has a hole, or the newest reading has fallen
         * behind [now] by more than one sample. Null when the series is empty or continuous:
         * an empty cache is a first run, and a history that simply does not start at the
         * beginning of the retain window is not a hole.
         */
        fun refetchFrom(readings: List<GlucoseReading>, now: Long): Long? {
            val times = readings.map { it.timeMillis }.filter { it <= now }.distinct().sorted()
            if (times.isEmpty()) return null
            var previous = times.first()
            for (time in times.drop(1)) {
                if (time - previous > GlucoseHistory.GAP_MS) return previous
                previous = time
            }
            if (now - previous > GlucoseHistory.GAP_MS) return previous
            return null
        }

        /** One reading per timestamp, newest data wins, nothing older than [retainMs]. */
        fun merge(old: List<GlucoseReading>, fresh: List<GlucoseReading>, now: Long, retainMs: Long = DAY_MS) =
            (old + fresh)
                .associateBy { it.timeMillis }
                .values
                .filter { now - it.timeMillis <= retainMs }
                .sortedBy { it.timeMillis }
    }
}
