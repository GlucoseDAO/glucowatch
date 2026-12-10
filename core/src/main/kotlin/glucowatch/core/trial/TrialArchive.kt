package glucowatch.core.trial

import glucowatch.core.Workout
import glucowatch.core.store.ImportedTrack
import glucowatch.core.store.Kind
import glucowatch.core.store.TrackImports
import glucowatch.core.store.TrackRow
import glucowatch.core.store.TrackStore

/**
 * Every batch a trial session hands out, kept in the phone's track store before anything is sent
 * (docs/trials.md, "What the phone keeps"). A batch is kept as one import member under the trial's own owner,
 * so it can be sent again at any time, and deleting the trial deletes all of it.
 *
 * A batch's id is the digest of its rows: the same rows give the same id and are kept once. The phone records
 * which ids the server acknowledged; the rest are sent again, from here, after any failure, however long ago.
 */
object TrialArchive {
    const val SOURCE = "trial"

    /** The columns a trial row can carry, each its own signal in the store, the trial's track as the label. */
    val COLUMNS = listOf(TrialLayout.VALUE, TrialLayout.GUESS, TrialLayout.GUESS_MADE, TrialLayout.TRUTH, TrialLayout.ERROR, TrialLayout.BASE_ERROR)

    fun signal(column: String) = "trial_$column"

    /** One trial and one person: two people's sessions of the same trial never share a copy. */
    fun owner(trialId: String, person: String) = "trial:${trialId.take(16)}:$person"

    /** The batch's id, stable for the same track and rows. */
    fun id(out: Outgoing): String = out.track + "-" + Workout.digest(canonical(out).toByteArray(Charsets.UTF_8)).take(24)

    /**
     * Keeps [out] under [owner] and returns its id. Keeping the same rows again writes nothing. A batch with
     * no usable value keeps nothing and still gets an id, which then reads back as nothing to send.
     */
    fun keep(store: TrackStore, owner: String, out: Outgoing, nowMs: Long): String {
        val id = id(out)
        val tracks = COLUMNS.mapNotNull { column ->
            val rows = out.rows.mapNotNull { row ->
                row.values[column]?.takeIf { it.isFinite() }?.let { TrackRow(row.timeMs, nowMs, it, label = out.track, recordId = "${row.timeMs}") }
            }
            rows.takeIf { it.isNotEmpty() }?.let { ImportedTrack(signal(column), it) }
        }
        TrackImports(store).member(owner, SOURCE, id, id, "trial", tracks)
        return id
    }

    /** The batch [id] as it was kept, or null when the store has nothing of it. */
    fun read(store: TrackStore, owner: String, id: String): Outgoing? = store.readCommitted { generation ->
        val segments = generation.segments.filter { it.spec.owner == owner && it.spec.source == SOURCE && it.spec.member == id && it.spec.kind == Kind.ROWS }
        if (segments.isEmpty()) return@readCommitted null
        val values = sortedMapOf<Long, MutableMap<String, Double?>>()
        var track: String? = null
        for (segment in segments) {
            val column = segment.spec.signal.removePrefix("trial_")
            for (row in store.read(segment)) {
                track = track ?: row.label
                values.getOrPut(row.time) { linkedMapOf() }[column] = row.value
            }
        }
        // The columns in the order a session writes them, so a batch sent again is the same request.
        Outgoing(track ?: id.substringBefore('-'), values.map { (time, row) ->
            TrialRow(time, COLUMNS.filter { it in row }.associateWith { row[it] })
        })
    }

    /** Every batch kept for [owner], oldest first by its earliest row. */
    fun ids(store: TrackStore, owner: String): List<String> = store.refresh().segments
        .filter { it.spec.owner == owner && it.spec.source == SOURCE && it.spec.kind == Kind.ROWS && it.spec.member.isNotEmpty() }
        .groupBy { it.spec.member }.entries.sortedBy { (_, segments) -> segments.minOf { it.from } }.map { it.key }

    /** Deletes everything kept for [owner]; returns how many batches went. */
    fun delete(store: TrackStore, owner: String): Int = TrackImports(store).complete(owner, SOURCE, emptySet())

    private fun canonical(out: Outgoing) = out.track + "\n" + out.rows.sortedBy { it.timeMs }.joinToString("\n") { row ->
        row.timeMs.toString() + ":" + row.values.filterValues { it != null && it.isFinite() }.toSortedMap().entries.joinToString(",") { "${it.key}=${it.value}" }
    }
}
