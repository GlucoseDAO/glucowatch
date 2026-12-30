package glucowatch.core

import kotlinx.serialization.json.*
import kotlin.math.ln1p
import kotlin.math.roundToInt

/** Runtime-independent feature preparation; host applications supply the local inference engine. */
data class ForecastTensor(val shape: LongArray, val values: FloatArray, val boolean: Boolean = false)

interface ForecastEngine : AutoCloseable {
    fun run(inputs: Map<String, ForecastTensor>, output: String): FloatArray
    fun runOutputs(inputs: Map<String, ForecastTensor>, outputs: List<String>): Map<String, FloatArray> =
        outputs.associateWith { run(inputs, it) }
}

data class GlucoseDaoContract(
    val family: String,
    val inputSteps: Int,
    val horizonSteps: Int,
    val channels: List<String>,
    val inputNames: List<String>,
    val outputName: String,
    val gapStart: Int?,
    val scalers: Map<String, FeatureScaler>,
    val stream: StreamContract? = null,
    val futureChannels: Set<String> = emptySet(),
    val bridgeSteps: Int = 288,
    val basalCarrySteps: Int = 24,
) {
    val pastSteps get() = gapStart ?: inputSteps
    val displayName get() = when {
        family == "inpaint_bicitras" && channels.size == 10 -> "CITRAS-FM"
        family == "inpaint_bicitras" -> "INPAINT-CITRAS"
        family == "citras" -> "CITRAS"
        family == "kronlstm" -> "KronLSTM R.80"
        family == "timestral" -> "Timestral R.81"
        else -> "NF-TFT"
    }

    companion object {
        fun parse(metadata: String, scalerJson: String? = null): GlucoseDaoContract {
            val root = Json.parseToJsonElement(metadata).jsonObject
            fun number(name: String) = root[name]?.jsonPrimitive?.intOrNull ?: error("Missing model field: $name")
            val family = root["family_kind"]?.jsonPrimitive?.content ?: error("Missing model family")
            if (family == "kronlstm") return StreamContract.parse(root)
            require(family in setOf("inpaint_bicitras", "citras", "nf", "timestral")) { "Unsupported GlucoseDao model family" }
            require(number("version") == 2 && number("step_minutes") == 5) { "Use a version 2 five-minute ONNX bundle" }
            val steps = number("input_steps")
            val horizon = number("horizon_steps")
            require(steps in 12..2880 && horizon in 1..48) { "Unsupported model window" }
            require(root["external_data"] == null || root["external_data"] is JsonNull) { "External ONNX weights are unsupported" }
            require(root["metadata_schema"] == null || root["metadata_schema"] is JsonNull) { "Static model metadata is unsupported" }
            val channels = root.getValue("channels").jsonArray.map { it.jsonPrimitive.content }
            val inpaint = family == "inpaint_bicitras"
            val inpaintBase = listOf("glucose_div100", "glucose_observed", "log1p_basal", "basal_observed",
                "log1p_bolus", "bolus_observed", "hidden", "real_slot")
            val layouts = if (inpaint) listOf(inpaintBase, inpaintBase + listOf("carbs_div100", "meal_known"))
                else listOf(listOf("glucose", "basal", "bolus", "carbs"))
            val expected = layouts.firstOrNull { it == channels } ?: error("Unsupported model channel order")
            val names = root.getValue("inputs").jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content }
            require(names == when {
                inpaint -> listOf("x_features")
                family == "timestral" -> listOf("history", "future")
                else -> listOf("x_scaled", "future_scaled")
            }) { "Unsupported model input names" }
            val gap = if (inpaint) number("gap_start") else null
            require(gap == null || gap in 12 until steps && gap + horizon <= steps) { "Invalid inpainting gap" }
            val scalers = if (inpaint || family == "timestral") emptyMap() else {
                val features = Json.parseToJsonElement(requireNotNull(scalerJson) { "The model needs scalers.json" }).jsonObject.getValue("features").jsonObject
                expected.associateWith { FeatureScaler.parse(features.getValue(it).jsonObject) }
            }
            return GlucoseDaoContract(family, steps, horizon, channels, names,
                root.getValue("output").jsonPrimitive.content, gap, scalers,
                futureChannels = root["future_channels"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet().orEmpty().also {
                    require(it.all { channel -> channel in setOf("basal", "bolus", "carbs") }) { "Unsupported future channel" }
                }, bridgeSteps = root["history_bridge_steps"]?.jsonPrimitive?.int ?: 288,
                basalCarrySteps = root["history_basal_carry_steps"]?.jsonPrimitive?.int ?: 24)
        }
    }
}

data class FeatureScaler(val factor: Float, val offset: Float) {
    fun scale(raw: Float) = raw * factor + offset
    fun inverse(value: Float) = (value - offset) / factor

    companion object {
        fun parse(root: JsonObject): FeatureScaler {
            fun value(key: String) = root.getValue(key).jsonArray.single().jsonPrimitive.float
            val kind = root.getValue("type").jsonPrimitive.content
            val scale = value("scale")
            require(scale.isFinite() && scale > 0) { "Invalid model scaling" }
            val factor = if (kind == "standard") 1f / scale else scale
            val offset = when (kind) {
                "minmax" -> value("min")
                "standard" -> -value("mean") / scale
                else -> error("Unsupported model scaler")
            }
            require(offset.isFinite()) { "Invalid model offset" }
            return FeatureScaler(factor, offset)
        }
    }
}

/**
 * All future observations are withheld, including the inpainter's post-gap record. Historical
 * pump pulses use U/h (delivered five-minute U × 12), matching the training adapter. A reported
 * basal rate already has U/h units. Unknown intervals remain missing, never assumed zero.
 * When the bundle has carbohydrate channels, grams are divided by 100 and a recorded zero
 * sets the meal-known mask without a value. Slots after the origin stay withheld.
 */
class GlucoseDaoPredictor(val contract: GlucoseDaoContract, private val engine: ForecastEngine,
    historyEngine: ForecastEngine? = null) : GlucosePredictor, AutoCloseable {
    private val streaming = contract.stream?.let { StreamForecast(it, requireNotNull(historyEngine), engine) }
    /** Told after each time the model itself ran, with how many milliseconds it took; an answer from an earlier run tells nothing. */
    @Volatile var onRun: ((Long) -> Unit)? = null
    override val id = OnnxPredictor.ID
    override val displayName get() = contract.displayName
    override val defaultHorizonMinutes get() = contract.horizonSteps * 5
    var lastProblem: String? = null
        private set
    private var previous: List<Any>? = null
    private var previousResult: Prediction? = null
    // The model's own output for the last inputs. It does not depend on the length asked for, which only says how
    // much of it is returned: Home, the warnings, a predictive alarm and each watch ask for their own length, and
    // until 0.1.38 each of them ran the model again on the same reading.
    private var rawKey: List<Any>? = null
    private var rawValues: FloatArray? = null

    override fun predict(history: List<GlucoseReading>, horizonMinutes: Int): Prediction? = predict(history, emptyList(), horizonMinutes)

    @Synchronized
    fun predict(history: List<GlucoseReading>, treatments: List<Treatment>, horizonMinutes: Int, therapy: ForecastTherapy = ForecastTherapy(),
        plan: List<ForecastAnnouncement> = emptyList(), madeAt: Long? = null, owner: String = ""): Prediction? {
        // The keys below outlive this call: they hold copies, so a caller that later changes the list it passed
        // (a corrected or added reading, a profile's entries) asks a new question and is not handed the old answer.
        @Suppress("NAME_SHADOWING") val history = history.toList()
        val origin = history.lastOrNull()?.timeMillis ?: return null
        // What the forecast may know: announced by the time it is made (the origin unless the caller says later).
        val made = maxOf(madeAt ?: origin, origin)
        val known = plan.filter { it.knownAt <= made }
        if (System.currentTimeMillis() - origin !in -60_000L..900_000L) return null
        val steps = horizonMinutes / 5
        if (steps !in 1..contract.horizonSteps || history.size < 12) return null
        val firstGlucose = history.first().timeMillis
        val overlapping = ForecastTherapy(therapy.ranges.mapNotNull { range ->
            val start = maxOf(firstGlucose, range.start); val end = minOf(origin, range.end)
            if (start < end) TherapyRange(start, end) else null
        }, therapy.profiles.map { it.copy(entries = it.entries.toList()) })
        val matchingTreatments = treatments.filter { t -> t.timeMillis in firstGlucose..origin ||
            (t.durationMinutes != null && t.timeMillis <= origin && t.timeMillis + (t.durationMinutes * 60_000).toLong() > firstGlucose) }
        val key = listOf(history, matchingTreatments, horizonMinutes, overlapping, known, owner)
        if (key == previous) return previousResult
        previous = null
        previousResult = null
        lastProblem = when {
            overlapping.ranges.isNotEmpty() -> null
            matchingTreatments.isNotEmpty() -> "Partial pump history · using available events"
            else -> "Glucose only · pump history unavailable"
        }
        val inputKey = listOf(history, matchingTreatments, overlapping, known, owner)
        val raw = rawValues?.takeIf { inputKey == rawKey }
            ?: run {
                val began = System.nanoTime()
                forecastValues(history, matchingTreatments, overlapping, known, made, owner).also { rawKey = inputKey; rawValues = it; onRun?.invoke((System.nanoTime() - began) / 1_000_000) }
            }
        previous = key
        val offset = contract.gapStart ?: 0
        require(raw.size >= offset + steps) { "Model forecast output is shorter than its metadata" }
        val values = (0 until steps).map { i ->
            if (contract.gapStart != null || contract.family in setOf("timestral", "kronlstm")) raw[offset + i]
                else contract.scalers.getValue("glucose").inverse(raw[i])
        }
        if (values.any { !it.isFinite() || it !in 20f..600f }) {
            lastProblem = "Glucose trend · selected model needs more history or pump inputs"
            return LinearTrendPredictor().predict(history, horizonMinutes).also { previousResult = it }
        }
        return Prediction(id, values.mapIndexed { i, value -> PredictedPoint(origin + (i + 1) * STEP, value.toDouble()) })
            .also { previousResult = it }
    }

    fun inputs(history: List<GlucoseReading>, treatments: List<Treatment>, therapy: ForecastTherapy = ForecastTherapy(),
        plan: List<ForecastAnnouncement> = emptyList(), madeAt: Long = history.last().timeMillis): Map<String, ForecastTensor> {
        val origin = history.last().timeMillis
        if (contract.family == "timestral") return mapOf(
            "history" to maskedHistory(history, treatments, therapy), "future" to future(origin, plan, madeAt))
        val past = contract.pastSteps
        val first = origin - (past - 1) * STEP
        val glucose = FloatArray(past) { Float.NaN }
        val (basal, bolus, carbs) = ForecastFeatures.therapy(first, past, origin, treatments, therapy)
        history.filter { it.timeMillis <= origin }.forEach { reading ->
            val slot = ((reading.timeMillis - first).toDouble() / STEP).roundToInt()
            if (slot in glucose.indices) glucose[slot] = reading.mgdl.toFloat()
        }
        if (contract.gapStart != null) {
            val width = contract.channels.size
            val data = FloatArray(contract.inputSteps * width)
            val firstSeen = glucose.indexOfFirst(Float::isFinite).takeIf { it >= 0 } ?: past
            for (i in 0 until contract.inputSteps) {
                val at = i * width
                if (i < past) {
                    if (glucose[i].isFinite() && glucose[i] > 0) { data[at] = glucose[i] / 100; data[at + 1] = 1f }
                    if (basal[i].isFinite()) { data[at + 2] = ln1p(basal[i]); data[at + 3] = 1f }
                    if (bolus[i].isFinite()) { data[at + 4] = ln1p(bolus[i]); data[at + 5] = 1f }
                    if (width == 10 && carbs[i].isFinite() && carbs[i] >= 0f) {
                        data[at + 9] = 1f
                        if (carbs[i] > 0f) data[at + 8] = carbs[i] / 100f
                    }
                } else data[at + 6] = 1f
                if (i >= firstSeen) data[at + 7] = 1f
            }
            return mapOf("x_features" to ForecastTensor(longArrayOf(1, contract.inputSteps.toLong(), width.toLong()), data))
        }
        val channels = listOf(glucose, basal, bolus, carbs)
        val data = FloatArray(past * 4) { index -> contract.scalers.getValue(contract.channels[index % 4]).scale(channels[index % 4][index / 4]) }
        val future = future(origin, plan, madeAt).values
        val scaledFuture = FloatArray(future.size) { i -> contract.scalers.getValue(contract.channels[i % 4]).scale(future[i]) }
        return mapOf("x_scaled" to ForecastTensor(longArrayOf(1, past.toLong(), 4), data),
            "future_scaled" to ForecastTensor(longArrayOf(1, contract.horizonSteps.toLong(), 4), scaledFuture))
    }

    fun maskedHistory(history: List<GlucoseReading>, treatments: List<Treatment>, therapy: ForecastTherapy): ForecastTensor =
        MaskedForecastHistory.prepare(history, treatments, therapy,
            if (contract.stream != null) null else contract.pastSteps, contract.bridgeSteps, contract.basalCarrySteps)

    private fun future(origin: Long, plan: List<ForecastAnnouncement>, madeAt: Long): ForecastTensor =
        ForecastAnnouncement.tensor(origin, contract.horizonSteps, contract.futureChannels, plan, madeAt)

    /** Raw physical output for bundle validation, before the labelled live fallback. */
    @Synchronized
    fun forecastValues(history: List<GlucoseReading>, treatments: List<Treatment>, therapy: ForecastTherapy,
        plan: List<ForecastAnnouncement> = emptyList(), madeAt: Long = history.last().timeMillis, owner: String = ""): FloatArray =
        if (streaming != null) streaming.run(maskedHistory(history, treatments, therapy), future(history.last().timeMillis, plan, madeAt), history.last().timeMillis, owner)
        else engine.run(inputs(history, treatments, therapy, plan, madeAt), contract.outputName)

    @Synchronized
    override fun close() { streaming?.close(); engine.close() }

    private companion object { const val STEP = 300_000L }
}
