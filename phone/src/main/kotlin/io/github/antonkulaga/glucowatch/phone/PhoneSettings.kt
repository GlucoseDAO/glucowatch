package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.GlucoseUnit
import glucowatch.core.CareLinkLogin
import glucowatch.core.DebugDefaults
import glucowatch.core.LatestDevice
import glucowatch.core.NightscoutApi
import glucowatch.core.Region
import glucowatch.core.SourceAccount
import glucowatch.core.link.LinkAccount
import glucowatch.core.link.LinkSource
import java.time.LocalDate

/** The phone's own source and the model it forecasts with for the watch. */
data class PhoneSettings(
    val source: LinkSource = runCatching { LinkSource.valueOf(BuildConfig.DEV_GLUCOWATCH_SOURCE.uppercase()) }.getOrDefault(LinkSource.DEMO),
    val username: String = BuildConfig.DEV_DEXCOM_USERNAME,
    val password: String = BuildConfig.DEV_DEXCOM_PASSWORD,
    val region: Region = runCatching { Region.parse(BuildConfig.DEV_DEXCOM_REGION) }.getOrDefault(Region.OUS),
    val nightscoutUrl: String = BuildConfig.DEV_NIGHTSCOUT_URL,
    val nightscoutToken: String = BuildConfig.DEV_NIGHTSCOUT_TOKEN,
    val nightscoutApi: NightscoutApi = runCatching { NightscoutApi.parse(BuildConfig.DEV_NIGHTSCOUT_API) }.getOrDefault(NightscoutApi.V1),
    /**
     * The Nightscout site is a Nocturne (free software serving Nightscout's API): the same client reads it, the person
     * sees "Nocturne", and Connect takes Nocturne's share link. The watch link still says Nightscout, which it is.
     */
    val nocturne: Boolean = false,
    val unit: GlucoseUnit = runCatching { GlucoseUnit.parse(BuildConfig.DEV_GLUCOWATCH_UNIT) }.getOrDefault(GlucoseUnit.MMOL),
    val predictorId: String = glucowatch.core.ForecastStart.BUILT_IN,
    val automaticModel: Boolean = true,
    /** How far ahead to forecast, in minutes; [glucowatch.core.ForecastLength.MODEL] leaves it to the model. */
    val forecastMinutes: Int = glucowatch.core.ForecastLength.MODEL,
    val huggingFaceToken: String = BuildConfig.DEV_HF_TOKEN,
    /** Independently editable token for other models; the same debug HF_TOKEN seeds both pickers. */
    val otherModelToken: String = BuildConfig.DEV_HF_TOKEN,
    val modelAddress: String = BuildConfig.DEV_HF_MODEL_ADDRESS,
    /**
     * The service a meal photo may be sent to for an estimate: any that speaks the OpenAI chat API, OpenRouter
     * by default. Nothing is sent without a key here and the person asking for one photo's estimate.
     */
    val foodUrl: String = glucowatch.core.food.FoodService.DEFAULT_URL,
    val foodKey: String = BuildConfig.DEV_OPENROUTER_API_KEY,
    val foodModel: String = glucowatch.core.food.FoodService.DEFAULT_MODEL,
    /** The host the person last agreed to send a photo to; asked again when the service changes. */
    val foodAgreedHost: String = "",
    /** Draw heart rate as a second track on the glucose chart. The current bpm shows either way. */
    val heartTrack: Boolean = false,
    val carelinkAccount: String = "",
    /**
     * The patient's own CareLink Personal login, only to fill it in on CareLink's sign-in when a report is downloaded (D56). Kept in this
     * app's private storage; never sent to the watch, exported or logged, and no part of any key that names stored data.
     */
    val carelinkUsername: String = BuildConfig.DEV_CARELINK_USERNAME,
    val carelinkPassword: String = BuildConfig.DEV_CARELINK_PASSWORD,
    val carelinkCountry: String = BuildConfig.DEV_CARELINK_COUNTRY.takeIf { it.matches(Regex("[A-Z]{2}")) } ?: "DE",
    val alsoFrom: Set<LinkSource> = emptySet(),
    val dexcomNotifications: Boolean = false,
    /** Newest device. An export starts on [latestDeviceSince] so the older series is not included alone. */
    val latestDevice: LatestDevice? = BuildConfig.DEV_GLUCOWATCH_LATEST_DEVICE
        .takeIf(String::isNotBlank)?.let { runCatching { LatestDevice.parse(it) }.getOrNull() },
    val latestDeviceSince: LocalDate? = BuildConfig.DEV_GLUCOWATCH_DEVICE_SINCE
        .takeIf(String::isNotBlank)?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
    /**
     * The person picked demo data themselves (D23). A fresh install has [source] DEMO only as a placeholder and shows
     * no readings at all, only what to connect; made-up numbers appear only after this choice, always labelled.
     */
    val demoChosen: Boolean = BuildConfig.DEV_GLUCOWATCH_SOURCE.equals("demo", ignoreCase = true),
) {
    /** False on a fresh install that has no source yet: nothing is shown but what to connect. */
    val connected get() = source != LinkSource.DEMO || demoChosen
    /** Demo data the person chose: shown, and labelled as made up wherever its numbers are. */
    val demo get() = source == LinkSource.DEMO && demoChosen
    /**
     * The online food models, as the Model field names them: one, or several separated by commas. The first
     * estimates a meal; with more than one the meal dialog offers to compare them (RM28).
     */
    val foodModels: List<String> get() = foodModel.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_FOOD_MODELS)
        .ifEmpty { listOf(glucowatch.core.food.FoodService.DEFAULT_MODEL) }
    val foodService get() = glucowatch.core.food.FoodService(foodUrl.ifBlank { glucowatch.core.food.FoodService.DEFAULT_URL }, foodKey, foodModels.first())

    override fun toString() = "PhoneSettings(source=$source, predictor=$predictorId, credentials=redacted)"

    val usesDexcomNotifications get() = source == LinkSource.SHARE && dexcomNotifications
    /** Identifies the provider of future glucose readings, independently of its account. */
    val glucoseProvider get() = if (usesDexcomNotifications) "DEXCOM_NOTIFICATIONS" else source.name
    val extras get() = if (source == LinkSource.DEMO) emptyList() else THERAPY_SOURCES.filter { it in alsoFrom && it != source }

    fun account(of: LinkSource, carelink: CareLinkLogin): SourceAccount? = when (of) {
        LinkSource.SHARE -> SourceAccount.Share(region, username, password)
        LinkSource.NIGHTSCOUT -> SourceAccount.Nightscout(nightscoutUrl, nightscoutToken, nightscoutApi)
        LinkSource.DEMO -> null
        LinkSource.CARELINK -> SourceAccount.CareLink(carelink)
    }

    /** Changes when readings would come from another account or server, as on the watch. */
    fun keyOf(of: LinkSource): String = when (of) {
        LinkSource.DEMO -> "demo"
        LinkSource.SHARE -> if (dexcomNotifications) "dexcom-notifications" else "share:$region:$username"
        LinkSource.NIGHTSCOUT -> "nightscout:${nightscoutUrl.trim().trimEnd('/').lowercase()}:$nightscoutApi"
        LinkSource.CARELINK -> "carelink:$carelinkAccount"
    }

    val accountKey get() = keyOf(source)

    /** The CareLink Personal login for reports as a fingerprint of its name, empty without one. A new password changes nothing. */
    val reportPerson get() = carelinkUsername.trim().lowercase().let { if (it.isEmpty()) "" else DebugDefaults.fingerprint(it) }

    /** Includes pump selections: changing one must invalidate the watch's relayed history too. */
    val configurationKey get() = (listOf(accountKey) + extras.map(::keyOf)).joinToString("|")

    val sourceLabel get() = label(source) + extras.joinToString("") { " + ${label(it)} insulin" }

    fun label(of: LinkSource) = when (of) {
        LinkSource.DEMO -> "Demo data (made-up)"
        LinkSource.SHARE -> if (dexcomNotifications) "Dexcom notifications" else "Dexcom Share"
        LinkSource.NIGHTSCOUT -> if (nocturne) "Nocturne" else "Nightscout"
        LinkSource.CARELINK -> "CareLink (MiniMed)"
    }

    fun toLink(): LinkAccount {
        check(!usesDexcomNotifications) { "Dexcom notifications have no login to copy. Choose Phone app as the watch's source." }
        return LinkAccount(source, username, password, region, nightscoutUrl, nightscoutToken, nightscoutApi)
    }

    companion object {
        val THERAPY_SOURCES = listOf(LinkSource.NIGHTSCOUT, LinkSource.CARELINK)
        /** One meal is shown to at most this many online models. */
        const val MAX_FOOD_MODELS = 4
    }
}

/** App-private storage on the phone. The login leaves it only for Dexcom, the user's Nightscout, or a paired watch. */
class PhoneSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val carelink = PhoneCareLinkStore(context)

    fun load(): PhoneSettings {
        applyDebugModelDefaults()
        val d = PhoneSettings()
        return PhoneSettings(
            source = enumOr(prefs.getString("source", null), d.source),
            // Before D23 a saved source was always shown, demo included; such an install keeps its data, labelled.
            demoChosen = prefs.getBoolean("demoChosen", prefs.contains("source") || d.demoChosen),
            username = prefs.getString("username", d.username)!!,
            password = prefs.getString("password", d.password)!!,
            region = enumOr(prefs.getString("region", null), d.region),
            nightscoutUrl = prefs.getString("nightscoutUrl", d.nightscoutUrl)!!,
            nightscoutToken = prefs.getString("nightscoutToken", d.nightscoutToken)!!,
            nightscoutApi = enumOr(prefs.getString("nightscoutApi", null), d.nightscoutApi),
            nocturne = prefs.getBoolean("nocturne", d.nocturne),
            unit = enumOr(prefs.getString("unit", null), d.unit),
            predictorId = glucowatch.core.ForecastStart.onPhone(prefs.getString("predictor", null), prefs.getBoolean("automaticModel", !prefs.contains("predictor"))),
            automaticModel = prefs.getBoolean("automaticModel", !prefs.contains("predictor")),
            forecastMinutes = prefs.getInt("forecastMinutes", d.forecastMinutes),
            huggingFaceToken = prefs.getString("huggingFaceToken", d.huggingFaceToken)!!,
            otherModelToken = prefs.getString("otherModelToken", d.otherModelToken).orEmpty(),
            modelAddress = prefs.getString("modelAddress", d.modelAddress)!!,
            foodUrl = prefs.getString("foodUrl", d.foodUrl)!!,
            foodKey = prefs.getString("foodKey", d.foodKey)!!,
            foodModel = prefs.getString("foodModel", d.foodModel)!!,
            foodAgreedHost = prefs.getString("foodAgreedHost", "")!!,
            heartTrack = prefs.getBoolean("heartTrack", d.heartTrack),
            dexcomNotifications = prefs.getBoolean("dexcomNotifications", false),
            latestDevice = when (val raw = prefs.getString("latestDevice", null)) {
                null -> d.latestDevice
                "" -> null
                else -> runCatching { LatestDevice.valueOf(raw) }.getOrNull()
            },
            latestDeviceSince = when (val raw = prefs.getString("latestDeviceSince", null)) {
                null -> d.latestDeviceSince
                "" -> null
                else -> runCatching { LocalDate.parse(raw) }.getOrNull()
            },
            carelinkAccount = prefs.getString("carelinkAccount", "").orEmpty(),
            carelinkUsername = prefs.getString("carelinkUsername", d.carelinkUsername)!!,
            carelinkPassword = prefs.getString("carelinkPassword", d.carelinkPassword)!!,
            carelinkCountry = prefs.getString("carelinkCountry", null) ?: carelink.load()?.country ?: d.carelinkCountry,
            alsoFrom = prefs.getString("alsoFrom", "").orEmpty().split(',')
                .mapNotNull { runCatching { LinkSource.valueOf(it) }.getOrNull() }.toSet(),
        )
    }

    private fun applyDebugModelDefaults() {
        if (!BuildConfig.DEBUG) return
        val edit = prefs.edit()
        mapOf("huggingFaceToken" to BuildConfig.DEV_HF_TOKEN,
            "otherModelToken" to BuildConfig.DEV_HF_TOKEN,
            "modelAddress" to BuildConfig.DEV_HF_MODEL_ADDRESS,
            "foodKey" to BuildConfig.DEV_OPENROUTER_API_KEY).forEach { (key, value) ->
            val fingerprintKey = "debugDefault.$key"
            if (DebugDefaults.shouldApply(prefs.getString(key, null), prefs.getString(fingerprintKey, null), value))
                edit.putString(key, value)
            edit.putString(fingerprintKey, DebugDefaults.fingerprint(value))
        }
        edit.apply()
    }

    fun save(s: PhoneSettings) {
        prefs.edit()
            .putString("source", s.source.name)
            .putBoolean("demoChosen", s.demoChosen)
            .putString("username", s.username)
            .putString("password", s.password)
            .putString("region", s.region.name)
            .putString("nightscoutUrl", s.nightscoutUrl)
            .putString("nightscoutToken", s.nightscoutToken)
            .putString("nightscoutApi", s.nightscoutApi.name)
            .putBoolean("nocturne", s.nocturne)
            .putString("unit", s.unit.name)
            .putString("predictor", s.predictorId)
            .putBoolean("automaticModel", s.automaticModel)
            .putInt("forecastMinutes", s.forecastMinutes)
            .putString("huggingFaceToken", s.huggingFaceToken)
            .putString("otherModelToken", s.otherModelToken)
            .putString("modelAddress", s.modelAddress)
            .putString("foodUrl", s.foodUrl)
            .putString("foodKey", s.foodKey)
            .putString("foodModel", s.foodModel)
            .putString("foodAgreedHost", s.foodAgreedHost)
            .putBoolean("heartTrack", s.heartTrack)
            .putBoolean("dexcomNotifications", s.dexcomNotifications)
            .putString("latestDevice", s.latestDevice?.name.orEmpty())
            .putString("latestDeviceSince", s.latestDeviceSince?.toString().orEmpty())
            .putString("carelinkAccount", s.carelinkAccount)
            .putString("carelinkUsername", s.carelinkUsername)
            .putString("carelinkPassword", s.carelinkPassword)
            .putString("carelinkCountry", s.carelinkCountry)
            .putString("alsoFrom", s.alsoFrom.joinToString(",") { it.name })
            .apply()
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        name?.let { runCatching { enumValueOf<E>(it) }.getOrNull() } ?: default
}
