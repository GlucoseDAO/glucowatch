package glucowatch.core.anymodel

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Describes how to feed a photo or a recording of the phone's sensors, and read the answer, without model-specific app code. */
data class AnyManifest(
    val file: String,
    val task: String,
    val licence: String,
    val input: Input,
    val output: Output,
    val maxBytes: Long,
) {
    sealed interface Input { val tensor: String }
    sealed interface Output { val tensor: String }

    /** The app supplies RGB float32 in NCHW order. Mean and standard deviation belong in the graph. */
    data class ImageInput(override val tensor: String, val resizeShort: Int, val crop: Int, val unitRange: Boolean) : Input

    /**
     * A recording of the phone's three-axis sensors, resampled onto one clock of [rateHz]: float32 `[1, C, T]`, the
     * channels in [channels] order (`accelerometer.x` and so on), any length from [minSeconds] to [maxSeconds].
     */
    data class SensorsInput(override val tensor: String, val channels: List<String>, val rateHz: Int,
                            val minSeconds: Int, val maxSeconds: Int) : Input {
        /** The sensors to record, each once, in the order they first appear. */
        val sensors get() = channels.map { it.substringBefore('.') }.distinct()
    }

    /** The field order is the vector order, so a dropped number cannot shift its neighbours. */
    data class ValuesOutput(override val tensor: String, val values: List<Value>) : Output
    data class Value(val name: String, val unit: String, val low: Float, val high: Float)

    /** A score per sample, `[1, T]` or `[T]`: an [event] is a peak above [threshold], at least [minGapSamples] from the next. */
    data class EventsOutput(override val tensor: String, val threshold: Float, val minGapSamples: Int, val event: String) : Output

    companion object {
        const val MAX_BYTES = 200L * 1024 * 1024
        private const val MAX_CROP = 2048
        private const val MAX_RATE_HZ = 400
        private const val MAX_SECONDS = 600
        /** Android's three-axis sensors a recording may use, by the names the manifest gives them. */
        val SENSORS = setOf("accelerometer", "gyroscope", "linear_acceleration", "gravity", "magnetic_field")
        private val AXES = setOf("x", "y", "z")

        fun parse(text: String): AnyManifest {
            val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
                ?: throw IllegalArgumentException("anymodel.json must be a JSON object")
            val file = root.text("file")
            require(file.endsWith(".onnx", ignoreCase = true) && file.substringBeforeLast('.').isNotBlank() &&
                ".." !in file && file.none { it == '/' || it == '\\' || it.isISOControl() }) {
                "Use an .onnx filename at the top of the repository"
            }
            val task = root.text("task")
            val licence = root.text("licence")
            val maxBytes = if ("max_bytes" in root) root.number("max_bytes").toLongOrNull() else MAX_BYTES
            require(maxBytes != null && maxBytes in 1..MAX_BYTES) { "max_bytes must be a whole number up to 200 MiB" }

            val input = root.obj("input").let { input ->
                when (input.text("kind")) {
                    "image" -> {
                        val resize = input.pixels("resize_short")
                        val crop = input.pixels("crop")
                        require(crop <= resize) { "crop must fit inside resize_short" }
                        require(crop <= MAX_CROP) { "crop must be at most $MAX_CROP pixels" }
                        require(input.text("interpolation") == "bilinear") { "Only bilinear interpolation is supported" }
                        val range = input.text("range")
                        require(range == "0..1" || range == "0..255") { "The image range must be 0..1 or 0..255" }
                        ImageInput(input.text("tensor"), resize, crop, range == "0..1")
                    }
                    "sensors" -> {
                        val channels = (input["channels"] as? JsonArray)?.map {
                            (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content
                                ?: throw IllegalArgumentException("List the sensor channels as text")
                        }
                        require(!channels.isNullOrEmpty()) { "List the sensor channels in input.channels" }
                        channels.forEach { channel ->
                            require(channel.substringBefore('.') in SENSORS && channel.substringAfter('.', "") in AXES) {
                                "Unknown sensor channel $channel: use ${SENSORS.joinToString()} with .x, .y or .z"
                            }
                        }
                        require(channels.distinct().size == channels.size) { "List each sensor channel once" }
                        val rate = input.number("rate_hz").toIntOrNull()
                        require(rate != null && rate in 1..MAX_RATE_HZ) { "rate_hz must be a whole number from 1 to $MAX_RATE_HZ" }
                        val shortest = input.number("min_seconds").toIntOrNull()
                        val longest = input.number("max_seconds").toIntOrNull()
                        require(shortest != null && longest != null && shortest in 1..longest && longest <= MAX_SECONDS) {
                            "min_seconds and max_seconds must be whole seconds, shortest first, at most $MAX_SECONDS"
                        }
                        SensorsInput(input.text("tensor"), channels, rate, shortest, longest)
                    }
                    else -> throw IllegalArgumentException("The input kind must be image or sensors")
                }
            }

            val output = root.obj("output").let { output ->
                when (output.text("kind")) {
                    "values" -> {
                        val entries = output["values"] as? JsonArray
                        require(!entries.isNullOrEmpty()) { "List the output numbers in output.values" }
                        val fields = entries.map { entry ->
                            val value = entry as? JsonObject ?: throw IllegalArgumentException("Each output number needs a name, unit, low and high")
                            val name = value.text("name")
                            val low = value.number("low").toFloatOrNull()
                            val high = value.number("high").toFloatOrNull()
                            require(low != null && high != null && low.isFinite() && high.isFinite() && low <= high) {
                                "Give $name finite low and high bounds, lowest first"
                            }
                            Value(name, value.text("unit", allowEmpty = true), low, high)
                        }
                        require(fields.distinctBy { it.name }.size == fields.size) { "Give each output number a different name" }
                        ValuesOutput(output.text("tensor"), fields)
                    }
                    "events" -> {
                        val threshold = output.number("threshold").toFloatOrNull()
                        require(threshold != null && threshold.isFinite()) { "Give threshold as a finite number" }
                        val gap = output.number("min_gap_samples").toIntOrNull()
                        require(gap != null && gap >= 1) { "min_gap_samples must be a whole number of at least 1" }
                        EventsOutput(output.text("tensor"), threshold, gap, output.text("event"))
                    }
                    else -> throw IllegalArgumentException("The output kind must be values or events")
                }
            }
            require((input is SensorsInput) == (output is EventsOutput)) {
                "A photo model answers with values, a sensor model with events"
            }
            return AnyManifest(file, task, licence, input, output, maxBytes)
        }

        private fun JsonObject.obj(key: String) = this[key] as? JsonObject
            ?: throw IllegalArgumentException("anymodel.json needs an $key object")

        private fun JsonObject.text(key: String, allowEmpty: Boolean = false): String =
            (this[key] as? JsonPrimitive)?.takeIf { it.isString && (allowEmpty || it.content.isNotBlank()) }?.content
                ?: throw IllegalArgumentException("Give $key as text in anymodel.json")

        private fun JsonObject.number(key: String): String =
            (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.content
                ?: throw IllegalArgumentException("Give $key as a number in anymodel.json")

        private fun JsonObject.pixels(key: String): Int = number(key).toIntOrNull()?.takeIf { it > 0 }
            ?: throw IllegalArgumentException("Give $key as a positive whole number of pixels")
    }
}
