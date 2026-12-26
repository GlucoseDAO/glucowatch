package glucowatch.core.trial

import glucowatch.core.Workout
import glucowatch.core.store.ImportedTrack
import glucowatch.core.store.Kind
import glucowatch.core.store.TrackImports
import glucowatch.core.store.TrackRow
import glucowatch.core.store.TrackStore
import glucowatch.core.store.Segment
import kotlinx.serialization.json.*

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
    const val PRIVATE_SOURCE = "trial_session"

    /** The columns a trial row can carry, each its own signal in the store, the trial's track as the label. */
    val COLUMNS = listOf(TrialLayout.VALUE, TrialLayout.GUESS, TrialLayout.GUESS_MADE, TrialLayout.TRUTH, TrialLayout.ERROR, TrialLayout.BASE_ERROR, TrialLayout.ASKED_FOR)

    fun signal(column: String) = "trial_$column"

    /** One trial and one person: two people's sessions of the same trial never share a copy. */
    fun owner(trialId: String, person: String) = "trial:${trialId.take(16)}:$person"

    /** The batch's id, stable for the same track and rows. */
    fun id(out: Outgoing): String = out.track + "-" + Workout.digest(canonical(out).toByteArray(Charsets.UTF_8)).take(24)

    /**
     * Keeps [out] under [owner] and returns its id. Keeping the same rows again writes nothing. A batch with
     * no usable value keeps nothing and still gets an id, which then reads back as nothing to send.
     */
    fun keep(store: TrackStore, owner: String, out: Outgoing, nowMs: Long, guard: () -> Boolean = { true }): String {
        val id = id(out)
        val tracks = COLUMNS.mapNotNull { column ->
            val rows = out.rows.mapNotNull { row ->
                row.values[column]?.takeIf { it.isFinite() }?.let { TrackRow(row.timeMs, nowMs, it, label = out.track, recordId = "${row.timeMs}") }
            }
            rows.takeIf { it.isNotEmpty() }?.let { ImportedTrack(signal(column), it) }
        }
        TrackImports(store).member(owner, SOURCE, id, id, "trial", tracks, guard)
        return id
    }

    /**
     * Keeps the available session history before its rolling screen cache is shortened, including sessions
     * made by older versions and curves with insufficient truth to score. Earlier chart history is private:
     * it must never become a server batch through retry or "send everything again".
     */
    fun keepSession(store: TrackStore, session: TrialSession, nowMs: Long, guard: () -> Boolean = { true }) {
        val owner = owner(session.trial.id, session.person)
        val imports = TrackImports(store)
        val json = Json.parseToJsonElement(session.toJson()).jsonObject
        val open = json["open"]!!.jsonObject
        val results = json["results"]!!.jsonArray
        val curves = open.map { (track, curve) -> Triple(track, curve.jsonObject["locked"]!!.jsonPrimitive.long,
            buildJsonObject { put("track", track); put("open", curve) }) } + results.map { result ->
            val r = result.jsonObject
            Triple(r["track"]!!.jsonPrimitive.content, r["locked"]!!.jsonPrimitive.long, buildJsonObject { put("result", result) })
        }
        val readingGroups = session.trial.tracks.flatMap { rules ->
            session.readings(rules.track).groupBy { Math.floorDiv(it.timeMs, 86_400_000L) }.map { (day, rows) ->
                Triple("readings-${rules.track}-$day", rules.track, rows)
            }
        }
        val wanted = readingGroups.map { it.first }.toSet() + curves.map { (track, locked, _) -> "curve-$track-$locked" }
        // Read one pinned generation for the current cache. Older archive members are neither loaded nor swept.
        val previous = store.readCommitted { generation ->
            generation.segments.filter { it.spec.owner == owner && it.spec.source == PRIVATE_SOURCE && it.spec.member in wanted }
                .groupBy { it.spec.member }.mapValues { (_, segments) -> segments.first().spec.input to segments.flatMap { store.read(it) } }
        }
        for ((member, track, readings) in readingGroups) {
            val rows = (previous[member]?.second.orEmpty() + readings.map { TrackRow(it.timeMs, nowMs, it.value, label = track, recordId = "${it.timeMs}") })
                .distinctBy { it.time }.sortedBy { it.time }
            val input = Workout.digest(rows.joinToString { "${it.time}:${it.value}" }.toByteArray(Charsets.UTF_8))
            if (previous[member]?.first != input) imports.member(owner, PRIVATE_SOURCE, member, input, "trial-history",
                listOf(ImportedTrack(signal(TrialLayout.VALUE), rows)), guard)
        }
        for ((track, locked, data) in curves) {
            val member = "curve-$track-$locked"
            val fields = previous[member]?.second?.single()?.label?.let { Json.parseToJsonElement(it).jsonObject }.orEmpty()
            val merged = JsonObject(fields + data).toString()
            val input = Workout.digest(merged.toByteArray(Charsets.UTF_8))
            if (previous[member]?.first != input) imports.member(owner, PRIVATE_SOURCE, member, input, "trial-history",
                listOf(ImportedTrack("trial_curve", listOf(TrackRow(locked, nowMs, label = merged, recordId = member)))), guard)
        }
    }

    /** The batch [id] as it was kept, or null when the store has nothing of it. */
    fun read(store: TrackStore, owner: String, id: String): Outgoing? = readBatches(store, owner, listOf(id))[id]

    /** Pins one generation for the queue, rather than reopening the whole commit chain for each batch. */
    fun readBatches(store: TrackStore, owner: String, ids: Collection<String>): Map<String, Outgoing> = store.readCommitted { generation ->
        val wanted = ids.toSet()
        generation.segments.filter { it.spec.owner == owner && it.spec.source == SOURCE && it.spec.member in wanted && it.spec.kind == Kind.ROWS }
            .groupBy { it.spec.member }.mapValues { (id, segments) -> decode(store, id, segments) }
    }

    private fun decode(store: TrackStore, id: String, segments: List<Segment>): Outgoing {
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
        return Outgoing(track ?: id.substringBefore('-'), values.map { (time, row) ->
            TrialRow(time, COLUMNS.filter { it in row }.associateWith { row[it] })
        })
    }

    /** Every batch kept for [owner], oldest first by its earliest row. */
    fun ids(store: TrackStore, owner: String): List<String> = store.refresh().segments
        .filter { it.spec.owner == owner && it.spec.source == SOURCE && it.spec.kind == Kind.ROWS && it.spec.member.isNotEmpty() }
        .groupBy { it.spec.member }.entries.sortedBy { (_, segments) -> segments.minOf { it.from } }.map { it.key }

    /** Deletes everything kept for [owner]; returns how many batches went. */
    fun delete(store: TrackStore, owner: String): Int = TrackImports(store).let {
        it.complete(owner, SOURCE, emptySet()) + it.complete(owner, PRIVATE_SOURCE, emptySet())
    }

    /** A phone can rejoin with a different pseudonym; an explicit trial deletion removes those copies too. */
    fun deleteTrial(store: TrackStore, trialId: String): Int = store.refresh().segments
        .filter { it.spec.source in setOf(SOURCE, PRIVATE_SOURCE) && it.spec.owner.startsWith("trial:${trialId.take(16)}:") }
        .map { it.spec.owner }.distinct().sumOf { delete(store, it) }

    private fun canonical(out: Outgoing) = out.track + "\n" + out.rows.sortedBy { it.timeMs }.joinToString("\n") { row ->
        row.timeMs.toString() + ":" + row.values.filterValues { it != null && it.isFinite() }.toSortedMap().entries.joinToString(",") { "${it.key}=${it.value}" }
    }
}
