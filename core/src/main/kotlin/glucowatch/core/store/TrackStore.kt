package glucowatch.core.store

import org.apache.avro.Schema
import org.apache.avro.file.CodecFactory
import org.apache.avro.file.DataFileStream
import org.apache.avro.file.DataFileWriter
import org.apache.avro.generic.GenericData
import org.apache.avro.generic.GenericDatumReader
import org.apache.avro.generic.GenericDatumWriter
import org.apache.avro.generic.GenericRecord
import org.apache.tsfile.enums.TSDataType
import org.apache.tsfile.file.metadata.enums.CompressionType
import org.apache.tsfile.file.metadata.enums.TSEncoding
import org.apache.tsfile.read.TsFileReader
import org.apache.tsfile.read.TsFileSequenceReader
import org.apache.tsfile.read.expression.QueryExpression
import org.apache.tsfile.read.expression.impl.GlobalTimeExpression
import org.apache.tsfile.read.filter.factory.TimeFilterApi
import org.apache.tsfile.write.TsFileWriter
import org.apache.tsfile.write.record.TSRecord
import org.apache.tsfile.write.record.Tablet
import org.apache.tsfile.write.record.datapoint.DoubleDataPoint
import org.apache.tsfile.write.schema.IMeasurementSchema
import org.apache.tsfile.write.schema.MeasurementSchema
import java.io.ByteArrayInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** How a track's rows are to be read: a value at a time, a value over a stretch, or something that happened. */
enum class Shape { SAMPLE, INTERVAL, EVENT }

/**
 * One row of a track, as its source gave it. [time] is when it happened and [arrived] when this device
 * learned of it, both epoch milliseconds in UTC. Nothing is resampled or filled.
 */
data class TrackRow(
    val time: Long,
    val arrived: Long,
    val value: Double? = null,
    val end: Long? = null,
    val label: String? = null,
    val recordId: String? = null,
    val offsetMinutes: Int? = null,
    val confidence: Float? = null,
)

/** What a segment holds: one signal from one source for one owner, brought by one batch. */
data class SegmentSpec(
    val owner: String,
    val signal: String,
    val source: String,
    val unit: String,
    val shape: Shape,
    val batch: String,
    val kind: Kind = Kind.ROWS,
    /** The unit of an import that is replaced as a whole: a workout's id within its archive. Empty for a plain arrival. */
    val member: String = "",
    /** The checksum of the input the member was read from, so the same input imported again is recognised. */
    val input: String = "",
)

/**
 * A deletion the person asked for: the rows of [owner] between [from] (included) and [until] (not), of one
 * [signal] or of every signal when it is empty. It stays in the commit chain so that an import cannot bring
 * the rows back.
 */
data class Tombstone(val owner: String, val signal: String, val from: Long, val until: Long, val time: Long) {
    fun hides(owner: String, signal: String, time: Long) =
        owner == this.owner && (this.signal.isEmpty() || signal == this.signal) && time >= from && time < until
}

/** What a segment's rows are: the readings themselves, or the stretches in which the source was recording. */
enum class Kind { ROWS, COVERAGE }

/** A finished segment file. It is visible to readers only once a commit names it. */
data class Segment(
    val file: String,
    val sha256: String,
    val bytes: Long,
    val rows: Long,
    val spec: SegmentSpec,
    val schema: Int,
    val from: Long,
    val until: Long,
) {
    /** A dense signal's samples in TsFile (step 7), read through [TrackStore.readDense], never as rows. */
    val dense: Boolean get() = schema == TrackStore.DENSE_SCHEMA_VERSION
}

/**
 * Samples of a dense signal, in time order: [values] are the sensor's own numbers (counts as whole
 * numbers). [rateHz] is the rate the source said it records at; a gap in [times] is a gap in the signal.
 */
class DenseSamples(val rateHz: Double, val times: LongArray, val values: DoubleArray) {
    val size: Int get() = times.size
}

/** One committed state of the store: the segments a reader may see, and those known to be damaged. */
data class Generation(val sequence: Long, val segments: List<Segment>, val unavailable: Set<String>, val tombstones: List<Tombstone> = emptyList())

/** Something the start-up check found. The store never turns one of these into an empty answer. */
data class Problem(val file: String, val what: String)

class StoreConflict(message: String) : IOException(message)

/** A segment the commit chain names but that is missing or fails its checksum: unavailable, never empty. */
class SegmentUnavailable(val file: String, what: String) : IOException("$file: $what")

/**
 * The commit layer of the track store (docs/multimodal-storage.md, "segments and commits").
 *
 * Every arrival is written as a new, finished, checked file: a segment. A segment becomes visible when
 * one commit record names it; the same record retires the segments it replaces. No file is changed in
 * place. A process that dies before the commit record is in place leaves the previous state whole; one
 * that dies after it leaves the new state whole. The chain of commit records is the only truth about
 * which files exist.
 *
 * Layout under the root: `commits/<sequence>.commit`, `segments/<id>.avro`, `staging/` for files not yet
 * published, `quarantine/` for a damaged last commit, and `LOCK`. A dense signal's segment is
 * `segments/<id>.tsfile` (step 7); everything else is Avro.
 *
 * Every [SNAPSHOT_EVERY]th commit is a snapshot, and the commits before the latest snapshot are removed at
 * start-up: a recording commits every few minutes, and the chain read on every write stays short.
 */
class TrackStore private constructor(private val root: Path) {
    private val commits = root.resolve("commits")
    private val segments = root.resolve("segments")
    private val staging = root.resolve("staging")
    private val quarantine = root.resolve("quarantine")
    private val lockFile = root.resolve("LOCK")
    private val processLock = LOCKS.computeIfAbsent(root.toAbsolutePath().normalize().toString()) { ReentrantLock() }
    private val verified = ConcurrentHashMap.newKeySet<String>()

    @Volatile private var current = Generation(0, emptyList(), emptySet())
    @Volatile private var headHash: String? = null
    @Volatile private var found: List<Problem> = emptyList()
    @Volatile private var writable = true
    @Volatile private var sinceSnapshot = 0

    /** Called at named points of a publish; a test stops the process there. */
    internal var checkpoint: (String) -> Unit = {}

    /** The committed state as last loaded. A reader keeps the value it took for as long as it reads. */
    fun generation(): Generation = current

    /** What the start-up check found; empty for a healthy store. */
    fun problems(): List<Problem> = found

    /** False when a commit in the middle of the chain is damaged: the store can be read up to it, not written. */
    fun isWritable(): Boolean = writable

    /** Writes [rows] as a finished segment in staging. Nothing sees it until [publish] names it. */
    fun writeSegment(spec: SegmentSpec, rows: Iterable<TrackRow>): Segment {
        val name = "${UUID.randomUUID()}.avro"
        val target = staging.resolve(name)
        var count = 0L
        var from = Long.MAX_VALUE
        var until = Long.MIN_VALUE
        FileOutputStream(target.toFile()).use { out ->
            val writer = DataFileWriter(GenericDatumWriter<GenericRecord>(ROW_SCHEMA))
            writer.setCodec(CodecFactory.deflateCodec(6))
            writer.setMeta(META + "owner", spec.owner)
            writer.setMeta(META + "signal", spec.signal)
            writer.setMeta(META + "source", spec.source)
            writer.setMeta(META + "unit", spec.unit)
            writer.setMeta(META + "shape", spec.shape.name)
            writer.setMeta(META + "batch", spec.batch)
            writer.setMeta(META + "kind", spec.kind.name)
            writer.setMeta(META + "member", spec.member)
            writer.setMeta(META + "input", spec.input)
            writer.setMeta(META + "schema", ROW_SCHEMA_VERSION.toString())
            writer.create(ROW_SCHEMA, out)
            val record = GenericData.Record(ROW_SCHEMA)
            for (row in rows) {
                record.put("t", row.time)
                record.put("arrived", row.arrived)
                record.put("value", row.value)
                record.put("end", row.end)
                record.put("label", row.label)
                record.put("record_id", row.recordId)
                record.put("offset_min", row.offsetMinutes)
                record.put("confidence", row.confidence)
                writer.append(record)
                count++
                from = minOf(from, row.time)
                until = maxOf(until, row.end ?: row.time)
            }
            writer.flush()
            out.fd.sync()
            writer.close()
        }
        if (count == 0L) { from = 0; until = 0 }
        return Segment(name, sha256(Files.readAllBytes(target)), Files.size(target), count, spec, ROW_SCHEMA_VERSION, from, until)
    }

    /**
     * Makes [adds] visible and retires [retires] in one step, and returns the new state.
     *
     * [expected] is the sequence the caller's work was based on; if another writer committed since, nothing
     * is published and [StoreConflict] is thrown. [guard] is asked inside the store lock, for a condition
     * that must still hold when the commit is made (the account a fetch began with is still the active one).
     */
    fun publish(
        adds: List<Segment>,
        retires: Collection<String> = emptyList(),
        note: String = "",
        expected: Long? = null,
        snapshot: Boolean = false,
        tombstones: List<Tombstone> = emptyList(),
        guard: () -> Boolean = { true },
    ): Generation = locked {
        if (!writable) throw IOException("The store's commit chain is damaged; it can be read, not written")
        if (expected != null && expected != current.sequence)
            throw StoreConflict("Based on commit $expected, the store is at ${current.sequence}")
        if (!guard()) throw StoreConflict("The condition this publish began under no longer holds")
        val live = current.segments.associateBy { it.file }
        retires.firstOrNull { it !in live }?.let { throw StoreConflict("$it is not a visible segment") }
        adds.firstOrNull { !Files.isRegularFile(staging.resolve(it.file)) }
            ?.let { throw IOException("${it.file} is not in staging") }

        for (segment in adds) Files.move(staging.resolve(segment.file), segments.resolve(segment.file), ATOMIC_MOVE)
        sync(segments)
        checkpoint("segments-in-place")

        val sequence = current.sequence + 1
        val whole = snapshot || sinceSnapshot + 1 >= SNAPSHOT_EVERY
        val kept = if (whole) emptyList() else current.segments.filter { it.file !in retires }
        val named = if (whole) current.segments.filter { it.file !in retires } + adds else adds
        val buried = if (whole) current.tombstones + tombstones else tombstones
        val commit = Commit(sequence, headHash, System.currentTimeMillis(), note, whole, named, if (whole) emptyList() else retires.toList(), buried)
        val staged = staging.resolve("commit-$sequence-${UUID.randomUUID()}.tmp")
        val bytes = commit.encode()
        FileOutputStream(staged.toFile()).use { it.write(bytes); it.fd.sync() }
        checkpoint("commit-staged")

        val target = commits.resolve(commitName(sequence))
        if (Files.exists(target)) throw StoreConflict("Commit $sequence already exists")
        Files.move(staged, target, ATOMIC_MOVE)
        checkpoint("commit-in-place")
        sync(commits)

        headHash = sha256(bytes)
        sinceSnapshot = if (whole) 0 else sinceSnapshot + 1
        verified.addAll(adds.map { it.file })
        current = Generation(sequence, kept + named, current.unavailable, current.tombstones + tombstones)
        // What a deletion covers is removed from the disk at once; a start-up after a crash here finishes it.
        if (tombstones.isNotEmpty()) {
            checkpoint("deletion-committed")
            load(clean = true)
        }
        current
    }

    /** The rows of a visible segment, after its checksum is verified. */
    fun read(segment: Segment): List<TrackRow> {
        require(!segment.dense) { "${segment.file} holds a dense signal: read it with readDense" }
        val bytes = checked(segment)
        val rows = ArrayList<TrackRow>(segment.rows.toInt())
        DataFileStream(ByteArrayInputStream(bytes), GenericDatumReader<GenericRecord>()).use { reader ->
            var record: GenericRecord? = null
            while (reader.hasNext()) {
                record = reader.next(record)
                rows += TrackRow(
                    time = record.get("t") as Long,
                    arrived = record.get("arrived") as Long,
                    value = record.get("value") as Double?,
                    end = record.get("end") as Long?,
                    label = record.get("label")?.toString(),
                    recordId = record.get("record_id")?.toString(),
                    offsetMinutes = record.get("offset_min") as Int?,
                    confidence = record.get("confidence") as Float?,
                )
            }
        }
        return rows
    }

    /** The file's bytes, once its checksum matches what its commit recorded; else the segment is unavailable. */
    private fun checked(segment: Segment): ByteArray {
        val bytes = try { Files.readAllBytes(segments.resolve(segment.file)) } catch (e: IOException) { throw SegmentUnavailable(segment.file, "missing") }
        if (segment.file !in verified) {
            if (bytes.size.toLong() != segment.bytes || sha256(bytes) != segment.sha256)
                throw SegmentUnavailable(segment.file, "does not match the checksum its commit recorded")
            verified.add(segment.file)
        }
        return bytes
    }

    /**
     * Writes a dense signal's samples as a finished TsFile segment in staging (docs/multimodal-storage.md,
     * step 7). [times] must rise strictly. A signal the registry keeps as counts is stored as 32-bit whole
     * numbers and must be given whole; any other as 32-bit decimals. [rateHz] is kept in the file.
     */
    fun writeDense(spec: SegmentSpec, rateHz: Double, times: LongArray, values: DoubleArray): Segment {
        require(times.size == values.size) { "${times.size} times and ${values.size} values" }
        require(times.isNotEmpty()) { "A dense segment needs at least one sample" }
        for (i in 1 until times.size) require(times[i] > times[i - 1]) { "Times must rise: ${times[i - 1]} then ${times[i]}" }
        val counts = Signals[spec.signal].dense == DenseValues.COUNTS
        if (counts) values.firstOrNull { it != Math.rint(it) || it < Int.MIN_VALUE || it > Int.MAX_VALUE }
            ?.let { throw IllegalArgumentException("${spec.signal} is kept as whole counts; $it is not one") }
        val name = "${UUID.randomUUID()}.tsfile"
        val target = staging.resolve(name)
        val schema = MeasurementSchema(DENSE_MEASUREMENT, if (counts) TSDataType.INT32 else TSDataType.FLOAT,
            if (counts) TSEncoding.TS_2DIFF else TSEncoding.GORILLA, DENSE_COMPRESSION)
        val schemas = listOf<IMeasurementSchema>(schema)
        TsFileWriter(target.toFile()).use { writer ->
            writer.registerTimeseries(org.apache.tsfile.read.common.Path(DENSE_DEVICE), schemas)
            val tablet = Tablet(DENSE_DEVICE, schemas)
            for (i in times.indices) {
                val row = tablet.rowSize
                tablet.addTimestamp(row, times[i])
                if (counts) tablet.addValue(row, 0, values[i].toInt()) else tablet.addValue(row, 0, values[i].toFloat())
                if (tablet.rowSize == tablet.maxRowNumber) { writer.writeTree(tablet); tablet.reset() }
            }
            if (tablet.rowSize != 0) writer.writeTree(tablet)
            // The rate as a series of one point: TsFile does not keep a measurement's own properties.
            writer.registerTimeseries(org.apache.tsfile.read.common.Path(DENSE_DEVICE), RATE_SCHEMA)
            writer.writeRecord(TSRecord(DENSE_DEVICE, times.first()).addTuple(DoubleDataPoint(RATE, rateHz)))
        }
        FileOutputStream(target.toFile(), true).use { it.fd.sync() }
        return Segment(name, sha256(Files.readAllBytes(target)), Files.size(target), times.size.toLong(), spec,
            DENSE_SCHEMA_VERSION, times.first(), times.last())
    }

    /** The samples of a dense segment between [from] (included) and [until] (not), after its checksum is verified. */
    fun readDense(segment: Segment, from: Long = Long.MIN_VALUE, until: Long = Long.MAX_VALUE): DenseSamples {
        require(segment.dense) { "${segment.file} is not a dense segment" }
        checked(segment)
        val path = segments.resolve(segment.file).toString()
        val times = LongArrayBuilder()
        val values = DoubleArrayBuilder()
        var rate = Double.NaN
        TsFileSequenceReader(path).use { sequence ->
            val series = org.apache.tsfile.read.common.Path(DENSE_DEVICE, DENSE_MEASUREMENT, true)
            // One reader for both queries: closing a reader closes the file under it.
            TsFileReader(sequence).use { reader ->
                val rateData = reader.query(QueryExpression.create(arrayListOf(org.apache.tsfile.read.common.Path(DENSE_DEVICE, RATE, true)), null))
                if (rateData.hasNext()) rate = rateData.next().fields[0]?.doubleV ?: Double.NaN
                if (!(from < until && from <= segment.until && until > segment.from)) return@use
                val filter = GlobalTimeExpression(TimeFilterApi.between(maxOf(from, segment.from), minOf(until - 1, segment.until)))
                val data = reader.query(QueryExpression.create(arrayListOf(series), filter))
                while (data.hasNext()) {
                    val record = data.next()
                    val field = record.fields[0] ?: continue
                    times.add(record.timestamp)
                    values.add(if (field.dataType == TSDataType.INT32) field.intV.toDouble() else field.floatV.toDouble())
                }
            }
        }
        return DenseSamples(rate, times.toArray(), values.toArray())
    }

    /** The bytes free for new segments, to budget an import before it starts. */
    fun room(): Long = Files.getFileStore(root).usableSpace

    /** Loads commits another process made since this instance last looked. */
    fun refresh(): Generation = locked { current }

    /** Pins the publication lock while a reader consumes one generation's files. Do not publish from [read]. */
    fun <T> readCommitted(read:(Generation)->T):T = locked {read(current)}

    private fun <T> locked(block: () -> T): T = processLock.withLock {
        FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use {
                load(clean = false)
                block()
            }
        }
    }

    /** Replays the commit chain from the latest snapshot. With [clean], also removes what no commit names. */
    private fun load(clean: Boolean) {
        val problems = ArrayList<Problem>()
        val files = entries(commits).filter { it.fileName.toString().endsWith(".commit") }.sortedBy { it.fileName.toString() }
        // Read back from the newest to the latest snapshot: nothing before it changes the state.
        val read = ArrayList<Triple<Path, String, Commit?>>()
        for (path in files.asReversed()) {
            val bytes = Files.readAllBytes(path)
            val commit = runCatching { Commit.decode(bytes) }.getOrNull()
            read.add(Triple(path, sha256(bytes), commit))
            if (commit?.snapshot == true) break
        }
        read.reverse()
        val before = files.subList(0, files.size - read.size)
        // A last commit that cannot be read never became the truth: set it aside and stay at the one before.
        var chain: List<Triple<Path, String, Commit?>> = read
        if (chain.isNotEmpty() && chain.last().third == null) {
            val bad = chain.last().first
            problems += Problem(bad.fileName.toString(), "the last commit could not be read and was set aside")
            Files.move(bad, quarantine.resolve("${bad.fileName}-${UUID.randomUUID()}"), ATOMIC_MOVE)
            sync(commits)
            chain = chain.dropLast(1)
        }
        val start = chain.indexOfLast { it.third?.snapshot == true }.coerceAtLeast(0)
        val live = LinkedHashMap<String, Segment>()
        val buried = ArrayList<Tombstone>()

        var sequence = 0L
        var hash: String? = null
        var broken = false
        for ((index, entry) in chain.withIndex()) {
            if (index < start) continue
            val (path, digest, commit) = entry
            val name = path.fileName.toString()
            val fault = when {
                commit == null -> "cannot be read"
                name != commitName(commit.sequence) -> "holds sequence ${commit.sequence}"
                index > start && commit.sequence != sequence + 1 -> "follows commit $sequence: a commit is missing"
                index > start && commit.parent != hash -> "does not follow the commit before it"
                index == start && !commit.snapshot && commit.sequence != 1L -> "is the oldest commit and not a snapshot"
                else -> null
            }
            if (fault != null) {
                problems += Problem(name, "$fault; the store is readable up to commit $sequence and not writable")
                broken = true
                break
            }
            commit!!
            if (commit.snapshot) { live.clear(); buried.clear() }
            buried += commit.tombstones
            commit.retires.forEach { live.remove(it) }
            commit.adds.forEach { live[it.file] = it }
            sequence = commit.sequence
            hash = digest
        }
        val missing = live.values.filter { segment ->
            val path = segments.resolve(segment.file)
            !Files.isRegularFile(path) || Files.size(path) != segment.bytes
        }
        missing.forEach { problems += Problem(it.file, "named by a commit and missing or of the wrong size: unavailable") }
        if (clean && !broken) {
            val named = chain.flatMap { it.third?.adds.orEmpty() }.mapTo(HashSet()) { it.file }
            // A deletion reaches every file that still holds the rows: also segments retired earlier and not yet reclaimed.
            val deleted = chain.flatMap { it.third?.adds.orEmpty() }.filter { segment ->
                segment.file !in live && segment.rows > 0 && buried.any { t ->
                    t.owner == segment.spec.owner && segment.from < t.until && segment.until >= t.from &&
                        (t.signal.isEmpty() || t.signal == segment.spec.signal || segment.spec.source.startsWith(DERIVED))
                }
            }.mapTo(HashSet()) { it.file }
            entries(segments).filter { it.fileName.toString().let { name -> name !in named || name in deleted } }
                .forEach { Files.delete(it) }
            val old = System.currentTimeMillis() - STAGING_KEPT_MS
            entries(staging).filter { Files.getLastModifiedTime(it).toMillis() < old }.forEach { Files.delete(it) }
            // The commits before the snapshot the chain starts from: the snapshot names all they made visible.
            if (chain.firstOrNull()?.third?.snapshot == true) before.forEach { Files.delete(it) }
        }
        current = Generation(sequence, live.values.toList(), missing.mapTo(HashSet()) { it.file }, buried)
        // Commits since the latest snapshot; with none, every commit counts.
        sinceSnapshot = if (chain.getOrNull(start)?.third?.snapshot == true) chain.size - 1 - start else chain.size
        headHash = hash
        writable = !broken
        found = problems
    }

    companion object {
        const val ROW_SCHEMA_VERSION = 1

        /** A segment of this schema is a dense signal in TsFile, not Avro rows. */
        const val DENSE_SCHEMA_VERSION = 2

        /** Every this many commits, one is a snapshot (see the class comment). */
        const val SNAPSHOT_EVERY = 64

        private const val DENSE_DEVICE = "signal"
        private const val DENSE_MEASUREMENT = "v"
        private const val RATE = "rate_hz"
        private val RATE_SCHEMA = MeasurementSchema(RATE, TSDataType.DOUBLE, TSEncoding.PLAIN, CompressionType.UNCOMPRESSED)

        /**
         * GZIP is the JDK's own. TsFile's default, LZ4, and its Snappy and Zstandard come as libraries with
         * native code inside, which core/ leaves out (core/build.gradle.kts).
         */
        private val DENSE_COMPRESSION = CompressionType.GZIP

        /** A track whose source begins with this was computed by a model from other tracks. */
        const val DERIVED = "model."
        private const val META = "glucowatch."
        private const val STAGING_KEPT_MS = 24L * 60 * 60 * 1000
        private val LOCKS = ConcurrentHashMap<String, ReentrantLock>()

        internal val ROW_SCHEMA: Schema = Schema.Parser().parse(
            """{"type":"record","name":"Row","namespace":"glucowatch.store","fields":[
            {"name":"t","type":"long"},
            {"name":"arrived","type":"long"},
            {"name":"value","type":["null","double"],"default":null},
            {"name":"end","type":["null","long"],"default":null},
            {"name":"label","type":["null","string"],"default":null},
            {"name":"record_id","type":["null","string"],"default":null},
            {"name":"offset_min","type":["null","int"],"default":null},
            {"name":"confidence","type":["null","float"],"default":null}]}""",
        )

        /** Opens the store under [root], creating it if absent, and runs the start-up check. */
        fun open(root: Path): TrackStore {
            val store = TrackStore(root)
            listOf(root, store.commits, store.segments, store.staging, store.quarantine).forEach { Files.createDirectories(it) }
            store.processLock.withLock {
                FileChannel.open(store.lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
                    channel.lock().use { store.load(clean = true) }
                }
            }
            return store
        }

        /**
         * The entries of a folder. Not `Files.list(...).toList()`: `Stream.toList()` exists on Android only from
         * API 34, and the app runs from API 29. A directory stream is plain `Iterable`.
         */
        private fun entries(directory: Path): List<Path> = Files.newDirectoryStream(directory).use { it.toList() }

        internal fun commitName(sequence: Long) = "%012d.commit".format(sequence)

        internal fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        /** Makes a rename in [directory] durable. Not every file system lets a directory be opened; then the rename stands as the system left it. */
        private fun sync(directory: Path) {
            try { FileChannel.open(directory, StandardOpenOption.READ).use { it.force(true) } } catch (_: IOException) {}
        }
    }
}

