package glucowatch.core

/**
 * Where the import of a forecast model stands, so the person can tell work from a hang: the file list is
 * being read, a named file is coming down ([bytes] of [total] when the server said how large it is), or
 * the finished files are being checked on the phone.
 */
data class ModelProgress(val stage: Stage, val part: String = "", val bytes: Long = 0, val total: Long? = null) {
    enum class Stage { LISTING, DOWNLOADING, CHECKING }

    /** 0 to 1 while a file of known size downloads; null when there is nothing to measure against. */
    val fraction: Float?
        get() = if (stage == Stage.DOWNLOADING && total != null && total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else null

    val label: String
        get() = when (stage) {
            Stage.LISTING -> "Reading the model's file list"
            Stage.CHECKING -> "Checking the model on this phone"
            Stage.DOWNLOADING -> {
                val name = part.ifBlank { "the model" }
                val share = fraction
                if (share != null) "Downloading $name: ${megabytes(bytes)} of ${megabytes(total!!)} MB (${(share * 100).toInt()} %)"
                else "Downloading $name: ${megabytes(bytes)} MB"
            }
        }

    companion object {
        /** One decimal, with a point whatever the phone's language, so the text does not jump between formats. */
        fun megabytes(bytes: Long): String {
            val tenths = (bytes.coerceAtLeast(0) * 10 + 524_288) / 1_048_576
            return "${tenths / 10}.${tenths % 10}"
        }
    }
}

/**
 * Counts the bytes of one download and reports every [step] bytes, and once more at the end: often enough
 * for a moving bar, seldom enough not to flood the screen.
 */
class DownloadMeter(private val part: String, total: Long?, private val step: Long = 256 * 1024, private val report: (ModelProgress) -> Unit) {
    private val total = total?.takeIf { it > 0 }
    private var bytes = 0L
    private var reported = -1L

    init { emit() }

    fun add(count: Int) {
        bytes += count
        if (bytes - reported >= step) emit()
    }

    fun done() { if (reported != bytes) emit() }

    private fun emit() {
        reported = bytes
        report(ModelProgress(ModelProgress.Stage.DOWNLOADING, part, bytes, total))
    }
}
