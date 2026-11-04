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
        assertEquals(6, calls, "A therapy correction replays the full history")
        val other = full.map { it.copy(timeMillis = it.timeMillis + 1) }
        model.predict(other, 600)
        assertEquals(9, calls, "Another account/stretch cannot inherit memory")
    }
}
