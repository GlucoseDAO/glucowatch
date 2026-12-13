package glucowatch.core.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** One file of a published release: its exact name, where it downloads from, and its size in bytes (0 when unstated). */
data class ReleaseAsset(val name: String, val url: String, val size: Long)

/**
 * A published GlucoWatch release as GitHub's public API describes it (`/releases/latest`), read with no account.
 * Only a published release counts: a draft or a pre-release is refused with a reason a person can read.
 */
data class PublishedRelease(val tag: String, val version: String, val assets: List<ReleaseAsset>) {
    fun asset(name: String): ReleaseAsset? = assets.firstOrNull { it.name == name }

    companion object {
        /** The version a release tag names: `v0.1.27` (tagged on the F-Droid commit) or `full-v0.1.27`. */
        fun versionOf(tag: String): String = tag.removePrefix("full-").removePrefix("v")

        /** Throws [IllegalArgumentException] saying why the answer is no usable release. */
        fun parse(text: String): PublishedRelease {
            val json = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrElse { throw IllegalArgumentException("GitHub's answer could not be read") }
            fun flag(name: String) = (json[name] as? kotlinx.serialization.json.JsonPrimitive)?.booleanOrNull == true
            require(!flag("draft") && !flag("prerelease")) { "The latest release is not published" }
            val tag = (json["tag_name"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
            require(!tag.isNullOrBlank()) { "GitHub's answer names no release" }
            val version = versionOf(tag)
            require(WatchReleasePlan.numbers(version) != null) { "The release's name ($tag) is no version" }
            val assets = runCatching { json["assets"]!!.jsonArray }.getOrNull().orEmpty().mapNotNull { element ->
                val asset = element as? JsonObject ?: return@mapNotNull null
                val name = runCatching { asset["name"]!!.jsonPrimitive.content }.getOrNull() ?: return@mapNotNull null
                val url = runCatching { asset["browser_download_url"]!!.jsonPrimitive.content }.getOrNull() ?: return@mapNotNull null
                ReleaseAsset(name, url, runCatching { asset["size"]!!.jsonPrimitive.longOrNull }.getOrNull() ?: 0L)
            }
            return PublishedRelease(tag, version, assets)
        }
    }
}

/** One package the watch would take from a release. */
data class WatchDownload(val packageName: String, val asset: ReleaseAsset)

/** What a release means for this watch. */
sealed interface WatchPlan {
    /** Nothing newer for what is installed. */
    data class UpToDate(val version: String) : WatchPlan
    /** The packages to download and install together, the watch app before the face. */
    data class Update(val version: String, val downloads: List<WatchDownload>) : WatchPlan {
        val bytes: Long get() = downloads.sumOf { it.asset.size }
        val hasApp: Boolean get() = downloads.any { it.packageName == WatchReleasePlan.APP }
        val hasFace: Boolean get() = downloads.any { it.packageName == WatchReleasePlan.FACE }
        /** "App + face", "App" or "Face": what the screen says is in the update. */
        val contents: String get() = when { hasApp && hasFace -> "App + face"; hasApp -> "App"; else -> "Face" }
    }
    /** The release is newer but cannot be taken, with the reason. */
    data class Unusable(val version: String, val reason: String) : WatchPlan
}

/**
 * Which files of a release a full watch app takes when it updates itself from GitHub (D36): the full watch app, and
 * the face only when a face is installed. A face that is not installed is never added: choosing a face is the
 * wearer's. Pure, so the rules are tested on the JVM; the watch then checks each downloaded file's signature itself.
 */
object WatchReleasePlan {
    const val APP = "io.github.antonkulaga.glucowatch"
    const val FACE = "io.github.antonkulaga.glucowatch.watchface"

    fun appAsset(version: String) = "glucowatch-full-$version.apk"
    fun faceAsset(version: String) = "glucowatch-watchface-$version.apk"

    /** A dotted version as numbers (`0.1.20.04` is 0, 1, 20, 4); null when it is no such version. */
    fun numbers(version: String): List<Int>? {
        val parts = version.split('.')
        if (parts.isEmpty() || parts.any { it.isEmpty() || it.length > 9 || !it.all(Char::isDigit) }) return null
        return parts.map(String::toInt)
    }

    /** Negative, zero or positive as [a] is older than, the same as or newer than [b]; an unreadable version is oldest. */
    fun compare(a: String, b: String): Int {
        val x = numbers(a) ?: emptyList()
        val y = numbers(b) ?: emptyList()
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    /**
     * [installed] maps each installed GlucoWatch package to its version name; the face is absent when no face is
     * installed. The watch app must be there: it is the app asking.
     */
    fun plan(release: PublishedRelease, installed: Map<String, String>): WatchPlan {
        val app = installed[APP] ?: return WatchPlan.Unusable(release.version, "The watch app's own version could not be read")
        val wanted = buildList {
            if (compare(release.version, app) > 0) add(APP to appAsset(release.version))
            installed[FACE]?.let { face -> if (compare(release.version, face) > 0) add(FACE to faceAsset(release.version)) }
        }
        if (wanted.isEmpty()) return WatchPlan.UpToDate(app)
        val downloads = wanted.map { (name, file) ->
            val asset = release.asset(file) ?: return WatchPlan.Unusable(release.version, "Release ${release.version} has no $file")
            if (!asset.url.startsWith("https://")) return WatchPlan.Unusable(release.version, "Release ${release.version} offers $file over an unsafe address")
            WatchDownload(name, asset)
        }
        return WatchPlan.Update(release.version, downloads)
    }

    /**
     * Whether a tap may go on: the packages now ready are exactly the ones the screen showed when it was drawn. A set
     * that changed under the screen (withdrawn, replaced, a file gone) is shown again first, never installed unseen.
     */
    fun sameOffer(shown: List<String>, now: List<String>): Boolean = shown.isNotEmpty() && shown.sorted() == now.sorted()

    /** Megabytes for a screen: "2.9 MB"; empty when the size is unknown. */
    fun megabytes(bytes: Long): String = if (bytes <= 0) "" else "%.1f MB".format(java.util.Locale.ROOT, bytes / 1_000_000.0)
}
