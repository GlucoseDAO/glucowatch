package glucowatch.core.anymodel

/** Keeps the labels for missing numbers so callers can display or omit them without relabelling a neighbour. */
object AnyValues {
    data class NamedValue(val name: String, val unit: String, val value: Float?) {
        /**
         * The number for a person to read: a unitless share between 0 and 1 (unit "1" or none) as a percentage,
         * anything else with as many decimals as its size needs, and its unit; null when the model gave none.
         */
        val shown: String? get() = value?.let { v ->
            val x = v.toDouble()
            if ((unit == "1" || unit.isEmpty()) && x in 0.0..1.0) "%.2f %%".format(java.util.Locale.ROOT, x * 100)
            else {
                val digits = when { kotlin.math.abs(x) >= 100 -> 0; kotlin.math.abs(x) >= 1 -> 2; else -> 3 }
                ("%.${digits}f".format(java.util.Locale.ROOT, x) + if (unit.isEmpty() || unit == "1") "" else " $unit").trimEnd()
            }
        }
    }

    fun map(values: FloatArray, output: AnyManifest.ValuesOutput): List<NamedValue> {
        require(values.size == output.values.size) { "The model returned a different number of values than anymodel.json lists" }
        return output.values.mapIndexed { index, field ->
            NamedValue(field.name, field.unit, values[index].takeIf { it.isFinite() && it >= field.low && it <= field.high })
        }
    }
}
