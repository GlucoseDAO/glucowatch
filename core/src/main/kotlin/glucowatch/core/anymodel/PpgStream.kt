package glucowatch.core.anymodel

/**
 * Feeds a pulse model's windows to its graph and keeps the graph's state between calls (issue 49). Each accepted
 * window starts the per-window state at zero and keeps the rest (the pooled sum and count), then goes in as chunks;
 * the estimate is the output after the last chunk of the last accepted window. A refused window changes nothing.
 * The graph itself is [step], so the rule can be checked on the JVM and run by ONNX Runtime on the phone.
 */
class PpgStream(private val input: AnyManifest.PpgInput) {
    /** One call of the graph: the chunk, its mask and the state in; the output value and the next state out. */
    fun interface Step {
        fun run(samples: FloatArray, valid: BooleanArray, state: Map<String, FloatArray>): Pair<Float, Map<String, FloatArray>>
    }

    private val state: MutableMap<String, FloatArray> =
        input.state.inputs.associateWith { FloatArray(size(it)) }.toMutableMap()

    /** The estimate after the last accepted window, or null before the first. */
    var estimate: Float? = null
        private set
    var accepted = 0
        private set

    private fun size(name: String) = input.state.shapes.getValue(name).fold(1) { a, d -> a * d }

    /** Feeds one scaled window; returns the estimate after it. */
    fun window(scaled: FloatArray, step: Step): Float {
        require(scaled.size == input.windowSamples) { "A window is ${input.windowSamples} samples" }
        for (name in input.state.resetEachWindow) state[name] = FloatArray(size(name))
        val mask = BooleanArray(input.chunkSamples / input.patchSamples) { true }
        var value = Float.NaN
        for (start in 0 until scaled.size step input.chunkSamples) {
            val (out, next) = step.run(scaled.copyOfRange(start, start + input.chunkSamples), mask, state.toMap())
            input.state.inputs.forEachIndexed { i, name ->
                val produced = next[input.state.outputs[i]] ?: throw IllegalStateException("The graph gave no ${input.state.outputs[i]}")
                require(produced.size == size(name)) { "${input.state.outputs[i]} has ${produced.size} values, not ${size(name)}" }
                state[name] = produced
            }
            value = out
        }
        estimate = value
        accepted++
        return value
    }
}
