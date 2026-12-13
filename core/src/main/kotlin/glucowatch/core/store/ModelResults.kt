package glucowatch.core.store

import glucowatch.core.Workout

/**
 * One result of a model in Any model (D19), kept for good under the model's id: each named number a phone model
 * returned, or the text an online model answered. The photo or words it was given are not kept here.
 */
object ModelResults {
    const val BODY = "body"

    /** False, having written nothing, when there is nothing to keep or the same result is already there. */
    fun keep(store: TrackStore, model: String, at: Long, values: List<Pair<String, Double>> = emptyList(),
             text: String? = null, details: String? = null): Boolean {
        val rows = buildList {
            if (values.isNotEmpty()) add(ImportedTrack("model_value", values.filter { it.second.isFinite() }.map { (name, value) ->
                TrackRow(at, at, value, label = "$model/$name", recordId = "$at/$name") }))
            if (!text.isNullOrBlank()) add(ImportedTrack("model_answer", listOf(TrackRow(at, at, label = text, recordId = "$at/answer"))))
            if (details != null) add(ImportedTrack("model_result", listOf(TrackRow(at, at, label = details, recordId = "$at/result"))))
        }.filter { it.rows.isNotEmpty() }
        if (rows.isEmpty()) return false
        val input = Workout.digest((model + at + rows.joinToString { it.rows.toString() }).toByteArray(Charsets.UTF_8))
        return TrackImports(store).member(BODY, "any_model", "$model-$at", input, "any-model", rows)
    }
}
