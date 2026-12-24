package glucowatch.core

import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FetchLogTextTest {
    private val zone = ZoneId.of("Europe/Berlin")

    /** A line at [time] with [result], a reading [age] minutes old from [readingTime], at [battery] %, off the charger. */
    private fun line(time: String, trigger: String = "alarm", result: String = "ok", age: Int = 3, readingTime: String = "", battery: Int = 80, doze: Boolean = false, charging: Boolean = false) =
        "$time,$trigger,phone,$result,$age,bluetooth,$battery,$charging,$doze,false,$time,0,$readingTime,,true,0,2"

    private fun log(vararg lines: String) = listOf(FetchLogText.HEADER) + lines

    @Test
    fun `a gap between two refreshes is a no-refresh stretch that names what started the next one`() {
        val gaps = FetchLogText.gaps(log(
            line("2026-12-23 20:00:00"),
            line("2026-12-23 20:05:00"),
            line("2026-12-23 20:42:00", trigger = "looked", doze = true),
        ), zone = zone)
        assertEquals(1, gaps.size)
        assertEquals("No refresh 12-23 20:05 → 20:42 (37 min)", gaps[0].first)
        assertTrue("the next refresh came from looked, with Wear OS in Doze" in gaps[0].second, gaps[0].second)
    }

    @Test
    fun `the phone's log names Android in the Doze note`() {
        val gaps = FetchLogText.gaps(log(line("2026-12-23 20:00:00"), line("2026-12-23 21:00:00", doze = true)), system = "Android", zone = zone)
        assertTrue("with Android in Doze" in gaps.single().second)
    }

    @Test
    fun `failed refreshes make a no-fresh-reading stretch measured from the last reading, and an open one is ongoing`() {
        val lines = log(
            line("2026-12-23 21:00:00", readingTime = "2026-12-23 20:57:00"),
            line("2026-12-23 21:05:00", result = "error: Phone: not answering", age = 8, readingTime = "2026-12-23 20:57:00"),
            line("2026-12-23 21:10:00", result = "error: Phone: not answering", age = 13, readingTime = "2026-12-23 20:57:00"),
            line("2026-12-23 21:15:00", result = "error: Phone: not answering", age = 18, readingTime = "2026-12-23 20:57:00"),
            line("2026-12-23 21:20:00", readingTime = "2026-12-23 21:18:00"),
            line("2026-12-23 21:25:00", age = 20, readingTime = "2026-12-23 21:05:00"),
            line("2026-12-23 21:30:00", age = 25, readingTime = "2026-12-23 21:05:00"),
        )
        val gaps = FetchLogText.gaps(lines, zone = zone)
        assertEquals("No fresh reading since 12-23 21:05, ongoing", gaps[0].first)
        assertTrue("no reading newer than 15 min" in gaps[0].second)
        assertEquals("No fresh reading 12-23 20:57 → 21:15 (18 min)", gaps[1].first)
        assertTrue("refreshes ran but failed: Phone: not answering" in gaps[1].second)
    }

    @Test
    fun `no trouble gives no gaps`() {
        assertTrue(FetchLogText.gaps(log(line("2026-12-23 20:00:00"), line("2026-12-23 20:05:00")), zone = zone).isEmpty())
    }

    @Test
    fun `drain counts only time off the charger`() {
        val lines = log(
            line("2026-12-23 20:00:00", battery = 90),
            line("2026-12-23 21:00:00", battery = 86),
            line("2026-12-23 22:00:00", battery = 82),
            line("2026-12-23 23:00:00", battery = 100, charging = true),
        )
        val (rate, hours) = FetchLogText.drainPerHour(lines, zone)!!
        assertEquals(4.0, rate, 1e-9)
        assertEquals(2.0, hours, 1e-9)
        assertNull(FetchLogText.drainPerHour(log(line("2026-12-23 20:00:00")), zone))
    }

    @Test
    fun `trimming keeps the last week and the header`() {
        val now = FetchLogText.millis("2026-12-24 12:00:00", zone)!!
        val kept = FetchLogText.trimmed(log(line("2026-12-10 12:00:00"), line("2026-12-20 12:00:00")), now, zone)
        assertEquals(listOf(FetchLogText.HEADER, line("2026-12-20 12:00:00")), kept)
    }

    @Test
    fun `trimming halves a log over the size cap`() {
        val now = FetchLogText.millis("2026-12-24 12:00:00", zone)!!
        val many = (0 until 2_000).map { line(FetchLogText.format(now - (2_000 - it) * 60_000L, zone)) }
        val kept = FetchLogText.trimmed(log(*many.toTypedArray()), now, zone, maxBytes = 20_000)
        assertTrue(FetchLogText.body(kept).sumOf { it.length + 1 } <= 10_000)
        assertEquals(many.last(), kept.last())
    }

    @Test
    fun `the watch sends only lines after its mark, the newest that fit`() {
        val lines = log(line("2026-12-23 20:00:00"), line("2026-12-23 20:05:00"), line("2026-12-23 20:10:00"))
        assertEquals(listOf(line("2026-12-23 20:05:00"), line("2026-12-23 20:10:00")), FetchLogText.newerThan(lines, "2026-12-23 20:00:00"))
        assertEquals(3, FetchLogText.newerThan(lines, null).size)
        assertTrue(FetchLogText.newerThan(lines, "2026-12-23 20:10:00").isEmpty())
        val one = line("2026-12-23 20:10:00").length + 1
        assertEquals(listOf(line("2026-12-23 20:10:00")), FetchLogText.newerThan(lines, null, maxBytes = one))
    }

    @Test
    fun `the phone keeps a watch's lines once each, in time order`() {
        val old = log(line("2026-12-23 20:00:00"), line("2026-12-23 20:05:00"))
        val merged = FetchLogText.merged(old, listOf(line("2026-12-23 20:10:00"), line("2026-12-23 20:05:00")))
        assertEquals(log(line("2026-12-23 20:00:00"), line("2026-12-23 20:05:00"), line("2026-12-23 20:10:00")), merged)
        assertEquals(log(line("2026-12-23 20:10:00")), FetchLogText.merged(emptyList(), listOf(line("2026-12-23 20:10:00"))))
    }

    @Test
    fun `a field never breaks the CSV`() {
        assertEquals("a; b c", FetchLogText.field("a, b\nc"))
    }

    @Test
    fun `a share is a snapshot of last week's rows, and later lines never reach it`() {
        val now = FetchLogText.millis("2026-12-24 12:00:00", zone)!!
        val dir = kotlin.io.path.createTempDirectory("fetchlog").toFile()
        try {
            val live = java.io.File(dir, "phone-refresh-log.csv")
            live.writeText(log(line("2026-12-16 12:00:00"), line("2026-12-24 11:55:00")).joinToString("\n", postfix = "\n"))
            val copy = java.io.File(dir, "share/phone-refresh-log.csv")
            assertTrue(FetchLogText.snapshot(live, copy, now, zone))
            live.appendText(line("2026-12-24 12:00:00") + "\n")
            assertEquals(log(line("2026-12-24 11:55:00")), copy.readLines())
            val empty = java.io.File(dir, "share/none.csv")
            assertTrue(!FetchLogText.snapshot(java.io.File(dir, "missing.csv"), empty, now, zone))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a second share never replaces the copy a first recipient reads`() {
        val now = FetchLogText.millis("2026-12-24 12:00:00", zone)!!
        val dir = kotlin.io.path.createTempDirectory("fetchlog").toFile()
        try {
            val live = java.io.File(dir, "phone-refresh-log.csv")
            live.writeText(log(line("2026-12-24 11:55:00")).joinToString("\n", postfix = "\n"))
            val root = java.io.File(dir, "share")
            val first = java.io.File(FetchLogText.shareFolder(root, now), live.name)
            assertTrue(FetchLogText.snapshot(live, first, now, zone))
            live.appendText(line("2026-12-24 12:00:00") + "\n")
            val second = java.io.File(FetchLogText.shareFolder(root, now), live.name)
            assertTrue(FetchLogText.snapshot(live, second, now, zone))
            assertTrue(first.path != second.path)
            assertEquals(log(line("2026-12-24 11:55:00")), first.readLines())
            assertEquals(log(line("2026-12-24 11:55:00"), line("2026-12-24 12:00:00")), second.readLines())
            // A day later, a new share deletes both old folders.
            val later = now + FetchLogText.SHARE_KEEP_MS + 1
            FetchLogText.shareFolder(root, later)
            assertTrue(!first.exists() && !second.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a share folder that cannot be made fails at once instead of looping`() {
        val dir = kotlin.io.path.createTempDirectory("fetchlog").toFile()
        try {
            val notAFolder = java.io.File(dir, "share").apply { writeText("x") }
            assertTrue(runCatching { FetchLogText.shareFolder(notAFolder, 0L) }.exceptionOrNull() is java.io.IOException)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a log is trimmed on a write once its first row is over a week old or it is past the cap`() {
        val now = FetchLogText.millis("2026-12-24 12:00:00", zone)!!
        assertTrue(FetchLogText.needsTrim(line("2026-12-16 12:00:00"), 100, now, zone))
        assertTrue(!FetchLogText.needsTrim(line("2026-12-20 12:00:00"), 100, now, zone))
        assertTrue(FetchLogText.needsTrim(line("2026-12-20 12:00:00"), FetchLogText.MAX_BYTES + 1, now, zone))
        assertTrue(!FetchLogText.needsTrim(null, 100, now, zone))
        assertEquals(log(line("2026-12-20 12:00:00")), FetchLogText.recent(log(line("2026-12-16 12:00:00"), line("2026-12-20 12:00:00")), now, zone))
    }
}
