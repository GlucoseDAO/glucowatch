package io.github.antonkulaga.glucowatch.data

import android.content.Context
import android.content.SharedPreferences
import android.security.NetworkSecurityPolicy
import android.util.Log
import glucowatch.core.CacheFormat
import glucowatch.core.CareLinkClient
import glucowatch.core.ConnectionCheck
import glucowatch.core.DemoData
import glucowatch.core.DirectAddress
import glucowatch.core.DohResolver
import glucowatch.core.FailureKind
import glucowatch.core.FailureRecord
import glucowatch.core.GlucoseReading
import glucowatch.core.LoopStatus
import glucowatch.core.NetworkFailure
import glucowatch.core.NightscoutAddress
import glucowatch.core.Prediction
import glucowatch.core.Predictors
import glucowatch.core.ProxyEndpoint
import glucowatch.core.SourceAccount
import glucowatch.core.SourceSync
import glucowatch.core.SyncCache
import glucowatch.core.Treatment
import glucowatch.core.ShareException
import glucowatch.core.ShareFallbackPolicy
import glucowatch.core.UrlConnectionTransport
import glucowatch.core.mergeTreatments
import glucowatch.core.Probe
import glucowatch.core.link.HeldForecast
import glucowatch.core.link.PhoneFallback
import glucowatch.core.link.PhoneLink
import glucowatch.core.link.WatchLinkClient
import java.net.URI
import java.net.URL
import java.net.URLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Snapshot of what the UI and complications show. [treatments] and [loop] come from Nightscout or
 * CareLink (or demo data), from the main source and from [Settings.extras] together.
 * [relayedSource] is the phone app's own source ("Dexcom Share", "Nightscout") when the phone relays.
 */
data class GlucoseState(
    val settings: Settings,
    val readings: List<GlucoseReading>,
    val prediction: Prediction?,
    val lastError: String?,
    val lastFetchMillis: Long,
    val treatments: List<Treatment> = emptyList(),
    val loop: LoopStatus? = null,
    val relayedSource: String? = null,
    /** The last fetch failures, oldest first, for the connection check. */
    val failures: List<FailureRecord> = emptyList(),
    val relayedAccount: String? = null,
    /** Failed tries in a row to reach the paired phone; 0 when the last one worked or the source is not the phone. */
    val linkFailures: Int = 0,
    /** When the watch last fetched the phone's account itself, the phone being out of reach ([PhoneFallback]); 0: not since the phone answered. */
    val fetchedWithoutPhone: Long = 0L,
    /** "Dexcom" or "Nightscout": what [fetchedWithoutPhone] read. */
    val withoutPhoneFrom: String = "",
    /** How far the last request to the phone came ([glucowatch.core.link.LinkTiming]), for the refresh log; empty when none was made. */
    val linkSteps: String = "",
    /**
     * The phone's forecast from the reading before, while the one for the latest is late (D54): drawn from its own start at [earlierAt], and
     * never for an alarm or an accuracy check, which read [prediction]. Null whenever there is a current one.
     */
    val earlier: Prediction? = null,
    val earlierAt: Long = 0L,
) {
    /** What the screens draw. */
    val shown get() = prediction ?: earlier
    val latest get() = readings.lastOrNull()
    val forecastMinutes get() = shown?.points?.lastOrNull()?.let { point ->
        latest?.let { ((point.timeMillis - it.timeMillis) / 60_000L).toInt() }
    } ?: settings.forecastHorizonMinutes

    fun ageMinutes(now: Long = System.currentTimeMillis()): Long? = latest?.let { (now - it.timeMillis) / 60_000 }

    fun isStale(now: Long = System.currentTimeMillis()) = latest?.let { now - it.timeMillis > STALE_AFTER_MS } ?: true

    /** The loop's IOB and COB, each while it is current by its own time; null once the loop has not reported for [LoopStatus.STALE_MINUTES]. */
    fun freshLoop(now: Long = System.currentTimeMillis()) = loop?.fresh(now)

    companion object {
        const val STALE_MINUTES = 10
        const val STALE_AFTER_MS = STALE_MINUTES * 60_000L
    }
}

/**
 * Fetches readings (Share, Nightscout, CareLink, the phone app or demo), keeps a 24 h cache on disk
 * and computes the optional forecast. Sources in [Settings.extras] add their insulin and carbs.
 */
class GlucoseRepository(context: Context) {
    private val appContext = context.applicationContext
    private val settingsStore = SettingsStore(context)
    private val cache = appContext.getSharedPreferences("cache", Context.MODE_PRIVATE)
    private val carelink = CareLinkTokenStore(context)

    fun state(): GlucoseState {
        val settings = settingsStore.load()
        val now = System.currentTimeMillis()
        // Made-up numbers only when the person chose demo data (D23); a fresh install has none at all.
        val demo = settings.demo
        val unconnected = !settings.connected
        val extras = if (demo || unconnected) emptyList() else settings.extras
        val readings = if (demo) DemoData.readings(now) else if (unconnected) emptyList() else CacheFormat.decodeReadings(cached(settings, SourceSync.READINGS))
        val treatments = if (demo) DemoData.treatments(now) else if (unconnected) emptyList() else mergeTreatments(
            (listOf(cached(settings, SourceSync.TREATMENTS)) + extras.map { cachedExtra(settings, it, SourceSync.TREATMENTS) })
                .map(CacheFormat::decodeTreatments),
        )
        // Loop reports of all sources, newest values winning (a pump's IOB next to a sensor's readings).
        val loop = if (demo) DemoData.loopStatus(now) else if (unconnected) null else
            (listOf(cached(settings, SourceSync.LOOP)) + extras.map { cachedExtra(settings, it, SourceSync.LOOP) })
                .mapNotNull(CacheFormat::decodeLoop).sortedBy { it.timeMillis }
                .fold(null as LoopStatus?) { older, newer -> newer.mergedOnto(older) }
        val held = HeldForecast.read(CacheFormat.decodePrediction(cached(settings, FORECAST)), cached(settings, FORECAST_FROM))
        val phoneForecast = held?.current(readings)
        val fromPhone = settings.source == DataSource.PHONE && settings.predictionEnabled && settings.predictorId == PhoneLink.MODEL_ID
        val earlier = held?.takeIf { fromPhone }?.earlier(readings)?.let { kept ->
            val end = readings.last().timeMillis + settings.forecastHorizonMinutes * 60_000L + 150_000L
            kept.copy(points = kept.points.filter { it.timeMillis <= end }).takeIf { it.points.any { point -> point.timeMillis > readings.last().timeMillis } }
        }
        return GlucoseState(
            settings = settings,
            readings = readings,
            prediction = if (settings.predictionEnabled && settings.predictorId == "onnx")
                runCatching { DebugModelForecast.predict(appContext, readings, treatments, settings.forecastHorizonMinutes, glucowatch.core.ForecastTherapy.read(listOf(syncCache(settings)) + extras.map { extraCache(settings, it) })) }
                    .onFailure { Log.w(TAG, "Debug ONNX forecast failed", it) }.getOrNull()
                else predict(settings, readings, loop, phoneForecast),
            lastError = listOfNotNull(
                cache.getString("error", null), cache.getString(EXTRA_ERROR, null).takeIf { extras.isNotEmpty() },
                cache.getString(FALLBACK_ERROR, null).takeIf { settings.source == DataSource.PHONE && PhoneFallbackStore(appContext).enabled },
            )
                .joinToString("\n").ifEmpty { null },
            lastFetchMillis = cache.getLong("fetchedAt", 0),
            linkFailures = if (settings.source == DataSource.PHONE) cache.getInt(LINK_FAILURES, 0) else 0,
            linkSteps = if (settings.source == DataSource.PHONE) cache.getString(LINK_STEPS, null).orEmpty() else "",
            // Readings the watch fetched itself since the phone last answered, and from where.
            earlier = earlier,
            earlierAt = if (earlier == null) 0L else held.origin,
            fetchedWithoutPhone = cache.getLong(FALLBACK_AT, 0L).takeIf { settings.source == DataSource.PHONE && it > cache.getLong(PHONE_OK_AT, 0L) } ?: 0L,
            withoutPhoneFrom = PhoneFallbackStore(appContext).label,
            treatments = treatments,
            loop = loop,
            relayedSource = cached(settings, RELAYED_SOURCE).ifEmpty { null }.takeIf { settings.source == DataSource.PHONE },
            relayedAccount = cached(settings, UPSTREAM).ifEmpty { null }.takeIf { settings.source == DataSource.PHONE },
            failures = NetworkFailure.decode(cache.getString(FAILURES, "").orEmpty()),
        )
    }

    /** Downloads new readings. Never throws: errors are stored and shown in the app. */
    suspend fun refresh(): GlucoseState = lock.withLock {
        withContext(Dispatchers.IO) {
            val settings = settingsStore.load()
            val pairing = PhonePairingStore(appContext).load()?.takeIf { it.phoneId == settings.phoneId }
            val missing = problemOf(settings, settings.source, pairing)
            // Readings of another account or server never serve as history for this one.
            if (settings.source != DataSource.DEMO && cache.getString(ACCOUNT, null) != settings.accountKey) {
                cache.edit().clear().putString(ACCOUNT, settings.accountKey).apply()
            }
            val phone = settings.source == DataSource.PHONE
            val started = System.currentTimeMillis()
            val fallback = phone && pairing != null && fallbackActive(settings, started)
            if (phone) cache.edit().remove(LINK_STEPS).apply()
            when {
                settings.source == DataSource.DEMO -> Unit
                missing != null -> saveError(missing)
                // Fetching for itself, the watch asks a phone out of reach only as often as the backoff allows.
                phone && !PhoneFallback.askPhone(fallback, cache.getInt(LINK_FAILURES, 0), cache.getLong(PHONE_TRY_AT, 0L), started) -> Unit
                else -> {
                    if (phone) cache.edit().putLong(PHONE_TRY_AT, started).apply()
                    runCatching { fetch(settings, pairing) }
                        .onSuccess {
                            saveError(it)
                            cache.edit().putInt(LINK_FAILURES, 0).apply { if (phone) putLong(PHONE_OK_AT, System.currentTimeMillis()).remove(FALLBACK_ERROR) }.apply()
                        }
                        .onFailure {
                            recordFailure(settings, it)
                            // Failed tries in a row on the phone link, for the watch's wait before the next ([LinkBackoff]).
                            if (phone) cache.edit().putInt(LINK_FAILURES, cache.getInt(LINK_FAILURES, 0) + 1).apply()
                        }
                }
            }
            if (fallback && cache.getLong(PHONE_OK_AT, 0L) < started) fetchForPhone(settings)
            if (settings.source != DataSource.DEMO) refreshExtras(settings)
            cache.edit().putLong("fetchedAt", System.currentTimeMillis()).apply()
            state()
        }
    }

    /**
     * Bluetooth came back to the device at [address]: true when that is the paired phone and the wait after failed tries should end now
     * ([glucowatch.core.link.LinkBackoff.askOnReconnect]). The next [refresh] then asks the phone also while the watch fetches for itself.
     */
    fun phoneIsBack(address: String, now: Long = System.currentTimeMillis()): Boolean {
        val settings = settingsStore.load()
        if (settings.source != DataSource.PHONE) return false
        val pairing = PhonePairingStore(appContext).load()?.takeIf { it.phoneId == settings.phoneId } ?: return false
        if (pairing.address != address || !glucowatch.core.link.LinkBackoff.askOnReconnect(cache.getInt(LINK_FAILURES, 0),
                PhoneConnection.tryingUntil(), cache.getLong(RECONNECT_AT, 0L), now)) return false
        cache.edit().putLong(RECONNECT_AT, now).remove(PHONE_TRY_AT).apply()
        return true
    }

    /** [PhoneFallback.active] for this watch: turned on, a login of the phone's current account held, the phone quiet. */
    private fun fallbackActive(settings: Settings, now: Long): Boolean {
        val copied = PhoneFallbackStore(appContext)
        return copied.account() != null &&
            PhoneFallback.active(copied.enabled, copied.upstream, cached(settings, UPSTREAM), cache.getLong(PHONE_OK_AT, 0L), now)
    }

    /**
     * The phone has not answered: fetch its account with the login copied from it. Its readings join the phone's
     * cached ones, which belong to the same account ([PhoneFallback]); everything else it fetches stays apart under
     * [FALLBACK], since the phone's treatments and loop are merged from its extras and must not be overwritten.
     */
    private fun fetchForPhone(settings: Settings) {
        val copied = PhoneFallbackStore(appContext)
        val account = copied.account() ?: return
        val own = object : SyncCache {
            private fun same() = cache.getString(ACCOUNT, null) == settings.accountKey && cached(settings, UPSTREAM) == copied.upstream

            override fun get(key: String): String? = when {
                !same() -> null
                key == SourceSync.READINGS -> cache.getString(key, null)
                else -> cache.getString(FALLBACK + key, null)
            }

            override fun put(values: Map<String, String?>) {
                if (!same()) return
                store(settings) { values.forEach { (key, value) -> putString(if (key == SourceSync.READINGS) key else FALLBACK + key, value) } }
            }
        }
        val error = runCatching { SourceSync(own).fetch(account, settings.chartHours) }.exceptionOrNull()
        if (error == null) cache.edit().putLong(FALLBACK_AT, System.currentTimeMillis()).remove(FALLBACK_ERROR).apply()
        else {
            Log.w(TAG, "Fetch without the phone failed", error)
            cache.edit().putString(FALLBACK_ERROR, "${copied.label}: ${NetworkFailure.describe(error)}").apply()
        }
    }

    /**
     * After a good sync: copy the phone's login when the fallback is on and the phone now relays another account than
     * the login held (or none is held yet). Once per change of account, not on every sync.
     */
    private fun copyLoginForFallback(pairing: PhonePairing, upstream: String) {
        val copied = PhoneFallbackStore(appContext)
        if (!copied.enabled || copied.upstream == upstream) return
        runCatching {
            PhoneConnection(appContext).open(pairing.address) { _, input, output ->
                WatchLinkClient(PhonePairingStore(appContext).watchId).account(input, output, pairing.key)
            }
        }.onSuccess { account ->
            if (account.source == glucowatch.core.link.LinkSource.SHARE || account.source == glucowatch.core.link.LinkSource.NIGHTSCOUT) copied.save(account, upstream)
            else copied.failed("The phone reads ${account.source.name.lowercase()}, which the watch cannot fetch itself.", upstream)
        // A link that failed is tried again at the next sync: no upstream is recorded for it.
        }.onFailure { copied.failed(it.message ?: "The phone did not give its login.", "") }
    }

    /** Why [of] cannot be fetched yet, as the message for the settings screen, or null when it can. */
    private fun problemOf(settings: Settings, of: DataSource, pairing: PhonePairing?): String? = when (of) {
        DataSource.DEMO -> null
        DataSource.SHARE -> "Enter Dexcom username and password in settings".takeUnless { settings.hasCredentials }
        DataSource.NIGHTSCOUT -> nightscoutProblem(settings.nightscoutUrl)
        DataSource.CARELINK -> "Sign in to CareLink in the phone app, then get the sign-in in settings"
            .takeIf { carelink.load()?.subject.let { it == null || it != settings.carelinkAccount } }
        DataSource.PHONE -> "Pair with the phone in settings".takeIf { pairing == null && DebugPhoneSnapshot.read(appContext) == null }
    }

    /**
     * Insulin, carbs and active insulin from [Settings.extras], each into its own part of the
     * cache. A failing extra never hides the main source's readings; its error is shown beside them.
     */
    private fun refreshExtras(settings: Settings) {
        val prefixes = settings.extras.map { extraPrefix(settings, it) }.toSet()
        cache.all.keys.filter { it.startsWith(EXTRA) && prefixes.none(it::startsWith) }.takeIf { it.isNotEmpty() }?.let { stale ->
            cache.edit().apply { stale.forEach(::remove) }.apply()
        }
        val errors = settings.extras.mapNotNull { extra ->
            problemOf(settings, extra, null)?.let { return@mapNotNull "${extra.label}: $it" }
            runCatching { SourceSync(extraCache(settings, extra), includeProfiles = settings.predictorId == "onnx").fetch(settings.account(extra, carelink)!!, settings.chartHours, glucose = false) }
                .exceptionOrNull()
                ?.let {
                    Log.w(TAG, "$extra (extra) refresh failed", it)
                    "${extra.label}: ${NetworkFailure.describe(it)}"
                }
        }
        cache.edit().putString(EXTRA_ERROR, errors.joinToString("\n").ifEmpty { null }).apply()
    }

    fun clearCache() {
        cache.edit().clear().apply()
    }

    /**
     * Cached data belongs to one account or server ([Settings.accountKey]). Data of another one is
     * ignored, so a fetch that was still running for the old account when the user switched
     * cannot mix its readings into the new one.
     */
    private fun cached(settings: Settings, key: String): String =
        if (cache.getString(ACCOUNT, null) == settings.accountKey) cache.getString(key, "") ?: "" else ""

    /** Writes a fetch result, unless the settings moved to another account while it ran. */
    private fun store(settings: Settings, write: SharedPreferences.Editor.() -> Unit) {
        if (settingsStore.load().accountKey != settings.accountKey) return
        cache.edit().apply(write).putString(ACCOUNT, settings.accountKey).apply()
    }

    /**
     * Share, Nightscout and CareLink through [SourceSync]; the phone app over Bluetooth. Returns
     * what the phone reported as failing on its side, which is shown but is no failure of the watch.
     */
    private fun fetch(settings: Settings, pairing: PhonePairing?): String? {
        val account = settings.account(settings.source, carelink)
        when {
            settings.source == DataSource.SHARE -> fetchShareWithWatchFallback(settings)
            account != null -> SourceSync(syncCache(settings), includeProfiles = settings.predictorId == "onnx").fetch(account, settings.chartHours)
            else -> return fetchPhone(settings, pairing)
        }
        // A watch that fetches for itself never syncs with its paired phone; it still says what it runs.
        if (pairing != null && DebugPhoneSnapshot.read(appContext) == null) Thread { reportVersions(pairing); sendRefreshLog(pairing); sendNightBeats(pairing) }.start()
        return null
    }

    /**
     * At seven minutes, walk the other ways to Dexcom in turn: another connected route, a resolver
     * the network does not control, then a proxy the user configured.
     *
     * The order follows what each step can actually fix. A second route helps when this one is
     * filtered; DoH helps only when the name did not resolve, so it runs on a [FailureKind.DNS]
     * failure and never speculatively; a proxy is last, since it moves the whole request through
     * a third party.
     */
    private fun fetchShareWithWatchFallback(settings: Settings) {
        val account = settings.account(DataSource.SHARE, carelink)!!
        val primary = runCatching { SourceSync(syncCache(settings), includeProfiles = settings.predictorId == "onnx").fetch(account, settings.chartHours) }
        val error = primary.exceptionOrNull()
        // Another route cannot fix bad credentials or an account lockout; avoid extra logins.
        if (error is ShareException.AuthFailed || error is ShareException.TooManyAttempts) primary.getOrThrow()

        val now = System.currentTimeMillis()
        val newest = CacheFormat.decodeReadings(cached(settings, SourceSync.READINGS)).lastOrNull()?.timeMillis ?: 0L
        val lastAttempt = cache.getLong(FALLBACK_ATTEMPT, 0L)
            .takeIf { cache.getString(ACCOUNT, null) == settings.accountKey && it > 0L }
        if (!ShareFallbackPolicy.shouldAttempt(primary.isSuccess, newest.takeIf { it > 0L }, now, lastAttempt)) {
            primary.getOrThrow()
            return
        }
        store(settings) { putLong(FALLBACK_ATTEMPT, now) }

        val alternate = WatchNetwork(appContext).alternate()
        if (alternate != null && tryRoute(settings, account, "alternate route") { alternate.openConnection(it) }) return
        if (resolveAndFetch(settings, account, error)) return

        val proxy = settings.shareProxy.trim().takeIf { it.isNotEmpty() }?.let(ProxyEndpoint::parse)
        val reached = when {
            proxy != null -> tryRoute(settings, account, "configured proxy") { it.openConnection(proxy.javaProxy()) }
            // Without a second route there is nothing else to vary but the attempt itself.
            alternate == null -> tryRoute(settings, account, "default route") { it.openConnection() }
            else -> false
        }
        if (reached) return
        // Keep the original error when every route failed; a successful primary fetch remains valid.
        primary.getOrThrow()
    }

    /**
     * Resolves Dexcom over HTTPS and connects straight to the address, for a network whose own DNS
     * will not answer. Only worth trying after a name lookup actually failed: an address the
     * network blocks stays blocked however the app learned it.
     */
    private fun resolveAndFetch(settings: Settings, account: SourceAccount, error: Throwable?): Boolean {
        if (!settings.shareDoh || NetworkFailure.classify(error) != FailureKind.DNS) return false
        val host = URI(settings.region.baseUrl).host ?: return false
        val addresses = runCatching { DohResolver(settings.dohEndpoint).resolve(host) }
            .onFailure { Log.w(TAG, "DoH lookup failed", it) }
            .getOrDefault(emptyList())
        // A name behind a load balancer has several; the first that answers is enough.
        return addresses.take(MAX_DOH_ADDRESSES).any { address ->
            val direct = runCatching { DirectAddress(address) }.getOrNull()
            direct != null && tryRoute(settings, account, "DoH address $address", direct::openConnection)
        }
    }

    /**
     * One more Share fetch over [open]; true when it brought data in. A rejected login is rethrown
     * instead of retried on the next route: no route can fix it, and repeated attempts lock the
     * Dexcom account.
     */
    private fun tryRoute(settings: Settings, account: SourceAccount, what: String, open: (URL) -> URLConnection): Boolean {
        val result = runCatching {
            SourceSync(syncCache(settings), UrlConnectionTransport(openConnection = open), includeProfiles = settings.predictorId == "onnx").fetch(account, settings.chartHours)
        }
        val failure = result.exceptionOrNull()
        if (failure is ShareException.AuthFailed || failure is ShareException.TooManyAttempts) throw failure
        if (result.isSuccess) Log.i(TAG, "Share fallback succeeded via $what")
        else Log.i(TAG, "Share fallback via $what failed: ${NetworkFailure.describe(failure)}")
        return result.isSuccess
    }

    /** [cached] and [store] for [SourceSync], so its writes follow the same account rule. */
    private fun syncCache(settings: Settings) = object : SyncCache {
        override fun get(key: String): String? =
            if (cache.getString(ACCOUNT, null) == settings.accountKey) cache.getString(key, null) else null

        override fun put(values: Map<String, String?>) = store(settings) { values.forEach { (key, value) -> putString(key, value) } }
    }

    /**
     * An extra source's own part of the cache: keys under [extraPrefix], which names the extra's
     * account, so its data is read only while the settings still use that account, and a late
     * write for an extra the user removed or changed is dropped.
     */
    private fun cachedExtra(settings: Settings, extra: DataSource, key: String): String =
        if (cache.getString(ACCOUNT, null) == settings.accountKey) cache.getString(extraPrefix(settings, extra) + key, "") ?: "" else ""

    private fun extraCache(settings: Settings, extra: DataSource) = object : SyncCache {
        private val prefix = extraPrefix(settings, extra)

        override fun get(key: String): String? =
            if (cache.getString(ACCOUNT, null) == settings.accountKey) cache.getString(prefix + key, null) else null

        override fun put(values: Map<String, String?>) {
            val now = settingsStore.load()
            if (extra !in now.extras || extraPrefix(now, extra) != prefix) return
            store(settings) { values.forEach { (key, value) -> putString(prefix + key, value) } }
        }
    }

    private fun extraPrefix(settings: Settings, extra: DataSource) = "$EXTRA${settings.keyOf(extra)}|"

    /**
     * The phone sends its whole day on every sync. Readings merge onto the cache while the phone
     * stays on one account ([glucowatch.core.link.LinkSnapshot.upstream]) and replace it when the
     * phone switched. Treatments, loop and forecast are the phone's current ones, already merged
     * from the phone's glucose source and its extras (a Dexcom sensor and a CareLink pump).
     * Returns the phone's own fetch error: one source failing there still relays the other.
     */
    private fun fetchPhone(settings: Settings, pairing: PhonePairing?): String? {
        val horizon = if (settings.predictionEnabled && settings.predictorId == PhoneLink.MODEL_ID) settings.forecastHorizonMinutes else 0
        val watchId = PhonePairingStore(appContext).watchId
        val connection = PhoneConnection(appContext)
        val snapshot = DebugPhoneSnapshot.read(appContext) ?: try {
            connection.open(requireNotNull(pairing).address) { _, input, output ->
                WatchLinkClient(watchId).sync(input, output, requireNotNull(pairing).key, horizon)
            }
        } finally {
            connection.timing?.let { cache.edit().putString(LINK_STEPS, it.toString()).apply() }
        }
        val now = System.currentTimeMillis()
        val same = cached(settings, UPSTREAM) == snapshot.upstream
        // A missing forecast does not take the last one away: it is drawn for one more reading (D54). Another account, or no wish for one, does.
        val held = HeldForecast.read(CacheFormat.decodePrediction(cached(settings, FORECAST)), cached(settings, FORECAST_FROM)).takeIf { same }
        val forecast = if (horizon > 0) HeldForecast.keep(held, HeldForecast.of(snapshot)) else null
        val old = if (same) CacheFormat.decodeReadings(cached(settings, SourceSync.READINGS)) else emptyList()
        store(settings) {
            putString(SourceSync.READINGS, CacheFormat.encodeReadings(SourceSync.merge(old, snapshot.readings, now)))
            putString(SourceSync.TREATMENTS, CacheFormat.encodeTreatments(snapshot.treatments))
            putString(SourceSync.LOOP, CacheFormat.encodeLoop(snapshot.loop))
            putString(FORECAST, CacheFormat.encodePrediction(forecast?.prediction))
            putString(FORECAST_FROM, forecast?.label.orEmpty())
            putString(UPSTREAM, snapshot.upstream)
            putString(RELAYED_SOURCE, snapshot.sourceLabel)
        }
        if (pairing != null) copyLoginForFallback(pairing, snapshot.upstream)
        afterPhoneSync(pairing)
        return snapshot.error?.let { "Phone: $it" }
    }

    /**
     * The full build's extras (D17) get the paired phone after a good sync, apart from it: installing the watch
     * packages the phone offers. The free build has no extras, so this does nothing there.
     */
    private fun afterPhoneSync(pairing: PhonePairing?) {
        val extras = io.github.antonkulaga.glucowatch.extras.WatchExtras.all
        android.util.Log.i("GlucoExtras", "After the phone sync: ${extras.size} extras")
        if (pairing == null || DebugPhoneSnapshot.read(appContext) != null) return
        if (extras.isEmpty()) { Thread { reportVersions(pairing); sendRefreshLog(pairing); sendNightBeats(pairing) }.start(); return }
        val watchId = PhonePairingStore(appContext).watchId
        val phone = object : io.github.antonkulaga.glucowatch.extras.PhoneFiles {
            override fun files(installed: Map<String, Long>) = PhoneConnection(appContext).open(pairing.address) { _, input, output ->
                WatchLinkClient(watchId).files(input, output, pairing.key, installed)
            }
            override fun chunk(file: glucowatch.core.link.LinkFile, offset: Long, length: Int) = PhoneConnection(appContext).open(pairing.address) { _, input, output ->
                WatchLinkClient(watchId).fileChunk(input, output, pairing.key, file, offset, length)
            }
        }
        // One after the other: the link takes one connection at a time.
        Thread { reportVersions(pairing); sendRefreshLog(pairing); sendNightBeats(pairing); io.github.antonkulaga.glucowatch.extras.WatchExtras.afterSync(appContext, phone) }.start()
    }

    /**
     * Sends the paired phone the night's beat intervals the watch recorded (D43), one sealed batch a connection, and
     * removes each batch only once the phone kept it. Nothing to send in the free build, which records nothing (a
     * debug build can make a synthetic hour, [DebugBeats]). A phone out of reach, or one from 0.1.40 or before that does
     * not know the request, leaves the batches for a later sync. Blocks while it sends: call it off the fetch.
     */
    private fun sendNightBeats(pairing: PhonePairing) {
        DebugBeats.seed(appContext)
        val beats = io.github.antonkulaga.glucowatch.extras.NightBeats
        if (beats.pending(appContext).isEmpty() || !sendingBeats.compareAndSet(false, true)) return
        try {
            val watchId = PhonePairingStore(appContext).watchId
            Thread.sleep(2_000)
            for (file in beats.pending(appContext)) {
                val batch = beats.read(file) ?: continue
                val kept = runCatching {
                    PhoneConnection(appContext).open(pairing.address) { _, input, output -> WatchLinkClient(watchId).sensor(input, output, pairing.key, batch) }
                }.onFailure { Log.w("GlucoLink", "The phone did not take ${file.name}: ${it.message}") }.getOrNull()
                if (kept != true) return
                beats.sent(appContext, file, batch)
                Thread.sleep(500)
            }
        } finally {
            sendingBeats.set(false)
        }
    }

    /**
     * Sends the paired phone the lines of the refresh log it has not had ([FetchLog.unsent]), at most once an hour,
     * so the phone's "Share logs" carries the watch's log too. Rides on a sync that runs anyway: no wake-up of its own.
     * A phone app before 0.1.45 does not know the request; the lines stay, and the watch asks again an hour later.
     * Blocks while it sends: call it off the fetch.
     */
    private fun sendRefreshLog(pairing: PhonePairing) {
        val (lines, mark) = FetchLog.unsent(appContext) ?: return
        val watchId = PhonePairingStore(appContext).watchId
        Thread.sleep(2_000)
        val kept = runCatching {
            PhoneConnection(appContext).open(pairing.address) { _, input, output -> WatchLinkClient(watchId).log(input, output, pairing.key, lines) }
        }.onFailure { Log.w("GlucoLink", "The phone did not take the refresh log: ${it.message}") }.getOrNull()
        FetchLog.sent(appContext, mark.takeIf { kept == true })
    }

    /**
     * Tells the paired phone which versions of the app and the face this watch runs, so the phone can show them beside
     * the watch. Its own small request (never the one that asks for files), in both builds and whichever way the watch
     * gets its readings. Sent again only when a version or the pairing changed or a day passed; a phone out of reach is
     * tried again after half an hour. A phone app before 0.1.35 does not know the request, and nothing is lost.
     * Blocks while it sends: call it off the fetch.
     */
    private fun reportVersions(pairing: PhonePairing) {
        val installed = listOf(glucowatch.core.update.WatchVersions.APP, glucowatch.core.update.WatchVersions.FACE).mapNotNull { name ->
            runCatching { appContext.packageManager.getPackageInfo(name, 0) }.getOrNull()
                ?.let { name to glucowatch.core.update.WatchVersions.Installed(it.longVersionCode, it.versionName) }
        }.toMap()
        val prefs = appContext.getSharedPreferences("versions_report", Context.MODE_PRIVATE)
        // The pairing key's hash stands for the pairing: pairing again, even with the same phone, reports again.
        val text = glucowatch.core.update.WatchVersions.encode(installed) + "@" + pairing.phoneId + "/" + pairing.key.contentHashCode()
        val now = System.currentTimeMillis()
        val sentThis = prefs.getString("sent", null) == text && now - prefs.getLong("at", 0L) in 0 until 24 * 3_600_000L
        // The pause after a failed try belongs to this pairing and these versions: another pairing or version tries at once.
        val triedThis = prefs.getString("triedFor", null) == text && now - prefs.getLong("tried", 0L) in 0 until 30 * 60_000L
        if (installed.isEmpty() || sentThis || triedThis) return
        prefs.edit().putString("triedFor", text).putLong("tried", now).apply()
        val watchId = PhonePairingStore(appContext).watchId
        // A connection opened the moment the sync's one closed is not answered (seen on the emulators, 2026-12-13):
        // wait first, and try again a little later.
        for (waitMs in longArrayOf(2_000, 5_000, 10_000)) {
            Thread.sleep(waitMs)
            val taken = runCatching {
                PhoneConnection(appContext).open(pairing.address) { _, input, output -> WatchLinkClient(watchId).versions(input, output, pairing.key, installed) }
            }.onFailure { android.util.Log.w("GlucoLink", "The phone did not take this watch's versions: ${it.message}") }.getOrNull()
            if (taken == true) { prefs.edit().putString("sent", text).putLong("at", now).remove("tried").remove("triedFor").apply(); return }
            // A phone app before 0.1.35 answered that it does not know the request: nothing was recorded there, so
            // nothing is marked as sent here, and it is asked again after the pause (it may have been updated).
            if (taken == false) return
        }
    }

    /** Android refuses plain http unless the network security config allows the host (debug builds: the emulator's host). */
    private fun nightscoutProblem(url: String): String? {
        if (url.isBlank()) return "Enter the Nightscout address in settings"
        val address = runCatching { NightscoutAddress.parse(url) }.getOrElse { return it.message }
        val host = URI(address.baseUrl).host
        return if (address.baseUrl.startsWith("http://") && !NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(host)) {
            "Use an https:// Nightscout address"
        } else {
            null
        }
    }

    private fun predict(settings: Settings, readings: List<GlucoseReading>, loop: LoopStatus?, phoneForecast: Prediction?): Prediction? {
        if (!settings.predictionEnabled || readings.isEmpty()) return null
        if (settings.predictorId == LoopStatus.MODEL_ID && hasLoopForecast(settings)) {
            // Only the loop's own forecast; no silent fallback to another model.
            return loop?.prediction(readings.last().timeMillis, settings.forecastHorizonMinutes)
        }
        if (settings.predictorId == PhoneLink.MODEL_ID && settings.source == DataSource.PHONE) {
            // Only the phone's forecast, and only if it starts from the latest reading.
            val last = readings.last().timeMillis
            val first = phoneForecast?.points?.firstOrNull()?.timeMillis ?: return null
            if (first <= last || first - last > 10 * 60_000L) return null
            val end = last + settings.forecastHorizonMinutes * 60_000L + 150_000L
            return phoneForecast.points.filter { it.timeMillis <= end }.ifEmpty { null }?.let { Prediction(phoneForecast.modelId, it) }
        }
        return runCatching { Predictors.byId(settings.predictorId).predict(readings, settings.forecastHorizonMinutes) }
            .onFailure { Log.w(TAG, "Predictor ${settings.predictorId} failed", it) }
            .getOrNull()
    }

    private fun saveError(message: String?) {
        cache.edit().putString("error", message).apply()
    }

    /**
     * Keeps the layer the fetch died at, not only its text. Which layer it is says whether another
     * route could have helped: a name that does not resolve, a connection that never opens and a
     * handshake that is refused each point at a different thing on the way to the server.
     */
    private fun recordFailure(settings: Settings, error: Throwable) {
        val kind = NetworkFailure.classify(error)
        Log.w(TAG, "${settings.source} refresh failed (${kind.name})", error)
        saveError(NetworkFailure.describe(error))
        val record = FailureRecord(System.currentTimeMillis(), kind, WatchNetwork(appContext).transport(), error.message.orEmpty())
        cache.edit().putString(FAILURES, NetworkFailure.append(cache.getString(FAILURES, "").orEmpty(), record)).apply()
    }

    /** The layered check behind the settings screen's "Connection check". */
    fun checkConnection(): Pair<List<Pair<String, String>>, List<Probe>> {
        val settings = settingsStore.load()
        val facts = WatchNetwork(appContext).facts()
        val target = when (settings.source) {
            DataSource.SHARE -> settings.region.baseUrl
            DataSource.NIGHTSCOUT -> runCatching { NightscoutAddress.parse(settings.nightscoutUrl).baseUrl }.getOrNull()
            DataSource.CARELINK -> if (carelink.load()?.country == "US") "https://carelink.minimed.com/" else CareLinkClient.DISCOVERY_URL
            else -> null
        } ?: return facts to emptyList()
        return facts to ConnectionCheck().run(target, DohResolver(settings.dohEndpoint))
    }

    companion object {
        /** One sender of night beats at a time: refreshes come every few minutes, a night's batches take longer. */
        private val sendingBeats = java.util.concurrent.atomic.AtomicBoolean(false)
        private const val TAG = "GlucoRepo"
        private const val ACCOUNT = "account"
        private const val FORECAST = "forecast"
        /** The reading [FORECAST] was made from ([HeldForecast.label]). */
        private const val FORECAST_FROM = "forecastFrom"
        private const val UPSTREAM = "upstream"
        private const val RELAYED_SOURCE = "relayedSource"
        private const val FALLBACK_ATTEMPT = "fallbackAttempt"
        private const val FAILURES = "failures"
        private const val LINK_FAILURES = "linkFailures"
        private const val LINK_STEPS = "linkSteps"
        private const val PHONE_OK_AT = "phoneOkAt"
        private const val PHONE_TRY_AT = "phoneTryAt"
        private const val RECONNECT_AT = "reconnectAt"
        private const val FALLBACK = "withoutPhone:"
        private const val FALLBACK_AT = "withoutPhoneAt"
        private const val FALLBACK_ERROR = "withoutPhoneError"
        private const val EXTRA = "also:"
        private const val EXTRA_ERROR = "extraError"
        private const val MAX_DOH_ADDRESSES = 3

        /** Sources that can carry a loop's forecast: Nightscout, and the phone app when it reads Nightscout. */
        val LOOP_SOURCES = setOf(DataSource.NIGHTSCOUT, DataSource.PHONE)

        /** A loop forecast can arrive from the main source or from Nightscout as an extra. */
        fun hasLoopForecast(settings: Settings) = settings.source in LOOP_SOURCES || DataSource.NIGHTSCOUT in settings.extras
        private val lock = Mutex()
    }
}

/** "13:05", the watch's own time. */
fun clockTime(millis: Long): String = java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()))
