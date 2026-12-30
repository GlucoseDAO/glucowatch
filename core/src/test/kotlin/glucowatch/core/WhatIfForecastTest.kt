package glucowatch.core

import kotlin.test.*

class WhatIfForecastTest {
    private val step = ForecastFeatures.STEP
    private val now = System.currentTimeMillis()
    private fun history(count: Int = 36) = (0 until count).map { GlucoseReading(now - (count - 1 - it) * step, 120, Trend.Flat) }
    private fun contract(name: String) = GlucoseDaoContract.parse(javaClass.getResource("/forecast/$name.json")!!.readText())
    private class Engine(val block: (Map<String, ForecastTensor>, String) -> FloatArray) : ForecastEngine {
        override fun run(inputs: Map<String, ForecastTensor>, output: String) = block(inputs, output)
        override fun close() {}
    }

    @Test fun `published contracts use physical units and their full horizons`() {
        val kron = contract("kronlstm")
        assertEquals(120, kron.horizonSteps); assertEquals(12, kron.stream!!.memory.size)
        assertEquals(setOf("carbs", "bolus"), kron.futureChannels)
        val timestral = contract("timestral")
        assertEquals(864, timestral.pastSteps); assertEquals(24, timestral.horizonSteps)
        assertEquals(setOf("carbs"), timestral.futureChannels)
        val model = GlucoseDaoPredictor(timestral, Engine { _, _ -> FloatArray(24) { 137f } })
        val result = assertNotNull(model.predict(history(), 120))
        assertEquals(137.0, result.points.last().mgdl)
        val inputs = model.inputs(history(), listOf(Treatment(now, insulin = 2.0, carbs = 30.0),
            Treatment(now, insulinKind = InsulinKind.BASAL, insulin = .1)))
        assertEquals(listOf(1L, 864L, 4L), inputs.getValue("history").shape.toList())
        assertContentEquals(floatArrayOf(120f, 1.2f, 2f, 30f), inputs.getValue("history").values.takeLast(4).toFloatArray())
        assertTrue(inputs.getValue("future").values.all(Float::isNaN))
    }

    @Test fun `all selected sources supply therapy once to both new models`() {
        class Cache(private val values: Map<String, String>) : SyncCache {
            override fun get(key: String) = values[key]
            override fun put(values: Map<String, String?>) = Unit
        }
        val meal = Treatment(now, carbs = 40.0)
        val bolus = Treatment(now, insulin = 3.0)
        val basal = Treatment(now, insulinKind = InsulinKind.BASAL, insulin = .05)
        val primary = Cache(mapOf(SourceSync.READINGS to CacheFormat.encodeReadings(history()),
            SourceSync.TREATMENTS to CacheFormat.encodeTreatments(listOf(meal, bolus))))
        val pump = Cache(mapOf(SourceSync.TREATMENTS to CacheFormat.encodeTreatments(listOf(meal, bolus, basal))))
        val combined = CombinedSourceSync.read(primary, listOf(pump))
        for (name in listOf("kronlstm", "timestral")) {
            val c = contract(name)
            val data = MaskedForecastHistory.prepare(combined.readings, combined.treatments, combined.therapy,
                if (c.stream != null) null else c.pastSteps, c.bridgeSteps, c.basalCarrySteps).values
            assertContentEquals(floatArrayOf(120f, .6f, 3f, 40f), data.takeLast(4).toFloatArray())
        }
    }

    @Test fun `masked history preserves sensor gaps carries basal only two hours and keeps unlogged channels missing`() {
        val readings = history(40).filterIndexed { i, _ -> i != 5 }
        val first = readings.first().timeMillis
        val events = listOf(Treatment(first, insulinKind = InsulinKind.BASAL, basalRate = 1.0),
            Treatment(first + 3 * step, insulin = 2.0), Treatment(first + 7 * step, carbs = 30.0),
            Treatment(now + step, insulin = 99.0, carbs = 999.0))
        val data = MaskedForecastHistory.prepare(readings, events, ForecastTherapy(), null, 288, 24).values
        assertTrue(data[5 * 4].isNaN())
        assertEquals(1f, data[24 * 4 + 1]); assertTrue(data[25 * 4 + 1].isNaN())
        assertTrue(data[2 * 4 + 2].isNaN()); assertEquals(2f, data[3 * 4 + 2]); assertEquals(0f, data[4 * 4 + 2])
        assertTrue(data[6 * 4 + 3].isNaN()); assertEquals(30f, data[7 * 4 + 3]); assertEquals(0f, data[8 * 4 + 3])
        assertEquals(0f, data.last())
    }

    @Test fun `a day-long sensor gap discards earlier therapy and resets the stretch`() {
        val readings = listOf(GlucoseReading(now - 301 * step, 100, Trend.None)) + history(12)
        val data = MaskedForecastHistory.prepare(readings, listOf(Treatment(readings.first().timeMillis, insulin = 2.0, carbs = 20.0)),
            ForecastTherapy(), null, 288, 24)
        assertEquals(12, data.shape[1].toInt())
        assertTrue(data.values.filterIndexed { i, _ -> i % 4 > 0 }.all(Float::isNaN))
    }

    @Test fun `future capabilities use only explicit plans known at the origin`() {
        val plan = listOf(ForecastAnnouncement(now + step, now, carbs = 40f, bolus = 2f),
            ForecastAnnouncement(now + 2 * step, now + 1, carbs = 999f), ForecastAnnouncement(now, now, bolus = 99f))
        val kron = ForecastAnnouncement.tensor(now, 120, contract("kronlstm").futureChannels, plan).values
        assertTrue(kron[0].isNaN()); assertTrue(kron[1].isNaN())
        assertEquals(2f, kron[2]); assertEquals(40f, kron[3]); assertTrue(kron[6].isNaN()); assertEquals(0f, kron[7])
        val timestral = ForecastAnnouncement.tensor(now, 24, contract("timestral").futureChannels, plan).values
        assertTrue(timestral[2].isNaN()); assertEquals(40f, timestral[3])
        assertTrue(ForecastAnnouncement.tensor(now, 24, setOf("carbs"), emptyList()).values.all(Float::isNaN))
    }

    @Test fun `streaming updates all memories once per chunk appends a reading and replays corrections`() {
        val contract = contract("kronlstm")
        var calls = 0
        val historyEngine = object : ForecastEngine {
            override fun run(inputs: Map<String, ForecastTensor>, output: String): FloatArray = error("Use one multi-output call")
            override fun runOutputs(inputs: Map<String, ForecastTensor>, outputs: List<String>): Map<String, FloatArray> {
                calls++
                assertTrue(inputs.getValue("valid").boolean)
                val count = inputs.getValue("valid").values.sum()
                return outputs.associateWith { name -> inputs.getValue(name.removeSuffix("_next")).values.map { it + count }.toFloatArray() }
            }
            override fun close() {}
        }
        val decode = Engine { inputs, _ ->
            assertEquals(120, inputs.getValue("future").shape[1].toInt())
            FloatArray(120) { inputs.getValue("recurrent_state_0").values[0] + 100f }
        }
        val model = GlucoseDaoPredictor(contract, decode, historyEngine)
        val old = history(25).dropLast(1)
        assertEquals(600, model.defaultHorizonMinutes)
        assertEquals(124.0, assertNotNull(model.predict(old, 600)).points.last().mgdl)
        assertEquals(2, calls)
        val full = history(25)
        assertEquals(125.0, assertNotNull(model.predict(full, 600)).points.last().mgdl)
        assertEquals(3, calls, "Only the appended reading is consumed, with false padding")
        model.predict(full, listOf(Treatment(full.first().timeMillis, carbs = 10.0)), 600)
        assertEquals(6, calls, "A therapy correction at the beginning replays the full history")
        model.predict(full.map { it.copy(mgdl = it.mgdl + 1) }, 600)
        assertEquals(9, calls, "Another account's readings cannot inherit memory")
    }

    /** Sums what it reads, so that a run which goes on from a kept memory and one from the beginning can be told apart. */
    private inner class Counting : ForecastEngine {
        var blocks = 0
        override fun run(inputs: Map<String, ForecastTensor>, output: String): FloatArray = error("Use one multi-output call")
        override fun runOutputs(inputs: Map<String, ForecastTensor>, outputs: List<String>): Map<String, FloatArray> {
            blocks++
            val read = inputs.getValue("history").values.withIndex().sumOf { (i, v) -> if (v.isFinite()) v.toDouble() * (1 + i % 4) else 0.0 }.toFloat()
            return outputs.associateWith { name -> inputs.getValue(name.removeSuffix("_next")).values.map { it + read }.toFloatArray() }
        }
        override fun close() {}
    }
    private fun decode() = Engine { inputs, _ -> FloatArray(120) { inputs.getValue("recurrent_state_0").values[0] } }

    /** Livia's phone, 2026-12-30: Dexcom's times move by a second and the phone keeps two weeks, so each reading replayed all of them. */
    @Test fun `a new reading costs one block though the times move by a second and the window moves on`() {
        val c = contract("kronlstm"); val engine = Counting(); val stream = StreamForecast(c.stream!!, engine, decode())
        val start = now - 5000 * step; val jitter = longArrayOf(0, 700, -900, 1_000, -300, 400)
        val readings = (0 until 4200).map { GlucoseReading(start + it * step + jitter[it % jitter.size], 100 + it * 7 % 90, Trend.None) }
        val doses = (0 until 4200 step 50).map { Treatment(start + it * step + 90_000, insulin = 1.0 + it % 3, carbs = 20.0) }
        val profile = ForecastTherapy(profiles = listOf(BasalProfile(0, "UTC", listOf(BasalEntry(0, .6f), BasalEntry(21_600, 1.1f)))))
        fun ask(to: Int, on: StreamForecast = stream): Float {
            val held = readings.subList(maxOf(0, to - 4032), to)
            val history = MaskedForecastHistory.prepare(held, doses, profile, null, 288, 24)
            return on.run(history, ForecastAnnouncement.tensor(held.last().timeMillis, 120, emptySet(), emptyList()), held.last().timeMillis)[0]
        }
        ask(4032); assertEquals(336, engine.blocks)
        for (to in 4033..4200) { val before = engine.blocks; ask(to); assertTrue(engine.blocks - before <= 2, "reading $to took ${engine.blocks - before} blocks") }
    }

    @Test fun `a late or corrected value is read again from its block and gives what a full replay gives`() {
        val c = contract("kronlstm"); val engine = Counting(); val stream = StreamForecast(c.stream!!, engine, decode())
        val future = ForecastAnnouncement.tensor(now, 120, emptySet(), emptyList())
        fun table(change: (FloatArray) -> Unit = {}) = ForecastTensor(longArrayOf(1, 1200, 4), FloatArray(4800) { if (it % 4 == 0) 100f + it % 37 else 0f }.also(change))
        fun fresh(t: ForecastTensor) = StreamForecast(c.stream!!, Counting(), decode()).run(t, future, now)[0]
        stream.run(table(), future, now); assertEquals(100, engine.blocks)
        fun again(slot: Int, channel: Int): Int {
            val t = table { it[slot * 4 + channel] = 55f }; val before = engine.blocks
            assertEquals(fresh(t), stream.run(t, future, now)[0], "slot $slot"); val took = engine.blocks - before
            stream.run(table(), future, now); return took
        }
        assertEquals(1, again(1199, 2), "a bolus of the last minutes"); assertTrue(again(1170, 3) <= 4, "a meal two and a half hours ago")
        assertTrue(again(1000, 0) <= 100 - 48, "a reading of the evening before"); assertEquals(100, again(3, 1), "a rate at the very beginning")
    }

    private fun day(first: Int, until: Int, basal: (Int) -> Float = { Float.NaN }, glucose: (Int) -> Float = { 100f + it % 37 }) =
        ForecastTensor(longArrayOf(1, (until - first).toLong(), 4), FloatArray((until - first) * 4) { i ->
            val slot = first + i / 4; when (i % 4) { 0 -> glucose(slot); 1 -> basal(slot); else -> Float.NaN } })
    /** What a second history gives after a first, against what it gives alone. Returns the blocks it read. */
    private fun after(one: ForecastTensor, oneEnd: Int, two: ForecastTensor, twoEnd: Int, owner: String = ""): Int {
        val c = contract("kronlstm"); val engine = Counting(); val stream = StreamForecast(c.stream!!, engine, decode())
        val future = ForecastAnnouncement.tensor(now, 120, emptySet(), emptyList()); val at = { end: Int -> now + end * step }
        stream.run(one, future, at(oneEnd)); val before = engine.blocks
        assertEquals(StreamForecast(c.stream!!, Counting(), decode()).run(two, future, at(twoEnd))[0], stream.run(two, future, at(twoEnd), owner)[0])
        return engine.blocks - before
    }

    /** Astra's review, 2026-12-30 (656760107): each of these went on from a memory that was no longer true. */
    @Test fun `a new stretch another account and a changed basal are read from their beginning`() {
        // Through the real preparation: slots 0 to 359, then 0 to 11 and 324 to 360 with a bridge of 288.
        fun prepared(slots: List<Int>) = MaskedForecastHistory.prepare(slots.map { GlucoseReading(now + it * step, 100 + it % 37, Trend.None) }, emptyList(), ForecastTherapy(), null, 288, 24)
        val cut = prepared((0..11) + (324..360)); assertEquals(37 * 4, cut.values.size)
        assertEquals(4, after(prepared((0..359).toList()), 359, cut, 360))
        assertEquals(30, after(day(0, 360), 359, day(0, 360), 359, owner = "another"), "the same values, another account")
        assertEquals(30, after(day(0, 360) { 1f }, 359, day(1, 361), 360), "no basal is told any more")
        assertEquals(30, after(day(0, 360) { 1f }, 359, day(1, 361) { 1.01f }, 360), "a rate a hundredth higher")
        assertEquals(30, after(day(0, 360) { 1f }, 359, day(1, 361) { if (it < 30) Float.NaN else 1.2f }, 360), "unknown at first, then another rate than there was")
        assertEquals(30, after(day(0, 360) { if (it < 10) 1f else 2f }, 359, day(1, 361) { if (it < 40) Float.NaN else 2f }, 360), "the change in slot 10 is no longer told")
    }

    /** Astra's second review (656762068): the slot in which the rate changes, corrected. */
    @Test fun `a corrected rate is read again unless the times moved enough to explain it`() {
        val was = day(0, 360, { if (it == 100) 1.5f else 1f }); val new = day(0, 360, { if (it == 100) 1.51f else 1f })
        val c = contract("kronlstm"); val future = ForecastAnnouncement.tensor(now, 120, emptySet(), emptyList())
        fun blocks(moved: Long, second: ForecastTensor = new): Int {
            val engine = Counting(); val stream = StreamForecast(c.stream!!, engine, decode())
            stream.run(was, future, now); val before = engine.blocks
            val got = stream.run(second, future, now + moved)[0]
            if (engine.blocks > before) assertEquals(StreamForecast(c.stream!!, Counting(), decode()).run(second, future, now + moved)[0], got)
            return engine.blocks - before
        }
        assertEquals(24, blocks(0), "the same times: from the memory after slot 72 on"); assertEquals(24, blocks(1_000), "a second explains 0.0017, not 0.01")
        assertEquals(0, blocks(1_000, day(0, 360, { if (it == 100) 1.4984f else 1f })), "what a second does to it")
        assertEquals(0, blocks(0, was))
    }

    /** Astra's third review (656770076): at the same origin only a reading taken away can move the beginning. */
    @Test fun `the oldest reading taken away at the same origin is not kept`() {
        fun prepared(slots: IntRange) = MaskedForecastHistory.prepare(slots.map { GlucoseReading(now + it * step, 100 + it % 37, Trend.None) }, emptyList(), ForecastTherapy(), null, 288, 24)
        assertEquals(30, after(prepared(0..359), 359, prepared(1..359), 359))
        assertEquals(1, after(prepared(0..359), 359, prepared(0..360), 360), "a new reading alone still costs one block")
    }

    @Test fun `what only time takes away costs one block`() {
        fun blocks(one: ForecastTensor, first: Int, basal: (Int) -> Float, moved: Long = 0, glucose: (Int) -> Float = { 100f + it % 37 }): Int {
            val c = contract("kronlstm"); val engine = Counting(); val stream = StreamForecast(c.stream!!, engine, decode())
            val future = ForecastAnnouncement.tensor(now, 120, emptySet(), emptyList())
            stream.run(one, future, now + 359 * step); val before = engine.blocks
            stream.run(day(first, 361, basal, glucose), future, now + 360 * step + moved); return engine.blocks - before
        }
        val rate = { it: Int -> if (it < 100) 1f else 1.4f }
        assertEquals(1, blocks(day(0, 360, rate), 1, { if (it < 20) Float.NaN else rate(it) }), "the rate is told again in slot 20")
        assertEquals(1, blocks(day(0, 360, { if (it == 100) 1.2f else rate(it) }), 1, { if (it == 100) 1.201f else rate(it) }, 1_000), "a second moved the average of the slot the rate changed in")
        val gap = { it: Int -> if (it in 1..30) Float.NaN else 100f + it % 37 }
        assertEquals(1, blocks(day(0, 360, rate, gap), 31, rate, 0, gap), "the first reading left, and after it there was none for two and a half hours")
    }

    @Test fun `a dose taken back at the edge of the window is not kept`() {
        val c = contract("kronlstm"); val engine = Counting(); val stream = StreamForecast(c.stream!!, engine, decode())
        val future = ForecastAnnouncement.tensor(now, 120, emptySet(), emptyList())
        fun table(from: Int, dose: Boolean) = ForecastTensor(longArrayOf(1, 600L - from, 4), FloatArray((600 - from) * 4) { i ->
            val slot = i / 4 + from; when (i % 4) { 0 -> 100f + slot % 9; 2 -> if (!dose && slot < 40) Float.NaN else if (slot == 20 || slot == 40) 3f else 0f; else -> Float.NaN } })
        stream.run(table(0, true), future, now); assertEquals(50, engine.blocks)
        stream.run(table(10, false), future, now); assertEquals(100, engine.blocks, "the bolus in slot 20 is gone: all of it is read again")
    }
}
