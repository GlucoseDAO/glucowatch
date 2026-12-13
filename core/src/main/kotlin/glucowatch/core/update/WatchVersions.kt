package glucowatch.core.update

/**
 * What a paired watch runs, as it told the phone over the link (package to versionCode), and how that reads beside
 * the phone app's own version. The link carries version codes only, so the names of past releases are listed here.
 */
object WatchVersions {
    const val APP = "io.github.antonkulaga.glucowatch"
    const val FACE = "io.github.antonkulaga.glucowatch.watchface"

    /** What the phone shows under a paired watch: [text] always, [advice] only when something should be updated. */
    class Report(val text: String, val advice: String?)

    /** The release name of [code]; the phone's own when it is the phone's code, "build N" for one not listed. */
    fun name(code: Long, ownCode: Long, ownName: String): String = if (code == ownCode) ownName else NAMES[code] ?: "build $code"

    /** [installed] as the watch reported it. The watch app is always there; a face that is not installed is left out. */
    fun describe(installed: Map<String, Long>, ownCode: Long, ownName: String): Report {
        val app = installed[APP]
        val face = installed[FACE]
        val text = listOf(
            "Watch app " + (app?.let { name(it, ownCode, ownName) } ?: "not reported"),
            "face " + (face?.let { name(it, ownCode, ownName) } ?: "not installed"),
        ).joinToString(" · ")
        val codes = listOfNotNull(app, face)
        val advice = when {
            codes.any { it < ownCode } -> "Older than this phone app ($ownName). Update the watch."
            codes.any { it > ownCode } -> "Newer than this phone app ($ownName). Update the phone app."
            else -> null
        }
        return Report(text, advice)
    }

    /** One line for a preference: `package=code;package=code`. */
    fun encode(installed: Map<String, Long>): String = installed.entries.sortedBy { it.key }.joinToString(";") { "${it.key}=${it.value}" }

    fun decode(text: String): Map<String, Long> = text.split(';').mapNotNull { pair ->
        val code = pair.substringAfter('=', "").toLongOrNull() ?: return@mapNotNull null
        pair.substringBefore('=').takeIf { it.isNotBlank() }?.let { it to code }
    }.toMap()

    // Every release so far (the tags' versionCode and versionName). Add the new pair with each version commit; a
    // code missing here still reads correctly as "build N".
    private val NAMES: Map<Long, String> = mapOf(
        1L to "0.1.0", 2L to "0.1.1", 3L to "0.1.2", 4L to "0.1.3", 5L to "0.1.4", 6L to "0.1.5", 7L to "0.1.6", 8L to "0.1.7",
        9L to "0.1.8", 10L to "0.1.9", 11L to "0.1.10", 12L to "0.1.11", 13L to "0.1.12", 14L to "0.1.13", 15L to "0.1.14",
        16L to "0.1.15", 17L to "0.1.16", 18L to "0.1.17", 19L to "0.1.18", 20L to "0.1.19", 21L to "0.1.20", 22L to "0.1.20.01",
        23L to "0.1.20.02", 24L to "0.1.20.03", 25L to "0.1.20.04", 26L to "0.1.21", 27L to "0.1.22", 28L to "0.1.23",
        29L to "0.1.24", 30L to "0.1.25", 31L to "0.1.26", 32L to "0.1.27", 33L to "0.1.28", 34L to "0.1.29", 35L to "0.1.30",
        36L to "0.1.31", 37L to "0.1.32", 38L to "0.1.33", 39L to "0.1.34", 40L to "0.1.35",
    )
}
