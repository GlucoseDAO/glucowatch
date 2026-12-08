package glucowatch.core.store

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Parquet export, written into `core/build/parquet-export-check/`, beside a tab-separated copy of what the
 * store held for each file. This test checks the files' frame and the counts; the values are read back by real
 * Parquet readers in `scripts/parquet_export_check.py`, which compares them with those copies.
 */
class TrackExportTest {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour

    /** 23:00 UTC, so the dense recording crosses midnight. */
    private val t0 = 20_000L * day - hour

    private fun spec(owner: String, signal: String, source: String, kind: Kind = Kind.ROWS) =
        SegmentSpec(owner, signal, source, Signals[signal].unit, Signals[signal].shape, "b1", kind)

    private fun filled(): Pair<TrackStore, Path> {
        val root = Files.createTempDirectory("export")
        val store = TrackStore.open(root)
        fun put(owner: String, signal: String, source: String, rows: List<TrackRow>, covered: Span? = null) {
            val adds = listOf(store.writeSegment(spec(owner, signal, source), rows)) +
                (covered?.let { listOf(store.writeSegment(spec(owner, signal, source, Kind.COVERAGE), listOf(TrackRow(it.from, 0, end = it.until)))) } ?: emptyList())
            store.publish(adds)
        }
        // Three days of glucose from two sources, the second day deleted later.
        put("acct", "glucose", "dexcom_share", (0 until 3 * 288).map { TrackRow(t0 + it * 5 * minute, t0 + it * 5 * minute + 20_000, value = 100.0 + 40 * sin(it / 30.0)) })
        put("acct", "glucose", "nightscout", (0 until 12).map { TrackRow(t0 + it * hour + 1_000, t0 + it * hour + 9_000, value = 111.5 + it, recordId = "ns-$it") })
        put("acct", "bolus", "carelink", (0 until 9).map { TrackRow(t0 + it * 8 * hour, t0 + it * 8 * hour, value = 1.5 + it % 3, recordId = "bolus-$it") }, Span(t0, t0 + 3 * day))
        // Carbs that are all deleted: their file has no rows.
        put("acct", "carbs", "carelink", listOf(TrackRow(t0 + 2 * day + hour, 0, value = 40.0), TrackRow(t0 + 2 * day + 7 * hour, 0, value = 65.0)), Span(t0, t0 + 3 * day))
        // Heart rate once a second for two days: more than one row group, and many pages.
        put("body", "heartrate", "watch", (0 until 2 * 86_400).map { i ->
            TrackRow(t0 + i * 1000L, t0 + i * 1000L + 60_000, value = 60.0 + (i % 97) / 4.0,
                offsetMinutes = if (i % 5 == 0) 120 else null, confidence = if (i % 7 == 0) 0.25f + (i % 3) / 10f else null)
        })
        // Sleep: labels and ends, no value at all.
        put("body", "sleep_stage", "health_connect", listOf("light", "deep", "rem", "awake").mapIndexed { i, stage ->
            TrackRow(t0 + 2 * hour + i * 40 * minute, t0 + day, end = t0 + 2 * hour + (i + 1) * 40 * minute, label = stage)
        }, Span(t0, t0 + 3 * day))
        put("body", "exercise", "health_connect", listOf(TrackRow(t0 + 30 * hour, t0 + 32 * hour, end = t0 + 31 * hour, label = "Laufen ü, 5 km \"easy\"", recordId = "w1")))

        // Two hours of dense signal across midnight, a minute deleted, and a damaged segment from a second watch.
        val times = LongArray(2 * 3600 * 25) { t0 + it * 40L }
        store.publish(listOf(
            store.writeDense(spec("body", "ppg_green", "watch"), 25.0, times, DoubleArray(times.size) { (20_000 + 3_000 * sin(2 * PI * 1.2 * it / 25.0)).toInt().toDouble() }),
            store.writeDense(spec("body", "accel_x", "watch"), 25.0, times, DoubleArray(times.size) { 0.37 * sin(it / 7.0) - 0.001 * (it % 11) }),
        ))
        val broken = store.writeDense(spec("body", "ppg_green", "watch 2"), 25.0, LongArray(100) { t0 + 10 * minute + it * 40L }, DoubleArray(100) { 7.0 })
        store.publish(listOf(broken))
        val imports = TrackImports(store)
        assertEquals(288, imports.delete("acct", "glucose", t0 + day, t0 + 2 * day))
        assertEquals(2, imports.delete("acct", "carbs", t0, t0 + 3 * day))
        assertEquals(1_500, imports.delete("body", "ppg_green", t0 + 30 * minute, t0 + 31 * minute))
        // The damage is found when the store is opened again, as after a restart: a file read once is trusted until then.
        val file = root.resolve("segments").resolve(broken.file)
        val bytes = Files.readAllBytes(file)
        bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 1).toByte()
        Files.write(file, bytes)
        return TrackStore.open(root) to root
    }

    private val signals = listOf("glucose", "bolus", "carbs", "heartrate", "sleep_stage", "exercise", "ppg_green", "accel_x")

    @Test fun `the export writes every signal as Parquet, leaves the store as it was, and keeps a copy for the readers`() {
        val (store, root) = filled()
        val check = File("build/parquet-export-check").also { it.deleteRecursively() }.toPath()
        val before = Files.walk(root).use { s -> s.filter { Files.isRegularFile(it) }.toList().associateWith { Files.size(it) } }
        val generation = store.generation()
        for (gzip in listOf(true, false)) {
            val folder = check.resolve(if (gzip) "gzip" else "plain")
            val result = TrackExport(store).export(setOf("acct", "body"), signals, t0, t0 + 3 * day, folder, gzip = gzip)
            val byName = result.files.associateBy { folder.relativize(it.path).toString().replace('\\', '/') }
            assertEquals(setOf(
                "glucose.parquet", "bolus.parquet", "bolus.spans.parquet", "carbs.parquet",
                "heartrate.parquet", "sleep_stage.parquet", "sleep_stage.spans.parquet", "exercise.parquet",
                "ppg_green/1970-01-01_watch.parquet", "ppg_green/1970-01-02_watch.parquet", "ppg_green.spans.parquet",
                "accel_x/1970-01-01_watch.parquet", "accel_x/1970-01-02_watch.parquet",
            ).map { it.replace("1970-01-01", date(t0)).replace("1970-01-02", date(t0 + hour)) }.toSet(), byName.keys)
            assertEquals(2 * 288 + 12, byName.getValue("glucose.parquet").rows, "the deleted day is absent")
            assertEquals(0, byName.getValue("carbs.parquet").rows, "every carb was deleted")
            assertTrue("carbs.spans.parquet" !in byName, "a deletion takes the coverage with it: the stretch is unknown, not empty")
            assertEquals(172_800, byName.getValue("heartrate.parquet").rows)
            assertEquals(25 * 3600 - 1_500, byName.getValue("ppg_green/${date(t0)}_watch.parquet").rows, "the deleted minute is absent")
            assertEquals(listOf(Span(t0 + 10 * minute, t0 + 10 * minute + 99 * 40 + 1)), result.unavailable["ppg_green"], "the damaged watch's stretch")
            for (exported in result.files) {
                val bytes = Files.readAllBytes(exported.path)
                assertContentEquals("PAR1".toByteArray(), bytes.copyOfRange(0, 4))
                assertContentEquals("PAR1".toByteArray(), bytes.copyOfRange(bytes.size - 4, bytes.size))
                val footer = (bytes[bytes.size - 8].toInt() and 0xFF) or ((bytes[bytes.size - 7].toInt() and 0xFF) shl 8) or
                    ((bytes[bytes.size - 6].toInt() and 0xFF) shl 16) or ((bytes[bytes.size - 5].toInt() and 0xFF) shl 24)
                assertTrue(footer in 1..bytes.size - 12, "${exported.path}: footer length $footer")
            }
            if (gzip) {
                val plain = TrackExport(store).export(setOf("acct", "body"), listOf("heartrate"), t0, t0 + 3 * day, Files.createTempDirectory("plain"), gzip = false)
                assertTrue(byName.getValue("heartrate.parquet").bytes < plain.bytes, "GZIP makes the file smaller")
            }
            expected(store, generation, folder, check.resolve("expected").resolve(folder.fileName.toString()))
            println("export ${folder.fileName}: ${result.files.size} files, ${result.rows} rows, ${result.bytes} bytes")
        }
        val after = Files.walk(root).use { s -> s.filter { Files.isRegularFile(it) }.toList().associateWith { Files.size(it) } }
        assertEquals(before, after, "the export changes nothing in the store")
        assertEquals(generation, store.refresh())
    }

    @Test fun `a writer with no row group, and a column of nulls only, still close into a file`() {
        val out = java.io.ByteArrayOutputStream()
        ParquetWriter(out, TrackExport.SPARSE_COLUMNS).close()
        val empty = out.toByteArray()
        assertContentEquals("PAR1".toByteArray(), empty.copyOfRange(0, 4))
        assertContentEquals("PAR1".toByteArray(), empty.copyOfRange(empty.size - 4, empty.size))
        assertEquals(listOf<Byte>(8, 1), ParquetWriter.definitionLevels(null, 0, 4).toList(), "four present: one run of 1")
        assertEquals(listOf<Byte>(4, 0, 2, 1), ParquetWriter.definitionLevels(booleanArrayOf(false, false, true), 0, 3).toList())
    }

    private fun date(time: Long) = java.time.Instant.ofEpochMilli(time).atOffset(java.time.ZoneOffset.UTC).toLocalDate().toString()

    /** What the store held for each exported file, as tab-separated text: one line a row, an empty field for a null. */
    private fun expected(store: TrackStore, generation: Generation, folder: Path, into: Path) {
        val owners = setOf("acct", "body")
        val tracks = StoreTracks(store, generation, owners)
        fun write(name: String, header: List<String>, lines: List<List<Any?>>) {
            val path = into.resolve(name.removeSuffix(".parquet") + ".tsv")
            Files.createDirectories(path.parent)
            Files.write(path, (listOf(header) + lines).map { line -> line.joinToString("\t") { it?.toString() ?: "" } })
        }
        for (signal in signals) {
            if (Signals[signal].dense == null) {
                val sources = generation.segments.filter { it.spec.signal == signal && it.spec.owner in owners }.map { it.spec.source }.distinct().sorted()
                val rows = sources.flatMap { source -> tracks.read(signal, t0, t0 + 3 * day, source = source).rows.map { source to it } }
                    .sortedWith(compareBy({ it.second.time }, { it.first }))
                write("$signal.parquet", TrackExport.SPARSE_COLUMNS.map { it.name }, rows.map { (source, r) ->
                    listOf(r.time, r.end, r.value, r.label, source, r.arrived, r.recordId, r.offsetMinutes, r.confidence)
                })
            } else {
                val dense = DenseTracks(store)
                for (file in Files.walk(folder.resolve(signal)).use { s -> s.filter { it.toString().endsWith(".parquet") }.toList() }) {
                    val (date, source) = file.fileName.toString().removeSuffix(".parquet").split("_", limit = 2)
                    val start = java.time.LocalDate.parse(date).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
                    val samples = dense.read(owners, signal, maxOf(start, t0), minOf(start + day, t0 + 3 * day), source, generation).samples
                    write("$signal/${file.fileName}", listOf("time", "value"), samples.times.indices.map { i ->
                        listOf(samples.times[i], if (Signals[signal].dense == DenseValues.COUNTS) samples.values[i].toInt() else samples.values[i].toFloat())
                    })
                }
            }
        }
        for (spans in Files.list(folder).use { s -> s.filter { it.fileName.toString().endsWith(".spans.parquet") }.toList() }) {
            val signal = spans.fileName.toString().removeSuffix(".spans.parquet")
            val lines = if (Signals[signal].dense == null) {
                val sources = generation.segments.filter { it.spec.signal == signal && it.spec.owner in owners }.map { it.spec.source }.distinct().sorted()
                sources.flatMap { source ->
                    val read = tracks.read(signal, t0, t0 + 3 * day, source = source)
                    read.covered.map { listOf(it.from, it.until, source, "covered") } + read.unavailable.map { listOf(it.from, it.until, source, "unavailable") }
                }
            } else listOf(listOf(t0 + 10 * minute, t0 + 10 * minute + 99 * 40 + 1, "watch 2", "unavailable"))
            write(spans.fileName.toString(), listOf("from", "until", "source", "kind"), lines.sortedWith(compareBy({ it[0] as Long }, { it[2] as String }, { it[3] as String })))
        }
    }
}
