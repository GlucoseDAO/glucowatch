package glucowatch.core.anymodel

import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import kotlin.test.Test

/**
 * Reads GlucoseDao's live catalogue and says, for each repository with `anymodel.json`, which step of the phone's
 * catalogue keeps or drops it and why. Runs only with `HUB_LIVE=1` (it needs huggingface.co); the report goes to
 * standard output and to `build/hub-live.txt`.
 */
class HubLiveTest {
    private val proxy: Proxy = (System.getenv("HTTPS_PROXY") ?: System.getenv("https_proxy"))?.takeIf { it.isNotBlank() }
        ?.let { URI(it) }?.let { Proxy(Proxy.Type.HTTP, InetSocketAddress(it.host, if (it.port > 0) it.port else 8080)) } ?: Proxy.NO_PROXY

    private fun page(address: String): String {
        val connection = URI(address).toURL().openConnection(proxy) as java.net.HttpURLConnection
        connection.connectTimeout = 30_000; connection.readTimeout = 60_000
        connection.instanceFollowRedirects = true
        return connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    @Test fun `each catalogue model is kept or dropped for a stated reason`() {
        if (System.getenv("HUB_LIVE") != "1") return
        val listing = page(HubCatalog.listingUrl())
        val report = StringBuilder()
        val candidates = HubCatalog.candidates(listing)
        report.appendLine("candidates: ${candidates.size}")
        report.appendLine("| repo | runnable (form's list) | why | catalogue entry |")
        report.appendLine("|---|---|---|---|")
        candidates.forEach { repo ->
            val detail = runCatching { page(HubCatalog.detailUrl(repo)) }
            val manifestUrl = detail.getOrNull()?.let(HubCatalog::manifestUrl)
            val manifest = manifestUrl?.let { runCatching { page(it) } }
            val why = when {
                detail.isFailure -> "detail not read: ${detail.exceptionOrNull()?.message}"
                manifestUrl == null -> "detail has no 40-hex sha"
                manifest?.isFailure != false -> "manifest not read: ${manifest?.exceptionOrNull()?.message}"
                else -> runCatching { AnyManifest.parse(manifest.getOrThrow()) }.fold(
                    { parsed ->
                        if (HubCatalog.runnable(detail.getOrThrow(), manifest.getOrThrow()) != null) "" else
                            "graph ${parsed.file} missing at the top or too large"
                    },
                    { "AnyManifest.parse: ${it.message}" })
            }
            val shown = if (why.isEmpty()) "shown" else "dropped"
            val entry = detail.getOrNull()?.let { HubCatalog.entry(repo, it, manifest?.getOrNull()) }
            val catalogue = entry?.let { if (it.runsHere) "runs on the phone" else "listed greyed: ${it.why}" } ?: "-"
            report.appendLine("| ${repo.substringAfter('/')} | $shown | ${why.ifEmpty { "-" }} | $catalogue |")
        }
        println(report)
        File("build").mkdirs()
        File("build/hub-live.txt").writeText(report.toString())
    }
}
