package glucowatch.core.trial

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SharedFilesTest {
    private val base = createTempDirectory("shared-files").toFile()
    private val root = File(base, "results")
    private val shares = SharedFiles(root)
    @AfterTest fun clean() { base.deleteRecursively() }

    private fun share(text: String) = shares.create("study-a-results-2026-12-26.csv").apply { writeText(text) }

    /** gluco-astra, 655327603: "Study A" and "Study-A" exported on one day had one path, and a late reader got the second. */
    @Test fun `a share opened late still reads its own trial after another export of the same name`() {
        val first = share("Study A"); val second = share("Study-A")
        assertEquals(first.name, second.name)
        assertNotEquals(first.path, second.path)
        assertEquals("Study A", first.readText())
        assertEquals("Study-A", second.readText())
    }

    @Test fun `cancelling one export leaves the earlier share, and its path is not used again`() {
        val first = share("Study A"); val second = share("Study-A")
        shares.remove(second)
        assertFalse(second.exists() || second.parentFile.exists())
        assertEquals("Study A", first.readText())
        share("third")
        assertFalse(second.exists())
    }

    @Test fun `only shares over a day old are tidied, and never the one waiting to be saved`() {
        val now = System.currentTimeMillis()
        fun aged(file: File) = file.apply { setLastModified(now - SharedFiles.KEEP_MS - 60_000L); parentFile.setLastModified(lastModified()) }
        val old = aged(share("old")); val waiting = aged(share("waiting")); val recent = share("recent")
        val flat = File(root, "from-an-earlier-version.csv").apply { writeText("x"); setLastModified(now - SharedFiles.KEEP_MS - 60_000L) }
        shares.tidy(now, keep = waiting)
        assertFalse(old.parentFile.exists() || flat.exists())
        assertTrue(waiting.exists() && recent.exists())
    }

    @Test fun `nothing outside the folder is removed`() {
        val other = File(base, "other.csv").apply { writeText("x") }
        shares.remove(other)
        assertTrue(other.exists())
    }

    @Test fun `an old folder with a recent file is kept`() {
        val now = System.currentTimeMillis(); val file = share("recent")
        file.parentFile.setLastModified(now - SharedFiles.KEEP_MS - 60_000L)
        shares.tidy(now)
        assertTrue(file.exists())
    }

    @Test fun `a name that would leave the folder is refused`() {
        for (name in listOf("../other.csv", "a/b.csv", "a\\b.csv", "..", ".", " ")) assertFailsWith<IllegalArgumentException>(name) { shares.create(name) }
        assertFalse(root.exists())
    }
}
