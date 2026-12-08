package glucowatch.core.store

import java.util.UUID

/**
 * Dense signals: raw pulse signal, an accelerometer, anything at many samples a second
 * (docs/multimodal-storage.md, step 7). They go through the same segments and commits as every other
 * track, in TsFile instead of Avro: a recording is written as a chunk every few minutes, and the chunks
 * of each finished hour are later merged into one segment per signal.
 */
class DenseTracks(private val store: TrackStore) {
    /**
     * The samples of one dense [signal] of [owners] between [from] (included) and [until] (not), across
     * every segment, in time order. Where two segments hold the same time the one committed later wins.
     * [unavailable] is where a damaged segment hides samples: unknown there, not a gap in the signal.
     */
    fun read(
        owners: Set<String>, signal: String, from: Long, until: Long, source: String? = null,
        generation: Generation = store.generation(),
    ): DenseRead {
        require(Signals[signal].dense != null) { "$signal is not a dense signal" }
        val parts = ArrayList<DenseSamples>()
        val unavailable = ArrayList<Span>()
        for (segment in generation.segments) {
            val spec = segment.spec
            if (!segment.dense || spec.signal != signal || spec.owner !in owners || (source != null && spec.source != source)) continue
            if (segment.from >= until || segment.until < from) continue
            val samples = if (segment.file in generation.unavailable) null else
                try { store.readDense(segment, from, until) } catch (e: SegmentUnavailable) { null }
            if (samples == null) unavailable += Span(segment.from, segment.until + 1) else if (samples.size > 0) parts += samples
        }
        return DenseRead(merge(parts), Span.merge(unavailable))
    }

    /**
     * Merges, per owner, signal and source, the recorded chunks of each hour that ended by [before] into one
     * segment, in one commit. Imported members are left as they are: their import replaces them whole.
     * Returns the number of segments written.
     */
    fun compact(before: Long): Int {
        while (true) {
            val generation = store.refresh()
            val groups = generation.segments
                .filter { it.dense && it.spec.member.isEmpty() && it.file !in generation.unavailable && hour(it.from) == hour(it.until) }
                .groupBy { Triple(it.spec.owner to it.spec.signal, it.spec.source, hour(it.from)) }
                .filter { (key, segments) -> segments.size > 1 && (key.third + 1) * HOUR_MS <= before }
            if (groups.isEmpty()) return 0
            val adds = ArrayList<Segment>()
            val retires = ArrayList<String>()
            for ((_, segments) in groups) {
                val parts = segments.map { store.readDense(it) }
                // Chunks recorded at different rates stay apart: the rate is the file's, one per file.
                if (parts.map { it.rateHz }.distinct().size > 1) continue
                val merged = merge(parts)
                val spec = segments.first().spec.copy(batch = "merged-${UUID.randomUUID()}")
                adds += store.writeDense(spec, merged.rateHz, merged.times, merged.values)
                retires += segments.map { it.file }
            }
            if (adds.isEmpty()) return 0
            try {
                store.publish(adds, retires, note = "dense: merged ${adds.size} hours", expected = generation.sequence)
                return adds.size
            } catch (_: StoreConflict) {
                // Another writer committed meanwhile (a deletion may have cut a chunk): look again.
            }
        }
    }

    companion object {
        const val HOUR_MS = 3_600_000L

        internal fun hour(time: Long) = Math.floorDiv(time, HOUR_MS)

        /** Several sets of samples as one, in time order; at the same time the later set wins. */
        internal fun merge(parts: List<DenseSamples>): DenseSamples {
            if (parts.isEmpty()) return DenseSamples(Double.NaN, LongArray(0), DoubleArray(0))
            if (parts.size == 1) return parts[0]
            val chosen = java.util.TreeMap<Long, Double>()
            for (part in parts) for (i in part.times.indices) chosen[part.times[i]] = part.values[i]
            val times = LongArray(chosen.size)
            val values = DoubleArray(chosen.size)
            var i = 0
            for ((time, value) in chosen) { times[i] = time; values[i] = value; i++ }
            return DenseSamples(parts.last().rateHz, times, values)
        }
    }
}

/** What a dense read found: the samples, and where a damaged segment hides them. */
class DenseRead(val samples: DenseSamples, val unavailable: List<Span>)

/**
 * Records dense signals of one [owner] from one [source] (a watch's sensors) as they arrive. Samples are
 * held in memory and written as one segment per signal every [chunkMs] and at each hour's turn, all
 * signals in one commit, so a process that dies loses at most the chunk it was holding. [rates] names
 * each signal this recorder takes and the rate its sensor records at.
 *
 * A sample whose time is not after the last one of its signal is dropped and counted in [dropped]; a
 * sample inside a stretch the person deleted is not written.
 */
class DenseRecorder(
    private val store: TrackStore,
    private val owner: String,
    private val source: String,
    private val rates: Map<String, Double>,
    private val chunkMs: Long = 10 * 60_000L,
    private val batch: String = "recording-${UUID.randomUUID()}",
) {
    private class Buffer {
        val times = LongArrayBuilder()
        val values = DoubleArrayBuilder()
        var last = Long.MIN_VALUE
    }

    private val buffers = LinkedHashMap<String, Buffer>()
    private var chunkStart: Long? = null

    var dropped = 0L
        private set

    init {
        rates.keys.forEach { require(Signals[it].dense != null) { "$it is not a dense signal" } }
        require(chunkMs > 0) { "A chunk must be positive" }
    }

    /** Adds one sample; returns the new state when this sample closed a chunk and it was committed. */
    @Synchronized
    fun add(signal: String, time: Long, value: Double): Generation? {
        require(signal in rates) { "This recorder does not take $signal" }
        val buffer = buffers.getOrPut(signal) { Buffer() }
        if (time <= buffer.last) { dropped++; return null }
        val start = chunkStart
        val published = if (start != null && (time - start >= chunkMs || DenseTracks.hour(time) != DenseTracks.hour(start))) flush() else null
        if (chunkStart == null) chunkStart = time
        buffer.times.add(time)
        buffer.values.add(value)
        buffer.last = time
        return published
    }

    /** Writes and commits what is held, if anything; call it when a recording stops. */
    @Synchronized
    fun flush(): Generation? {
        chunkStart = null
        val held = buffers.filterValues { it.times.size > 0 }
        if (held.isEmpty()) return null
        try {
            while (true) {
                val generation = store.refresh()
                val adds = ArrayList<Segment>()
                for ((signal, buffer) in held) {
                    val times = buffer.times.toArray()
                    val values = buffer.values.toArray()
                    val keep = times.indices.filter { i -> generation.tombstones.none { it.hides(owner, signal, times[i]) } }
                    if (keep.isEmpty()) continue
                    val spec = SegmentSpec(owner, signal, source, Signals[signal].unit, Shape.SAMPLE, batch)
                    adds += store.writeDense(spec, rates.getValue(signal), LongArray(keep.size) { times[keep[it]] }, DoubleArray(keep.size) { values[keep[it]] })
                }
                if (adds.isEmpty()) return null
                try {
                    return store.publish(adds, note = "dense: recorded ${adds.size} signals", expected = generation.sequence)
                } catch (_: StoreConflict) {
                    // A commit came in between, perhaps a deletion: filter again against it.
                }
            }
        } finally {
            held.values.forEach { it.times.clear(); it.values.clear() }
        }
    }
}

/** A growing array of longs, without boxing a day of timestamps. */
internal class LongArrayBuilder {
    private var items = LongArray(1024)
    var size = 0
        private set

    fun add(value: Long) {
        if (size == items.size) items = items.copyOf(size * 2)
        items[size++] = value
    }

    fun clear() { size = 0 }

    fun toArray(): LongArray = items.copyOf(size)
}

/** A growing array of doubles. */
internal class DoubleArrayBuilder {
    private var items = DoubleArray(1024)
    var size = 0
        private set

    fun add(value: Double) {
        if (size == items.size) items = items.copyOf(size * 2)
        items[size++] = value
    }

    fun clear() { size = 0 }

    fun toArray(): DoubleArray = items.copyOf(size)
}
