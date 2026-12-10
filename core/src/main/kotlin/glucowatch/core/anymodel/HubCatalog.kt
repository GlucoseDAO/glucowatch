package glucowatch.core.anymodel

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** One repository the phone can install as an on-phone model, and the size of its graph. */
data class HubChoice(val repo: String, val bytes: Long) {
    val megabytes: Long get() = (bytes + 500_000) / 1_000_000
    val label: String get() = "${repo.substringAfter('/')} · $megabytes MB"
}

/**
 * Which of an organisation's Hugging Face repositories fit the phone: `anymodel.json` at the top and one
 * ONNX graph at the top of at most [MAX_BYTES]. Two public Hub calls say so: the organisation's listing
 * names the files, and a repository's own page gives their sizes. Parsing only; the caller fetches.
 */
object HubCatalog {
    const val AUTHOR = "GlucoseDao"
    const val MAX_BYTES = 200L * 1024 * 1024
    private const val MANIFEST = "anymodel.json"
    private val NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,95}")

    fun listingUrl(author: String = AUTHOR) = "https://huggingface.co/api/models?author=$author&full=true&limit=100"
    fun detailUrl(repo: String) = "https://huggingface.co/api/models/$repo?blobs=true"

    /** The author's public repositories that carry `anymodel.json` at the top, in the Hub's order. */
    fun candidates(listing: String, author: String = AUTHOR): List<String> =
        Json.parseToJsonElement(listing).jsonArray.mapNotNull { entry ->
            val model = entry as? JsonObject ?: return@mapNotNull null
            val id = model.text("id") ?: return@mapNotNull null
            val name = id.removePrefix("$author/")
            if (name == id || !NAME.matches(name)) return@mapNotNull null
            if ((model["private"] as? JsonPrimitive)?.booleanOrNull == true) return@mapNotNull null
            id.takeIf { MANIFEST in model.files().map { it.first } }
        }

    /** The repository as a choice, or null when it has no graph at the top or the graph is too large. */
    fun choice(detail: String): HubChoice? {
        val model = Json.parseToJsonElement(detail).jsonObject
        val id = model.text("id") ?: return null
        val files = model.files()
        if (MANIFEST !in files.map { it.first }) return null
        val graphs = files.filter { (name, _) -> '/' !in name && name.endsWith(".onnx", ignoreCase = true) }
        val largest = graphs.maxOfOrNull { it.second ?: return null } ?: return null
        return HubChoice(id, largest).takeIf { largest in 1..MAX_BYTES }
    }

    /** Where a repository's manifest is read, at the commit its page named, so the list and the install agree. */
    fun manifestUrl(detail: String): String? {
        val model = Json.parseToJsonElement(detail).jsonObject
        val id = model.text("id") ?: return null
        val sha = model.text("sha")?.takeIf { it.matches(Regex("[0-9a-fA-F]{40}")) } ?: return null
        return "https://huggingface.co/$id/resolve/$sha/anymodel.json"
    }

    /**
     * The repository as a choice only when this app can run it: its manifest parses (today an image in, named
     * numbers out) and the graph it names is at the top, within the manifest's own limit and [MAX_BYTES].
     */
    fun runnable(detail: String, manifest: String): HubChoice? {
        val parsed = runCatching { AnyManifest.parse(manifest) }.getOrNull() ?: return null
        val model = Json.parseToJsonElement(detail).jsonObject
        val id = model.text("id") ?: return null
        val size = model.files().firstOrNull { it.first == parsed.file }?.second ?: return null
        return HubChoice(id, size).takeIf { size in 1..minOf(MAX_BYTES, parsed.maxBytes) }
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.files(): List<Pair<String, Long?>> =
        (this["siblings"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { file: JsonElement ->
            val entry = file as? JsonObject ?: return@mapNotNull null
            val name = entry.text("rfilename") ?: return@mapNotNull null
            name to (entry["size"] as? JsonPrimitive)?.longOrNull
        }
}
