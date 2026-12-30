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

/**
 * Runs the streamed model over a history, going on from where an earlier run was instead of reading the whole history again.
 *
 * The model reads the history in blocks of [StreamContract.chunkSteps] and carries a memory from block to block. The memory after some of
 * the blocks is kept with the values it was made from; a new run starts after the last kept block whose values are still the same. A
 * corrected or late value is therefore read again from its block on, and one new reading costs one block.
 *
 * Until 0.1.51 any memory was used only when the history began at the same millisecond as before. A sensor's times move by about a second and the phone
 * keeps two weeks, so the beginning moved with nearly every reading and two weeks were read again: 37 s instead of 1 s on Livia's phone
 * (2026-12-30). What the beginning's move changes, and what not:
 * - a time moved by seconds leaves each value in its five-minute slot. Only the average of a slot in which the basal rate changed moves, by at
 *   most that part of the change; on the same times, or by more, a rate that differs is another rate;
 * - a reading that left the window because time went on stays in the memory, which knows a little more than a new one would, never something else.
 *
 * Everything is read again when the beginning moved for any other reason (a new stretch after a gap, readings taken away), when another
 * [run] owner asks, and when what is unknown at the beginning does not turn into what was known there before (astra's review, 2026-12-30).
 */
internal class StreamForecast(private val contract: StreamContract, private val historyEngine: ForecastEngine,
    private val decodeEngine: ForecastEngine) : AutoCloseable {
    /** The memory after [steps] slots of [seen]. */
    private class Kept(val steps: Int, val memory: Map<String, ForecastTensor>)
    /** The slots the kept memories were made from, in whole blocks, the first at [firstAt]. */
    private var seen = FloatArray(0)
    /** For each block of [seen], how far its times lay from [firstAt]'s five-minute grid when it was read, in milliseconds. */
    private var offsets = LongArray(0)
    private var firstAt = 0L
    private var kept = emptyList<Kept>()
    private var lastFirst = 0L
    private var lastOrigin = 0L
    private var lastOwner = ""

    /** [owner]: whose history it is. Another's never goes on from this memory, however alike the values are. */
    fun run(history: ForecastTensor, future: ForecastTensor, origin: Long, owner: String = ""): FloatArray {
        val steps = history.values.size / CHANNELS
        val chunk = contract.chunkSteps
        val first = origin - (steps - 1) * ForecastFeatures.STEP
        // How many of the seen slots lie before this history: those have left the two weeks.
        val left = ((first - firstAt).toDouble() / ForecastFeatures.STEP).roundToInt()
        val offset = first - firstAt - left * ForecastFeatures.STEP
        val same = if (kept.isEmpty() || owner != lastOwner || kotlin.math.abs(offset) > SAME_SLOT_MS || !slid(left, origin)) 0
            else same(history.values, left, offset)
        val from = kept.lastOrNull { it.steps in (left + 1)..same }
        val skipped = if (from == null) 0 else left
        val memories = if (from == null) mutableListOf() else kept.filterTo(mutableListOf()) { it.steps <= from.steps }
        var next = from?.memory ?: contract.memory.mapValues { (_, shape) ->
            ForecastTensor((listOf(1L) + shape).toLongArray(), FloatArray(shape.fold(1L, Long::times).toInt()))
        }
        // Counted from the first seen slot, so that the blocks keep their borders when the window moves.
        var consumed = from?.steps ?: 0
        val end = skipped + steps
        val blocks = FloatArray(end / chunk * chunk * CHANNELS)
        val times = LongArray(end / chunk) { if (from != null && it < from.steps / chunk) offsets[it] else if (from != null) offset else 0L }
        if (from != null) seen.copyInto(blocks, 0, 0, from.steps * CHANNELS)
        while (consumed < end) {
            val count = minOf(chunk, end - consumed)
            val values = FloatArray(chunk * CHANNELS) { Float.NaN }
            history.values.copyInto(values, 0, (consumed - skipped) * CHANNELS, (consumed - skipped + count) * CHANNELS)
            val inputs = next + mapOf(
                "history" to ForecastTensor(longArrayOf(1, chunk.toLong(), CHANNELS.toLong()), values),
                "valid" to ForecastTensor(longArrayOf(1, chunk.toLong()), FloatArray(chunk) { if (it < count) 1f else 0f }, boolean = true))
            val outputs = historyEngine.runOutputs(inputs, contract.memory.keys.map { "${it}_next" })
            next = next.mapValues { (name, tensor) ->
                val state = outputs.getValue("${name}_next")
                require(state.size == tensor.values.size && state.all(Float::isFinite)) { "Invalid recurrent memory" }
                tensor.copy(values = state)
            }
            consumed += count
            if (count == chunk) { values.copyInto(blocks, (consumed - chunk) * CHANNELS); memories += Kept(consumed, next) }
        }
        val tail = FloatArray(contract.tailSteps) { Float.NaN }
        val count = minOf(steps, tail.size)
        for (i in 0 until count) tail[tail.size - count + i] = history.values[(steps - count + i) * CHANNELS]
        val result = decodeEngine.run(next + mapOf("glucose_tail" to ForecastTensor(longArrayOf(1, tail.size.toLong()), tail),
            "future" to future), "glucose_mgdl")
        seen = blocks; offsets = times; if (from == null) firstAt = first
        lastFirst = first; lastOrigin = origin; lastOwner = owner
        kept = thinned(memories)
        // A phone that runs for months does not keep the slots of all of them: once a week has left, the count begins later.
        val drop = skipped / KEEP_SLOTS * KEEP_SLOTS
        if (drop * ForecastFeatures.STEP >= DROP_MS && drop % chunk == 0) {
            seen = seen.copyOfRange(drop * CHANNELS, seen.size); offsets = offsets.copyOfRange(drop / chunk, offsets.size); firstAt += drop * ForecastFeatures.STEP
            kept = kept.filter { it.steps > drop }.map { Kept(it.steps - drop, it.memory) }
        }
        return result
    }

    /**
     * Whether the beginning is where it was, or later only by the time that went on since, and over slots that had no reading anyway. One slot more
     * is the preparation's, which leaves out the first when that reading came a second late; at the same origin the slots are the same ones, and nothing
     * but a reading taken away moves the beginning.
     */
    private fun slid(left: Int, origin: Long): Boolean {
        fun slots(ms: Long) = (ms.toDouble() / ForecastFeatures.STEP).roundToInt()
        val before = slots(lastFirst - firstAt)
        val explained = before + slots(origin - lastOrigin).coerceAtLeast(0) + if (origin != lastOrigin) 1 else 0
        return left <= explained || (explained until minOf(left, seen.size / CHANNELS)).all { seen[it * CHANNELS].isNaN() }
    }

    /** Up to which seen slot [values] say the same, when their first is the seen slot [left]; 0 when nothing can be used. */
    private fun same(values: FloatArray, left: Int, offset: Long): Int {
        val all = seen.size / CHANNELS
        if (left < 0 || left >= all) return 0
        // At the window's beginning a rate or a first logged dose is unknown when what told it has left the window. It counts as the same only
        // when the first value known again is the one that was there: a source that no longer tells its basal is another history.
        val unknown = BooleanArray(CHANNELS) { it > 0 && left > 0 }
        val open = BooleanArray(CHANNELS)
        fun old(slot: Int, c: Int) = seen[slot * CHANNELS + c]
        fun near(a: Float, b: Float) = a.isNaN() && b.isNaN() || kotlin.math.abs(a - b) <= ROUNDING
        // What the times' move can do to a slot's average: that part of the change of rate in or beside it. Nothing on the same times.
        fun byTime(slot: Int, was: Float, new: Float): Boolean {
            val moved = kotlin.math.abs(offset - offsets[slot / contract.chunkSteps])
            if (moved == 0L || slot == 0 || slot + 1 >= all) return false
            val around = listOf(old(slot - 1, BASAL), was, old(slot + 1, BASAL)).filter(Float::isFinite)
            return kotlin.math.abs(was - new) <= (around.max() - around.min()) * moved / ForecastFeatures.STEP + ROUNDING
        }
        val end = minOf(all, left + values.size / CHANNELS)
        for (slot in left until end) for (c in 0 until CHANNELS) {
            val was = old(slot, c); val new = values[(slot - left) * CHANNELS + c]
            if (unknown[c] && new.isNaN() && !was.isNaN()) {
                // Only a rate carried on from before, or no dose since before: a change or a dose in here was told in the window.
                val carried = if (c == BASAL) !open[c] || near(old(slot - 1, c), was) else was == 0f
                if (!carried) return 0
                open[c] = true; continue
            }
            val equal = was.toBits() == new.toBits() || was.isNaN() && new.isNaN() ||
                c == BASAL && !was.isNaN() && !new.isNaN() && byTime(slot, was, new)
            if (!new.isNaN()) unknown[c] = false
            if (!equal) return if (open.any { it }) 0 else slot
            if (!new.isNaN()) open[c] = false
        }
        return if (open.any { it }) 0 else end
    }

    /** The last few blocks for late values, one every six hours of the last day, one every two days before: about 14 at half a megabyte. */
    private fun thinned(all: List<Kept>): List<Kept> {
        val end = all.lastOrNull()?.steps ?: return all
        return all.filterIndexed { i, it -> i >= all.size - 3 || it.steps % KEEP_SLOTS == 0 || end - it.steps <= DAY_SLOTS && it.steps % (DAY_SLOTS / 4) == 0 }
    }

    override fun close() = historyEngine.close()

    private companion object {
        const val CHANNELS = 4
        const val BASAL = 1
        /** U/h. What adding the same rate up in other pieces can differ by. */
        const val ROUNDING = 0.00001f
        /** Further off its slot than this, the readings may fall into other slots: a new beginning. */
        const val SAME_SLOT_MS = 60_000L
        const val DROP_MS = 7 * 86_400_000L
        const val DAY_SLOTS = 288
        const val KEEP_SLOTS = 2 * DAY_SLOTS
    }
}
