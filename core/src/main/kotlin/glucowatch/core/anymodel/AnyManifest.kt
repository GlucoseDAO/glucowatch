package glucowatch.core.anymodel

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Describes how to feed a photo and read the answer without model-specific app code. */
data class AnyManifest(
    val file: String,
    val task: String,
    val licence: String,
    val input: ImageInput,
    val output: ValuesOutput,
    val maxBytes: Long,
) {
    /** The app supplies RGB float32 in NCHW order. Mean and standard deviation belong in the graph. */
    data class ImageInput(val tensor: String, val resizeShort: Int, val crop: Int, val unitRange: Boolean)

    /** The field order is the vector order, so a dropped number cannot shift its neighbours. */
    data class ValuesOutput(val tensor: String, val values: List<Value>)
    data class Value(val name: String, val unit: String, val low: Float, val high: Float)

    companion object {
        const val MAX_BYTES = 200L * 1024 * 1024
        private const val MAX_CROP = 2048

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

            val input = root.obj("input")
            require(input.text("kind") == "image") { "The input kind must be image" }
            val resize = input.pixels("resize_short")
            val crop = input.pixels("crop")
            require(crop <= resize) { "crop must fit inside resize_short" }
            require(crop <= MAX_CROP) { "crop must be at most $MAX_CROP pixels" }
            require(input.text("interpolation") == "bilinear") { "Only bilinear interpolation is supported" }
            val range = input.text("range")
            require(range == "0..1" || range == "0..255") { "The image range must be 0..1 or 0..255" }

            val output = root.obj("output")
            require(output.text("kind") == "values") { "The output kind must be values" }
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
            return AnyManifest(file, task, licence, ImageInput(input.text("tensor"), resize, crop, range == "0..1"),
                ValuesOutput(output.text("tensor"), fields), maxBytes)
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
