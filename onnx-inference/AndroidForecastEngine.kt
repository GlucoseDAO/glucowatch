package glucowatch.inference

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.OnnxJavaType
import glucowatch.core.ForecastEngine
import glucowatch.core.ForecastTensor
import glucowatch.core.GlucoseDaoContract
import glucowatch.core.Predictors
import glucowatch.core.GlucosePredictor
import glucowatch.core.OnnxPredictor
import java.io.File
import java.nio.FloatBuffer
import java.nio.ByteBuffer

/** Local CPU inference on phones, and on watches in development builds. */
class AndroidForecastEngine(model: File) : ForecastEngine {
    private val environment = OrtEnvironment.getEnvironment().also { it.setTelemetry(false) }
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(2)
        setInterOpNumThreads(1)
    }
    // Large unrolled graphs are expensive to resolve. Reuse a locally generated ORT graph
    // on later launches, scoped to the exact import and runtime; no cache is distributed.
    private val session: OrtSession = try {
        val folder = requireNotNull(model.parentFile)
        val cache = folder.resolve("${model.name}-${model.length()}-${model.lastModified()}-${environment.version}.ort")
        val loaded = if (cache.isFile) runCatching { environment.createSession(cache.absolutePath, options) }.getOrNull() else null
        loaded ?: run {
            val temporary = folder.resolve("${cache.name}.tmp.ort")
            try {
                options.addConfigEntry("session.save_model_format", "ORT")
                options.setOptimizedModelFilePath(temporary.absolutePath)
                environment.createSession(model.absolutePath, options).also {
                    if (cache.exists()) cache.delete()
                    temporary.renameTo(cache)
                }
            } finally { temporary.delete() }
        }
    } catch (failure: Throwable) { options.close(); throw failure }

    override fun run(inputs: Map<String, ForecastTensor>, output: String): FloatArray = runOutputs(inputs, listOf(output)).getValue(output)

    override fun runOutputs(inputs: Map<String, ForecastTensor>, outputs: List<String>): Map<String, FloatArray> {
        val tensors = mutableMapOf<String, OnnxTensor>()
        try {
            inputs.forEach { (name, tensor) -> tensors[name] = if (tensor.boolean)
                OnnxTensor.createTensor(environment, ByteBuffer.wrap(ByteArray(tensor.values.size) { if (tensor.values[it] != 0f) 1 else 0 }), tensor.shape, OnnxJavaType.BOOL)
                else OnnxTensor.createTensor(environment, FloatBuffer.wrap(tensor.values), tensor.shape) }
            session.run(tensors).use { result ->
                return outputs.associateWith { output ->
                    val tensor = result.get(output).orElseThrow { IllegalArgumentException("Missing forecast output: $output") } as OnnxTensor
                    val values = tensor.floatBuffer
                    FloatArray(values.remaining()).also(values::get)
                }
            }
        } finally { tensors.values.forEach(OnnxTensor::close) }
    }

    override fun close() { try { session.close() } finally { options.close() } }
}

object ImportedModels {
    fun load(model: File, metadata: File?, scalers: File?): GlucosePredictor {
        if (metadata?.isFile != true) return OnnxPredictor.load(model.readBytes())
        val contract = GlucoseDaoContract.parse(metadata.readText(), scalers?.takeIf(File::isFile)?.readText())
        val engine = AndroidForecastEngine(model)
        var historyEngine: AndroidForecastEngine? = null
        try {
            historyEngine = if (contract.stream != null) AndroidForecastEngine(requireNotNull(model.parentFile).resolve("history.onnx")) else null
            val predictor = Predictors.imported(contract, engine, historyEngine)
            // Validate preprocessing against the actual graph before replacing a working import.
            val now = System.currentTimeMillis()
            val first = now - (contract.pastSteps - 1) * glucowatch.core.ForecastFeatures.STEP
            val history = (0 until contract.pastSteps).map { i ->
                glucowatch.core.GlucoseReading(first + i * glucowatch.core.ForecastFeatures.STEP, 120, glucowatch.core.Trend.None)
            }
            val therapy = glucowatch.core.ForecastTherapy(
                listOf(glucowatch.core.TherapyRange(first - glucowatch.core.ForecastFeatures.STEP, now)),
                listOf(glucowatch.core.BasalProfile(0, "UTC", listOf(glucowatch.core.BasalEntry(0, 1f)))))
            val output = predictor.forecastValues(history, listOf(glucowatch.core.Treatment(now, insulin = 1.0, carbs = 10.0)), therapy)
            require(output.size >= (contract.gapStart ?: 0) + contract.horizonSteps && output.all(Float::isFinite)) {
                "Model failed inference with its declared input contract"
            }
            return predictor
        } catch (failure: Throwable) { historyEngine?.close(); engine.close(); throw failure }
    }
}
