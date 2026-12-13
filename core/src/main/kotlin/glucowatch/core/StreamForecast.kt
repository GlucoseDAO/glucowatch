package glucowatch.core

import kotlinx.serialization.json.*
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Only explicit announcements known when the forecast is made can enter future channels. A replay makes its
 * forecast at the origin (the default), so nothing learned later leaks in; a live forecast is made at the clock's
 * time, up to fifteen minutes after its latest reading, and may know of a meal entered since that reading.
 * [knownAt] is when the announcement became available, never moved back to fit an origin.
 * Logged deliveries remain history; in particular a delivered bolus is never a planned extra dose. */
data class ForecastAnnouncement(val timeMillis: Long, val knownAt: Long, val carbs: Float? = null, val bolus: Float? = null) {
    init { require(listOfNotNull(carbs, bolus).all { it.isFinite() && it >= 0 }) }
    companion object {
        fun tensor(origin: Long, steps: Int, allowed: Set<String>, plan: List<ForecastAnnouncement>, madeAt: Long = origin): ForecastTensor {
            val data = FloatArray(steps * 4) { Float.NaN }
            val known = plan.filter { it.knownAt <= madeAt && it.timeMillis > origin }
            // An explicit meal schedule declares zero at other steps. No schedule means unknown.
            if ("carbs" in allowed && known.any { it.carbs != null }) for (i in 0 until steps) data[i * 4 + 3] = 0f
            for (event in known) {
                val slot = ceil((event.timeMillis - origin).toDouble() / ForecastFeatures.STEP).toInt() - 1
                if (slot !in 0 until steps) continue
                fun add(channel: Int, amount: Float?) {
                    if (amount != null) data[slot * 4 + channel] = (data[slot * 4 + channel].takeIf(Float::isFinite) ?: 0f) + amount
                }
                if ("carbs" in allowed) add(3, event.carbs)
                if ("bolus" in allowed) add(2, event.bolus)
            }
            return ForecastTensor(longArrayOf(1, steps.toLong(), 4), data)
        }
    }
}

/** The published masked-history adapter, shared by Timestral and streamed KronLSTM. */
object MaskedForecastHistory {
    fun prepare(history: List<GlucoseReading>, treatments: List<Treatment>, therapy: ForecastTherapy,
        fixedSteps: Int?, bridgeSteps: Int, basalCarrySteps: Int): ForecastTensor {
        require(bridgeSteps in 0..2880 && basalCarrySteps in 0..288)
        val origin = history.last().timeMillis
        val steps = fixedSteps ?: ((origin - history.first().timeMillis) / ForecastFeatures.STEP + 1).toInt()
        require(steps in 1..100_000)
        val first = origin - (steps - 1) * ForecastFeatures.STEP
        val glucose = FloatArray(steps) { Float.NaN }
        history.filter { it.timeMillis <= origin && it.mgdl > 0 }.forEach {
            val slot = ((it.timeMillis - first).toDouble() / ForecastFeatures.STEP).roundToInt()
            if (slot in glucose.indices) glucose[slot] = it.mgdl.toFloat()
        }
        var start = glucose.indexOfFirst(Float::isFinite).takeIf { it >= 0 } ?: steps
        var last = start
        for (i in start until steps) if (glucose[i].isFinite()) {
            if (i - last - 1 > bridgeSteps) start = i
            last = i
        }
        val channels = listOf(glucose) + ForecastFeatures.therapy(first, steps, origin, treatments, therapy)
        var basal = Float.NaN; var basalAt = -basalCarrySteps - 1
        val logged = BooleanArray(4)
        val data = FloatArray(steps * 4) { Float.NaN }
        for (i in start until steps) {
            data[i * 4] = glucose[i]
            if (channels[1][i].isFinite()) { basal = channels[1][i]; basalAt = i }
            if (i - basalAt <= basalCarrySteps) data[i * 4 + 1] = basal
            for (c in 2..3) {
                if (channels[c][i].isFinite() && channels[c][i] > 0f) logged[c] = true
                if (logged[c]) data[i * 4 + c] = channels[c][i].takeIf(Float::isFinite) ?: 0f
            }
        }
        // Stream memory starts at this stretch. Fixed-window graphs retain missing left padding.
        val offset = if (fixedSteps == null) minOf(start, steps - 1) else 0
        return ForecastTensor(longArrayOf(1, (steps - offset).toLong(), 4), data.copyOfRange(offset * 4, data.size))
    }
}

data class StreamContract(val chunkSteps: Int, val tailSteps: Int, val memory: Map<String, List<Long>>) {
    companion object {
        fun parse(root: JsonObject): GlucoseDaoContract {
            fun int(name: String) = root.getValue(name).jsonPrimitive.int
            require(int("version") == 3 && int("step_minutes") == 5 && root["serving"]?.jsonPrimitive?.content == "stream") {
                "Use a version 3 five-minute streamed KronLSTM bundle"
            }
            require(root["static_features"]?.jsonPrimitive?.int == 0) { "Static model metadata is unsupported" }
            val channels = root.getValue("channels").jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content }
            require(channels == listOf("glucose", "basal", "bolus", "carbs")) { "Unsupported model channel order" }
            val chunk = int("chunk_steps"); val tail = int("tail_steps"); val horizon = int("horizon_steps")
            require(chunk in 1..288 && tail in 1..288 && horizon in 1..120) { "Unsupported stream window" }
            val memory = root.getValue("memory").jsonArray.associate { entry ->
                val item = entry.jsonObject
                val name = item.getValue("name").jsonPrimitive.content
                require(name.matches(Regex("(recurrent|conv)_state_[0-9]+"))) { "Unsupported memory tensor" }
                val shape = item.getValue("shape_after_batch").jsonArray.map { it.jsonPrimitive.long }
                require(shape.size in 1..4 && shape.all { it in 1..4096 } && shape.fold(1L, Long::times) <= 1_000_000)
                name to shape
            }
            require(memory.size in 1..32)
            val graphs = root.getValue("graphs").jsonObject
            fun checkGraph(name: String, inputs: List<String>, outputs: List<String>) {
                val graph = graphs.getValue(name).jsonObject
                require(graph.getValue("inputs").jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content } == inputs) { "Unsupported $name inputs" }
                require(graph.getValue("outputs").jsonArray.map { it.jsonPrimitive.content } == outputs) { "Unsupported $name outputs" }
            }
            checkGraph("history", listOf("history", "valid") + memory.keys, memory.keys.map { "${it}_next" })
            checkGraph("decode", listOf("glucose_tail", "future") + memory.keys, listOf("glucose_mgdl"))
            val announced = root.getValue("announced_channels").jsonArray.map { it.jsonPrimitive.content }.toSet()
            val planned = root.getValue("plan_channels").jsonArray.map { it.jsonPrimitive.content }.toSet()
            require(announced.all { it == "carbs" } && planned.all { it == "bolus" }) { "Unsupported stream future channels" }
            val rule = root.getValue("history_rule").jsonObject
            require(rule["history_gaps"]?.jsonPrimitive?.content == "masked" &&
                rule["history_unlogged_events"]?.jsonPrimitive?.content == "missing") { "Unsupported stream history rule" }
            return GlucoseDaoContract("kronlstm", tail, horizon, channels, listOf("glucose_tail", "future") + memory.keys,
                "glucose_mgdl", null, emptyMap(), StreamContract(chunk, tail, memory), announced + planned,
                rule.getValue("history_bridge_steps").jsonPrimitive.int, rule.getValue("history_basal_carry_steps").jsonPrimitive.int)
        }
    }
}

/** Retains memory only while the prepared history is an unchanged prefix of the same stretch.
 * Corrections, source changes and long gaps replay from zero, including corrected pump inputs. */
internal class StreamForecast(private val contract: StreamContract, private val historyEngine: ForecastEngine,
    private val decodeEngine: ForecastEngine) : AutoCloseable {
    private var previous = FloatArray(0)
    private var firstAt: Long? = null
    private var memory = emptyMap<String, ForecastTensor>()
    fun run(history: ForecastTensor, future: ForecastTensor, origin: Long): FloatArray {
        val steps = history.values.size / 4
        val first = origin - (steps - 1) * ForecastFeatures.STEP
        val extends = firstAt == first && previous.size <= history.values.size &&
            previous.indices.all { previous[it].toBits() == history.values[it].toBits() }
        var consumed = if (extends) previous.size / 4 else 0
        var next = if (extends) memory else contract.memory.mapValues { (_, shape) ->
            ForecastTensor((listOf(1L) + shape).toLongArray(), FloatArray(shape.fold(1L, Long::times).toInt()))
        }
        while (consumed < steps) {
            val count = minOf(contract.chunkSteps, steps - consumed)
            val values = FloatArray(contract.chunkSteps * 4) { Float.NaN }
            history.values.copyInto(values, 0, consumed * 4, (consumed + count) * 4)
            val inputs = next + mapOf(
                "history" to ForecastTensor(longArrayOf(1, contract.chunkSteps.toLong(), 4), values),
                "valid" to ForecastTensor(longArrayOf(1, contract.chunkSteps.toLong()), FloatArray(contract.chunkSteps) { if (it < count) 1f else 0f }, boolean = true))
            val outputs = historyEngine.runOutputs(inputs, contract.memory.keys.map { "${it}_next" })
            next = next.mapValues { (name, tensor) ->
                val state = outputs.getValue("${name}_next")
                require(state.size == tensor.values.size && state.all(Float::isFinite)) { "Invalid recurrent memory" }
                tensor.copy(values = state)
            }
            consumed += count
        }
        val tail = FloatArray(contract.tailSteps) { Float.NaN }
        val count = minOf(steps, tail.size)
        for (i in 0 until count) tail[tail.size - count + i] = history.values[(steps - count + i) * 4]
        val result = decodeEngine.run(next + mapOf("glucose_tail" to ForecastTensor(longArrayOf(1, tail.size.toLong()), tail),
            "future" to future), "glucose_mgdl")
        previous = history.values.copyOf(); firstAt = first; memory = next
        return result
    }
    override fun close() = historyEngine.close()
}
