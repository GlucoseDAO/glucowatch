package glucowatch.core

import java.net.URI

/**
 * What a person pastes for Nocturne (github.com/nightscout/nocturne, free software that serves Nightscout's API):
 * a public share link, `https://<token>.share.<domain>/...`, read without a login, or their own Nocturne address,
 * read with an access token like any Nightscout. Either becomes the site address the Nightscout client reads.
 * The `/start?token=` link that creates a Nocturne account is refused: it holds no glucose.
 */
object NocturneLink {
    class Refused(message: String) : IllegalArgumentException(message)

    data class Site(val url: String, val token: String?, val share: Boolean)

    fun parse(text: String): Site {
        val raw = text.trim().let { if ("://" in it) it else "https://$it" }
        val uri = runCatching { URI(raw) }.getOrNull() ?: throw Refused("This is not a web address")
        val host = uri.host?.lowercase() ?: throw Refused("This is not a web address")
        if (uri.scheme?.lowercase() != "https") throw Refused("Nocturne is read over https only")
        if (uri.path.orEmpty().trimEnd('/').endsWith("/start")) {
            throw Refused("This link creates a Nocturne account and holds no glucose. Open it in a browser to set up Nocturne, " +
                "then paste your Nocturne address or a share link here.")
        }
        val token = uri.rawQuery.orEmpty().split('&').firstNotNullOfOrNull { part ->
            part.split('=', limit = 2).takeIf { it.size == 2 && it[0] == "token" }?.get(1)?.takeIf { it.isNotBlank() }
        }
        val share = host.split('.').let { it.size >= 3 && it[1] == "share" }
        val port = if (uri.port in setOf(-1, 443)) "" else ":${uri.port}"
        // A share host is public and read-only: it takes no credential, so none is kept for it.
        return Site("https://$host$port", if (share) null else token, share)
    }
}
