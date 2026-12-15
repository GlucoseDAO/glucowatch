package glucowatch.core

import kotlin.test.*

class GlucoseDaoPredictorTest {
    @Test fun `GlucoseDao defaults to the full metadata horizon`() {
        val longContract = contract.copy(inputSteps = 144, horizonSteps = 48)
        val history = history()
        val model = GlucoseDaoPredictor(longContract, object : ForecastEngine {
            override fun run(inputs: Map<String, ForecastTensor>, output: String) = FloatArray(144) { 125f }
            override fun close() {}
        })
        assertEquals(240, model.defaultHorizonMinutes)
        val result = assertNotNull(model.predict(history, model.defaultHorizonMinutes))
        assertEquals(48, result.points.size)
        assertEquals(history.last().timeMillis + 240 * 60_000L, result.points.last().timeMillis)
        assertEquals(120, GlucoseDaoPredictor(longContract.copy(horizonSteps = 24), object : ForecastEngine {
            override fun run(inputs: Map<String, ForecastTensor>, output: String) = FloatArray(144) { 125f }
            override fun close() {}
        }).defaultHorizonMinutes)
    }
    private val contract = GlucoseDaoContract("inpaint_bicitras",24,6,
        listOf("glucose_div100","glucose_observed","log1p_basal","basal_observed","log1p_bolus","bolus_observed","hidden","real_slot"),
        listOf("x_features"),"glucose_mgdl",12,emptyMap())
    private fun history() = System.currentTimeMillis().let { now -> (0..12).map { GlucoseReading(now-(12-it)*300_000L,120,Trend.None) } }
    @Test fun `one reading runs the model once, whatever lengths are asked`() {
        var runs = 0
        val model = GlucoseDaoPredictor(contract.copy(inputSteps = 144, horizonSteps = 48), object : ForecastEngine {
            override fun run(inputs: Map<String, ForecastTensor>, output: String) = FloatArray(144) { 100f + it }.also { runs++ }
            override fun close() {}
        })
        val history = history()
        val long = assertNotNull(model.predict(history, 240))
        val short = assertNotNull(model.predict(history, 30))
        val middle = assertNotNull(model.predict(history, 120))
        assertEquals(1, runs)
        assertEquals(listOf(48, 6, 24), listOf(long, short, middle).map { it.points.size })
        assertEquals(long.points.take(6), short.points); assertEquals(long.points.take(24), middle.points)
        assertEquals(long, model.predict(history, 240)); assertEquals(1, runs)
        // Another reading, another dose or another announcement is another question.
        val next = history + GlucoseReading(history.last().timeMillis + 20_000L, 130, Trend.None)
        assertNotNull(model.predict(next, 30)); assertEquals(2, runs)
        assertNotNull(model.predict(next, listOf(Treatment(next.last().timeMillis, insulin = 1.0)), 30)); assertEquals(3, runs)
        assertNotNull(model.predict(next, 60)); assertEquals(4, runs)
    }
    @Test fun `a list changed after it was passed is a new question`() {
        var runs = 0
        val model = GlucoseDaoPredictor(contract.copy(inputSteps = 144, horizonSteps = 48), object : ForecastEngine {
            override fun run(inputs: Map<String, ForecastTensor>, output: String) = FloatArray(144) { 100f + runs * 10 + it }.also { runs++ }
            override fun close() {}
        })
        val history = history().toMutableList()
        val first = assertNotNull(model.predict(history, 30))
        history[3] = history[3].copy(mgdl = 180)
        val corrected = assertNotNull(model.predict(history, 60)); assertEquals(2, runs)
        assertNotEquals(first.points, corrected.points.take(6))
        history += GlucoseReading(history.last().timeMillis + 20_000L, 130, Trend.None)
        val added = assertNotNull(model.predict(history, 30)); assertEquals(3, runs)
        assertEquals(history.last().timeMillis + 300_000L, added.points.first().timeMillis)
    }
    @Test fun `missing or nonoverlapping pump keeps the glucose model running`() {
        var input: FloatArray? = null
        val engine = object : ForecastEngine {
            override fun run(inputs: Map<String,ForecastTensor>,output:String): FloatArray {
                input=inputs.getValue("x_features").values;return FloatArray(24){125f}
            }
            override fun close() {}
        }
        val model=GlucoseDaoPredictor(contract,engine);val history=history();val now=history.last().timeMillis
        val result=model.predict(history,listOf(Treatment(now-24*3_600_000L,insulin=9.0)),30,
            ForecastTherapy(listOf(TherapyRange(now-25*3_600_000L,now-24*3_600_000L))))
        assertNotNull(result);assertEquals(6,result.points.size);assertEquals("Glucose only · pump history unavailable",model.lastProblem)
        assertEquals(1.2f,input!![0]);assertEquals(1f,input!![1]);assertEquals(0f,input!![3]);assertEquals(0f,input!![5])
    }
    @Test fun `a model unable to handle missing channels falls back to labelled glucose trend`() {
        val engine=object :ForecastEngine {
            override fun run(inputs:Map<String,ForecastTensor>,output:String)=FloatArray(24){Float.NaN}
            override fun close() {}
        }
        val model=GlucoseDaoPredictor(contract,engine)
        val result=model.predict(history(),emptyList(),30)
        assertNotNull(result);assertEquals(LinearTrendPredictor.ID,result.modelId)
        assertTrue(model.lastProblem!!.contains("Glucose trend"))
    }
    @Test fun `available bolus is served even if other pump channels have no coverage`() {
        val model=GlucoseDaoPredictor(contract,object:ForecastEngine {
            override fun run(inputs:Map<String,ForecastTensor>,output:String)=FloatArray(24){120f}
            override fun close() {}
        })
        val history=history();val at=history.last().timeMillis
        val input=model.inputs(history,listOf(Treatment(at,insulin=2.0))).getValue("x_features").values
        assertEquals(1f,input[11*8+5]);assertEquals(kotlin.math.ln1p(2f),input[11*8+4]);assertEquals(0f,input[11*8+3])
        assertNotNull(model.predict(history,listOf(Treatment(at,insulin=2.0)),30))
        assertEquals("Partial pump history · using available events",model.lastProblem)
    }
    @Test fun `dual-mode metadata keeps carbohydrate grams and withholds them after the origin`() {
        val parsed = GlucoseDaoContract.parse("""
            {"version":2,"family_kind":"inpaint_bicitras","step_minutes":5,"input_steps":2880,"horizon_steps":48,
             "gap_start":1440,"output":"glucose_mgdl","inputs":[{"name":"x_features"}],
             "channels":["glucose_div100","glucose_observed","log1p_basal","basal_observed","log1p_bolus","bolus_observed","hidden","real_slot","carbs_div100","meal_known"]}
        """.trimIndent())
        assertEquals("CITRAS-FM", parsed.displayName)
        assertEquals("INPAINT-CITRAS", contract.displayName)
        val narrow = parsed.copy(inputSteps = 24, horizonSteps = 6, gapStart = 12)
        val model = GlucoseDaoPredictor(narrow, object : ForecastEngine {
            override fun run(inputs: Map<String, ForecastTensor>, output: String) = FloatArray(24) { 125f }
            override fun close() {}
        })
        val history = history()
        val at = history.last().timeMillis
        val therapy = ForecastTherapy(listOf(TherapyRange(history.first().timeMillis, at)))
        val input = model.inputs(history, listOf(Treatment(at, carbs = 40.0)), therapy).getValue("x_features")
        assertEquals(longArrayOf(1, 24, 10).toList(), input.shape.toList())
        assertEquals(0.4f, input.values[11 * 10 + 8])
        assertEquals(1f, input.values[11 * 10 + 9])
        assertEquals(0f, input.values[5 * 10 + 8])
        assertEquals(1f, input.values[5 * 10 + 9])
        assertEquals(1f, input.values[12 * 10 + 6])
        assertEquals(0f, input.values[12 * 10 + 8])
        assertEquals(0f, input.values[12 * 10 + 9])
        assertEquals(6, assertNotNull(model.predict(history, listOf(Treatment(at, carbs = 40.0)), 30)).points.size)
    }
}
