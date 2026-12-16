package glucowatch.core.samsung

import glucowatch.core.store.StoreTracks
import glucowatch.core.store.TrackImports
import glucowatch.core.store.TrackStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A synthetic export in the shape of a real one: nothing here comes from a person's data. */
class SamsungHealthExportTest {
    private val root = "samsunghealth_someone_20261024134437"
    private val bom = "﻿"
    private fun t(s: String) = Instant.parse(s).toEpochMilli()

    /** A table as Samsung writes it: BOM, metadata line, header, rows with one trailing comma. */
    private fun table(name: String, header: List<String>, vararg rows: List<String>) =
        "$root/$name.20261024134437.csv" to (bom + "$name,7006011,12\n" + header.joinToString(",") + "\n" +
            rows.joinToString("") { it.joinToString(",") + ",\n" })

    private val heartHeader = listOf("source", "com.samsung.health.heart_rate.start_time", "com.samsung.health.heart_rate.binning_data",
        "com.samsung.health.heart_rate.time_offset", "com.samsung.health.heart_rate.end_time", "com.samsung.health.heart_rate.heart_rate",
        "com.samsung.health.heart_rate.comment")
    private val sleepHeader = listOf("edit_original_start_time", "sleep_score", "com.samsung.health.sleep.start_time",
        "com.samsung.health.sleep.time_offset", "com.samsung.health.sleep.end_time", "com.samsung.health.sleep.datauuid")

    private fun zip(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> entries.forEach { (name, text) -> z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() } }
    }.toByteArray()

    private fun export(heartBase: Int = 55): ByteArray {
        val hrvBins = (0 until 20).joinToString(",", "[", "]") { i ->
            val s = t("2026-10-02T01:00:00Z") + i * 30_000L
            """{"start_time":$s,"end_time":${s + 300_000},"sdnn":${50 + i}.5,"rmssd":${40 + i}.25}"""
        }
        val heartBins = (0 until 3).joinToString(",", "[", "]") { i ->
            val s = t("2026-10-02T02:00:00Z") + i * 60_000L
            """{"heart_rate":${heartBase + i}.0,"heart_rate_max":70.0,"heart_rate_min":50.0,"start_time":$s,"end_time":${s + 59_999}}"""
        }
        val rawNight = """{"data":[{"acc":[1,2],"rri_info":[[1,200,1000],[1,180,1000.0],[0,10,50]]},{"acc":[3],"rri_info":[[1,220,800]]}],"version":"1"}"""
        val trend = (0 until 144).joinToString(",", "[", "]") { i -> """{"calorie":0.1,"count":${if (i == 6) 100 else 0},"distance":1.0,"speed":1.0}""" }
        val live = """[{"start_time":${t("2026-10-03T07:00:05Z")},"heart_rate":120},{"start_time":${t("2026-10-03T07:00:35Z")},"heart_rate":130},{"start_time":${t("2026-10-03T07:01:05Z")}}]"""
        return zip(
            // The night's beats come before the sleep that places them, as the exporter may order them.
            "$root/jsons/com.samsung.shealth.sleep_raw_data/3/3a-night.data.json" to rawNight,
            table("com.samsung.shealth.sleep_raw_data", listOf("create_sh_ver", "sleep_uuid", "data", "version"),
                listOf("1", "night-1", "3a-night.data.json", "2")),
            "$root/jsons/com.samsung.health.hrv/h/h1.binning_data.json" to hrvBins,
            "$root/jsons/com.samsung.shealth.tracker.heart_rate/b/b1.com.samsung.health.heart_rate.binning_data.json" to heartBins,
            "$root/jsons/com.samsung.shealth.step_daily_trend/d/d1.binning_data.json" to trend,
            "$root/jsons/com.samsung.shealth.step_daily_trend/d/d0.binning_data.json" to trend.replace("\"count\":100", "\"count\":7"),
            "$root/jsons/com.samsung.shealth.exercise/e/e1.com.samsung.health.exercise.live_data.json" to live,
            "$root/jsons/com.samsung.shealth.exercise/e/e1.com.samsung.health.exercise.location_data.json" to """[{"latitude":1.0}]""",
            table("com.samsung.shealth.tracker.heart_rate", heartHeader,
                listOf("0", "2026-10-02 03:00:00.000", "", "UTC+0300", "2026-10-02 03:00:00.000", "61", "\"quoted, with \"\"comma\"\"\""),
                listOf("0", "2026-10-02 02:00:00.000", "b1.com.samsung.health.heart_rate.binning_data.json", "UTC+0300", "2026-10-02 02:03:00.000", "56", ""),
                listOf("0", "2026-10-02 04:00:00.000", "missing.binning_data.json", "UTC+0300", "2026-10-02 04:01:00.000", "64", ""),
                listOf("0", "2026-10-02 05:00:00.000", "", "UTC+0300", "2026-10-02 05:00:00.000", "300", "")),
            table("com.samsung.shealth.sleep", sleepHeader,
                listOf("2026-10-01 18:00:00.000", "80", "2026-10-01 22:00:00.000", "UTC+0300", "2026-10-02 06:00:00.000", "night-1"),
                listOf("", "70", "2026-10-02 22:00:00.000", "UTC+0300", "2026-10-03 05:00:00.000", "night-2")),
            table("com.samsung.shealth.exercise", listOf("title", "com.samsung.health.exercise.duration", "com.samsung.health.exercise.start_time",
                "com.samsung.health.exercise.exercise_type", "com.samsung.health.exercise.mean_heart_rate", "com.samsung.health.exercise.time_offset",
                "com.samsung.health.exercise.end_time", "com.samsung.health.exercise.datauuid"),
                listOf("", "1800000", "2026-10-03 07:00:00.000", "1002", "140", "UTC+0300", "2026-10-03 07:30:00.000", "ex-1"),
                listOf("", "600000", "2026-10-04 07:00:00.000", "99999", "", "UTC+0300", "", "ex-2")),
            table("com.samsung.shealth.step_daily_trend", listOf("binning_data", "update_time", "source_type", "count", "deviceuuid", "datauuid", "day_time"),
                listOf("d0.binning_data.json", "2026-10-01 10:00:00.000", "-2", "7", "x", "t0", "2026-10-01 00:00:00.000"),
                listOf("d1.binning_data.json", "2026-10-01 23:00:00.000", "-2", "100", "x", "t1", "2026-10-01 00:00:00.000"),
                listOf("d1.binning_data.json", "2026-10-01 23:00:00.000", "0", "100", "x", "t2", "2026-10-01 00:00:00.000")),
            table("com.samsung.shealth.tracker.pedometer_step_count", listOf("com.samsung.health.step_count.start_time",
                "com.samsung.health.step_count.end_time", "com.samsung.health.step_count.count", "com.samsung.health.step_count.deviceuuid"),
                listOf("2026-10-01 00:00:00.000", "2026-10-01 00:01:00.000", "999", "phone")),
            table("com.samsung.shealth.badge", listOf("a"), listOf("b")),
        )
    }

    private fun read() = SamsungHealthExport.read(ByteArrayInputStream(export()))
    private fun rows(e: SamsungHealthExport, signal: String) = e.members(0).filter { it.signal == signal }.flatMap { it.tracks.single().rows }.toList()

    @Test fun `quoted fields with commas, doubled quotes and line breaks`() {
        val r = SamsungHealthExport.records("a,\"b,c\",\"d\"\"e\",\"f\ng\",\r\nh,i,\n".reader()).toList()
        assertEquals(listOf(listOf("a", "b,c", "d\"e", "f\ng", ""), listOf("h", "i", "")), r)
    }

    @Test fun `heart rate from bins, from the row without bins, and from bins that are missing, within range`() {
        val heart = rows(read(), "heartrate")
        val at = heart.associate { it.time to it.value }
        assertEquals(55.0, at[t("2026-10-02T02:00:00Z")])
        assertEquals(57.0, at[t("2026-10-02T02:02:00Z")])
        assertEquals(61.0, at[t("2026-10-02T03:00:00Z")], "a row without bins is its own reading")
        assertEquals(64.0, at[t("2026-10-02T04:00:00Z")], "a row whose bins are not in the zip keeps its own value")
        assertNull(at[t("2026-10-02T05:00:00Z")], "300 bpm is a sensor error")
        assertEquals(180, heart.first { it.time == t("2026-10-02T03:00:00Z") }.offsetMinutes)
        // The workout's own samples, one per minute.
        assertEquals(125.0, at[t("2026-10-03T07:00:00Z")])
    }

    @Test fun `hrv bins thinned to one five-minute window and placed at their middle`() {
        val e = read()
        val rmssd = rows(e, "hrv_rmssd")
        assertEquals(2, rmssd.size)
        assertEquals(t("2026-10-02T01:02:30Z"), rmssd[0].time)
        assertEquals(40.25, rmssd[0].value)
        assertEquals(50.25, rmssd[1].value, "the first window starting in the second five minutes")
        assertEquals(2, rows(e, "hrv_sdnn").size)
    }

    @Test fun `beats of a night placed from the sleep's start, epoch by epoch`() {
        val e = read()
        val beats = rows(e, "beat_interval")
        val start = t("2026-10-01T22:00:00Z")
        assertEquals(listOf(start + 1000, start + 2000, start + 30_000 + 800), beats.map { it.time }, "a 50 ms interval is not a beat")
        assertEquals(listOf(1000.0, 1000.0, 800.0), beats.map { it.value })
        assertEquals(200f, beats[0].confidence)
        assertEquals(1, e.beatNights)
    }

    @Test fun `sleep sessions from the exact start column and workouts by sport`() {
        val e = read()
        val sleep = rows(e, "sleep_stage")
        assertEquals(listOf(t("2026-10-01T22:00:00Z"), t("2026-10-02T22:00:00Z")), sleep.map { it.time })
        assertEquals(t("2026-10-02T06:00:00Z"), sleep[0].end)
        assertTrue(sleep.all { it.label == "sleep" })
        val workouts = rows(e, "exercise")
        assertEquals(listOf("Run", "Workout"), workouts.map { it.label })
        assertEquals(t("2026-10-03T07:30:00Z"), workouts[0].end)
        assertEquals(t("2026-10-04T07:10:00Z"), workouts[1].end, "no end time: start plus duration")
        assertEquals("ex-1", workouts[0].recordId)
    }

    @Test fun `steps from the merged trend of the latest write, on the person's clock`() {
        val steps = rows(read(), "steps")
        assertEquals(1, steps.size, "the per-device trend and the minute counts are not added")
        // Bin 6 of 2026-10-01 on a clock three hours ahead of UTC: 01:00 local, 22:00 UTC the day before.
        assertEquals(t("2026-09-30T22:00:00Z"), steps[0].time)
        assertEquals(t("2026-09-30T22:10:00Z"), steps[0].end)
        assertEquals(100.0, steps[0].value)
    }

    @Test fun `summary lines and counts`() {
        val e = read()
        assertEquals(2, e.counts["sleep_stage"]); assertEquals(3, e.counts["beat_interval"])
        val summary = e.summary().joinToString("\n")
        assertTrue("Beat intervals: 1 night, 3 beats" in summary, summary)
        assertTrue("Workouts: 2 sessions, 2026-10-03 to 2026-10-04" in summary, summary)
    }

    @Test fun `a zip that is not an export is refused`() {
        assertFailsWith<IllegalArgumentException> { SamsungHealthExport.read(ByteArrayInputStream(zip("a.csv" to "x\n"))) }
    }

    @Test fun `the same export imported again writes nothing, and a changed month takes the new values`() {
        val store = TrackStore.open(Files.createTempDirectory("samsung"))
        val imports = TrackImports(store)
        fun import(e: SamsungHealthExport, arrived: Long) = e.members(arrived).map {
            SamsungHealthExport.keep(imports, "body", it)
        }.toList()
        assertTrue(import(read(), 1).all { it })
        val sequence = store.generation().sequence
        assertTrue(import(read(), 2).none { it }, "nothing written for an unchanged export")
        assertEquals(sequence, store.generation().sequence)
        fun heart() = StoreTracks(store, store.refresh(), setOf("body")).read("heartrate", 0, Long.MAX_VALUE).rows
        val before = heart().size
        val changed = SamsungHealthExport.read(ByteArrayInputStream(export(heartBase = 65)))
        assertEquals(1, import(changed, 3).count { it }, "only the month whose heart rate changed")
        val after = heart()
        assertEquals(before, after.size, "no rows doubled")
        assertEquals(65.0, after.first { it.time == t("2026-10-02T02:00:00Z") }.value)
    }

    /**
     * The real export, when SAMSUNG_EXPORT names it: counts and date ranges only, never values. Skipped otherwise.
     */
    @Test fun `counts from a real export`() {
        val path = System.getenv("SAMSUNG_EXPORT")?.takeIf { it.isNotBlank() } ?: return
        val started = System.currentTimeMillis()
        val e = SamsungHealthExport.read(File(path))
        fun day(ms: Long) = Instant.ofEpochMilli(ms).atOffset(ZoneOffset.UTC).toLocalDate()
        println("SAMSUNG read in ${(System.currentTimeMillis() - started) / 1000} s; heap used ${(Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) shr 20} MB")
        e.counts.toSortedMap().forEach { (signal, n) -> val (a, b) = e.span(signal)!!; println("SAMSUNG $signal: $n rows, ${day(a)} to ${day(b)}") }
        println("SAMSUNG beat nights: ${e.beatNights}; members: ${e.members(0).count()}; notes: ${e.notes.size}")
        e.summary().forEach { println("SAMSUNG summary: $it") }
    }

    @Test fun `a renamed export is known by its entries, and another zip is not`() {
        // The export's folder need not come first: a table anywhere in the zip says what it is.
        val renamed = File.createTempFile("activities", ".zip").apply { deleteOnExit(); writeBytes(zip("readme.txt" to "x", "x/com.samsung.shealth.sleep.20261024134437.csv" to "a\n")) }
        assertTrue(SamsungHealthExport.isExport(renamed))
        assertTrue(SamsungHealthExport.isExport(File.createTempFile("export", ".zip").apply { deleteOnExit(); writeBytes(export()) }))
        val strava = File.createTempFile("strava", ".zip").apply { deleteOnExit(); writeBytes(zip("activities.csv" to "a\n", "activities/1.fit.gz" to "x")) }
        assertFalse(SamsungHealthExport.isExport(strava))
        assertFalse(SamsungHealthExport.isExport(File.createTempFile("broken", ".zip").apply { deleteOnExit(); writeBytes(byteArrayOf(1, 2, 3)) }))
    }

    @Test fun `a damaged or Samsung-named zip that is not read as an export is never another importer's`() {
        val broken = File.createTempFile("broken", ".zip").apply { deleteOnExit(); writeBytes(byteArrayOf(1, 2, 3)) }
        assertEquals(SamsungHealthExport.Detected.UNSURE, SamsungHealthExport.detect(broken, "activities.zip"), "unreadable: not published")
        val plain = File.createTempFile("plain", ".zip").apply { deleteOnExit(); writeBytes(zip("activities.csv" to "a\n")) }
        assertEquals(SamsungHealthExport.Detected.UNSURE, SamsungHealthExport.detect(plain, "samsunghealth_someone_20261216.zip"))
        assertEquals(SamsungHealthExport.Detected.OTHER, SamsungHealthExport.detect(plain, "export_12345.zip"))
        val export = File.createTempFile("export", ".zip").apply { deleteOnExit(); writeBytes(export()) }
        assertEquals(SamsungHealthExport.Detected.EXPORT, SamsungHealthExport.detect(export, "anything.zip"))
    }

    @Test fun `a zip file reads the same as its stream`() {
        val file = File.createTempFile("export", ".zip").apply { deleteOnExit(); writeBytes(export()) }
        val fromFile = SamsungHealthExport.read(file)
        assertEquals(read().summary(), fromFile.summary())
    }
}

class SamsungHealthMergeTest {
    private val root = "samsunghealth_someone_20261220000000"
    private fun t(s: String) = Instant.parse(s).toEpochMilli()
    private fun zip(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> entries.forEach { (name, text) -> z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() } }
    }.toByteArray()
    private fun table(name: String, header: List<String>, rows: List<List<String>>) =
        "$root/$name.20261220000000.csv" to ("$name,1,1\n" + header.joinToString(",") + "\n" + rows.joinToString("") { it.joinToString(",") + ",\n" })
    private val heartHeader = listOf("com.samsung.health.heart_rate.start_time", "com.samsung.health.heart_rate.binning_data",
        "com.samsung.health.heart_rate.time_offset", "com.samsung.health.heart_rate.heart_rate")

    /** One heart-rate reading at noon UTC on each day of December 2026 in [days], of [bpm]. */
    private fun heart(days: IntRange, bpm: (Int) -> Int = { 60 }) = SamsungHealthExport.read(ByteArrayInputStream(zip(
        table("com.samsung.shealth.tracker.heart_rate", heartHeader,
            days.map { d -> listOf("2026-12-%02d 12:00:00.000".format(d), "", "UTC+0100", bpm(d).toString()) }))))

    @Test fun `an older export of part of a month takes nothing away (D19)`() {
        val store = TrackStore.open(Files.createTempDirectory("samsung-merge"))
        val imports = TrackImports(store)
        fun import(e: SamsungHealthExport, arrived: Long) = e.members(arrived).map { SamsungHealthExport.keep(imports, "body", it) }.toList()
        fun read(asOf: Long = Long.MAX_VALUE) = StoreTracks(store, store.refresh(), setOf("body")).read("heartrate", 0, Long.MAX_VALUE, asOf).rows
        assertEquals(listOf(true), import(heart(1..20), 100))
        assertEquals(20, read().size)
        // An export made on 10 December, imported after the newer one: December 11 to 20 stay.
        assertEquals(listOf(false), import(heart(1..10), 200), "nothing new: nothing written")
        assertEquals(20, read().size)
        assertEquals(t("2026-12-20T12:00:00Z"), read().last().time)
        // A newer export adds its days and corrects a value; the rows it repeats keep the day they first arrived.
        assertEquals(listOf(true), import(heart(5..25) { if (it == 6) 70 else 60 }, 300))
        val rows = read()
        assertEquals(25, rows.size)
        assertEquals(70.0, rows.first { it.time == t("2026-12-06T12:00:00Z") }.value)
        assertEquals(100, rows.first { it.time == t("2026-12-05T12:00:00Z") }.arrived, "unchanged: its first arrival")
        assertEquals(300, rows.first { it.time == t("2026-12-06T12:00:00Z") }.arrived, "corrected: arrived now")
        assertEquals(19, read(asOf = 250).size, "what was known before the third import is known as of then, all but the corrected value")
        // The same export once more writes nothing.
        val sequence = store.generation().sequence
        assertEquals(listOf(false), import(heart(5..25) { if (it == 6) 70 else 60 }, 400))
        assertEquals(sequence, store.generation().sequence)
    }

    @Test fun `an hrv bin without a value does not take its five minutes from a later one`() {
        val s = t("2026-12-02T01:00:00Z")
        val bins = """[{"start_time":$s,"end_time":${s + 300_000},"rmssd":0,"sdnn":50},""" +
            """{"start_time":${s + 30_000},"end_time":${s + 330_000},"rmssd":41,"sdnn":51}]"""
        val e = SamsungHealthExport.read(ByteArrayInputStream(zip("$root/jsons/com.samsung.health.hrv/h/h.binning_data.json" to bins,
            table("com.samsung.health.hrv", listOf("a"), emptyList()))))
        val rmssd = e.members(0).filter { it.signal == "hrv_rmssd" }.flatMap { it.tracks.single().rows }.toList()
        assertEquals(listOf(41.0), rmssd.map { it.value }, "the zero RMSSD reserved nothing")
        val sdnn = e.members(0).filter { it.signal == "hrv_sdnn" }.flatMap { it.tracks.single().rows }.toList()
        assertEquals(listOf(50.0), sdnn.map { it.value }, "SDNN keeps its own first value")
    }

    private val trendHeader = listOf("binning_data", "update_time", "source_type", "deviceuuid", "day_time")
    private fun trend(vararg counts: Pair<Int, Int>) = (0 until 144).joinToString(",", "[", "]") { i ->
        """{"count":${counts.firstOrNull { it.first == i }?.second ?: 0}}""" }
    private val stepHeader = listOf("com.samsung.health.step_count.start_time", "com.samsung.health.step_count.end_time",
        "com.samsung.health.step_count.count", "com.samsung.health.step_count.deviceuuid", "com.samsung.health.step_count.time_offset")

    @Test fun `steps on the day summer time begins are placed by the clock of each bin`() {
        // Berlin, 29 March 2026: midnight was UTC+1, noon UTC+2.
        val e = SamsungHealthExport.read(ByteArrayInputStream(zip(
            "$root/jsons/com.samsung.shealth.step_daily_trend/d/d.binning_data.json" to trend(0 to 10, 6 to 5, 12 to 7, 72 to 20),
            table("com.samsung.shealth.step_daily_trend", trendHeader, listOf(listOf("d.binning_data.json", "2026-03-29 23:00:00.000", "-2", "x", "2026-03-29 00:00:00.000"))),
            table("com.samsung.shealth.tracker.heart_rate", heartHeader, listOf(
                listOf("2026-03-28 22:30:00.000", "", "UTC+0100", "60"), listOf("2026-03-29 01:00:00.000", "", "UTC+0200", "60"),
                listOf("2026-03-29 10:00:00.000", "", "UTC+0200", "60"))))))
        val steps = e.members(0).filter { it.signal == "steps" }.flatMap { it.tracks.single().rows }.toList()
        assertEquals(listOf(t("2026-03-28T23:00:00Z"), t("2026-03-29T00:00:00Z"), t("2026-03-29T10:00:00Z")), steps.map { it.time }, "local midnight, 01:00 and noon")
        // 01:00 and the 02:00 that never was land on the same instant: one bin, their steps added, none lost.
        assertEquals(listOf(10.0, 12.0, 20.0), steps.map { it.value })
        assertEquals(listOf(60, 60, 120), steps.map { it.offsetMinutes })
    }

    @Test fun `a day without the merged trend keeps its pedometer counts`() {
        val e = SamsungHealthExport.read(ByteArrayInputStream(zip(
            "$root/jsons/com.samsung.shealth.step_daily_trend/d/d.binning_data.json" to trend(60 to 10),
            table("com.samsung.shealth.step_daily_trend", trendHeader, listOf(listOf("d.binning_data.json", "2026-12-01 23:00:00.000", "-2", "x", "2026-12-01 00:00:00.000"))),
            table("com.samsung.shealth.tracker.pedometer_step_count", stepHeader, listOf(
                // Monday has the trend: its pedometer rows are not added to it.
                listOf("2026-12-01 09:00:00.000", "2026-12-01 09:01:00.000", "99", "phone", "UTC+0000"),
                // Tuesday has none: its counts come from the device that counted most rows that day.
                listOf("2026-12-02 09:00:00.000", "2026-12-02 09:01:00.000", "30", "watch", "UTC+0000"),
                listOf("2026-12-02 09:01:00.000", "2026-12-02 09:02:00.000", "40", "watch", "UTC+0000"),
                listOf("2026-12-02 09:00:00.000", "2026-12-02 09:02:00.000", "65", "phone", "UTC+0000"))))))
        val steps = e.members(0).filter { it.signal == "steps" }.flatMap { it.tracks.single().rows }.toList()
        assertEquals(listOf(10.0, 30.0, 40.0), steps.map { it.value })
        assertEquals(t("2026-12-01T10:00:00Z"), steps[0].time)
    }

    @Test fun `the primitive sort orders by time and keeps the earlier position first`() {
        val time = longArrayOf(5, 3, 5, 1, 3, 9, 0)
        assertEquals(listOf(6, 3, 1, 4, 0, 2, 5), SamsungHealthExport.byTime(IntArray(time.size) { it }, time).toList())
        assertEquals(listOf(4, 2, 5), SamsungHealthExport.byTime(intArrayOf(2, 4, 5), time).toList())
    }

    private fun steps(e: SamsungHealthExport) = e.members(0).filter { it.signal == "steps" }.flatMap { it.tracks.single().rows }.toList()

    @Test fun `an empty trend does not take a day's pedometer counts`() {
        val e = SamsungHealthExport.read(ByteArrayInputStream(zip(
            "$root/jsons/com.samsung.shealth.step_daily_trend/d/d.binning_data.json" to "[]",
            table("com.samsung.shealth.step_daily_trend", trendHeader, listOf(listOf("d.binning_data.json", "2026-12-02 23:00:00.000", "-2", "x", "2026-12-02 00:00:00.000"))),
            table("com.samsung.shealth.tracker.pedometer_step_count", stepHeader, listOf(
                listOf("2026-12-02 09:00:00.000", "2026-12-02 09:01:00.000", "100", "watch", "UTC+0000"))))))
        assertEquals(listOf(100.0), steps(e).map { it.value })
    }

    @Test fun `with sparse offsets the zone's rules place Berlin's midnight on the day summer time begins`() {
        // The only rows that say the clock are a week either side of 29 March 2026.
        val e = SamsungHealthExport.read(ByteArrayInputStream(zip(
            "$root/jsons/com.samsung.shealth.step_daily_trend/d/d.binning_data.json" to trend(0 to 10, 72 to 20),
            table("com.samsung.shealth.step_daily_trend", trendHeader, listOf(listOf("d.binning_data.json", "2026-03-29 23:00:00.000", "-2", "x", "2026-03-29 00:00:00.000"))),
            table("com.samsung.shealth.tracker.heart_rate", heartHeader, listOf(
                listOf("2026-03-20 12:00:00.000", "", "UTC+0100", "60"), listOf("2026-04-05 12:00:00.000", "", "UTC+0200", "60"))))))
        assertEquals(listOf(t("2026-03-28T23:00:00Z"), t("2026-03-29T10:00:00Z")), steps(e).map { it.time })
        assertEquals(listOf(60, 120), steps(e).map { it.offsetMinutes })
    }

    @Test fun `a day's pedometer counts kept from an earlier export go when a later one has its trend`() {
        val store = TrackStore.open(Files.createTempDirectory("samsung-steps"))
        val imports = TrackImports(store)
        fun import(e: SamsungHealthExport) = e.members(1).forEach { SamsungHealthExport.keep(imports, "body", it) }
        fun stored() = StoreTracks(store, store.refresh(), setOf("body")).read("steps", 0, Long.MAX_VALUE).rows
        val pedometer = table("com.samsung.shealth.tracker.pedometer_step_count", stepHeader, listOf(
            listOf("2026-12-02 09:00:00.000", "2026-12-02 09:01:00.000", "30", "watch", "UTC+0000"),
            listOf("2026-12-02 09:01:00.000", "2026-12-02 09:02:00.000", "40", "watch", "UTC+0000"),
            listOf("2026-12-03 09:00:00.000", "2026-12-03 09:01:00.000", "5", "watch", "UTC+0000")))
        import(SamsungHealthExport.read(ByteArrayInputStream(zip(pedometer))))
        assertEquals(75.0, stored().sumOf { it.value!! })
        import(SamsungHealthExport.read(ByteArrayInputStream(zip(pedometer,
            "$root/jsons/com.samsung.shealth.step_daily_trend/d/d.binning_data.json" to trend(54 to 70),
            table("com.samsung.shealth.step_daily_trend", trendHeader, listOf(listOf("d.binning_data.json", "2026-12-02 23:00:00.000", "-2", "x", "2026-12-02 00:00:00.000")))))))
        assertEquals(listOf(70.0, 5.0), stored().map { it.value }, "the trend's 70 once, not with the pedometer's 30 and 40; the other day keeps its 5")
    }

    @Test fun `the same hrv five minutes exported again with a shifted window is one row`() {
        val store = TrackStore.open(Files.createTempDirectory("samsung-hrv"))
        val imports = TrackImports(store)
        fun export(shift: Long, rmssd: Int): SamsungHealthExport {
            val s = t("2026-12-02T01:00:10Z") + shift
            return SamsungHealthExport.read(ByteArrayInputStream(zip("$root/jsons/com.samsung.health.hrv/h/h.binning_data.json" to
                """[{"start_time":$s,"end_time":${s + 300_000},"rmssd":$rmssd}]""", table("com.samsung.health.hrv", listOf("a"), emptyList()))))
        }
        export(0, 40).members(1).forEach { SamsungHealthExport.keep(imports, "body", it) }
        export(20_000, 42).members(2).forEach { SamsungHealthExport.keep(imports, "body", it) }
        val rows = StoreTracks(store, store.refresh(), setOf("body")).read("hrv_rmssd", 0, Long.MAX_VALUE).rows
        assertEquals(listOf(42.0), rows.map { it.value })
        assertEquals(t("2026-12-02T01:02:30Z"), rows.single().time)
    }

    @Test fun `two workouts that start together are both kept`() {
        val header = listOf("com.samsung.health.exercise.start_time", "com.samsung.health.exercise.exercise_type",
            "com.samsung.health.exercise.end_time", "com.samsung.health.exercise.datauuid")
        val e = SamsungHealthExport.read(ByteArrayInputStream(zip(table("com.samsung.shealth.exercise", header, listOf(
            listOf("2026-12-02 07:00:00.000", "1002", "2026-12-02 07:30:00.000", "a"),
            listOf("2026-12-02 07:00:00.000", "1002", "2026-12-02 07:45:00.000", "b"))))))
        val store = TrackStore.open(Files.createTempDirectory("samsung-exercise"))
        e.members(1).forEach { SamsungHealthExport.keep(TrackImports(store), "body", it) }
        assertEquals(setOf("a", "b"), StoreTracks(store, store.refresh(), setOf("body")).read("exercise", 0, Long.MAX_VALUE).rows.map { it.recordId }.toSet())
    }
}
