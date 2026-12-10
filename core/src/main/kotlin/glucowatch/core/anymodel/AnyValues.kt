package glucowatch.core.anymodel

/** Keeps the labels for missing numbers so callers can display or omit them without relabelling a neighbour. */
object AnyValues {
    data class NamedValue(val name: String, val unit: String, val value: Float?)

    fun map(values: FloatArray, output: AnyManifest.ValuesOutput): List<NamedValue> {
        require(values.size == output.values.size) { "The model returned a different number of values than anymodel.json lists" }
        return output.values.mapIndexed { index, field ->
            NamedValue(field.name, field.unit, values[index].takeIf { it.isFinite() && it >= field.low && it <= field.high })
        }
    }
}
