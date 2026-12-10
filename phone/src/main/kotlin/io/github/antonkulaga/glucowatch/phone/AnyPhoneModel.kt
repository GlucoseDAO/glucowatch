package io.github.antonkulaga.glucowatch.phone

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
import java.io.File
import java.nio.FloatBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A checked local graph and its photo contract. Each use owns its native objects until the result is copied. */
internal class AnyPhoneModel(private val graph: File, val manifest: AnyManifest) {
    private val inputShape = longArrayOf(1, 3, manifest.input.crop.toLong(), manifest.input.crop.toLong())

    /** Catch a mismatched manifest before the entry shows up as installed. */
    fun check() = useSession { _, session ->
        val input = session.inputInfo[manifest.input.tensor]?.info as? TensorInfo
        require(session.inputNames == setOf(manifest.input.tensor) && input?.type == OnnxJavaType.FLOAT &&
            input.shape.fits(inputShape)) { "The graph needs one float32 image input named ${manifest.input.tensor}" }
        val output = session.outputInfo[manifest.output.tensor]?.info as? TensorInfo
        require(output?.type == OnnxJavaType.FLOAT && output.shape.isVector(dynamic = true)) {
            "The graph must return the listed float32 values in ${manifest.output.tensor}"
        }
    }

    suspend fun run(source: ImageDecoder.Source): List<AnyValues.NamedValue> = withContext(Dispatchers.IO) {
        val data = prepare(source)
        useSession { environment, session ->
            OnnxTensor.createTensor(environment, FloatBuffer.wrap(data), inputShape).use { tensor ->
                val name = manifest.output.tensor
                session.run(mapOf(manifest.input.tensor to tensor), setOf(name)).use { result ->
                    val value = result.get(name).orElse(null) as? OnnxTensor
                    require(value != null && value.info.type == OnnxJavaType.FLOAT && value.info.shape.isVector(dynamic = false)) {
                        "The graph did not return the listed float32 values"
                    }
                    val buffer = value.floatBuffer
                    AnyValues.map(FloatArray(buffer.remaining()).also(buffer::get), manifest.output)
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
            ImagePrep.prepare(pixels, bitmap.width, bitmap.height, manifest.input)
        } finally { bitmap.recycle() }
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
        size == expected.size && indices.all { this[it] == expected[it] || (dynamic && this[it] < 0) }

    private fun LongArray.isVector(dynamic: Boolean): Boolean {
        val count = manifest.output.values.size.toLong()
        return fits(longArrayOf(count), dynamic) || fits(longArrayOf(1, count), dynamic)
    }
}
