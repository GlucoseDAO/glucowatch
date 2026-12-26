package glucowatch.core.trial

import java.io.File
import java.util.UUID

/**
 * Files handed to other apps, which may open them much later. Each gets a folder of its own under [root], so its path
 * is never used again: an app that opens an earlier share reads that file or none, never another trial's.
 */
class SharedFiles(private val root: File) {
    /** A new path for a file the person sees as [name]; nothing is written yet. */
    fun create(name: String): File {
        require(name.isNotBlank() && name != "." && name != ".." && name.none { it == '/' || it == '\\' }) { "Not a file name: $name" }
        return File(File(root, UUID.randomUUID().toString()).apply { mkdirs() }, name)
    }

    /** Removes this file and its folder, and no other share. A file outside [root] is left alone. */
    fun remove(file: File) {
        val folder = file.parentFile ?: return
        if (folder == root) file.delete()
        else if (folder.parentFile == root) folder.deleteRecursively()
    }

    /** Removes what is older than [KEEP_MS], except [keep], which still waits to be saved. */
    fun tidy(nowMs: Long, keep: File? = null) {
        root.listFiles().orEmpty().filter { it != keep && it != keep?.parentFile }.forEach { entry ->
            val newest = (entry.listFiles().orEmpty().toList() + entry).maxOf { it.lastModified() }
            if (nowMs - newest > KEEP_MS) entry.deleteRecursively()
        }
    }

    companion object {
        /** A day: long enough for a mail that is finished later, short enough that health data does not pile up. */
        const val KEEP_MS = 24 * 3_600_000L
    }
}
