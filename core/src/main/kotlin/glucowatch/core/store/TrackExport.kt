package glucowatch.core.store

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneOffset

/** One file the export wrote: its path, the signal and (for a dense file) source it holds, its rows and its size. */
data class ExportedFile(val path: Path, val signal: String, val source: String?, val rows: Long, val bytes: Long)

/** What an export wrote, and per signal the stretches a damaged segment hid (unknown there, not empty). */
data class ExportResult(val files: List<ExportedFile>, val unavailable: Map<String, List<Span>>) {
    val rows: Long get() = files.sumOf { it.rows }
    val bytes: Long get() = files.sumOf { it.bytes }
}

/**
 * The Parquet export (docs/multimodal-storage.md, step 8): chosen tracks over a time range, as files any
 * desktop tool opens. It reads one generation of the store and never changes it.
 *
 * - A sparse signal is one file, `<signal>.parquet`, every source's rows in time order, with the columns of
 *   [TrackRow] and the source. It is written even when it has no rows, so an empty range reads as empty.
 * - A dense signal is one file per UTC day and source, `<signal>/<yyyy-MM-dd>_<source>.parquet`, a row group per
 *   hour, the samples as the sensor gave them (whole counts as INT32, decimals as FLOAT).
 * - Where a source said it was recording (coverage) and where a damaged segment hid rows go to
 *   `<signal>.spans.parquet`, written only when there is such a stretch.
 *
 * A deleted stretch is absent: the store no longer holds its rows, and nothing stands in for them.
 * The unit, shape, range and the store commit read are in each file's metadata.
 */
class TrackExport(private val store: TrackStore) {
    fun export(
        owners: Set<String>, signals: List<String>, from: Long, until: Long, folder: Path,
        generation: Generation = store.generation(), gzip: Boolean = true,
    ): ExportResult {
        require(from < until) { "An export needs a range" }
        Files.createDirectories(folder)
        val files = ArrayList<ExportedFile>()
        val unavailable = LinkedHashMap<String, List<Span>>()
        for (id in signals.distinct()) {
            val signal = Signals[id]
            val meta = linkedMapOf(
                "signal" to id, "unit" to signal.unit, "shape" to signal.shape.name.lowercase(),
                "from" to Instant.ofEpochMilli(from).toString(), "until" to Instant.ofEpochMilli(until).toString(),
                "store_commit" to generation.sequence.toString(),
            )
            val spans = ArrayList<SourceSpan>()
            if (signal.dense == null) {
                val tracks = StoreTracks(store, generation, owners)
                val rows = ArrayList<Pair<String, TrackRow>>()
                for (source in sources(generation, id, owners, from, until, dense = false)) {
                    val read = tracks.read(id, from, until, Long.MAX_VALUE, source)
                    read.rows.mapTo(rows) { source to it }
                    read.covered.mapTo(spans) { SourceSpan(it, source, "covered") }
                    read.unavailable.mapTo(spans) { SourceSpan(it, source, "unavailable") }
                }
                rows.sortWith(compareBy({ it.second.time }, { it.first }))
                files += sparse(folder.resolve("$id.parquet"), id, rows, meta, gzip)
            } else {
                files += dense(folder.resolve(id), id, signal.dense, owners, from, until, generation, meta, gzip, spans)
            }
            val lost = Span.merge(spans.filter { it.kind == "unavailable" }.map { it.span })
            if (lost.isNotEmpty()) unavailable[id] = lost
            if (spans.isNotEmpty()) files += spansFile(folder.resolve("$id.spans.parquet"), id, spans, meta, gzip)
        }
        return ExportResult(files, unavailable)
    }

    private fun sparse(path: Path, signal: String, rows: List<Pair<String, TrackRow>>, meta: Map<String, String>, gzip: Boolean): ExportedFile {
        written(path, SPARSE_COLUMNS, meta, gzip) { writer ->
            var first = 0
            do {
                val slice = rows.subList(first, minOf(rows.size, first + ROW_GROUP))
                val part = slice.map { it.second }
                writer.writeRowGroup(part.size, listOf(
                    ParquetValues.Longs(LongArray(part.size) { part[it].time }),
                    ParquetValues.Longs(LongArray(part.size) { part[it].end ?: 0 }, BooleanArray(part.size) { part[it].end != null }),
                    ParquetValues.Doubles(DoubleArray(part.size) { part[it].value ?: 0.0 }, BooleanArray(part.size) { part[it].value != null }),
                    ParquetValues.Strings(Array(part.size) { part[it].label }),
                    ParquetValues.Strings(Array(part.size) { slice[it].first }),
                    ParquetValues.Longs(LongArray(part.size) { part[it].arrived }),
                    ParquetValues.Strings(Array(part.size) { part[it].recordId }),
                    ParquetValues.Ints(IntArray(part.size) { part[it].offsetMinutes ?: 0 }, BooleanArray(part.size) { part[it].offsetMinutes != null }),
                    ParquetValues.Floats(FloatArray(part.size) { part[it].confidence ?: 0f }, BooleanArray(part.size) { part[it].confidence != null }),
                ))
                first += part.size
            } while (first < rows.size)
        }
        return ExportedFile(path, signal, null, rows.size.toLong(), Files.size(path))
    }

    private fun dense(
        dir: Path, signal: String, values: DenseValues, owners: Set<String>, from: Long, until: Long,
        generation: Generation, meta: Map<String, String>, gzip: Boolean, hidden: MutableList<SourceSpan>,
    ): List<ExportedFile> {
        val sources = sources(generation, signal, owners, from, until, dense = true)
        val tracks = DenseTracks(store)
        val columns = listOf(
            ParquetColumn("time", ParquetType.INT64, logical = Logical.TIMESTAMP_MILLIS_UTC),
            ParquetColumn("value", if (values == DenseValues.COUNTS) ParquetType.INT32 else ParquetType.FLOAT),
        )
        val files = ArrayList<ExportedFile>()
        for (source in sources) {
            var day = Math.floorDiv(from, DAY_MS) * DAY_MS
            while (day < until) {
                val hours = ArrayList<DenseSamples>()
                var hour = maxOf(from, day)
                val dayEnd = minOf(until, day + DAY_MS)
                while (hour < dayEnd) {
                    val next = minOf(dayEnd, (DenseTracks.hour(hour) + 1) * DenseTracks.HOUR_MS)
                    val read = tracks.read(owners, signal, hour, next, source, generation)
                    read.unavailable.mapTo(hidden) { SourceSpan(Span(maxOf(it.from, hour), minOf(it.until, next)), source, "unavailable") }
                    if (read.samples.size > 0) hours += read.samples
                    hour = next
                }
                if (hours.isNotEmpty()) {
                    val date = Instant.ofEpochMilli(day).atOffset(ZoneOffset.UTC).toLocalDate()
                    val path = dir.resolve("${date}_${safe(source)}.parquet")
                    Files.createDirectories(dir)
                    val rates = hours.map { it.rateHz }.distinct()
                    val fileMeta = meta + mapOf("source" to source, "rate_hz" to rates.joinToString(",") { formatRate(it) })
                    written(path, columns, fileMeta, gzip) { writer ->
                        for (samples in hours) writer.writeRowGroup(samples.size, listOf(
                            ParquetValues.Longs(samples.times),
                            if (values == DenseValues.COUNTS) ParquetValues.Ints(IntArray(samples.size) { samples.values[it].toInt() })
                            else ParquetValues.Floats(FloatArray(samples.size) { samples.values[it].toFloat() }),
                        ))
                    }
                    files += ExportedFile(path, signal, source, hours.sumOf { it.size.toLong() }, Files.size(path))
                }
                day += DAY_MS
            }
        }
        return files
    }

    private fun spansFile(path: Path, signal: String, spans: List<SourceSpan>, meta: Map<String, String>, gzip: Boolean): ExportedFile {
        val columns = listOf(
            ParquetColumn("from", ParquetType.INT64, logical = Logical.TIMESTAMP_MILLIS_UTC),
            ParquetColumn("until", ParquetType.INT64, logical = Logical.TIMESTAMP_MILLIS_UTC),
            ParquetColumn("source", ParquetType.BYTE_ARRAY, logical = Logical.STRING),
            ParquetColumn("kind", ParquetType.BYTE_ARRAY, logical = Logical.STRING),
        )
        // Hour by hour a damaged dense segment is reported once per hour: join each source's touching stretches.
        val joined = spans.groupBy { it.source to it.kind }.flatMap { (key, list) -> Span.merge(list.map { it.span }).map { SourceSpan(it, key.first, key.second) } }
        val sorted = joined.sortedWith(compareBy({ it.span.from }, { it.source }, { it.kind }))
        written(path, columns, meta, gzip) { writer ->
            writer.writeRowGroup(sorted.size, listOf(
                ParquetValues.Longs(LongArray(sorted.size) { sorted[it].span.from }),
                ParquetValues.Longs(LongArray(sorted.size) { sorted[it].span.until }),
                ParquetValues.Strings(Array(sorted.size) { sorted[it].source }),
                ParquetValues.Strings(Array(sorted.size) { sorted[it].kind }),
            ))
        }
        return ExportedFile(path, signal, null, sorted.size.toLong(), Files.size(path))
    }

    /** Writes a file whole beside its place, then moves it there, so a file in the folder is always complete. */
    private fun written(path: Path, columns: List<ParquetColumn>, meta: Map<String, String>, gzip: Boolean, body: (ParquetWriter) -> Unit) {
        val part = path.resolveSibling(path.fileName.toString() + ".part")
        Files.newOutputStream(part).buffered(1 shl 16).use { out -> ParquetWriter(out, columns, meta, gzip).use(body) }
        Files.move(part, path, StandardCopyOption.REPLACE_EXISTING)
    }

    private class SourceSpan(val span: Span, val source: String, val kind: String)

    private fun sources(generation: Generation, signal: String, owners: Set<String>, from: Long, until: Long, dense: Boolean) =
        generation.segments
            .filter { it.dense == dense && it.spec.signal == signal && it.spec.owner in owners && it.from < until && it.until >= from }
            .map { it.spec.source }.distinct().sorted()

    companion object {
        const val DAY_MS = 86_400_000L

        /** Rows a sparse file's row group holds at most. */
        const val ROW_GROUP = 131_072

        val SPARSE_COLUMNS = listOf(
            ParquetColumn("time", ParquetType.INT64, logical = Logical.TIMESTAMP_MILLIS_UTC),
            ParquetColumn("end", ParquetType.INT64, optional = true, logical = Logical.TIMESTAMP_MILLIS_UTC),
            ParquetColumn("value", ParquetType.DOUBLE, optional = true),
            ParquetColumn("label", ParquetType.BYTE_ARRAY, optional = true, logical = Logical.STRING),
            ParquetColumn("source", ParquetType.BYTE_ARRAY, logical = Logical.STRING),
            ParquetColumn("arrived", ParquetType.INT64, logical = Logical.TIMESTAMP_MILLIS_UTC),
            ParquetColumn("record_id", ParquetType.BYTE_ARRAY, optional = true, logical = Logical.STRING),
            ParquetColumn("offset_minutes", ParquetType.INT32, optional = true),
            ParquetColumn("confidence", ParquetType.FLOAT, optional = true),
        )

        internal fun safe(source: String) = source.replace(Regex("[^A-Za-z0-9._-]"), "_")

        private fun formatRate(rate: Double) = if (rate == Math.rint(rate)) rate.toLong().toString() else rate.toString()
    }
}
