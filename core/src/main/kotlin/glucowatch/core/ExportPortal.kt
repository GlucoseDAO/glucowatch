package glucowatch.core

import java.net.URI

/** Where a provider asks for the name and where for the password: one exact origin each, the same one when a single page asks for both. */
data class PortalSignIn(val name: String, val password: String)

/** Manual, patient-account portals. No credentials or access tokens enter these URLs. */
enum class ExportPortal(val label: String, val source: String) {
    CARELINK("CareLink Personal", ExportRow.SOURCE_CARELINK),
    CLARITY("Dexcom Clarity", ExportRow.SOURCE_DEXCOM_CLARITY);

    /** The provider's own domains; its sign-in pages are on them. */
    val domains: List<String> get() = when (this) {
        CARELINK -> listOf("minimed.eu", "minimed.com", "medtronic.com", "medtronic.eu")
        CLARITY -> listOf("dexcom.com", "dexcom.eu", "dexcom.jp")
    }

    /**
     * The exact addresses of the provider's sign-in, the only ones that may be given a saved login: narrower than what
     * may be browsed. 2026-12-29: both pages seen for Europe; elsewhere the name's is where Clarity's sign-in button
     * leads, the password's is that region's sign-in service by its public description. CareLink asks for both on one
     * page, seen the same day for Europe and the US.
     */
    fun signIn(country: String, region: Region): PortalSignIn = if (this == CARELINK) {
        (if (country.equals("US", true)) "https://carelink-login.minimed.com" else "https://carelink-login.minimed.eu").let { PortalSignIn(it, it) }
    } else when (region) {
        Region.OUS -> PortalSignIn("https://signup.dexcom.eu", "https://keycloak-prod.dexcom.eu")
        Region.US -> PortalSignIn("https://signup.dexcom.com", "https://keycloak-prod.dexcom.com")
        Region.JP -> PortalSignIn("https://signup.dexcom.jp", "https://keycloak-prod.dexcom.jp")
    }

    /** No wildcard for the whole web: only CSV-producing provider frames get the message channel. */
    fun captureOrigins(country: String, region: Region): Set<String> = when (this) {
        CARELINK -> domains
            .flatMap { listOf("https://$it", "https://*.$it") }.toSet()
        CLARITY -> setOf(url(country, region))
    }

    fun url(country: String, region: Region): String = when (this) {
        CARELINK -> if (country.equals("US", true)) "https://carelink.minimed.com" else "https://carelink.minimed.eu"
        CLARITY -> when (region) {
            Region.US -> "https://clarity.dexcom.com"
            Region.OUS -> "https://clarity.dexcom.eu"
            Region.JP -> "https://clarity.dexcom.jp"
        }
    }

    fun permits(address: String, country: String, region: Region, download: Boolean = false): Boolean {
        val origin = origin(address) ?: return false
        val host = URI(origin).host
        return when (this) {
            CARELINK -> domains.any { host == it || host.endsWith(".$it") }
            CLARITY -> if (download) origin == url(country, region)
                else domains.any { host == it || host.endsWith(".$it") }
        }
    }

    companion object {
        fun sequence(content: ExportContent, latest: LatestDevice): List<ExportPortal> {
            val first = if (latest == LatestDevice.MINIMED_PUMP) CARELINK else CLARITY
            return listOf(first, if (first == CARELINK) CLARITY else CARELINK).filter {
                if (it == CARELINK) content.pump else content.sensor
            }
        }

        fun origin(address: String): String? = runCatching {
            val uri = URI(address)
            if (uri.scheme != "https" || uri.userInfo != null || uri.host == null ||
                (uri.port != -1 && uri.port != 443)) null else "https://${uri.host.lowercase()}"
        }.getOrNull()
    }
}
