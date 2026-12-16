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
    /**
     * A second output some recording models give: one number for the whole recording saying whether it can be trusted.
     * Below [Quality.min] the app asks for another recording and shows no result.
     */
    val quality: Quality? = null,
    /**
     * The makers' own words on how far the model's answer can be off, quoted from its card; shown under every result,
     * word for word. Null when the manifest gives none: the app then invents no error band of its own.
     */
    val caveat: String? = null,
) {
    /**
     * The model's own score of a recording. From [min] up the result counts. From [showFrom] up to [min], when the
     * manifest gives one, the result may be shown as uncertain and is never kept; below, nothing is shown.
     */
    data class Quality(val tensor: String, val min: Float, val showFrom: Float? = null) {
        enum class Grade { TRUSTED, UNCERTAIN, UNCLEAR }

        /** A missing or non-finite [score] is unclear. */
        fun grade(score: Float?): Grade = when {
            score == null || !score.isFinite() -> Grade.UNCLEAR
            score >= min -> Grade.TRUSTED
            showFrom != null && score >= showFrom -> Grade.UNCERTAIN
            else -> Grade.UNCLEAR
        }
    }

    /** The recording a sensor or camera model is fed: the sensors themselves, or the camera as a three-channel sensor. */
    val recorded: SensorsInput? get() = when (val i = input) {
        is SensorsInput -> i
        is CameraInput -> i.asSensors()
        else -> null
    }

    sealed interface Input { val tensor: String }
    sealed interface Output { val tensor: String }

    /**
     * The app supplies RGB float32 in NCHW order. Mean and standard deviation belong in the graph. [camera] is the side
     * a photo is taken with first, "rear" (the default) or "front"; the person can switch.
     */
    data class ImageInput(override val tensor: String, val resizeShort: Int, val crop: Int, val unitRange: Boolean,
                          val camera: String = "rear") : Input

    /**
     * A recording of the phone's three-axis sensors, resampled onto one clock of [rateHz]: float32 `[1, C, T]`, the
     * channels in [channels] order (`accelerometer.x` and so on), any length from [minSeconds] to [maxSeconds].
     */
    data class SensorsInput(override val tensor: String, val channels: List<String>, val rateHz: Int,
                            val minSeconds: Int, val maxSeconds: Int) : Input {
        /** The sensors to record, each once, in the order they first appear. */
        val sensors get() = channels.map { it.substringBefore('.') }.distinct()
    }

    /**
     * The camera filming a fingertip over the lens, the torch on: per frame the mean of each colour over the whole picture
     * ([channels] from `red_mean`, `green_mean`, `blue_mean`), put on one clock of [rateHz] by the frames' own times, as
     * the sensors are. float32 `[1, C, T]`.
     */
    data class CameraInput(override val tensor: String, val camera: String, val torch: Boolean, val channels: List<String>,
                           val rateHz: Int, val minSeconds: Int, val maxSeconds: Int) : Input {
        /** The same recording as a sensor named "camera" whose x, y and z are red, green and blue. */
        fun asSensors() = SensorsInput(tensor, channels.map { "camera." + COLOURS.getValue(it) }, rateHz, minSeconds, maxSeconds)
    }

    /**
     * A raw optical pulse recording (PPG) fed to a streaming graph (issue 49): the recording goes through [PpgPrep] at
     * [rateHz], is cut into windows of [windowSeconds], and each window the gate accepts is fed as chunks of
     * [chunkSamples] samples (float32 `[1, chunk]` in [tensor]) with a mask of one boolean per [patchSamples] samples
     * ([validTensor]). The graph's [state] tensors go back in at the next chunk; those in [PpgState.resetEachWindow]
     * start at zero with every window. [invert] turns the sensor's sign first.
     */
    data class PpgInput(override val tensor: String, val validTensor: String, val rateHz: Int, val chunkSamples: Int,
                        val patchSamples: Int, val windowSeconds: Int, val minSeconds: Int, val maxSeconds: Int,
                        val invert: Boolean, val state: PpgState, val minPeriodicity: Float, val maxAbsScaled: Float) : Input {
        val windowSamples get() = windowSeconds * rateHz
    }

    /** Each of [inputs] is fed the graph output of the same position in [outputs], of [shapes] after a batch of 1. */
    data class PpgState(val inputs: List<String>, val outputs: List<String>, val shapes: Map<String, List<Int>>,
                        val resetEachWindow: Set<String>)

    /** The field order is the vector order, so a dropped number cannot shift its neighbours. */
    data class ValuesOutput(override val tensor: String, val values: List<Value>) : Output
    data class Value(val name: String, val unit: String, val low: Float, val high: Float)

    /** A score per sample, `[1, T]` or `[T]`: an [event] is a peak above [threshold], at least [minGapSamples] from the next. */
    data class EventsOutput(override val tensor: String, val threshold: Float, val minGapSamples: Int, val event: String) : Output

    /**
     * Whether [newer] differs from this card only in which camera a photo is taken with first: a change the phone
     * may take into a model already downloaded, since it leaves the graph and how it is fed alone (issue 50).
     */
    fun onlyCameraChanged(newer: AnyManifest): Boolean {
        val mine = input as? ImageInput ?: return false
        val theirs = newer.input as? ImageInput ?: return false
        return mine.camera != theirs.camera && newer.copy(input = theirs.copy(camera = mine.camera)) == this
    }

    companion object {
        const val MAX_BYTES = 200L * 1024 * 1024
        private const val MAX_CROP = 2048
        private const val MAX_RATE_HZ = 400
        private const val MAX_SECONDS = 600
        /** Android's three-axis sensors a recording may use, by the names the manifest gives them. */
        val SENSORS = setOf("accelerometer", "gyroscope", "linear_acceleration", "gravity", "magnetic_field")
        private val AXES = setOf("x", "y", "z")
        /** The colour channels of a camera recording, and the axis each is kept on. */
        val COLOURS = mapOf("red_mean" to "x", "green_mean" to "y", "blue_mean" to "z")
        private const val MAX_CAMERA_HZ = 60
        /** The rate the pulse models read; the Galaxy Watch's green PPG is already at it, so no resampling is needed. */
        const val PPG_RATE_HZ = 25
        private const val MAX_STATE = 4L * 1024 * 1024
        private const val MAX_CAVEAT = 800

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
                        val camera = if (input["camera"] == null) "rear" else input.text("camera")
                        require(camera == "rear" || camera == "front") { "camera must be rear or front" }
                        ImageInput(input.text("tensor"), resize, crop, range == "0..1", camera)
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
                    "camera" -> {
                        val camera = input.text("camera")
                        require(camera == "rear" || camera == "front") { "camera must be rear or front" }
                        val torch = (input["torch"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()
                            ?: throw IllegalArgumentException("Give torch as true or false")
                        val channels = (input["channels"] as? JsonArray)?.map {
                            (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: throw IllegalArgumentException("List the camera channels as text")
                        }
                        require(!channels.isNullOrEmpty() && channels.all { it in COLOURS } && channels.distinct().size == channels.size) {
                            "List the camera channels once each, from ${COLOURS.keys.joinToString()}"
                        }
                        val rate = input.number("rate_hz").toIntOrNull()
                        require(rate != null && rate in 1..MAX_CAMERA_HZ) { "A camera's rate_hz is a whole number from 1 to $MAX_CAMERA_HZ" }
                        val shortest = input.number("min_seconds").toIntOrNull()
                        val longest = input.number("max_seconds").toIntOrNull()
                        require(shortest != null && longest != null && shortest in 1..longest && longest <= MAX_SECONDS) {
                            "min_seconds and max_seconds must be whole seconds, shortest first, at most $MAX_SECONDS"
                        }
                        CameraInput(input.text("tensor"), camera, torch, channels, rate, shortest, longest)
                    }
                    "ppg" -> ppgInput(root, input)
                    else -> throw IllegalArgumentException("The input kind must be image, sensors, camera or ppg")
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
            require((input is ImageInput || input is PpgInput) == (output is ValuesOutput)) {
                "A photo or pulse model answers with values, a sensor model with events (and so does a camera model)"
            }
            val quality = (root["quality"] as? JsonObject)?.let { q ->
                require(output is EventsOutput) { "Only a sensor or camera model can give a quality score" }
                val min = q.number("min").toFloatOrNull()
                require(min != null && min.isFinite()) { "Give quality.min as a finite number" }
                val tensor = q.text("tensor")
                require(tensor != output.tensor && tensor != input.tensor) { "The quality tensor needs its own name" }
                val showFrom = if ("show_from" in q) q.number("show_from").toFloatOrNull().also {
                    require(it != null && it.isFinite() && it <= min) { "Give quality.show_from as a finite number no greater than quality.min" }
                } else null
                Quality(tensor, min, showFrom)
            }
            val caveat = root["caveat"]?.let { c ->
                val text = (c as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
                require(!text.isNullOrEmpty() && text.length <= MAX_CAVEAT && text.none { it.isISOControl() && it != '\n' }) {
                    "Give caveat as plain text of at most $MAX_CAVEAT characters"
                }
                text
            }
            return AnyManifest(file, task, licence, input, output, maxBytes, quality, caveat)
        }

        private fun ppgInput(root: JsonObject, input: JsonObject): PpgInput {
            fun whole(key: String) = input.number(key).toIntOrNull()?.takeIf { it > 0 }
                ?: throw IllegalArgumentException("Give $key as a positive whole number")
            val rate = whole("rate_hz")
            require(rate == PPG_RATE_HZ) { "A pulse model reads $PPG_RATE_HZ Hz for now" }
            val chunk = whole("chunk_samples")
            val patch = whole("patch_samples")
            require(chunk % patch == 0) { "chunk_samples must be a whole number of patch_samples" }
            val window = whole("window_seconds")
            require((window * rate) % chunk == 0) { "A window must be a whole number of chunks" }
            val shortest = whole("min_seconds")
            val longest = whole("max_seconds")
            require(window <= shortest && shortest <= longest && longest <= MAX_SECONDS) {
                "min_seconds and max_seconds must hold at least one window, shortest first, at most $MAX_SECONDS"
            }
            val invert = (input["invert"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull() ?: false
            val state = root.obj("state")
            fun names(key: String) = (state[key] as? JsonArray)?.map {
                (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: throw IllegalArgumentException("List state.$key as text")
            } ?: throw IllegalArgumentException("List the state's $key")
            val ins = names("inputs")
            val outs = names("outputs")
            require(ins.size == outs.size && ins.isNotEmpty() && ins.distinct().size == ins.size && outs.distinct().size == outs.size) {
                "state.inputs and state.outputs must pair one to one"
            }
            val shapes = (state["shapes"] as? JsonObject ?: throw IllegalArgumentException("Give state.shapes")).let { obj ->
                ins.associateWith { name ->
                    val dims = (obj[name] as? JsonArray)?.map { (it as? JsonPrimitive)?.content?.toIntOrNull() ?: -1 }
                    require(!dims.isNullOrEmpty() && dims.all { it > 0 } && dims.fold(1L) { a, d -> a * d } <= MAX_STATE) {
                        "Give state.shapes.$name as positive sizes"
                    }
                    dims
                }
            }
            val reset = names("reset_each_window").toSet()
            require(reset.all { it in ins }) { "state.reset_each_window names only state inputs" }
            val tensor = input.text("tensor")
            val valid = input.text("valid_tensor")
            require(tensor != valid && tensor !in ins && valid !in ins) { "The samples, mask and state tensors need their own names" }
            val gate = root.obj("window_quality")
            require(gate.text("metric") == "periodicity") { "The window gate's metric must be periodicity" }
            val min = gate.number("min").toFloatOrNull()
            val maxAbs = gate.number("max_abs_scaled").toFloatOrNull()
            require(min != null && min.isFinite() && maxAbs != null && maxAbs > 0) { "Give window_quality.min and max_abs_scaled as numbers" }
            return PpgInput(tensor, valid, rate, chunk, patch, window, shortest, longest, invert,
                PpgState(ins, outs, shapes, reset), min, maxAbs)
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
