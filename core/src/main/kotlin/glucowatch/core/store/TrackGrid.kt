package glucowatch.core.store

/** A half-open stretch of time, [from] included and [until] not, in epoch milliseconds. */
data class Span(val from: Long, val until: Long) {
    companion object {
        /** The same stretches with overlapping and touching ones joined, in order. */
        fun merge(spans: List<Span>): List<Span> {
            val merged = ArrayList<Span>()
            for (span in spans.sortedBy { it.from }) {
                val last = merged.lastOrNull()
                if (last != null && span.from <= last.until) merged[merged.size - 1] = Span(last.from, maxOf(last.until, span.until))
                else merged += span
            }
            return merged
        }
    }
}

/** Anything that can be read as tracks: the store, the older history presented as tracks, or several together. */
interface TrackSource {
    /** The rows of one signal between two times ([from] included, [until] not) that had arrived by [asOf]. */
    fun read(signal: String, from: Long, until: Long, asOf: Long = Long.MAX_VALUE, source: String? = null): TrackRead
}

/** One committed generation of the store, for the owners named (the glucose account, and the person's body tracks). */
class StoreTracks(private val store: TrackStore, private val generation: Generation, private val owners: Set<String>) : TrackSource {
    /** The visible rows of one signal between two times, the newest arrival of each record winning. */
    override fun read(signal: String, from: Long, until: Long, asOf: Long, source: String?): TrackRead {
        val rows = HashMap<Pair<String, Any>, TrackRow>()
        val covered = ArrayList<Span>()
        val unavailable = ArrayList<Span>()
        for (segment in generation.segments) {
            val spec = segment.spec
            if (spec.signal != signal || spec.owner !in owners || (source != null && spec.source != source)) continue
            require(!segment.dense) { "$signal is a dense signal: read it with DenseTracks" }
            if (segment.rows == 0L || segment.from >= until || segment.until < from) continue
            val read = if (segment.file in generation.unavailable) null else
                try { store.read(segment) } catch (e: SegmentUnavailable) { null }
            if (read == null) { unavailable += Span(segment.from, segment.until + 1); continue }
            for (row in read) {
                if (row.arrived > asOf) continue
                val end = row.end ?: row.time
                if (row.time >= until || end < from) continue
                if (spec.kind == Kind.COVERAGE) { covered += Span(row.time, end); continue }
                val key = spec.source to (row.recordId ?: row.time)
                val known = rows[key]
                if (known == null || row.arrived >= known.arrived) rows[key] = row
            }
        }
        return TrackRead(rows.values.sortedBy { it.time }, Span.merge(covered), Span.merge(unavailable))
    }
}

/** Several sources read as one. Each keeps its own records; nothing is merged between them. */
class CombinedTracks(private val sources: List<TrackSource>) : TrackSource {
    override fun read(signal: String, from: Long, until: Long, asOf: Long, source: String?): TrackRead {
        val reads = sources.map { it.read(signal, from, until, asOf, source) }
        return TrackRead(reads.flatMap { it.rows }.sortedBy { it.time },
            Span.merge(reads.flatMap { it.covered }), Span.merge(reads.flatMap { it.unavailable }))
    }
}

/** What a range read found: the rows, where the source was recording, and where a damaged file hides the answer. */
data class TrackRead(val rows: List<TrackRow>, val covered: List<Span>, val unavailable: List<Span>)

/**
 * One channel a reader asks a grid for. The step is the reader's, per channel. [fill] defaults to the
 * registry's; [windowMs] (for a mean) defaults to the step; [carryMs] bounds [Fill.CARRIED];
 * [exclude] leaves out intervals with these labels (awake, for time asleep); [source] narrows to one track.
 */
data class Channel(
    val signal: String,
    val stepMs: Long,
    val fill: Fill? = null,
    val windowMs: Long? = null,
    val carryMs: Long? = null,
    val exclude: Set<String> = emptySet(),
    val source: String? = null,
)

/** One channel of a grid: the time each step ends at, and its value, NaN where nothing is known. */
class Column(val channel: Channel, val times: LongArray, val values: DoubleArray)

/**
 * Combines tracks on read (docs/multimodal-storage.md, "Combining tracks: the grid"). Nothing here is stored.
 *
 * A value at a step describes only the time up to that step. With [asOf], only rows this device had
 * learned of by then are used, so a grid can be built as the live phone would have seen it. Missing
 * stays missing: an event or interval channel reads 0 only in a step its source fully covered, and a
 * step that touches a damaged segment is missing for that channel, never zero.
 */
object TrackGrid {
    /** Each channel at its own step, over the steps that end after [from] and at or before [until]. */
    fun align(
        tracks: TrackSource, channels: List<Channel>, from: Long, until: Long, asOf: Long = Long.MAX_VALUE,
    ): List<Column> = channels.map { channel ->
        val signal = Signals[channel.signal]
        val fill = channel.fill ?: signal.fill
        require(fill != Fill.AS_STORED) { "${signal.id} is read as stored, not through a grid" }
        require(channel.stepMs > 0) { "A step must be positive" }
        val step = channel.stepMs
        val back = when (fill) {
            Fill.MEAN -> channel.windowMs ?: step
            Fill.CARRIED -> channel.carryMs ?: step
            else -> step
        }
        val count = ((until - from) / step).toInt().coerceAtLeast(0)
        val times = LongArray(count) { from + (it + 1) * step }
        val found = tracks.read(signal.id, from - back, until + 1, asOf, channel.source)
        val rows = found.rows.filter { it.label == null || it.label !in channel.exclude }
        val values = DoubleArray(count) { index ->
            val end = times[index]
            // A step holds the times after `start` up to and including `end`.
            val start = end - step
            if (found.unavailable.any { it.from <= end && it.until > end - back }) return@DoubleArray Double.NaN
            when (fill) {
                Fill.LATEST -> rows.lastOrNull { it.time > start && it.time <= end }?.value ?: Double.NaN
                Fill.CARRIED -> rows.lastOrNull { it.time > end - back && it.time <= end }?.value ?: Double.NaN
                Fill.MEAN -> rows.filter { it.time > end - back && it.time <= end }.mapNotNull { it.value }
                    .let { if (it.isEmpty()) Double.NaN else it.average() }
                Fill.SUM -> {
                    var sum = 0.0
                    var any = false
                    for (row in rows) {
                        val value = row.value ?: continue
                        val rowEnd = row.end
                        if (rowEnd == null || rowEnd <= row.time) {
                            if (row.time > start && row.time <= end) { sum += value; any = true }
                        } else {
                            val inside = minOf(rowEnd, end) - maxOf(row.time, start)
                            if (inside > 0) { sum += value * inside / (rowEnd - row.time); any = true }
                        }
                    }
                    if (any || covers(found.covered, start, end)) sum else Double.NaN
                }
                Fill.SHARE -> {
                    val inside = Span.merge(rows.mapNotNull { row -> row.end?.let { Span(maxOf(row.time, start), minOf(it, end)) } }
                        .filter { it.until > it.from }).sumOf { it.until - it.from }
                    if (inside > 0 || covers(found.covered, start, end)) inside.toDouble() / step else Double.NaN
                }
                Fill.AS_STORED -> Double.NaN
            }
        }
        Column(channel, times, values)
    }

    private fun covers(covered: List<Span>, start: Long, end: Long) = covered.any { it.from <= start && it.until >= end }
}
