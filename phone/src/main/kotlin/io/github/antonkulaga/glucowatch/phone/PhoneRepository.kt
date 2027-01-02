package io.github.antonkulaga.glucowatch.phone

import glucowatch.core.distinctRows
import android.content.Context
import android.content.SharedPreferences
import android.security.NetworkSecurityPolicy
import android.os.SystemClock
import android.util.Log
import glucowatch.core.CacheFormat
import glucowatch.core.CombinedSourceSync
import glucowatch.core.ConnectionLights
import glucowatch.core.ConnectionStatus
import glucowatch.core.ExportCsv
import glucowatch.core.ExportLog
import glucowatch.core.ExportRow
import glucowatch.core.DebugDefaults
import glucowatch.core.ForecastLog
import glucowatch.core.GlucoseReport
import glucowatch.core.SyncSource
import glucowatch.core.DemoData
import glucowatch.core.DexcomNotification
import glucowatch.core.ExportWindow
import glucowatch.core.GlucoseReading
import glucowatch.core.LoopStatus
import glucowatch.core.NightscoutAddress
import glucowatch.core.OnnxPredictor
import glucowatch.core.ForecastReviewer
import glucowatch.core.GlucoseDaoPredictor
import glucowatch.core.HuggingFaceModel
import glucowatch.core.LoggedTreatments
import glucowatch.core.Prediction
import glucowatch.core.Predictors
import glucowatch.core.SourceSync
import glucowatch.core.SyncCache
import glucowatch.core.Treatment
import glucowatch.core.link.LinkCrypto
import glucowatch.core.link.LinkSnapshot
import glucowatch.core.link.LinkSource
import glucowatch.core.link.PhoneLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.util.Base64

/** What the phone screen shows and what it relays. */
data class PhoneState(
    val settings: PhoneSettings,
    val readings: List<GlucoseReading>,
    val treatments: List<Treatment>,
    val loop: LoopStatus?,
    val lastError: String?,
    val lastFetchMillis: Long,
    val therapy: glucowatch.core.ForecastTherapy = glucowatch.core.ForecastTherapy(),
) {
    val latest get() = readings.lastOrNull()
}

/**
 * Fetches the phone's own source through [SourceSync] and keeps a day of it, like the watch does.
 * The visible dashboard and a watch's sync trigger fetches; there is no background polling job.
 */
class PhoneRepository(context: Context) {
    private val appContext = context.applicationContext
    private val settingsStore = PhoneSettingsStore(context)
    private val modelStore = PhoneModelStore(context)
    private val cache = context.applicationContext.getSharedPreferences("cache", Context.MODE_PRIVATE)
    private val carelink = PhoneCareLinkStore(context)
    private val watchWork = watchWork(appContext)

    fun state(): PhoneState {
        val settings = settingsStore.load()
        val now = System.currentTimeMillis()
        // Made-up numbers only when the person chose demo data (D23); a fresh install has none at all.
        val demo = settings.demo
        val unconnected = !settings.connected
        // One copy of the cache for everything: read key by key, a source switched in between would mix two accounts.
        val values = cache.all
        val combined = CombinedSourceSync.read(syncCache(settings, values = values), settings.extras.map { syncCache(settings, it, values) })
        return PhoneState(
            settings = settings,
            readings = if (demo) DemoData.readings(now, HISTORY_HOURS) else if (unconnected) emptyList() else combined.readings,
            treatments = if (demo) DemoData.treatments(now, HISTORY_HOURS) else if (unconnected) emptyList() else combined.treatments,
            loop = if (demo) DemoData.loopStatus(now) else if (unconnected) null else combined.loop,
            lastError = listOfNotNull(
                notificationProblem(settings, combined.readings.lastOrNull(), now),
                cached(settings, "error", values).takeIf { values[PLAN] == settings.configurationKey }?.ifEmpty { null },
            ).joinToString("\n").ifEmpty { null },
            lastFetchMillis = cached(settings, "fetchedAt", values).toLongOrNull() ?: 0L,
            therapy = combined.therapy,
        )
    }

    /**
     * The carbohydrate entries each connected source holds in its live cache, as meal entries under that source's own
     * account key (D41). Only the accounts in use now are read. Demo data's meals stand in as a Nightscout site's.
     */
    fun liveMeals(settings: PhoneSettings = settingsStore.load(), now: Long = System.currentTimeMillis()): List<glucowatch.core.MealEntry> {
        if (settings.demo) return glucowatch.core.MealGathering.source(glucowatch.core.MealSource.NIGHTSCOUT, settings.keyOf(LinkSource.DEMO), DemoData.treatments(now, HISTORY_HOURS))
        if (!settings.connected) return emptyList()
        return (listOf(settings.source) + settings.extras).flatMap { of ->
            val place = mealPlace(of) ?: return@flatMap emptyList()
            glucowatch.core.MealGathering.source(place, settings.keyOf(of), CacheFormat.decodeTreatments(syncCache(settings, of).get(SourceSync.TREATMENTS).orEmpty()))
        }
    }

    private fun mealPlace(of: LinkSource) = when (of) {
        LinkSource.NIGHTSCOUT -> glucowatch.core.MealSource.NIGHTSCOUT
        LinkSource.CARELINK -> glucowatch.core.MealSource.PUMP
        else -> null
    }

    /**
     * Every meal entry the phone holds now for the accounts in use: the sources' live caches, and [stored] history
     * rows where no live cache was refreshed (see [glucowatch.core.MealGathering.merged]). The intervals are each
     * account's own record of what it fetched successfully, so they hold offline too. The phone's log is not in it.
     */
    fun meals(settings: PhoneSettings, stored: List<ExportRow>, now: Long = System.currentTimeMillis()): List<glucowatch.core.MealEntry> {
        val refreshed = if (settings.demo || !settings.connected) emptyMap() else (listOf(settings.source) + settings.extras).mapNotNull { of ->
            mealPlace(of)?.let { place -> place to glucowatch.core.ForecastTherapy.read(listOf(syncCache(settings, of))).ranges.map { it.start..it.end } }
        }.toMap()
        return glucowatch.core.MealGathering.merged(liveMeals(settings, now), glucowatch.core.MealGathering.stored(stored, PhoneMeals.account(settings)), refreshed)
    }

    /**
     * Fetches unless the last fetch for this account is younger than [maxAgeMs]. Never throws. [trigger] names what
     * asked, for the refresh log ([PhoneFetchLog]).
     */
    suspend fun refresh(maxAgeMs: Long = 0, trigger: String = "app"): PhoneState = fetch(maxAgeMs, trigger).also { freshForExtras(); repairHistoryLater() }

    /**
     * The full build's extras (D17) hear of each refresh, off this call: a bridge to another watch (Garmin) sends
     * what the phone link would. The free build has none.
     */
    private fun freshForExtras() {
        val extras = io.github.antonkulaga.glucowatch.extras.PhoneExtras.all
        if (extras.isEmpty()) return
        // One telling at a time: a refresh that lands while the extras still work on the last one is not queued.
        if (!tellingExtras.compareAndSet(false, true)) return
        Thread {
            try { extras.forEach { extra -> runCatching { extra.onFreshData(appContext) { snapshot(it) } } } }
            finally { tellingExtras.set(false) }
        }.start()
    }

    /**
     * The warnings come after the lock is free: their forecast takes seconds, and a watch or a new reading may be waiting.
     * They run even when the caller is gone, as when the person closes the screen during a refresh.
     */
    private suspend fun fetch(maxAgeMs: Long, trigger: String = "app"): PhoneState = try { fetchOnly(maxAgeMs, trigger) }
        finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { warn() } }

    /** One at a time, each on what the phone holds by then, so an older state never comes after a newer one. */
    private fun warn() = synchronized(warning) { PhoneAlerts.evaluate(appContext, state()) }

    private suspend fun fetchOnly(maxAgeMs: Long, trigger: String): PhoneState = lock.withLock {
        withContext(Dispatchers.IO) {
            modelStore.prepareDefault()
            val settings = settingsStore.load()
            val now = System.currentTimeMillis()
            val before = state()
            val switched = cache.getString(ACCOUNT, null) != settings.accountKey
            val recent = !switched && cache.getString(PLAN, null) == settings.configurationKey &&
                now - (cached(settings, "fetchedAt").toLongOrNull() ?: 0L) < maxAgeMs
            val fetching = settings.source != LinkSource.DEMO && !recent
            // Preserve any retained observations before a new fetch trims the rolling cache. Without a fetch
            // nothing changed since the last archive, and a watch asks every few minutes.
            if (fetching || switched) archiveAvailable(before)
            if (switched) {
                cleared.incrementAndGet()
                store(settings) { clear() }
            }
            when {
                !fetching -> Unit
                else -> {
                    val prefixes = settings.extras.map { prefix(settings, it) }
                    store(settings) {
                        cache.all.keys.filter { it.startsWith(EXTRA) && prefixes.none(it::startsWith) }.forEach(::remove)
                    }
                    fun selected(of: LinkSource) = SyncSource(settings.label(of), settings.account(of, carelink)!!,
                        syncCache(settings, of), problem(settings, of))
                    val primary = if (settings.usesDexcomNotifications) null else selected(settings.source)
                    val extras = settings.extras.associateWith(::selected)
                    val failures = CombinedSourceSync(retainMs = HISTORY_MS, includeProfiles = settings.predictorId == OnnxPredictor.ID)
                        .failures(primary, extras.values.toList(), CHART_HOURS, now)
                    fun failure(of: SyncSource?) = failures.firstOrNull { it.first === of }?.second
                    store(settings) {
                        putString("error", failures.joinToString("\n") { (source, message) -> "${source.label}: $message" }.ifEmpty { null })
                        // Kept per source, so each Connect card can say which connection failed.
                        putString(SOURCE_ERROR, failure(primary))
                        extras.forEach { (of, source) -> putString(prefix(settings, of) + SOURCE_ERROR, failure(source)) }
                        // When each source itself was asked, so a source added later is not judged by the others' fetch.
                        if (primary != null) putLong(SOURCE_FETCHED, now)
                        extras.keys.forEach { of -> putLong(prefix(settings, of) + SOURCE_FETCHED, now) }
                        putLong("fetchedAt", now)
                        putString(PLAN, settings.configurationKey)
                    }
                }
            }
            val after = if (fetching || switched) state().also(::archiveAvailable) else before
            if (fetching) (LinkSource.CARELINK in settings.extras + settings.source).let { used ->
                PhoneFetchLog.recordCareLink(appContext, if (used) hash(settings.keyOf(LinkSource.CARELINK)) else null,
                    if (used) syncCache(settings, LinkSource.CARELINK).get(SourceSync.CARELINK_NOTES) else null, now)
            }
            // One line per fetch that went to the source, written inside it: the log wakes nothing by itself.
            if (fetching) PhoneFetchLog.record(appContext, trigger, after, now)
            after
        }
    }

    fun clearCache() {
        cleared.incrementAndGet()
        cache.edit().clear().apply()
        PhoneFetchLog.forgetCareLink(appContext)
    }

    /**
     * Changes the configured source under the fetch/listener lock. When requested, glucose already
     * on the chart is moved to the new account cache; treatments and connection state are fetched
     * anew from the selected sources. Old fetches and notification callbacks cannot write across
     * this transaction because they use this lock and [store]'s configuration guard.
     */
    suspend fun changeSettings(new: PhoneSettings, keepGlucoseHistory: Boolean, updateLogin: (() -> Unit)? = null) = lock.withLock {
        val old = settingsStore.load()
        // Config imports replace a pump session under the same lock as source fetches.
        updateLogin?.invoke()
        if (old.accountKey == new.accountKey) {
            settingsStore.save(new)
            return@withLock
        }
        val history = if (keepGlucoseHistory && old.source != LinkSource.DEMO && new.source != LinkSource.DEMO) {
            CombinedSourceSync.read(syncCache(old), emptyList()).readings
        } else emptyList()
        settingsStore.save(new)
        cleared.incrementAndGet()
        cache.edit().clear().putString(ACCOUNT, new.accountKey).apply()
        if (history.isNotEmpty()) {
            syncCache(new).put(mapOf(SourceSync.READINGS to CacheFormat.encodeReadings(history)))
        }
    }

    /** Uses the same lock and account guard as remote fetches; a queued callback cannot cross a source switch. */
    /** True when [reading] was stored as a new reading. */
    suspend fun acceptNotification(settings: PhoneSettings, packageName: String, reading: GlucoseReading?): Boolean =
        keepNotification(settings, packageName, reading).also { if (it) warn() }

    private suspend fun keepNotification(settings: PhoneSettings, packageName: String, reading: GlucoseReading?): Boolean = lock.withLock {
        if (!settings.usesDexcomNotifications || settingsStore.load().configurationKey != settings.configurationKey ||
            !DexcomNotificationService.hasAccess(appContext)) return@withLock false
        if (cache.getString(ACCOUNT, null) != settings.accountKey) { cleared.incrementAndGet(); store(settings) { clear() } }
        val origin = cached(settings, "notificationPackage")
        if (origin.isNotEmpty() && origin != packageName) {
            store(settings) { putString("notificationError", "More than one G6 app is sending readings. Keep Quick Glance enabled in only one app.") }
            return@withLock false
        }
        if (reading == null) {
            val message = "G6 notification has no readable current glucose. Check Quick Glance in the G6 app."
            if (cached(settings, "notificationError") != message) store(settings) { putString("notificationError", message) }
            return@withLock false
        }
        val now = System.currentTimeMillis()
        if (now - reading.timeMillis > DexcomNotification.MAX_AGE_MS) return@withLock false
        val sourceCache = syncCache(settings)
        val previous = CacheFormat.decodeReadings(sourceCache.get(SourceSync.READINGS).orEmpty())
        // Before the archive: a repaint of the same notification is no new reading and changes nothing to keep.
        if (!DexcomNotification.isNew(reading, previous.lastOrNull())) return@withLock false
        archiveAvailable(state())
        sourceCache.put(mapOf(SourceSync.READINGS to CacheFormat.encodeReadings(
            SourceSync.merge(previous, listOf(reading), now, HISTORY_MS))))
        store(settings) {
            putString("notificationPackage", packageName)
            remove("notificationError")
        }
        archiveAvailable(state())
        true
    }

    private fun notificationProblem(settings: PhoneSettings, latest: GlucoseReading?, now: Long): String? {
        if (!settings.usesDexcomNotifications) return null
        return when {
            !DexcomNotificationService.hasAccess(appContext) -> "Allow GlucoPhone notification access in Connect."
            cached(settings, "notificationError").isNotEmpty() -> cached(settings, "notificationError")
            latest == null -> "Waiting for the next G6 notification. Enable Quick Glance in the G6 app; this can take five minutes."
            now - latest.timeMillis > DexcomNotification.MAX_AGE_MS -> "No recent G6 notification. Check the G6 app and notification access."
            else -> null
        }
    }

    /** Why the last [forecast] gave none, in words for Home (Livia, 2026-12-21: the phone "gets sometimes stuck without prediction"); null when it gave one. */
    @Volatile var forecastProblem: String? = null
        private set

    fun forecast(state: PhoneState, horizonMinutes: Int, allowFallback: Boolean = true): Prediction? {
        forecastProblem = null
        val latest = state.latest ?: return null
        val age = (System.currentTimeMillis() - latest.timeMillis) / 60_000L
        if (age > 15) { forecastProblem = "No forecast: the newest reading is $age min old."; return null }
        val predictor = predictor(state, allowFallback)
        // The same question gets the same answer without running the model again: Home, the warnings and each watch
        // ask separately, and an imported model takes seconds on a phone. The key holds everything the model reads,
        // itself and not a hash of it, so a corrected or restored earlier reading is another question.
        val now = System.currentTimeMillis()
        val log = (predictor as? GlucoseDaoPredictor)?.let { forecastLog(state, "carbs" in it.contract.futureChannels, now) }
        val key = ForecastKey(state.settings.accountKey, state.settings.configurationKey, state.settings.predictorId, predictor, horizonMinutes, state.readings, log, state.therapy)
        synchronized(forecasts) { forecasts.firstOrNull { it.first == key } }?.let { return it.second }
        // A forecast that failed is not kept: the next call tries again, as before.
        if (predictor == null) { forecastProblem = "No forecast: the imported model is not ready."; return null }
        val called = SystemClock.elapsedRealtime()
        // Read again once this caller has the model to itself, so another caller's run is not counted here.
        var cpu = android.os.Process.getElapsedCpuTime()
        val ran = { tookMs: Long -> modelRuns.add(glucowatch.core.ModelRuns.Run((SystemClock.elapsedRealtime() - called - tookMs).coerceAtLeast(0L), tookMs,
            android.os.Process.getElapsedCpuTime() - cpu, Runtime.getRuntime().availableProcessors(),
            appContext.getSystemService(android.os.PowerManager::class.java).isInteractive)) }
        return predictor.let { runCatching {
            slowDown(listOf(state.readings, state.treatments, state.settings.predictorId), ran)
            val minutes = if (state.settings.predictorId == OnnxPredictor.ID) minOf(horizonMinutes, it.defaultHorizonMinutes) else horizonMinutes
            if (it is GlucoseDaoPredictor) synchronized(it) {
                cpu = android.os.Process.getElapsedCpuTime(); it.onRun = ran
                it.predict(state.readings, log!!.treatments, minutes, state.therapy, log.plan, madeAt = now, owner = state.settings.accountKey)
            }
                else it.predict(state.readings, minutes)
        }
            .onFailure { Log.w(TAG, "Predictor ${state.settings.predictorId} failed", it); forecastProblem = "No forecast: the model failed (${it.message ?: it.javaClass.simpleName})." }
            .getOrNull().also { made ->
                if (made == null && forecastProblem == null) forecastProblem = glucowatch.core.ForecastStart.needs(it.id)
            } }?.let(::present)?.also { made ->
                synchronized(forecasts) { forecasts.addLast(key to made); while (forecasts.size > 6) forecasts.removeFirst() }
            }
    }

    private fun predictor(state: PhoneState, allowFallback: Boolean) =
        if (state.settings.predictorId == OnnxPredictor.ID) modelStore.predictor() ?: if (allowFallback) Predictors.byId(glucowatch.core.ForecastStart.BUILT_IN) else null
        else Predictors.byId(state.settings.predictorId)

    /**
     * The last finished forecast by the same model for the same sources, made from the reading before the latest one, or from the latest with older
     * doses; ready to send in place of a current one, with how many minutes before the latest reading it starts. Null when there is none.
     */
    private fun earlierForecast(state: PhoneState, horizonMinutes: Int): Pair<Long, Prediction>? {
        val latest = state.latest ?: return null
        val predictor = predictor(state, true)
        return synchronized(forecasts) { forecasts.toList() }.asReversed().mapNotNull { (key, made) ->
            val origin = key.readings.lastOrNull() ?: return@mapNotNull null
            if (key.configuration != state.settings.configurationKey || key.predictorId != state.settings.predictorId || key.model !== predictor || key.horizon != horizonMinutes ||
                !glucowatch.core.link.EarlierForecast.drawable(origin.timeMillis, origin.mgdl, state.readings)) null else origin to made
        }.maxByOrNull { it.first.timeMillis }?.let { (origin, made) -> (latest.timeMillis - origin.timeMillis) / 60_000L to glucowatch.core.link.EarlierForecast.carry(made, origin) }
    }

    /** Debug builds only: `files/forecast-takes-ms` makes each run of a model take that long, to try a slow phone on an emulator. */
    private fun slowDown(input: Any, ran: (Long) -> Unit) {
        if (!BuildConfig.DEBUG) return
        val ms = appContext.filesDir.resolve("forecast-takes-ms").takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: return
        // Once for the same input, whatever length is asked for, as a real model runs.
        synchronized(slowed) { if (slowed[0] == input) return; Thread.sleep(ms); slowed[0] = input; ran(ms) }
    }

    /** [model] is compared by identity (a predictor has no equality of its own): a model loaded again is another one. */
    private class ForecastKey(val account: String, val configuration: String, val predictorId: String, val model: glucowatch.core.GlucosePredictor?, val horizon: Int,
                              val readings: List<GlucoseReading>, val log: ForecastLog?, val therapy: glucowatch.core.ForecastTherapy) {
        override fun equals(other: Any?) = other is ForecastKey && account == other.account && predictorId == other.predictorId &&
            model === other.model && horizon == other.horizon && log == other.log && therapy == other.therapy && readings == other.readings
        override fun hashCode() = account.hashCode() * 31 + horizon
    }

    /**
     * What the forecast model is given: the source's treatments and the meals and insulin logged on this phone,
     * a meal both have counted once ([LoggedTreatments]). The logged entries reach only the model; they are
     * never added to [PhoneState.treatments], which the watch receives.
     *
     * An entry logged since the latest reading is not left until the next one arrives: its carbohydrates are
     * announced to a model that takes announced meals ([announceCarbs]), and count at the latest reading otherwise
     * ([LoggedTreatments.forForecast]).
     */
    private fun forecastLog(state: PhoneState, announceCarbs: Boolean, now: Long = System.currentTimeMillis()): ForecastLog =
        LoggedTreatments.forForecast(state.treatments,
            FoodLog(appContext).all().map { Treatment(it.timeMillis, insulin = it.insulin, carbs = it.carbs, insulinKind = it.insulinKind) },
            state.latest?.timeMillis, now, announceCarbs)

    /** The name a stored forecast should keep: the GlucoseDao label when one was imported. */
    fun present(prediction: Prediction): Prediction {
        val repo = modelStore.origin?.substringBefore(" ·")?.takeIf { '/' in it }
        val label = when {
            prediction.modelId == OnnxPredictor.ID && repo != null -> HuggingFaceModel.choiceLabel(repo)
            prediction.modelId == OnnxPredictor.ID -> "Imported model"
            else -> ForecastReviewer.title(prediction.modelId)
        }
        return if (label == prediction.modelId) prediction else prediction.copy(modelId = label)
    }

    /**
     * G6 notifications only carry the latest value. When a Dexcom login is saved, a hole in that series is filled
     * from Share, which is where the official app uploads the points it recovered after the transmitter was out of
     * range. A Share failure leaves the notification points as they are.
     *
     * Off the caller, one at a time, and with the lock held only to read the series and to merge the answer: a
     * watch's sync, a new notification and the screen never wait for Dexcom. Share serves one day, so only a hole
     * that ends within it is asked for, and the same holes at most every [REPAIR_AGAIN_MS] (Share may not have them).
     */
    private fun repairHistoryLater() {
        val settings = settingsStore.load()
        if (!settings.usesDexcomNotifications || settings.username.isBlank() || settings.password.isBlank()) return
        val identity = repairIdentity(settings)
        if (!repairing.compareAndSet(false, true)) return
        Thread {
            try {
                val now = System.currentTimeMillis()
                val source = syncCache(settings)
                var generation = -1L
                var filledHoles = false
                val seed = runBlocking { lock.withLock {
                    generation = cleared.get()
                    if (repairIdentity(settingsStore.load()) != identity) return@withLock null
                    val old = source.get(SourceSync.READINGS).orEmpty()
                    val holes = recoverableHoles(CacheFormat.decodeReadings(old), now)
                    val tried = identity + "|" + generation + "|" + holes
                    if (holes.isEmpty() || (repairTried?.first == tried && now - repairTried!!.second in 0 until REPAIR_AGAIN_MS)) return@withLock null
                    repairTried = tried to now
                    old
                } } ?: return@Thread
                // The request works on a copy of the series; the login's session is read from the cache as it is.
                val fetched = HashMap<String, String?>()
                val scratch = object : SyncCache {
                    override fun get(key: String) = if (key == SourceSync.READINGS) seed else source.get(key)
                    override fun put(values: Map<String, String?>) { fetched.putAll(values) }
                }
                SourceSync(scratch, retainMs = HISTORY_MS).fetch(settings.account(LinkSource.SHARE, carelink)!!, CHART_HOURS, now)
                val filled = CacheFormat.decodeReadings(fetched[SourceSync.READINGS] ?: return@Thread)
                runBlocking { lock.withLock {
                    // Settings that moved on get nothing of the old account's; readings that arrived meanwhile stay.
                    // A cache cleared since the series was read (history cleared, another account, even one that came
                    // back to this login) takes nothing of what was read before it.
                    if (repairIdentity(settingsStore.load()) != identity || cleared.get() != generation) return@withLock
                    val latest = CacheFormat.decodeReadings(source.get(SourceSync.READINGS).orEmpty())
                    source.put(fetched.filterKeys { it != SourceSync.READINGS } + (SourceSync.READINGS to
                        CacheFormat.encodeReadings(SourceSync.merge(filled, latest, System.currentTimeMillis(), HISTORY_MS))))
                    archiveAvailable(state())
                    filledHoles = true
                } }
                if (filledHoles) warn()
            } catch (e: Exception) {
                Log.w(TAG, "Dexcom Share backfill failed", e)
            } finally { repairing.set(false) }
        }.start()
    }

    /**
     * Whose history a repair fills: every G6 notification login shares one configuration key, so the Share login is
     * part of it, as a digest (never the login itself). A repair in flight when the login changed is dropped.
     */
    private fun repairIdentity(settings: PhoneSettings) = settings.configurationKey + "|" +
        DebugDefaults.fingerprint(settings.region.name + "\u0000" + settings.username + "\u0000" + settings.password)

    /** How far the phone forecasts now: the person's chosen length, held to what the selected predictor supports. */
    fun defaultForecastMinutes(state: PhoneState): Int = glucowatch.core.ForecastLength.minutes(
        state.settings.forecastMinutes,
        if (state.settings.predictorId == OnnxPredictor.ID) modelStore.predictor()?.defaultHorizonMinutes else null)

    /**
     * For a watch's sync: what the phone holds, with a forecast from the phone's model if asked. A current reading is sent
     * at once, and the sources are asked after it ([glucowatch.core.link.WatchAnswer]); insulin that comes in with that refresh
     * reaches the watch with its next sync. Without a current reading the fetch comes first, for a limited time.
     * [connectedAt] is when the watch's connection was taken, in elapsed time. With [earlier] a current forecast is waited for only
     * briefly and the last finished one goes in its place, marked as such ([glucowatch.core.link.EarlierForecast]); without it, as
     * for an extra whose watch knows no such mark, a late forecast is left out.
     */
    fun snapshot(horizonMinutes: Int, connectedAt: Long = SystemClock.elapsedRealtime(), earlier: Boolean = false): LinkSnapshot {
        // fetch, not refresh: an extra builds its message from this snapshot, so telling the extras of fresh data
        // from here would have them ask for a snapshot again, without end (seen with the Garmin simulator, 2026-12-12).
        // A hole in the G6 notification history is filled after the answer ([repairHistoryLater]).
        val read = SystemClock.elapsedRealtime()
        val started = System.currentTimeMillis()
        fun left(until: Long) = (connectedAt + until - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        val held = glucowatch.core.link.WatchAnswer.fromHeld(state().latest?.timeMillis, started)
        val round = watchWork.start({ runBlocking { fetchOnly(FRESH_MS, "watch") } }, { warn(); repairHistoryLater() })
        try {
            val fetched = !held && finished(round.fetch, left(glucowatch.core.link.WatchAnswer.FETCH_UNTIL_MS))
            var before: Long? = null
            val (state, forecasted, snapshot) = glucowatch.core.link.WatchAnswer.consistent({ settingsStore.load().configurationKey to cleared.get() }, ::state) { state, first ->
                val settings = state.settings
                // The watch asks for as much as it can draw; the person's chosen length on the phone caps it, so the
                // watch shows the same window as the phone's chart.
                var forecasted = true; before = null
                val forecast = if (horizonMinutes <= 0 || state.readings.isEmpty()) null else if (!first) null.also { forecasted = false } else {
                    val minutes = minOf(horizonMinutes, defaultForecastMinutes(state))
                    // Not stopped when the answer goes without it: the next answer has it.
                    val asked = watchWork.forecast({ state().let { now -> now.latest == state.latest && now.settings.configurationKey == settings.configurationKey } }) {
                        watchForecast(state, minutes)
                    }
                    val limit = left(glucowatch.core.link.WatchAnswer.FORECAST_UNTIL_MS)
                    forecasted = finished(asked, if (earlier) minOf(limit, glucowatch.core.link.WatchAnswer.FORECAST_BRIEFLY_MS) else limit)
                    if (forecasted) runCatching { asked.get() }.getOrNull()
                    else if (earlier) earlierForecast(state, minutes)?.also { before = it.first }?.second else null
                }
                // The phone keeps two weeks for its own chart; the watch caches a day, so send it a day.
                // That keeps the Bluetooth message the size it always was.
                val dayAgo = System.currentTimeMillis() - SourceSync.DAY_MS
                Triple(state, forecasted, LinkSnapshot(
                    upstream = LinkCrypto.sha256(settings.configurationKey.toByteArray()).copyOf(12).let(Base64.getEncoder()::encodeToString),
                    sourceLabel = settings.sourceLabel,
                    readings = state.readings.filter { it.timeMillis >= dayAgo },
                    treatments = state.treatments.filter { it.timeMillis >= dayAgo },
                    loop = state.loop,
                    forecast = forecast,
                    error = state.lastError.takeIf { settings.source != LinkSource.DEMO },
                ))
            }
            // Only the answer that is sent: one thrown away for a switched source leaves no line.
            if (!state.settings.demo) PhoneFetchLog.record(appContext, "answer", state, started,
                steps = glucowatch.core.link.WatchAnswer.steps(connectedAt, read, SystemClock.elapsedRealtime(), held, fetched, forecasted, asked = horizonMinutes > 0, earlierMinutes = before) + modelRuns.take())
            return snapshot
        } finally { round.answered() }
    }

    /** Whether [work] ended within [waitMs]; how it ended is in the refresh log and the state. */
    private fun finished(work: java.util.concurrent.Future<*>, waitMs: Long): Boolean = try {
        work.get(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS); true
    } catch (_: java.util.concurrent.TimeoutException) { false } catch (_: java.util.concurrent.ExecutionException) { true }

    /**
     * The forecast for a watch's sync. A watch asks every few minutes, and every minute while a reading is late;
     * [forecast] runs the model once for the same readings, treatments and model, whoever asks.
     */
    private fun watchForecast(state: PhoneState, horizonMinutes: Int): Prediction? = forecast(state, horizonMinutes)

    /** The last fetch's failure for [of], only while it belongs to the current settings. */
    private fun sourceError(settings: PhoneSettings, of: LinkSource): String? =
        cached(settings, prefix(settings, of) + SOURCE_ERROR).takeIf { cache.getString(PLAN, null) == settings.configurationKey }?.ifEmpty { null }

    /** When [of] itself was last fetched under the current settings, 0 for never. */
    private fun sourceFetched(settings: PhoneSettings, of: LinkSource): Long =
        cached(settings, prefix(settings, of) + SOURCE_FETCHED).toLongOrNull()
            ?.takeIf { cache.getString(PLAN, null) == settings.configurationKey } ?: 0L

    /** The lamp on Connect → Sensor. */
    fun sensorStatus(state: PhoneState, now: Long = System.currentTimeMillis()): ConnectionStatus {
        val settings = state.settings
        val notifications = settings.usesDexcomNotifications
        // Set up and allowed, but no G6 notification has come yet: that is settling, not a fault.
        if (notifications && state.latest == null && DexcomNotificationService.hasAccess(appContext) &&
            cached(settings, "notificationError").isEmpty()
        ) return ConnectionStatus(glucowatch.core.Light.YELLOW,
            "G6 notifications: waiting for the first one. Enable Quick Glance in the G6 app; this can take five minutes.")
        return ConnectionLights.sensor(
            demo = settings.source == LinkSource.DEMO,
            label = if (notifications) "G6 notifications" else settings.label(settings.source),
            problem = if (notifications) null else problem(settings, settings.source),
            error = if (notifications) notificationProblem(settings, state.latest, now) else sourceError(settings, settings.source),
            // Notifications arrive by themselves; there is no fetch to wait for.
            lastFetchMillis = if (notifications) now else state.lastFetchMillis,
            latestReadingMillis = state.latest?.timeMillis,
            now = now,
        )
    }

    /**
     * The lamp on Connect → Pump: each source insulin comes from, by its own last fetch. A main source
     * that carries insulin (Nightscout, CareLink) counts too, so choosing it alone does not leave the lamp off.
     */
    fun pumpStatus(state: PhoneState): ConnectionStatus {
        val settings = state.settings
        val insulin = listOf(settings.source).filter { it in PhoneSettings.THERAPY_SOURCES } + settings.extras
        return ConnectionLights.pump(insulin.map { of ->
            ConnectionLights.Pump(settings.label(of), problem(settings, of) ?: sourceError(settings, of), sourceFetched(settings, of))
        })
    }

    private fun problem(settings: PhoneSettings, of: LinkSource): String? = when (of) {
        LinkSource.DEMO -> null
        LinkSource.SHARE -> "Enter the Dexcom username and password".takeIf { settings.username.isBlank() || settings.password.isBlank() }
        LinkSource.CARELINK -> "Sign in to CareLink in Connect".takeIf {
            settings.carelinkAccount.isEmpty() || carelink.load()?.subject != settings.carelinkAccount
        }
        LinkSource.NIGHTSCOUT -> {
            val url = settings.nightscoutUrl
            if (url.isBlank()) "Enter the Nightscout address"
            else runCatching { NightscoutAddress.parse(url) }.fold(
                onSuccess = { address ->
                    val host = java.net.URI(address.baseUrl).host
                    "Use an https:// Nightscout address".takeIf {
                        address.baseUrl.startsWith("http://") && !NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(host)
                    }
                },
                onFailure = { it.message },
            )
        }
    }

    /** Same rule as the watch: data belongs to one [PhoneSettings.accountKey], a late write for another is dropped. */
    /** The account and the value come from one copy of the cache, so another account's value never passes as this one's. */
    private fun cached(settings: PhoneSettings, key: String, values: Map<String, *> = cache.all): String =
        if (values[ACCOUNT] == settings.accountKey) values[key]?.toString().orEmpty() else ""

    private fun store(settings: PhoneSettings, write: SharedPreferences.Editor.() -> Unit) {
        if (settingsStore.load().configurationKey != settings.configurationKey) return
        cache.edit().apply(write).putString(ACCOUNT, settings.accountKey).apply()
    }

    private fun prefix(settings: PhoneSettings, of: LinkSource): String =
        if (of == settings.source) "" else EXTRA + of.name + ":" +
            hash(settings.keyOf(of)) + ":"

    private fun hash(text: String) = LinkCrypto.sha256(text.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Reads the live cache, or [values], one copy of it, for a state that must not mix two accounts. */
    private fun syncCache(settings: PhoneSettings, of: LinkSource = settings.source, values: Map<String, *>? = null) = object : SyncCache {
        private val prefix = prefix(settings, of)
        override fun get(key: String): String? =
            (values ?: cache.all).let { if (it[ACCOUNT] == settings.accountKey) it[prefix + key] as String? else null }

        override fun put(values: Map<String, String?>) = store(settings) { values.forEach { (key, value) -> putString(prefix + key, value) } }
    }

    /**
     * CareLink and Dexcom rows inside [window], from the caches [refresh] fills. Call it after a
     * refresh, and only once [window] has been accepted. Demo mode has nothing to export.
     */
    suspend fun exportTables(window: ExportWindow): PhoneExport = lock.withLock {
        withContext(Dispatchers.IO) {
            retainedExport(settingsStore.load()).within(window)
        }
    }
    private fun retainedExport(settings:PhoneSettings):PhoneExport {
            val zone = ZoneId.systemDefault()
            if (settings.source == LinkSource.DEMO) return PhoneExport.empty(zone)
            val dexcomReadings = if (settings.source == LinkSource.SHARE) {
                CacheFormat.decodeReadings(syncCache(settings).get(SourceSync.READINGS).orEmpty())
            } else {
                emptyList()
            }
            val dexcomSource = if (settings.dexcomNotifications) ExportRow.SOURCE_DEXCOM_NOTIFICATIONS else ExportRow.SOURCE_DEXCOM_SHARE
            val carelinkOf = when {
                settings.source == LinkSource.CARELINK -> settings.source
                LinkSource.CARELINK in settings.extras -> LinkSource.CARELINK
                else -> null
            }
            val carelinkCache = carelinkOf?.let { syncCache(settings, it) }
            val carelinkReadings = carelinkCache?.get(SourceSync.READINGS)?.let(CacheFormat::decodeReadings).orEmpty()
            val carelinkTreatments = carelinkCache?.get(SourceSync.TREATMENTS)?.let(CacheFormat::decodeTreatments).orEmpty()
            val carelinkLoop = carelinkCache?.get(SourceSync.LOOP)?.let(CacheFormat::decodeLoop)
            val logged = ExportLog.decode(carelinkCache?.get(SourceSync.CARELINK_EXPORT).orEmpty()) +
                ExportLog.decode(carelinkCache?.get(SourceSync.CARELINK_DEVICE).orEmpty())
            val glucose = dexcomReadings.ifEmpty { carelinkReadings }
            val glucoseSource = when {
                dexcomReadings.isNotEmpty() && settings.dexcomNotifications -> "Dexcom G6 notifications"
                dexcomReadings.isNotEmpty() -> "Dexcom Share"
                carelinkReadings.isNotEmpty() -> "CareLink"
                else -> "no cached glucose"
            }
            return PhoneExport(
                carelinkRows = ExportLog.prefer(logged, ExportRow.fromCareLinkCache(carelinkReadings, carelinkTreatments, carelinkLoop)),
                dexcomRows = dexcomReadings.map { ExportRow.fromReading(it, dexcomSource) },
                glucose = glucose,
                glucoseSource = glucoseSource,
                pump = carelinkTreatments,
                zone = zone,
                hasCareLink = carelinkOf != null,
                hasDexcom = settings.source == LinkSource.SHARE,
            )
    }
    private fun availableRows(state:PhoneState):List<ExportRow> {
        val rows=retainedExport(state.settings).rows.toMutableList()
        (listOf(state.settings.source)+state.settings.extras).filter {it==LinkSource.NIGHTSCOUT}.forEach {of->
            val source=syncCache(state.settings,of)
            rows+=ExportRow.fromCareLinkCache(CacheFormat.decodeReadings(source.get(SourceSync.READINGS).orEmpty()),
                CacheFormat.decodeTreatments(source.get(SourceSync.TREATMENTS).orEmpty()),
                CacheFormat.decodeLoop(source.get(SourceSync.LOOP).orEmpty())).map {it.copy(source="nightscout")}
        }
        return rows.distinctRows().sortedBy {it.timeMillis}
    }
    /** Retain successful live observations before the rolling cache expires. No network or demo ingestion. */
    fun archiveAvailable(state:PhoneState=state()) {
        if(state.settings.source==LinkSource.DEMO)return
        val history=ExerciseHistoryStore(appContext)
        if(history.accountKey(settingsStore.load())!=history.accountKey(state.settings))return
        // A watch asks every one to five minutes and each fetch calls this twice, mostly with nothing new. Building two
        // weeks of rows and their digest each time was most of the phone's background work: the cached texts the rows
        // are made from are compared first, which costs nothing while they are the same.
        val signature=archiveSignature(state.settings)
        if(signature==archived)return
        runCatching {
            val rows=availableRows(state); if(rows.isEmpty())return
            val digest=glucowatch.core.Workout.digest(ExportLog.encode(rows).toByteArray(Charsets.UTF_8))
            val prefs=appContext.getSharedPreferences("history-ingestion",Context.MODE_PRIVATE)
            val key=history.accountKey(state.settings)
            if(prefs.getString(key,null)!=digest){history.save(rows,state.settings);prefs.edit().putString(key,digest).apply()}
            prefs.edit().remove("error").putLong("lastSuccess",System.currentTimeMillis()).apply()
            archived=signature
        }.onFailure {
            appContext.getSharedPreferences("history-ingestion",Context.MODE_PRIVATE).edit().putString("error","History could not be saved (${it.javaClass.simpleName}).").apply()
            Log.w(TAG,"Could not retain health history",it)
        }
    }
    /** The account and every cached text [availableRows] reads, the texts themselves: equal means the same rows. */
    private fun archiveSignature(settings:PhoneSettings):Map<String,String?> {
        val parts=listOf(SourceSync.READINGS,SourceSync.TREATMENTS,SourceSync.LOOP,SourceSync.CARELINK_EXPORT,SourceSync.CARELINK_DEVICE)
        return cache.all.filter {(key,_)->key==ACCOUNT||parts.any {key==it||key.endsWith(":"+it)}}.mapValues {it.value as? String}+
            ("\u0000settings" to ExerciseHistoryStore(appContext).accountKey(settings)+"|"+settings.source+"|"+settings.extras+"|"+settings.dexcomNotifications)
    }
    /**
     * What the phone already keeps, without the fetch lock: a fetch holds that for as long as its sources take to
     * answer, and saved history must not wait for them (issue #51). The live cache is read before the archive, since a
     * fetch archives a row before it trims it from the cache: read the other way round, a row could be in neither.
     */
    suspend fun historyRows(from:Long,until:Long,keep:(ExportRow)->Boolean={true}):List<ExportRow> = withContext(Dispatchers.IO) {
        val s=state();val history=ExerciseHistoryStore(appContext);val key=history.accountKey(s.settings)
        val live=if(s.settings.source==LinkSource.DEMO)emptyList()else availableRows(s).filter {it.timeMillis in from until until&&keep(it)}
        val rows=ExportLog.prefer(history.load(s.settings,from,until,keep=keep),live)
        check(history.accountKey(settingsStore.load())==key){"Source changed while reading history."}
        rows
    }

    /** [historyRows] with the rows of imported files at their real moment, for what is shown or counted without the track index. */
    suspend fun placedRows(from:Long,until:Long,keep:(ExportRow)->Boolean={true}):List<ExportRow> {
        val rows=historyRows(from-HistoryClock.DAY,until+HistoryClock.DAY,keep)
        return withContext(Dispatchers.IO) {HistoryClock(appContext,from,until).place(rows).filter {it.timeMillis in from until until}}
    }

    /** What the live cache holds for this time: read it before the stored days, as [historyRows] does. */
    internal fun liveRows(settings: PhoneSettings, from: Long, until: Long): List<ExportRow> = if (settings.source == LinkSource.DEMO) emptyList()
        else availableRows(state().copy(settings = settings)).filter { it.timeMillis in from until until }

    /** A move, under the same lock as refresh: only one device may refresh a CareLink session. */
    fun handOverCareLink(): String? = runBlocking { lock.withLock {
        val token = carelink.take() ?: return@withLock null
        val old = settingsStore.load()
        settingsStore.save(old.copy(carelinkAccount = ""))
        token.encode()
    } }

    companion object {
        private const val TAG = "GlucoPhoneRepo"
        private const val ACCOUNT = "account"
        private const val PLAN = "plan"
        private const val EXTRA = "also:"
        private const val SOURCE_ERROR = "sourceError"
        private const val SOURCE_FETCHED = "sourceFetched"

        /** The watch shows up to this many hours; the phone keeps the same treatment window. */
        private const val CHART_HOURS = 6

        /**
         * How far back the phone's chart can be dragged. Dexcom Share serves a day at a time, so a
         * longer history accumulates over repeated fetches; Nightscout backfills on the first run.
         */
        const val HISTORY_HOURS = 14 * 24
        private const val HISTORY_MS = HISTORY_HOURS * 3_600_000L

        /** A watch that polls every minute while a reading is late still costs at most two fetches a minute. */
        private const val FRESH_MS = 30_000L
        private val tellingExtras = java.util.concurrent.atomic.AtomicBoolean(false)
        private val repairing = java.util.concurrent.atomic.AtomicBoolean(false)
        /** Counts every clearing of the cache, in this process: a repair started before one is dropped at its merge. */
        private val cleared = java.util.concurrent.atomic.AtomicLong()
        /** The holes the last repair asked Share for, and when. */
        @Volatile private var repairTried: Pair<String, Long>? = null
        private const val REPAIR_AGAIN_MS = 30 * 60_000L

        /**
         * Where the series has a hole that ends within the day Dexcom Share serves: each hole's start, or the newest
         * reading when it has fallen behind [now]. A hole wholly older than a day is not listed: Share cannot fill it.
         */
        internal fun recoverableHoles(readings: List<GlucoseReading>, now: Long): List<Long> {
            val times = readings.map { it.timeMillis }.filter { it <= now }.distinct().sorted()
            if (times.isEmpty()) return emptyList()
            val gap = glucowatch.core.GlucoseHistory.GAP_MS
            return (times + now).zipWithNext().filter { (from, until) -> until - from > gap && until > now - SourceSync.DAY_MS }.map { it.first }
        }
        /** The last few forecasts by what they were made from, oldest first; see [forecast]. */
        private val forecasts = ArrayDeque<Pair<ForecastKey, Prediction>>()
        /** What [archiveAvailable] last saved or found saved, in this process. */
        @Volatile private var archived: Map<String, String?>? = null
        private val lock = Mutex()
        private val warning = Any()
        private val modelRuns = glucowatch.core.ModelRuns()
        private val slowed = arrayOfNulls<Any>(1)
        private const val WORK_AWAKE_MS = 120_000L
        @Volatile private var work: glucowatch.core.link.WatchWork? = null
        /** One for the process: each request has a repository of its own. The phone is kept awake while the work waits and runs. */
        private fun watchWork(app: Context) = work ?: synchronized(this) { work ?: glucowatch.core.link.WatchWork {
            val lock = runCatching { app.getSystemService(android.os.PowerManager::class.java)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "GlucoPhone:watch-refresh").apply { setReferenceCounted(false) } }
                .onFailure { Log.w(TAG, "No wake lock for the work after a watch's request", it) }.getOrNull()
            object : glucowatch.core.link.WatchWork.Hold {
                override fun renew() { runCatching { lock?.acquire(WORK_AWAKE_MS) } }
                override fun release() { runCatching { lock?.release() } }
            }.also { it.renew() }
        }.also { work = it } }
    }
}

/** What an export writes. Glucose for the PDF is Dexcom when that is the chart source, otherwise CareLink. */
data class PhoneExport(
    val carelinkRows: List<ExportRow>,
    val dexcomRows: List<ExportRow>,
    val glucose: List<GlucoseReading>,
    val glucoseSource: String,
    val pump: List<Treatment>,
    val zone: ZoneId,
    val hasCareLink: Boolean,
    val hasDexcom: Boolean,
    /** The status rows of each kind that the lists above are without ([glucowatch.core.ReportRows]). */
    val leftOut: Map<String, Int> = emptyMap(),
    /** The days whose imported times were put right ([glucowatch.core.FileClock]). */
    val placed: List<glucowatch.core.FileClock.Placed> = emptyList(),
    /** How many rows of each kind were read, for the export log ([glucowatch.core.ReportRows.told]). */
    val kinds: String = "",
    /** When those of them that show contact with the pump were written ([glucowatch.core.ReportRows.pumpTimes]). */
    val pumpTimes: LongArray = LongArray(0),
) {
    fun carelinkCsv(): String = ExportCsv.write(carelinkRows, zone)

    fun combinedCsv(): String = ExportCsv.write(carelinkRows + dexcomRows, zone)

    val rows get() = (carelinkRows + dexcomRows).sortedBy { it.timeMillis }

    fun report(window: ExportWindow): GlucoseReport = GlucoseReport.build(glucose, pump, glucoseSource, zone,
        window = window, events = rows).copy(leftOut = leftOut, placed = placed)

    fun select(content: glucowatch.core.ExportContent): PhoneExport {
        return copy(
            carelinkRows = carelinkRows.filter(content::includes),
            dexcomRows = dexcomRows.filter(content::includes),
            glucose = if (content.sensor) glucose else emptyList(),
            pump = if (content.pump) pump else emptyList(),
        )
    }

    fun withHistory(dexcom: List<ExportRow>?, carelink: List<ExportRow>?): PhoneExport {
        val care = glucowatch.core.ExportLog.doses(carelink ?: carelinkRows)
        val dex = dexcom ?: dexcomRows
        val dexReadings = glucowatch.core.SensorReadings.once(dex)
        val readings = dexReadings.ifEmpty { care.mapNotNull(ExportRow::toReading) }
        val treatments = if (carelink == null && dexcom == null) pump else (care+dex).flatMap { row ->
            if (row.kind == ExportRow.KIND_BOLUS && (row.deliveredExtendedU ?: 0.0) > 0) return@flatMap glucowatch.core.ExtendedBolus.parts(row.timeMillis,
                row.deliveredFastU, row.deliveredExtendedU, row.programmedExtendedU, row.durationMin, null, null, null, row.automatic == true)
            listOfNotNull(when (row.kind) {
                ExportRow.KIND_BOLUS -> Treatment(row.timeMillis, insulin = row.insulinU ?: 0.0, automatic = row.automatic == true)
                ExportRow.KIND_BASAL_DELIVERY -> Treatment(row.timeMillis, insulin = row.insulinU ?: 0.0, insulinKind = glucowatch.core.InsulinKind.BASAL)
                ExportRow.KIND_MEAL -> Treatment(row.timeMillis, carbs = row.carbsG ?: 0.0)
                ExportRow.KIND_REPORTED_BASAL, ExportRow.KIND_TEMP_BASAL -> Treatment(row.timeMillis,
                    insulinKind = glucowatch.core.InsulinKind.BASAL, basalRate = row.basalRateUPerH,
                    basalPercent = row.basalPercent, durationMinutes = row.durationMin, percentOfProfile = row.percentOfProfile == true)
                else -> null
            })
        }.let { list ->
            // A suspend in the history ends a temporary basal that was running then (issue #41).
            with(glucowatch.core.TempBasals) { list.sortedBy { it.timeMillis }.ended((care + dex).filter { it.isSuspend }.map { it.timeMillis }) }
        }
        return copy(carelinkRows = care, dexcomRows = dex, glucose = readings, pump = treatments,
            glucoseSource = if (dexReadings.isNotEmpty()) dex.filter {it.toReading()!=null}.map {sourceName(it.source)}.distinct().joinToString(" + ")
                else if (carelink != null) "CareLink CSV" else if (care.isNotEmpty()) "CareLink" else "no sensor readings",
            hasCareLink = care.isNotEmpty(), hasDexcom = dex.isNotEmpty())
    }

    private fun daysIn(rows: List<ExportRow>) = rows.map { Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDate() }.toSet()

    fun hasGaps(window: ExportWindow): Boolean {
        val n = java.time.temporal.ChronoUnit.DAYS.between(window.start, window.end).toInt() + 1
        val sensor = daysIn(rows.filter { it.kind == ExportRow.KIND_GLUCOSE && it.glucoseMgdl != null })
        val pumpDays = daysIn(carelinkRows.filter { it.kind !in setOf(ExportRow.KIND_GLUCOSE, ExportRow.KIND_CALIBRATION, ExportRow.KIND_METER) })
        return (window.content.sensor && sensor.size < n) || (window.content.pump && pumpDays.size < n)
    }

    fun coverage(window: ExportWindow): String {
        val n = java.time.temporal.ChronoUnit.DAYS.between(window.start, window.end).toInt() + 1
        val sensor = daysIn(rows.filter { it.kind == ExportRow.KIND_GLUCOSE && it.glucoseMgdl != null }).size
        val pumpDays = daysIn(carelinkRows.filter { it.kind !in setOf(ExportRow.KIND_GLUCOSE, ExportRow.KIND_CALIBRATION, ExportRow.KIND_METER) }).size
        return "Requested ${window.start} to ${window.end} ($n days). " +
            listOfNotNull(if (window.content.sensor) "Sensor data on $sensor/$n days" else null,
                if (window.content.pump) "Pump events on $pumpDays/$n days" else null).joinToString(". ") +
            ". A day with events may still have gaps; rates are not counted as delivered insulin."
    }

    /** Drops every event outside the accepted window. Both series use the same dates. */
    fun within(window: ExportWindow) = copy(
        carelinkRows = carelinkRows.filter { window.contains(it.timeMillis, zone) },
        dexcomRows = dexcomRows.filter { window.contains(it.timeMillis, zone) },
        glucose = glucose.filter { window.contains(it.timeMillis, zone) },
        pump = pump.filter { window.contains(it.timeMillis, zone) },
    )

    fun withinInterval(start: Long, endInclusive: Long) = copy(
        carelinkRows = carelinkRows.filter { it.timeMillis in start..endInclusive },
        dexcomRows = dexcomRows.filter { it.timeMillis in start..endInclusive },
        glucose = glucose.filter { it.timeMillis in start..endInclusive },
        pump = pump.filter { it.timeMillis in start..endInclusive },
    )

    companion object {
        internal fun sourceName(source:String):String=when(source){
            ExportRow.SOURCE_DEXCOM_SHARE->"Dexcom Share"
            ExportRow.SOURCE_DEXCOM_CLARITY->"Dexcom Clarity"
            ExportRow.SOURCE_DEXCOM_NOTIFICATIONS->"Dexcom notifications"
            ExportRow.SOURCE_CARELINK->"CareLink"
            "nightscout"->"Nightscout"
            "phone_log"->"Phone log"
            "workout"->"Workout recordings"
            "watch"->"GlucoWatch on the watch"
            else->if(source.startsWith("health_connect:"))"Health Connect · ${source.substringAfter(':')}"else source
        }
        fun empty(zone: ZoneId) = PhoneExport(
            emptyList(), emptyList(), emptyList(), "no cached glucose", emptyList(), zone, false, false,
        )
    }
}

/** Watches this phone has paired with: watch id (hex) to its name and key. */
class PairedWatches(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("watches", Context.MODE_PRIVATE)
    private val link = context.applicationContext.getSharedPreferences("link", Context.MODE_PRIVATE)

    class Watch(val id: String, val name: String, val key: ByteArray)

    /** Random, made once per install; sent to the watch when pairing. */
    val phoneId: ByteArray
        get() = link.getString("phoneId", null)?.let(Base64.getDecoder()::decode)
            ?: LinkCrypto.randomBytes(PhoneLink.ID_BYTES).also { link.edit().putString("phoneId", Base64.getEncoder().encodeToString(it)).apply() }

    fun all(): List<Watch> = prefs.all.mapNotNull { (id, value) ->
        val text = value as? String ?: return@mapNotNull null
        Watch(id, text.substringAfter('|'), Base64.getDecoder().decode(text.substringBefore('|')))
    }.sortedBy { it.name }

    fun keyFor(watchId: ByteArray): ByteArray? = all().firstOrNull { it.id == watchId.toHex() }?.key

    fun add(watchId: ByteArray, name: String, key: ByteArray) {
        // A new pairing starts with nothing known about the watch: what an earlier pairing reported may be out of date.
        link.edit().remove(VERSIONS + watchId.toHex()).apply()
        prefs.edit().putString(watchId.toHex(), Base64.getEncoder().encodeToString(key) + "|" + name).apply()
    }

    fun remove(id: String) {
        prefs.edit().remove(id).apply()
        link.edit().remove(SYNC + id).remove(VERSIONS + id).apply()
    }

    /** Records that [id] fetched a snapshot. Kept in the link file: every string in [prefs] is read as a watch. */
    fun synced(id: String, now: Long = System.currentTimeMillis()) {
        link.edit().putLong(SYNC + id, now).apply()
    }

    /** The newest sync of any watch still paired, or null when none has synced through this phone. */
    fun lastSync(): Long? = all().mapNotNull { watch -> link.getLong(SYNC + watch.id, 0L).takeIf { it > 0 } }.maxOrNull()

    /** What a watch said it runs, and when it said so: its own time, which a later glucose sync does not move. */
    class Versions(val installed: Map<String, glucowatch.core.update.WatchVersions.Installed>, val at: Long)

    /** Records the packages [id] says it runs. Only a watch still paired is recorded. */
    fun reported(id: String, installed: Map<String, glucowatch.core.update.WatchVersions.Installed>, now: Long = System.currentTimeMillis()) {
        if (installed.isEmpty() || !prefs.contains(id)) return
        link.edit().putString(VERSIONS + id, glucowatch.core.update.WatchVersions.encode(installed) + "|" + now).apply()
    }

    /** What [id] last reported; null until it has (a watch app before 0.1.35 reports only from the full build). */
    fun versions(id: String): Versions? = link.getString(VERSIONS + id, null)?.let { text ->
        val installed = glucowatch.core.update.WatchVersions.decode(text.substringBefore('|'))
        Versions(installed, text.substringAfter('|', "").toLongOrNull() ?: 0L).takeIf { installed.isNotEmpty() }
    }

    private companion object {
        const val SYNC = "sync."
        const val VERSIONS = "versions."
    }
}

fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
