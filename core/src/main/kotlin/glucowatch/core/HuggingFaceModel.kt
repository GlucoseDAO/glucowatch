package glucowatch.core

import java.net.URI
import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A Hugging Face model repository, resolved from whatever the user typed: a repo id
 * (`owner/name`, optionally `owner/name@revision`), a repo page, or a `blob`/`resolve` link to
 * one file. A repo id alone is enough: [listingUrl] names the repo's files, [onnxFiles] keeps the
 * ONNX ones, and [downloadUrl] builds the download. Nothing here fetches; the phone app does that
 * only when the user asks, and only over HTTPS to huggingface.co.
 */
data class HuggingFaceModel(
    val repo: String,
    val revision: String = "main",
    val file: String? = null,
    val directory: String? = null,
) {
    /** The repo's file list, pinned to [revision]. */
    val listingUrl: String get() = "$HOST/api/models/$repo/revision/${encodePath(revision)}"

    /** [listingUrl] with each file's size and, for a large file, its SHA-256 ([parseBlobs]). */
    val blobsUrl: String get() = "$listingUrl?blobs=true"

    /** The repo's page, for the "not an ONNX repo" message and the status line. */
    val pageUrl: String get() = "$HOST/$repo/tree/${encodePath(revision)}"

    fun downloadUrl(name: String = requireNotNull(file) { "No ONNX file chosen" }): String {
        require(isOnnx(name)) { "Only .onnx files can be imported" }
        return artifactUrl(name)
    }

    fun artifactUrl(name: String): String {
        filePath(name)
        require(isOnnx(name) || name == "anymodel.json" || name.substringAfterLast('/') in setOf("onnx_meta.json", "scalers.json")) { "Unsupported model artifact" }
        return "$HOST/$repo/resolve/${encodePath(revision)}/${encodePath(name)}"
    }

    /** `owner/name` or `owner/name@revision`, for the status line under the field. */
    val label: String get() = if (revision == DEFAULT_REVISION) repo else "$repo@$revision"

    /** A tree link limits the chooser to that directory rather than the entire repository. */
    fun filesInDirectory(files: List<String>): List<String> = onnxFiles(files).filter {
        directory == null || it.startsWith("$directory/")
    }

    companion object {
        const val HOST = "https://huggingface.co"
        const val DEFAULT_REVISION = "main"
        const val DEFAULT_GLUCOSE_DAO = "GlucoseDao/WHAT_IF_FORECAST-KronLSTM-R.80-10h-planned_bolus-physio_consistency"
        /** The default model's name on a screen, as its makers spell it. */
        const val DEFAULT_GLUCOSE_DAO_NAME = "KronLSTM R.80"
        /** Its two graphs together (decode and history), read from the Hub on 2026-12-12; said before the download. */
        const val DEFAULT_GLUCOSE_DAO_BYTES = 43_043_047L
        const val TIMESTRAL = "GlucoseDao/WHAT_IF_FORECAST-Timestral_28M-R.81-2h-announced_meals-physio_consistency"

        private val NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,95}")
        private val REVISION = Regex("[A-Za-z0-9][A-Za-z0-9._/-]{0,127}")

        /** Plain names are searches; qualified repo ids and URLs identify an exact repository. */
        fun isSearch(input: String): Boolean = input.trim().let {
            it.isNotEmpty() && '/' !in it && ':' !in it && '@' !in it
        }

        fun searchUrl(query: String): String {
            val text = query.trim()
            require(text.length in 2..120 && text.none(Char::isISOControl)) { "Enter at least two letters of the model name" }
            return "$HOST/api/models?search=${URLEncoder.encode(text, "UTF-8")}&limit=20"
        }

        /**
         * GlucoseDao forecast repos the phone can run, newest publication first.
         * The Hub listing does not return these without a token, so the names are offered
         * as choices and the address is filled in when one is tapped.
         */
        fun glucoseDaoChoices(): List<HuggingFaceModel> = listOf(
            DEFAULT_GLUCOSE_DAO,
            TIMESTRAL,
            "GlucoseDao/DUAL_MODE-CITRAS-FM-W38.7-120h_past-116h_post-threemodes-hybridrefiner-ilet10-s43",
            "GlucoseDao/DUAL_MODE-CITRAS-FM-W38.2-120h_past-116h_post-threemodes-threesource-ilet3-s42",
            "GlucoseDao/DUAL_MODE-CITRAS-FM-W34.2-120h_past-116h_post-jointmask-carbgrams-s42",
            "GlucoseDao/NF-TFT-lossmard-ctx576-futurecarbs-fdrop0-refit-mv1-s42",
        ).map { HuggingFaceModel(it) }

        /** One owner's repositories. The caller still sends the token only to huggingface.co. */
        fun organizationUrl(owner: String): String {
            require(NAME.matches(owner)) { "'$owner' is not a Hugging Face owner" }
            return "$HOST/api/models?author=${URLEncoder.encode(owner, "UTF-8")}&limit=100&full=true"
        }

        /**
         * A short row label for a GlucoseDao-style repo id. The full id stays the download address.
         * Unknown names stay as published, without the owner.
         */
        fun choiceLabel(repo: String): String {
            val name = repo.substringAfter('/')
            if (name.startsWith("WHAT_IF_FORECAST-KronLSTM-R.80-")) return "KronLSTM R.80 · 10 h"
            if (name.startsWith("WHAT_IF_FORECAST-Timestral_28M-R.81-")) return "Timestral R.81 · 2 h"
            val dual = Regex("""DUAL_MODE-CITRAS-FM-(W\d+(?:\.\d+)?)""").find(name)
            if (dual != null) return "CITRAS-FM ${dual.groupValues[1]}"
            if (name.startsWith("INPAINT-CITRAS")) return "INPAINT-CITRAS"
            if (name.startsWith("NF-TFT")) return "NF-TFT"
            if (name.startsWith("CITRAS")) return "CITRAS"
            return name
        }

        /** Untrusted Hub search results may name repositories, never arbitrary download hosts. */
        fun parseSearchResults(json: String): List<HuggingFaceModel> {
            val entries = runCatching { Json.parseToJsonElement(json).jsonArray }
                .getOrElse { throw IllegalArgumentException("Hugging Face returned an unexpected search answer") }
            return entries.mapNotNull { entry ->
                val id = runCatching { entry.jsonObject["id"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                    ?: return@mapNotNull null
                val parts = id.split('/')
                if (parts.size != 2) return@mapNotNull null
                runCatching { HuggingFaceModel(repoId(parts[0], parts[1])) }.getOrNull()
            }.distinctBy { it.repo }.take(20)
        }

        /** The Hub tag that marks a repository as a glucose forecast for this picker. */
        const val FORECAST_TAG = "glucose-forecasting"

        /**
         * Whether an owner's repository is a glucose forecast: it carries [FORECAST_TAG]. The tag alone decides, since a
         * name does not say what a model does (INPAINT-CITRAS only fills gaps). A repository with `anymodel.json` is
         * an on-phone image or sensor model, never a forecast.
         */
        fun isGlucoseForecast(tags: List<String>, files: List<String>): Boolean =
            "anymodel.json" !in files && FORECAST_TAG in tags

        /**
         * Glucose forecasts from an owner listing ([isGlucoseForecast]) that carry an ONNX graph.
         * Newest publication first. Ids that are not a real `owner/name` are dropped.
         */
        fun parseOrganization(json: String): List<HuggingFaceModel> {
            val entries = runCatching { Json.parseToJsonElement(json).jsonArray }
                .getOrElse { throw IllegalArgumentException("Hugging Face returned an unexpected model list") }
            return entries.mapNotNull { entry ->
                val obj = runCatching { entry.jsonObject }.getOrNull() ?: return@mapNotNull null
                val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val parts = id.split('/')
                if (parts.size != 2) return@mapNotNull null
                val files = obj["siblings"]?.let { runCatching { it.jsonArray }.getOrNull() }.orEmpty().mapNotNull { file ->
                    runCatching { file.jsonObject["rfilename"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                }
                if (files.none { isOnnx(it) }) return@mapNotNull null
                val tags = obj["tags"]?.let { runCatching { it.jsonArray }.getOrNull() }.orEmpty()
                    .mapNotNull { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
                if (!isGlucoseForecast(tags, files)) return@mapNotNull null
                val model = runCatching { HuggingFaceModel(repoId(parts[0], parts[1])) }.getOrNull() ?: return@mapNotNull null
                model to (obj["createdAt"]?.jsonPrimitive?.contentOrNull ?: "")
            }.sortedByDescending { it.second }.map { it.first }.distinctBy { it.repo }.take(40)
        }

        fun isOnnx(name: String) = name.endsWith(".onnx", ignoreCase = true)

        /**
         * Reads `owner/name`, `owner/name@revision`, or any huggingface.co link to a repo, a tree,
         * or a single file. Anything else is rejected with a message the user can act on.
         */
        fun parse(input: String): HuggingFaceModel {
            val text = input.trim()
            require(text.isNotEmpty()) { "Enter a Hugging Face model repo, such as owner/model" }
            val looksLikeUrl = "://" in text || text.startsWith("huggingface.co/", ignoreCase = true)
            return if (looksLikeUrl) fromUrl(text) else fromRepoId(text)
        }

        private fun fromUrl(text: String): HuggingFaceModel {
            val uri = runCatching { URI(if ("://" in text) text else "https://$text") }
                .getOrElse { throw IllegalArgumentException("That is not a valid link") }
            require(uri.scheme.equals("https", ignoreCase = true)) { "Model downloads must use https://" }
            require(uri.host != null && uri.host.equals("huggingface.co", ignoreCase = true)) {
                "Only huggingface.co links are supported"
            }
            require(uri.userInfo == null && uri.port in setOf(-1, 443)) { "Use a standard huggingface.co HTTPS link" }
            val segments = (uri.path ?: "").trim('/').split('/').filter(String::isNotEmpty)
            require(segments.size >= 2) { "Use a link like https://huggingface.co/owner/model" }
            val repo = repoId(segments[0], segments[1])
            if (segments.size == 2) return HuggingFaceModel(repo)
            val kind = segments[2]
            require(kind in setOf("resolve", "blob", "tree")) {
                "Use the repo page, or a link to one .onnx file (…/resolve/main/model.onnx)"
            }
            require(segments.size >= 4) { "That link has no revision; use …/$kind/main/…" }
            val revision = revision(segments[3])
            val path = segments.drop(4).joinToString("/")
            if (kind == "tree") return HuggingFaceModel(repo, revision, directory = path.takeIf(String::isNotEmpty)?.let(::filePath))
            if (path.isEmpty()) return HuggingFaceModel(repo, revision)
            require(isOnnx(path)) { "That link is not an .onnx file" }
            return HuggingFaceModel(repo, revision, filePath(path))
        }

        private fun fromRepoId(text: String): HuggingFaceModel {
            val at = text.indexOf('@')
            val id = if (at >= 0) text.substring(0, at) else text
            val revision = if (at >= 0) revision(text.substring(at + 1)) else DEFAULT_REVISION
            val parts = id.trim('/').split('/')
            require(parts.size == 2) { "Use owner/model, or paste the repo's huggingface.co link" }
            return HuggingFaceModel(repoId(parts[0], parts[1]), revision)
        }

        private fun repoId(owner: String, name: String): String {
            require(NAME.matches(owner) && NAME.matches(name)) { "'$owner/$name' is not a Hugging Face repo id" }
            return "$owner/$name"
        }

        private fun revision(value: String): String {
            require(REVISION.matches(value) && ".." !in value) { "'$value' is not a branch, tag or commit" }
            return value
        }

        private fun filePath(path: String): String {
            require(".." !in path && !path.startsWith("/")) { "That file path is not allowed" }
            return path
        }

        /** Percent-encodes each segment but keeps the `/` between them. */
        private fun encodePath(path: String) = path.split('/').joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }

        /**
         * The `siblings[].rfilename` names from the model info endpoint. A repo with no files
         * (gated, or still empty) yields an empty list rather than an error, so the caller can
         * say which repo it was.
         */
        fun parseFileList(json: String): List<String> {
            val root = runCatching { Json.parseToJsonElement(json.ifBlank { "{}" }).jsonObject }
                .getOrElse { throw IllegalArgumentException("Hugging Face returned an unexpected answer") }
            val siblings = root["siblings"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyList()
            return siblings.mapNotNull { entry ->
                runCatching { entry.jsonObject["rfilename"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            }.filter { it.isNotBlank() && ".." !in it && !it.startsWith("/") }
        }

        /** A file as [blobsUrl] lists it: its size, and the SHA-256 the Hub keeps for a large file. */
        data class Blob(val size: Long, val sha256: String?)

        /** Files with a stated size from a [blobsUrl] answer, by name. A file with no size is left out. */
        fun parseBlobs(json: String): Map<String, Blob> {
            val root = runCatching { Json.parseToJsonElement(json.ifBlank { "{}" }).jsonObject }
                .getOrElse { throw IllegalArgumentException("Hugging Face returned an unexpected answer") }
            val siblings = root["siblings"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyMap()
            return siblings.mapNotNull { entry ->
                val file = runCatching { entry.jsonObject }.getOrNull() ?: return@mapNotNull null
                val name = file["rfilename"]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() } ?: return@mapNotNull null
                val size = file["size"]?.let { runCatching { it.jsonPrimitive.contentOrNull?.toLongOrNull() }.getOrNull() }
                    ?.takeIf { it >= 0 } ?: return@mapNotNull null
                val sha = file["lfs"]?.let { runCatching { it.jsonObject["sha256"]?.jsonPrimitive?.contentOrNull }.getOrNull() }
                    ?.lowercase()?.takeIf { it.matches(Regex("[a-f0-9]{64}")) }
                name to Blob(size, sha)
            }.toMap()
        }

        /**
         * The importable ONNX files, best first: `model.onnx` and other top-level files before
         * ones nested in folders, then shortest name. Files ONNX keeps its weights beside
         * (`.onnx_data`, `.onnx.data`) are not importable on their own and are left out.
         */
        fun onnxFiles(files: List<String>): List<String> = files
            .filter { isOnnx(it) }
            .sortedWith(compareBy({ it.count { c -> c == '/' } }, { if (it == "model.onnx") 0 else 1 }, { it.length }, { it }))
    }
}

/** The Hub token must never follow a download redirect to a CDN or another host. */
object HuggingFaceAuth {
    fun authorization(url: String, token: String): String? {
        val value = token.trim()
        require(value.none { it == '\r' || it == '\n' }) { "The Hugging Face token must be on one line" }
        if (value.isEmpty()) return null
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        return "Bearer $value".takeIf {
            uri.scheme.equals("https", true) && uri.host.equals("huggingface.co", true) &&
                uri.port in setOf(-1, 443) && uri.userInfo == null
        }
    }
}
