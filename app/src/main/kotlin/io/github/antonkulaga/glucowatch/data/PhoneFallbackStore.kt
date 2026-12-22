package io.github.antonkulaga.glucowatch.data

import android.content.Context
import glucowatch.core.NightscoutApi
import glucowatch.core.Region
import glucowatch.core.SourceAccount
import glucowatch.core.link.LinkAccount
import glucowatch.core.link.LinkSource

/**
 * The phone's own login, copied over the paired link for [glucowatch.core.link.PhoneFallback], with the phone's
 * upstream at the time. Kept apart from [Settings], so saving the Settings screen never touches it, in the app's
 * private storage like the watch's own logins.
 */
class PhoneFallbackStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("phoneFallback", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) { prefs.edit().apply { clearLogin() }.putBoolean("enabled", value).apply() }

    /** The phone's upstream when the login was copied; empty when none is held. */
    val upstream: String get() = prefs.getString("upstream", "").orEmpty()

    /** Why the phone's login could not be copied, for the Settings screen; null when it was. */
    val problem: String? get() = prefs.getString("problem", null)

    fun save(account: LinkAccount, upstream: String) {
        prefs.edit()
            .putString("source", account.source.name)
            .putString("username", account.username)
            .putString("password", account.password)
            .putString("region", account.region.name)
            .putString("nightscoutUrl", account.nightscoutUrl)
            .putString("nightscoutToken", account.nightscoutToken)
            .putString("nightscoutApi", account.nightscoutApi.name)
            .putString("upstream", upstream)
            .remove("problem")
            .apply()
    }

    /** No login held, and why. [upstream] is the account it was tried for, so it is not asked again; empty to retry. */
    fun failed(problem: String, upstream: String) {
        prefs.edit().apply { clearLogin() }.putString("problem", problem).putString("upstream", upstream).apply()
    }

    /** The copied login as the watch fetches with it; null for none, or for a phone source the watch cannot fetch. */
    fun account(): SourceAccount? {
        val p = prefs
        return when (p.getString("source", null)) {
            LinkSource.SHARE.name -> SourceAccount.Share(
                runCatching { Region.valueOf(p.getString("region", "")!!) }.getOrDefault(Region.OUS),
                p.getString("username", "")!!, p.getString("password", "")!!,
            ).takeIf { it.username.isNotBlank() && it.password.isNotBlank() }
            LinkSource.NIGHTSCOUT.name -> SourceAccount.Nightscout(
                p.getString("nightscoutUrl", "")!!, p.getString("nightscoutToken", "")!!,
                runCatching { NightscoutApi.valueOf(p.getString("nightscoutApi", "")!!) }.getOrDefault(NightscoutApi.V1),
            ).takeIf { it.url.isNotBlank() }
            else -> null
        }
    }

    /** "Dexcom" or "Nightscout", for the line that says where readings came from. */
    val label: String get() = if (prefs.getString("source", null) == LinkSource.NIGHTSCOUT.name) "Nightscout" else "Dexcom"

    private fun android.content.SharedPreferences.Editor.clearLogin() {
        listOf("source", "username", "password", "region", "nightscoutUrl", "nightscoutToken", "nightscoutApi", "upstream", "problem").forEach(::remove)
    }
}
