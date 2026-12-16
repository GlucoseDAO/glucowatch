package glucowatch.core.anymodel

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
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
 * One of the organisation's models as Any model's catalogue lists it: its one-line [summary] (the card's own, or
 * what goes in and comes out), the size of its graph, and whether this phone runs it. A model it cannot run yet
 * says [why], so the list shows it greyed instead of hiding it.
 */
data class HubEntry(
    val repo: String,
    val summary: String,
    val bytes: Long? = null,
    val why: String = "",
    /** The organisation's own order of its collection (the card's `glucosuite.position`), when it gives one. */
    val position: Int = Int.MAX_VALUE,
    /** What the model is built on, in plain words (the card's `glucosuite.backbone`), when the card says. */
    val backbone: String = "",
    /** How well it did, in the makers' words (the card's `glucosuite.accuracy`), when the card says. */
    val accuracy: String = "",
) {
    /** The line that tells two models of one task apart: what each is built on and how well it did. */
    val detail: String get() = listOf(backbone, accuracy).filter { it.isNotEmpty() }.joinToString(" · ")
    val name: String get() = repo.substringAfter('/')
    val runsHere: Boolean get() = why.isEmpty()
    /** "111 MB", "under 1 MB", or nothing while the size is not known. */
    val size: String get() = bytes?.let { if (it < 500_000) "under 1 MB" else "${(it + 500_000) / 1_000_000} MB" }.orEmpty()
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

    /**
     * The repository as the catalogue lists it, from its page ([detailUrl]) and its manifest ([manifestUrl]; null when
     * it could not be read). Never dropped: a model the phone cannot run says why. Input kinds the contract names
     * but the app does not run yet are said in words a person knows, before the parser's own complaint.
     */
    fun entry(repo: String, detail: String, manifest: String?): HubEntry {
        val page = runCatching { Json.parseToJsonElement(detail).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
        val card = page["cardData"] as? JsonObject
        val position = ((card?.get("glucosuite") as? JsonObject)?.get("position") as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
            ?: Int.MAX_VALUE
        val cardSummary = card?.text("summary")?.let(::plain)
        val suite = card?.get("glucosuite") as? JsonObject
        val backbone = suite?.text("backbone")?.let(::plain).orEmpty()
        val accuracy = suite?.text("accuracy")?.let(::plain).orEmpty()
        val files = page.files()
        fun made(summary: String, bytes: Long?, why: String) = HubEntry(repo, cardSummary ?: summary, bytes, why, position, backbone, accuracy)
        if (manifest == null) return made("", null, "Its anymodel.json could not be read")
        val raw = runCatching { Json.parseToJsonElement(manifest).jsonObject }.getOrNull()
        val kind = ((raw?.get("input") as? JsonObject)?.get("kind") as? JsonPrimitive)?.takeIf { it.isString }?.content
        val graphSize = (raw?.get("file") as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.let { name -> files.firstOrNull { it.first == name }?.second }
        val parsed = runCatching { AnyManifest.parse(manifest) }
        val manifestParsed = parsed.getOrNull()
            ?: return made("", graphSize, NOT_YET[kind] ?: "The app cannot read its anymodel.json: ${parsed.exceptionOrNull()?.message}")
        val summary = describe(manifestParsed)
        val size = files.firstOrNull { it.first == manifestParsed.file }?.second
            ?: return made(summary, null, "Its graph ${manifestParsed.file} is not at the top of the repository")
        val limit = minOf(MAX_BYTES, manifestParsed.maxBytes)
        if (size !in 1..limit) return made(summary, size, "Too large for the phone: the app runs up to ${limit / (1024 * 1024)} MB")
        return made(summary, size, "")
    }

    /** What a person sees of a manifest in one line, when the card gives no summary. */
    fun describe(manifest: AnyManifest): String {
        val output = manifest.output
        return when (val input = manifest.input) {
            is AnyManifest.ImageInput -> (if (input.camera == "front") "A selfie" else "A photo") + " in, " + when (output) {
                is AnyManifest.ValuesOutput -> output.values.take(3).joinToString(", ") { it.name.replace('_', ' ') } +
                    (if (output.values.size > 3) ", …" else "") + " out"
                is AnyManifest.EventsOutput -> "${output.event}s out"
            }
            is AnyManifest.CameraInput -> "A fingertip on the ${input.camera} camera in, ${(output as? AnyManifest.EventsOutput)?.event ?: "value"}s out"
            is AnyManifest.SensorsInput -> "The phone's motion sensors in, ${(output as? AnyManifest.EventsOutput)?.event ?: "value"}s out"
            is AnyManifest.PpgInput -> "A pulse recording in, " + ((output as? AnyManifest.ValuesOutput)?.values?.take(3)?.joinToString(", ") { it.name.replace('_', ' ') } ?: "values") + " out"
        }
    }

    /**
     * The catalogue in the order it is shown: what this phone runs first, then what it cannot run yet; within each,
     * the organisation's own order, then by name.
     */
    fun sorted(entries: List<HubEntry>): List<HubEntry> =
        entries.distinctBy { it.repo }.sortedWith(compareBy<HubEntry>({ !it.runsHere }, { it.position }, { it.name.lowercase() }))

    /** The catalogue as the phone keeps it between visits, so it stands at once and offline. */
    fun encode(entries: List<HubEntry>): String = buildJsonArray {
        entries.forEach { e ->
            add(buildJsonObject {
                put("repo", e.repo); put("summary", e.summary); e.bytes?.let { put("bytes", it) }; put("why", e.why)
                if (e.position != Int.MAX_VALUE) put("position", e.position)
                if (e.backbone.isNotEmpty()) put("backbone", e.backbone)
                if (e.accuracy.isNotEmpty()) put("accuracy", e.accuracy)
            })
        }
    }.toString()

    fun decode(text: String): List<HubEntry> =
        (runCatching { Json.parseToJsonElement(text) }.getOrNull() as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { item ->
            val e = item as? JsonObject ?: return@mapNotNull null
            val repo = e.text("repo")?.takeIf { it.count { c -> c == '/' } == 1 && NAME.matches(it.substringAfter('/')) } ?: return@mapNotNull null
            HubEntry(repo, e.text("summary").orEmpty(), (e["bytes"] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0 },
                e.text("why").orEmpty(), (e["position"] as? JsonPrimitive)?.intOrNull ?: Int.MAX_VALUE,
                e.text("backbone").orEmpty(), e.text("accuracy").orEmpty())
        }

    /** Input kinds a published manifest uses that this app does not run yet, in a person's words. */
    private val NOT_YET = mapOf(
        "window" to "Reads a watch's motion sensors: not in the app yet",
        "face_video" to "Needs a selfie video: not in the app yet",
        "series" to "Reads a series of readings: not in the app yet",
    )

    /** A card's text on one line, without markup, at most 160 characters. */
    private fun plain(text: String): String? = text.replace(Regex("\\s+"), " ").trim().filter { !it.isISOControl() }
        .let { if (it.length > 160) it.take(159).trimEnd() + "…" else it }.takeIf { it.isNotEmpty() }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.files(): List<Pair<String, Long?>> =
        (this["siblings"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { file: JsonElement ->
            val entry = file as? JsonObject ?: return@mapNotNull null
            val name = entry.text("rfilename") ?: return@mapNotNull null
            name to (entry["size"] as? JsonPrimitive)?.longOrNull
        }
}
