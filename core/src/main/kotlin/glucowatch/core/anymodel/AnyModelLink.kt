package glucowatch.core.anymodel

import java.net.URI

/**
 * An on-phone model published anywhere, not only on Hugging Face: a plain HTTPS link to its `anymodel.json`
 * (a mirror, a lab's own site, a release page). The graph the manifest names is fetched from the same folder.
 * Nothing here fetches; no Hugging Face token is ever sent to such a host.
 */
object AnyModelLink {
    const val MANIFEST = "anymodel.json"

    /** The manifest's address, or null when [text] is not an HTTPS link that ends in `/anymodel.json`. */
    fun parse(text: String): URI? {
        val uri = runCatching { URI(text.trim()) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrEmpty() || uri.userInfo != null) return null
        if (uri.rawQuery != null || uri.rawFragment != null) return null
        val path = uri.rawPath ?: return null
        if (!path.endsWith("/$MANIFEST") || ".." in path) return null
        return uri
    }

    /** The address of [file], a plain file name from the manifest, in the manifest's own folder. */
    fun fileUrl(manifest: URI, file: String): URI {
        require(file.isNotEmpty() && file.none { it == '/' || it == '\\' || it.isISOControl() } && ".." !in file) { "The manifest names a file outside its folder" }
        return manifest.resolve(java.net.URLEncoder.encode(file, "UTF-8").replace("+", "%20"))
    }
}
