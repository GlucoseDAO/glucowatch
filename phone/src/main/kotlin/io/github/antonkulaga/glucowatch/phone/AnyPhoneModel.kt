package io.github.antonkulaga.glucowatch.phone

import android.os.SystemClock
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import glucowatch.core.anymodel.AnyManifest
import glucowatch.core.anymodel.AnyValues
import glucowatch.core.anymodel.ImagePrep
import glucowatch.core.anymodel.SensorPrep
import java.io.File
import java.nio.FloatBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A checked local graph and its photo or sensor contract. Each use owns its native objects until the result is copied. */
internal class AnyPhoneModel(private val graph: File, val manifest: AnyManifest) {
    /** The graph this model runs, so two readings of one installation can be told apart. */
    val graphFile: File get() = graph
    /** A model fed a recording (the phone's sensors, or the camera as one) rather than a photo. */
    val sensors get() = manifest.recorded
    /** A model fed the camera filming a fingertip. */
    val camera get() = manifest.input as? AnyManifest.CameraInput

    /** How long the last finished run took; null before one, and after a run that failed. */
    @Volatile var lastTiming: glucowatch.core.anymodel.ModelTiming? = null
        private set

    private val inputShape = (manifest.input as? AnyManifest.ImageInput)?.let { longArrayOf(1, 3, it.crop.toLong(), it.crop.toLong()) }
        ?: longArrayOf(1, manifest.recorded!!.channels.size.toLong(), -1)

    /** Catch a mismatched manifest before the entry shows up as installed. */
    fun check() = useSession { _, session ->
        val input = session.inputInfo[manifest.input.tensor]?.info as? TensorInfo
        val kind = if (sensors != null) "sensor input [1, ${inputShape[1]}, T]" else "image input"
        require(session.inputNames == setOf(manifest.input.tensor) && input?.type == OnnxJavaType.FLOAT &&
            input.shape.fits(inputShape)) { "The graph needs one float32 $kind named ${manifest.input.tensor}" }
        manifest.quality?.let { q ->
            val quality = session.outputInfo[q.tensor]?.info as? TensorInfo
            require(quality?.type == OnnxJavaType.FLOAT && quality.shape.fold(1L) { a, b -> a * maxOf(b, 1L) } == 1L) {
                "The graph must return one float32 quality score in ${q.tensor}"
            }
        }
        val output = session.outputInfo[manifest.output.tensor]?.info as? TensorInfo
        require(output?.type == OnnxJavaType.FLOAT && output.shape.isVector(dynamic = true)) {
            if (sensors != null) "The graph must return a float32 score per sample in ${manifest.output.tensor}"
            else "The graph must return the listed float32 values in ${manifest.output.tensor}"
        }
    }

    /** One recording: the samples where the model found an event, and what a person reads about them. */
    data class Recording(val samples: Int, val events: List<Int>, val summary: SensorPrep.Summary, val quality: Float? = null) {
        /** False when the model said the recording cannot be trusted: no result is shown, only a request to record again. */
        fun trusted(manifest: AnyManifest) = manifest.quality.let { q -> q == null || (quality != null && quality.isFinite() && quality >= q.min) }

        /** Between the manifest's `quality.show_from` and `quality.min`: shown as uncertain, never kept. */
        fun uncertain(manifest: AnyManifest) = manifest.quality?.grade(quality) == AnyManifest.Quality.Grade.UNCERTAIN
    }

    suspend fun run(recording: Map<String, List<SensorPrep.Sample>>): Recording = withContext(Dispatchers.Default) {
        lastTiming = null
        val input = requireNotNull(sensors) { "This model takes a photo, not a recording" }
        val output = manifest.output as AnyManifest.EventsOutput
        val started = SystemClock.elapsedRealtime()
        val (data, length) = SensorPrep.resample(recording, input)
        timed(started) { environment, session ->
            OnnxTensor.createTensor(environment, FloatBuffer.wrap(data), longArrayOf(1, input.channels.size.toLong(), length.toLong())).use { tensor ->
                session.run(mapOf(input.tensor to tensor), setOfNotNull(output.tensor, manifest.quality?.tensor)).use { result ->
                    val value = result.get(output.tensor).orElse(null) as? OnnxTensor
                    val shape = value?.info?.shape
                    require(value != null && value.info.type == OnnxJavaType.FLOAT &&
                        (shape.contentEquals(longArrayOf(1, length.toLong())) || shape.contentEquals(longArrayOf(length.toLong())))) {
                        "The graph did not return one float32 score per sample"
                    }
                    val buffer = value.floatBuffer
                    val events = SensorPrep.events(FloatArray(buffer.remaining()).also(buffer::get), output)
                    val quality = manifest.quality?.let { q ->
                        (result.get(q.tensor).orElse(null) as? OnnxTensor)?.floatBuffer?.let { b -> if (b.remaining() > 0) b.get(0) else null }
                    }
                    Recording(length, events, SensorPrep.summary(events, input.rateHz), quality)
                }
            }
        }
    }

    suspend fun run(source: ImageDecoder.Source): List<AnyValues.NamedValue> = withContext(Dispatchers.IO) {
        lastTiming = null
        require(sensors == null) { "This model takes a recording of the phone's sensors, not a photo" }
        val started = SystemClock.elapsedRealtime()
        val data = prepare(source)
        timed(started) { environment, session ->
            OnnxTensor.createTensor(environment, FloatBuffer.wrap(data), inputShape).use { tensor ->
                val name = manifest.output.tensor
                session.run(mapOf(manifest.input.tensor to tensor), setOf(name)).use { result ->
                    val value = result.get(name).orElse(null) as? OnnxTensor
                    require(value != null && value.info.type == OnnxJavaType.FLOAT && value.info.shape.isVector(dynamic = false)) {
                        "The graph did not return the listed float32 values"
                    }
                    val buffer = value.floatBuffer
                    AnyValues.map(FloatArray(buffer.remaining()).also(buffer::get), manifest.output as AnyManifest.ValuesOutput)
                }
            }
        }
    }

    /** ImageDecoder applies EXIF orientation. Sample large originals before allocating a pixel array. */
    private fun prepare(source: ImageDecoder.Source): FloatArray {
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            val largest = maxOf(info.size.width, info.size.height)
            if (largest > 2048) decoder.setTargetSampleSize((largest - 1) / 2048 + 1)
        }
        return try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            ImagePrep.prepare(pixels, bitmap.width, bitmap.height, manifest.input as AnyManifest.ImageInput)
        } finally { bitmap.recycle() }
    }

    /** [useSession] for a run whose input was made ready since [started]: keeps what each part took. */
    private fun <T> timed(started: Long, block: (OrtEnvironment, OrtSession) -> T): T {
        val ready = SystemClock.elapsedRealtime()
        var opened = ready
        val result = useSession { environment, session -> opened = SystemClock.elapsedRealtime(); block(environment, session) }
        lastTiming = glucowatch.core.anymodel.ModelTiming(ready - started, opened - ready, SystemClock.elapsedRealtime() - opened)
        return result
    }

    private fun <T> useSession(block: (OrtEnvironment, OrtSession) -> T): T {
        val environment = OrtEnvironment.getEnvironment().also { it.setTelemetry(false) }
        return OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            options.setInterOpNumThreads(1)
            environment.createSession(graph.absolutePath, options).use { block(environment, it) }
        }
    }

    private fun LongArray.fits(expected: LongArray, dynamic: Boolean = true) =
        size == expected.size && indices.all { this[it] == expected[it] || expected[it] < 0 || (dynamic && this[it] < 0) }

    private fun LongArray.isVector(dynamic: Boolean): Boolean {
        // A score per sample: [T] or [1, T], T unknown until a recording is fed.
        if (sensors != null) return size == 1 || (size == 2 && (this[0] == 1L || this[0] < 0))
        val count = (manifest.output as AnyManifest.ValuesOutput).values.size.toLong()
        return fits(longArrayOf(count), dynamic) || fits(longArrayOf(1, count), dynamic)
    }
}
