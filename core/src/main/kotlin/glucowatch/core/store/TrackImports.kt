package glucowatch.core.store

import java.io.IOException

/** The rows of one signal that an import brings, with the stretches its source vouches for. */
class ImportedTrack(val signal: String, val rows: List<TrackRow>, val covered: List<Span> = emptyList())

/**
 * Imports by batch, and deletion (docs/multimodal-storage.md, "A re-import replaces by batch").
 *
 * An import is made of members: the units that are replaced as a whole, such as one workout of an
 * archive. Each member is one commit, so an import that is killed has lost at most the member it was
 * on, and running it again skips every member whose input is unchanged. That is the whole of resuming.
 */
class TrackImports(private val store: TrackStore) {
    /**
     * Brings in one member, retiring the older import of the same member in the same commit, so rows the
     * new one no longer has do not stay behind. Returns false, having written nothing, when the member is
     * already there from the same [input]. Rows the person deleted are left out.
     */
    fun member(owner: String, source: String, member: String, input: String, batch: String, tracks: List<ImportedTrack>,
               guard: () -> Boolean = { true }): Boolean {
        require(member.isNotEmpty()) { "A member needs an id that is stable within its archive" }
        while (true) {
            if (!guard()) throw StoreConflict("The import's source profile changed")
            val generation = store.refresh()
            val older = generation.segments.filter { it.spec.owner == owner && it.spec.source == source && it.spec.member == member }
            if (older.isNotEmpty() && older.all { it.spec.input == input }) return false
            val adds = ArrayList<Segment>()
            for (track in tracks) {
                val signal = Signals[track.signal]
                val spec = SegmentSpec(owner, signal.id, source, signal.unit, signal.shape, batch, Kind.ROWS, member, input)
                val rows = track.rows.filter { row -> generation.tombstones.none { it.hides(owner, signal.id, row.time) } }
                if (rows.isNotEmpty()) adds += store.writeSegment(spec, rows)
                val covered = track.covered.map { TrackRow(it.from, System.currentTimeMillis(), end = it.until) }
                if (covered.isNotEmpty()) adds += store.writeSegment(spec.copy(kind = Kind.COVERAGE), covered)
            }
            // A member with nothing left still needs a commit when it replaces an older import.
            if (adds.isEmpty() && older.isEmpty()) return false
            try {
                store.publish(adds, older.map { it.file }, note = "import $source $member", expected = generation.sequence, guard = guard)
                return true
            } catch (_: StoreConflict) {
                if (!guard()) throw StoreConflict("The import's source profile changed")
                // Another writer committed meanwhile: look again and decide afresh.
            }
        }
    }

    /**
     * Brings in one member whose rows add to what is kept, never take from it (D19): the member becomes the rows
     * already stored and [track]'s rows together, one per time, the incoming row winning at a time both have. A
     * stored row the new one repeats unchanged keeps its arrival time, so a reading known on one day is still
     * known on that day after a later import. An older or partial export of the same member therefore adds what
     * it has and removes nothing. The member's input is the digest ([rowsDigest]) of the rows it then holds.
     * Returns false, having written nothing, when nothing new came. A stored file that cannot be read stops the
     * import: its rows could not be carried over.
     */
    fun merge(owner: String, source: String, member: String, batch: String, track: ImportedTrack,
              guard: () -> Boolean = { true }): Boolean {
        require(member.isNotEmpty()) { "A member needs an id that is stable within its archive" }
        val signal = Signals[track.signal]
        val incoming = rowsDigest(signal.id, track.rows)
        while (true) {
            if (!guard()) throw StoreConflict("The import's source profile changed")
            val generation = store.refresh()
            val older = generation.segments.filter { it.spec.owner == owner && it.spec.source == source && it.spec.member == member }
            if (older.isNotEmpty() && older.all { it.spec.input == incoming }) return false
            val byTime = java.util.TreeMap<Long, TrackRow>()
            val coverage = ArrayList<TrackRow>()
            for (segment in older) {
                if (segment.file in generation.unavailable) throw SegmentUnavailable(segment.file, "a saved part of $member cannot be read")
                val rows = store.read(segment)
                if (segment.spec.kind == Kind.COVERAGE) coverage += rows
                else if (segment.spec.signal == signal.id) rows.forEach { byTime[it.time] = it }
            }
            for (row in track.rows) {
                val known = byTime[row.time]
                byTime[row.time] = if (known != null && known.copy(arrived = row.arrived) == row) known else row
            }
            val merged = byTime.values.filter { row -> generation.tombstones.none { it.hides(owner, signal.id, row.time) } }
            val input = rowsDigest(signal.id, merged)
            if (older.isNotEmpty() && older.all { it.spec.input == input }) return false
            val spec = SegmentSpec(owner, signal.id, source, signal.unit, signal.shape, batch, Kind.ROWS, member, input)
            val adds = ArrayList<Segment>()
            if (merged.isNotEmpty()) adds += store.writeSegment(spec, merged)
            val covered = coverage + track.covered.map { TrackRow(it.from, System.currentTimeMillis(), end = it.until) }
            if (covered.isNotEmpty()) adds += store.writeSegment(spec.copy(kind = Kind.COVERAGE), covered)
            if (adds.isEmpty() && older.isEmpty()) return false
            try {
                store.publish(adds, older.map { it.file }, note = "import $source $member", expected = generation.sequence, guard = guard)
                return true
            } catch (_: StoreConflict) {
                if (!guard()) throw StoreConflict("The import's source profile changed")
            }
        }
    }

    /**
     * Ends a complete import of [source]: members the archive no longer holds are retired in one commit.
     * Only for an archive that is the whole of its source; a partial import must not call it.
     */
    fun complete(owner: String, source: String, members: Set<String>,guard:()->Boolean={true}): Int {
        while (true) {
            if(!guard())throw StoreConflict("The import's source profile changed")
            val generation = store.refresh()
            val gone = generation.segments.filter { it.spec.owner == owner && it.spec.source == source && it.spec.member.isNotEmpty() && it.spec.member !in members }
            if (gone.isEmpty()) return 0
            try {
                store.publish(emptyList(), gone.map { it.file }, note = "import $source complete", expected = generation.sequence,guard=guard)
                return gone.map { it.spec.member }.toSet().size
            } catch (_: StoreConflict) {if(!guard())throw StoreConflict("The import's source profile changed")}
        }
    }

    /** Explicitly removes one member without retiring other records that a feature's cache no longer lists. */
    fun removeMember(owner: String, source: String, member: String): Int {
        while (true) {
            val generation = store.refresh()
            val gone = generation.segments.filter { it.spec.owner == owner && it.spec.source == source && it.spec.member == member }
            if (gone.isEmpty()) return 0
            try {
                store.publish(emptyList(), gone.map { it.file }, note = "delete $source $member", expected = generation.sequence)
                return 1
            } catch (_: StoreConflict) {}
        }
    }

    /** Refuses an import the device has no room for: the old data stays until the new is committed, so both must fit. */
    fun requireRoom(inputBytes: Long) {
        val room = store.room()
        if (room < inputBytes * ROOM_FACTOR) throw IOException("The import needs about ${inputBytes * ROOM_FACTOR} bytes free and $room are")
    }

    /**
     * Deletes the rows of [owner] between [from] and [until], of one [signal] or of all when it is null,
     * in one commit: segments wholly inside go, segments partly inside are rewritten without those rows,
     * and what a model derived from that stretch goes with them whatever its signal. The files are removed
     * from the disk, and the deletion is remembered so that a later import does not bring the rows back.
     * A damaged segment in the range stops the deletion: it cannot be shown to be clean.
     */
    fun delete(owner: String, signal: String?, from: Long, until: Long, now: Long = System.currentTimeMillis()): Int {
        while (true) {
            val generation = store.refresh()
            val touched = generation.segments.filter { segment ->
                segment.spec.owner == owner && segment.rows > 0 && segment.from < until && segment.until >= from &&
                    (signal == null || segment.spec.signal == signal || segment.spec.source.startsWith(DERIVED))
            }
            val adds = ArrayList<Segment>()
            var removed = 0
            for (segment in touched) {
                if (segment.dense) {
                    // A dense segment is cut the same way, by time; nothing in it is derived.
                    val samples = store.readDense(segment)
                    val keep = samples.times.indices.filter { samples.times[it] < from || samples.times[it] >= until }
                    removed += samples.size - keep.size
                    if (keep.isNotEmpty()) adds += store.writeDense(segment.spec, samples.rateHz,
                        LongArray(keep.size) { samples.times[keep[it]] }, DoubleArray(keep.size) { samples.values[keep[it]] })
                    continue
                }
                val rows = store.read(segment)
                val derived = segment.spec.source.startsWith(DERIVED)
                // A derived segment goes whole when it touches the stretch: a forecast made from deleted readings is not kept in part.
                val kept = if (derived) emptyList() else rows.filter { (it.end ?: it.time) < from || it.time >= until }
                if (segment.spec.kind == Kind.ROWS) removed += rows.size - kept.size
                if (kept.isNotEmpty()) adds += store.writeSegment(segment.spec, kept)
            }
            try {
                store.publish(adds, touched.map { it.file }, note = "deletion", expected = generation.sequence,
                    tombstones = listOf(Tombstone(owner, signal.orEmpty(), from, until, now)))
                return removed
            } catch (_: StoreConflict) {}
        }
    }

    companion object {
        private const val DERIVED = TrackStore.DERIVED
        private const val ROOM_FACTOR = 2

        /** SHA-256 of a signal's rows by their content, arrival left out, so rows learned again read the same. */
        fun rowsDigest(signal: String, rows: List<TrackRow>): String {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            md.update(signal.toByteArray(Charsets.UTF_8))
            val b = StringBuilder()
            for (r in rows) {
                b.setLength(0)
                b.append('\n').append(r.time).append(',').append(r.value).append(',').append(r.end).append(',').append(r.label)
                    .append(',').append(r.recordId).append(',').append(r.offsetMinutes).append(',').append(r.confidence)
                md.update(b.toString().toByteArray(Charsets.UTF_8))
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
