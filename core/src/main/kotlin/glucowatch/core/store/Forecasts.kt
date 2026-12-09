package glucowatch.core.store

import kotlin.math.abs
import kotlinx.serialization.json.*

/**
 * One forecast, kept whole: the time it was made, the times it is for and its values. [modelCommit] is the
 * revision of the model that made it, and [readSequence] the commit of the store its inputs were read at:
 * a label, not a way back. The store keeps no older state to read (the commits before its latest snapshot
 * are removed). Another model is replayed on the same moment by reading with `asOf` = [madeAt]: what had
 * arrived by then, less what was corrected or deleted since. A [readSequence] below the store's present
 * one says the store has changed since; it does not say whether the inputs did.
 */
class Forecast(
    val model: String,
    val modelCommit: String,
    val madeAt: Long,
    val readSequence: Long,
    val times: LongArray,
    val values: DoubleArray,
    val originAt:Long?=null,
    val originMgdl:Int?=null,
) {
    init { require(times.size == values.size) { "A forecast needs one value per time" } }
}

/** One forecast value set against the reading that came: how far ahead it was made, and both numbers in mg/dL. */
data class ForecastScore(val model: String, val madeAt: Long, val minutesAhead: Int, val forecast: Double, val actual: Double)

/** The error of a model at one distance ahead: how many values were scored, the mean absolute error in mg/dL, and MARD in per cent. */
data class ForecastError(val model: String, val minutesAhead: Int, val count: Int, val mae: Double, val mard: Double)

/**
 * Forecasts as tracks (docs/multimodal-storage.md, "A forecast is its own kind of track"). Forecasts made
 * five minutes apart overlap, so each is one member of its model's track, stored and read whole, with the
 * time it was made. Without that time no forecast can be scored against what happened.
 */
object Forecasts {
    const val SIGNAL = "glucose_forecast"

    /** Stores [forecast] for [owner] in one commit. Saving the same model's forecast for the same moment again replaces it. */
    fun save(store: TrackStore, owner: String, forecast: Forecast,guard:()->Boolean={true}) {
        val signal = Signals[SIGNAL]
        val spec = SegmentSpec(owner, signal.id, TrackStore.DERIVED + forecast.model, signal.unit, signal.shape, batch = "forecast",
            member = forecast.madeAt.toString(), input = "${forecast.modelCommit}@${forecast.readSequence}")
        val rows = forecast.times.indices.filter { forecast.values[it].isFinite() }
            .mapIndexed { position,index -> TrackRow(time = forecast.times[index], arrived = forecast.madeAt, value = forecast.values[index],
                label=if(position==0&&forecast.originAt!=null)buildJsonObject {put("origin_at",forecast.originAt);forecast.originMgdl?.let {v->put("origin_mgdl",v)}}.toString()else null) }
        while (true) {
            if(!guard())throw StoreConflict("The forecast's source profile changed")
            val generation = store.refresh()
            val older = generation.segments.filter { it.spec.owner == owner && it.spec.source == spec.source && it.spec.signal == spec.signal && it.spec.member == spec.member }
            try {
                store.publish(if (rows.isEmpty()) emptyList() else listOf(store.writeSegment(spec, rows)), older.map { it.file },
                    note = "forecast ${forecast.model}", expected = generation.sequence,guard=guard)
                return
            } catch (_: StoreConflict) {if(!guard())throw StoreConflict("The forecast's source profile changed")}
        }
    }

    /** The forecasts of [owner] made between [from] (included) and [until] (not), oldest first; of one [model], or of all. */
    fun load(store: TrackStore, generation: Generation, owner: String, from: Long, until: Long, model: String? = null): List<Forecast> =
        generation.segments.filter { segment ->
            segment.spec.owner == owner && segment.spec.signal == SIGNAL && segment.spec.source.startsWith(TrackStore.DERIVED) &&
                (model == null || segment.spec.source == TrackStore.DERIVED + model) &&
                segment.spec.member.toLongOrNull()?.let { it >= from && it < until } == true
        }.map { segment ->
            val rows = store.read(segment).sortedBy { it.time }
            val origin=rows.firstOrNull {it.label!=null}?.label?.let {runCatching {Json.parseToJsonElement(it).jsonObject}.getOrNull()}
            Forecast(
                model = segment.spec.source.removePrefix(TrackStore.DERIVED),
                modelCommit = segment.spec.input.substringBeforeLast('@'),
                madeAt = segment.spec.member.toLong(),
                readSequence = segment.spec.input.substringAfterLast('@').toLongOrNull() ?: 0,
                times = LongArray(rows.size) { rows[it].time },
                values = DoubleArray(rows.size) { rows[it].value ?: Double.NaN },
                originAt=origin?.get("origin_at")?.jsonPrimitive?.longOrNull,
                originMgdl=origin?.get("origin_mgdl")?.jsonPrimitive?.intOrNull,
            )
        }.sortedWith(compareBy({ it.madeAt }, { it.model }))

    /**
     * Sets each value of [forecast] against the glucose reading nearest its time in [truth], if one lies
     * within [toleranceMs]. A value with no reading that close is left out, not counted as right or wrong.
     */
    fun score(forecast: Forecast, truth: TrackSource, toleranceMs: Long = 150_000): List<ForecastScore> =
        forecast.times.indices.mapNotNull { index ->
            val time = forecast.times[index]
            val value = forecast.values[index]
            if (!value.isFinite()) return@mapNotNull null
            val actual = truth.read("glucose", time - toleranceMs, time + toleranceMs + 1).rows
                .filter { it.value != null }.minByOrNull { abs(it.time - time) }?.value ?: return@mapNotNull null
            ForecastScore(forecast.model, forecast.madeAt, ((time - forecast.madeAt) / 60_000).toInt(), value, actual)
        }

    /** Scores gathered by model and distance ahead. MARD is the mean of the absolute error over the actual reading. */
    fun errors(scores: List<ForecastScore>): List<ForecastError> =
        scores.groupBy { it.model to it.minutesAhead }.map { (key, group) ->
            ForecastError(key.first, key.second, group.size, group.map { abs(it.forecast - it.actual) }.average(),
                100 * group.map { abs(it.forecast - it.actual) / it.actual }.average())
        }.sortedWith(compareBy({ it.model }, { it.minutesAhead }))
}
