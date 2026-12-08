package glucowatch.core.store

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One channel of a model's input: the signal, how a step is filled, and a factor for a model that wants another unit. */
data class ManifestChannel(val channel: Channel, val times: Double = 1.0)

/**
 * One input tensor. A grid input is [steps] steps of [stepMs] ending at the moment the model is run, one
 * column per channel. With [maskedHistory] the published rule of the glucose forecasters is applied to
 * its four channels. An input read as stored (a raw signal at the sensor's rate) is named and not yet fed.
 */
data class ManifestInput(
    val tensor: String,
    val channels: List<ManifestChannel>,
    val stepMs: Long,
    val steps: Int,
    val maskedHistory: MaskedHistory? = null,
    val asStored: Boolean = false,
)

/** The masked-history rule: a new stretch after more than [bridgeSteps] missing glucose steps, basal carried at most [basalCarrySteps]. */
data class MaskedHistory(val bridgeSteps: Int, val basalCarrySteps: Int)

/** What a model returns: a series (a forecast) or one number about a stretch of time (an evaluation). */
data class ManifestOutput(val tensor: String, val kind: String, val unit: String, val stepMs: Long?, val steps: Int?, val plausible: ClosedFloatingPointRange<Double>?)

/**
 * Where a model runs. On the phone (the default) nothing leaves it. At an endpoint the person names, the
 * input is sent to that address; the person's token is never part of a manifest, it stays in the app's
 * private storage.
 */
sealed interface Runner {
    data object OnPhone : Runner
    /** [protocol] is `hf-inference` or `openai`; [url] must be https; [model] is the name the endpoint expects. */
    data class Endpoint(val protocol: String, val url: String, val model: String?) : Runner
}

/**
 * A model's own statement of what it reads and returns (docs/model-contract.md, "A manifest for it"), so
 * the app feeds a model from the store with no code written for that model.
 */
data class ModelManifest(
    val id: String,
    val hub: String?,
    val commit: String?,
    val licence: String?,
    val inputs: List<ManifestInput>,
    val output: ManifestOutput,
    val runner: Runner = Runner.OnPhone,
) {
    companion object {
        /** Reads a manifest and checks it against the signal registry. A manifest that names what the store cannot give is refused here, not at run time. */
        fun parse(text: String): ModelManifest {
            val root = Json.parseToJsonElement(text).jsonObject
            val source = root["source"]?.jsonObject
            val inputs = root.array("inputs").map { input(it.jsonObject) }
            require(inputs.isNotEmpty()) { "A manifest names at least one input" }
            require(inputs.map { it.tensor }.distinct().size == inputs.size) { "Two inputs share a tensor name" }
            val out = root.obj("output")
            val kind = out.text("kind")
            require(kind in setOf("forecast", "number", "class")) { "Output kind $kind is not one the store can keep" }
            val plausible = root["checks"]?.jsonObject?.get("plausible")?.jsonArray?.map { it.jsonPrimitive.content.toDouble() }
            require(plausible == null || (plausible.size == 2 && plausible[0] < plausible[1])) { "The plausible range is two numbers, the lower first" }
            if (kind == "forecast") require(out["step_minutes"] != null && out["steps"] != null) { "A forecast states its step and its number of steps" }
            val runner = runner(root["runner"]?.jsonObject)
            return ModelManifest(
                id = root.text("id"), hub = source?.get("hub")?.jsonPrimitive?.content, commit = source?.get("commit")?.jsonPrimitive?.content,
                licence = source?.get("licence")?.jsonPrimitive?.content, inputs = inputs,
                output = ManifestOutput(out.text("tensor"), kind, out.text("unit"), out["step_minutes"]?.minutes(), out["steps"]?.jsonPrimitive?.content?.toInt(),
                    plausible?.let { it[0]..it[1] }),
                runner = runner,
            )
        }

        private val SECRETS = setOf("token", "api_key", "apikey", "key", "secret", "password", "authorization")

        private fun runner(json: JsonObject?): Runner {
            if (json == null) return Runner.OnPhone
            json.keys.firstOrNull { it.lowercase() in SECRETS }
                ?.let { throw IllegalArgumentException("A manifest never carries a credential (\"$it\"); the person's token stays in the app") }
            return when (val kind = json.text("kind")) {
                "onnx" -> Runner.OnPhone
                "endpoint" -> {
                    val protocol = json.text("protocol")
                    require(protocol in setOf("hf-inference", "openai")) { "No endpoint protocol named $protocol" }
                    val url = json.text("url")
                    require(url.startsWith("https://")) { "An endpoint is reached over https only" }
                    Runner.Endpoint(protocol, url, json["model"]?.jsonPrimitive?.content)
                }
                else -> throw IllegalArgumentException("No runner named $kind")
            }
        }

        private fun input(json: JsonObject): ManifestInput {
            val tensor = json.text("tensor")
            if (json["read"]?.jsonPrimitive?.content == "as stored") {
                // Named, checked for a channel, and left for the dense tracks: the registry has no raw signal yet.
                return ManifestInput(tensor, listOf(ManifestChannel(Channel(json.text("channel"), 1))), 0, 0, asStored = true)
            }
            val step = (json["step_minutes"] ?: throw IllegalArgumentException("Input $tensor states no step")).minutes()
            val steps = json.text("steps").toInt()
            require(step > 0 && steps > 0) { "Input $tensor needs a positive step and number of steps" }
            val channels = json.array("channels").map { element ->
                val entry = if (element is JsonPrimitive) null else element.jsonObject
                val signal = Signals[entry?.text("signal") ?: element.jsonPrimitive.content]
                val fill = entry?.get("fill")?.jsonPrimitive?.content?.let { name ->
                    Fill.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: throw IllegalArgumentException("No fill named $name")
                }
                require((fill ?: signal.fill) != Fill.AS_STORED) { "${signal.id} is read as stored and cannot be a grid channel of $tensor" }
                ManifestChannel(
                    Channel(signal.id, step, fill, entry?.get("window_minutes")?.minutes(),
                        entry?.get("carry_steps")?.jsonPrimitive?.content?.toInt()?.let { it * step }),
                    entry?.get("times")?.jsonPrimitive?.content?.toDouble() ?: 1.0,
                )
            }
            require(channels.isNotEmpty()) { "Input $tensor names no channel" }
            val rule = json["rule"]?.jsonObject
            val masked = rule?.let {
                require(it.text("name") == "masked_history") { "No rule named ${it.text("name")}" }
                require(channels.size == 4) { "The masked-history rule is for glucose, basal, bolus and carbs, in that order" }
                MaskedHistory(it.text("bridge_steps").toInt(), it.text("basal_carry_steps").toInt())
            }
            return ManifestInput(tensor, channels, step, steps, masked)
        }

        private fun JsonObject.text(key: String) = (this[key] ?: throw IllegalArgumentException("The manifest lacks \"$key\"")).jsonPrimitive.content
        private fun JsonObject.obj(key: String) = (this[key] ?: throw IllegalArgumentException("The manifest lacks \"$key\"")).jsonObject
        private fun JsonObject.array(key: String) = (this[key] ?: throw IllegalArgumentException("The manifest lacks \"$key\"")).jsonArray
        private fun JsonElement.minutes() = (jsonPrimitive.content.toDouble() * 60_000).toLong()
    }
}

/** A filled input: [shape] is batch, steps, channels; [data] is step by step, the oldest first, NaN where nothing is known. */
class ModelTensor(val shape: LongArray, val data: FloatArray)

/** Feeds a model from tracks as its manifest says. */
object ModelInputs {
    /**
     * The input [tensor] of [manifest] for a run at [origin], from what had arrived by [asOf]. The last step
     * ends at [origin]; nothing after it is read.
     */
    fun build(manifest: ModelManifest, tensor: String, tracks: TrackSource, origin: Long, asOf: Long = origin): ModelTensor {
        val input = manifest.inputs.firstOrNull { it.tensor == tensor } ?: throw IllegalArgumentException("${manifest.id} has no input $tensor")
        require(!input.asStored) { "$tensor is read as stored; dense signals are not in the store yet" }
        val columns = TrackGrid.align(tracks, input.channels.map { it.channel }, origin - input.steps * input.stepMs, origin, asOf)
            .mapIndexed { index, column -> DoubleArray(column.values.size) { column.values[it] * input.channels[index].times } }
        val filled = input.maskedHistory?.let { masked(columns, it) } ?: columns
        val width = filled.size
        return ModelTensor(longArrayOf(1, input.steps.toLong(), width.toLong()), FloatArray(input.steps * width) { filled[it % width][it / width].toFloat() })
    }

    /**
     * The masked-history rule of the published glucose forecasters, as `MaskedForecastHistory` applies it on
     * the live path: everything before the current stretch of glucose is missing; basal is carried a
     * bounded number of steps; bolus and carbs are missing until the stretch logs one above zero, then 0
     * where nothing is logged.
     */
    internal fun masked(columns: List<DoubleArray>, rule: MaskedHistory): List<DoubleArray> {
        val (glucose, basal, bolus, carbs) = columns
        val steps = glucose.size
        var start = glucose.indexOfFirst { it.isFinite() }.takeIf { it >= 0 } ?: steps
        var last = start
        for (i in start until steps) if (glucose[i].isFinite()) {
            if (i - last - 1 > rule.bridgeSteps) start = i
            last = i
        }
        val out = List(4) { DoubleArray(steps) { Double.NaN } }
        var rate = Double.NaN
        var rateAt = -rule.basalCarrySteps - 1
        val logged = BooleanArray(4)
        for (i in start until steps) {
            out[0][i] = glucose[i]
            if (basal[i].isFinite()) { rate = basal[i]; rateAt = i }
            if (i - rateAt <= rule.basalCarrySteps) out[1][i] = rate
            for ((c, events) in listOf(2 to bolus, 3 to carbs)) {
                if (events[i].isFinite() && events[i] > 0) logged[c] = true
                if (logged[c]) out[c][i] = if (events[i].isFinite()) events[i] else 0.0
            }
        }
        return out
    }
}
