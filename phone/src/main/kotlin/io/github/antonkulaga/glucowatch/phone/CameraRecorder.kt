package io.github.antonkulaga.glucowatch.phone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import glucowatch.core.anymodel.AnyManifest
import glucowatch.core.anymodel.SensorPrep
import java.io.File

/**
 * Films a fingertip held over the lens, the torch on, and keeps per frame the mean red, green and blue of the whole
 * picture with the frame's own time: the recording a camera model ([AnyManifest.CameraInput]) is fed, as a sensor named
 * "camera" whose x, y and z are those three means. Nothing of the picture is kept, only the three numbers per frame.
 * Camera2 directly, no extra library; the smallest YUV size the camera offers, since only the averages matter.
 */
internal class CameraRecorder(context: Context, private val input: AnyManifest.CameraInput) : Recorder {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val frames = ArrayList<SensorPrep.Sample>()
    private var thread: HandlerThread? = null
    private var device: CameraDevice? = null
    private var reader: ImageReader? = null
    private var session: CameraCaptureSession? = null
    @Volatile var problem: String? = null
        private set
    /** Set by [stop]: a camera that opens or a session that configures afterwards is closed at once. */
    @Volatile private var stopped = false
    private val lock = Any()

    /** The camera this model asks for, or null when the phone has none facing that way. */
    private fun cameraId(): String? = manager?.cameraIdList?.firstOrNull { id ->
        val facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
        facing == if (input.camera == "front") CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
    }

    /** What this phone lacks for the model; empty when it has it all. */
    override fun missing(): List<String> {
        val id = cameraId() ?: return listOf("${input.camera} camera")
        val flash = manager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        return if (input.torch && !flash) listOf("torch beside the ${input.camera} camera") else emptyList()
    }

    @SuppressLint("MissingPermission") // The screen asks for CAMERA before it starts a recording.
    override fun start() {
        synchronized(frames) { frames.clear() }
        stopped = false; problem = null
        try { open() } catch (e: Exception) { stop(); throw e }
    }

    @SuppressLint("MissingPermission")
    private fun open() {
        val id = cameraId() ?: throw IllegalStateException("This phone has no ${input.camera} camera")
        val characteristics = manager.getCameraCharacteristics(id)
        val sizes = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
        val size = sizes.minByOrNull { it.width * it.height } ?: throw IllegalStateException("The camera gives no YUV frames")
        val background = HandlerThread("camera-recorder").also { it.start(); thread = it }
        val handler = Handler(background.looper)
        val images = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 4).also { reader = it }
        images.setOnImageAvailableListener({ r ->
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val planes = image.planes
                val y = mean(planes[0].buffer, planes[0].rowStride, planes[0].pixelStride, image.width, image.height)
                val u = mean(planes[1].buffer, planes[1].rowStride, planes[1].pixelStride, image.width / 2, image.height / 2)
                val v = mean(planes[2].buffer, planes[2].rowStride, planes[2].pixelStride, image.width / 2, image.height / 2)
                // The conversion to RGB is linear, so the mean colour is the conversion of the mean Y, U and V (BT.601).
                val red = y + 1.402 * (v - 128)
                val green = y - 0.344136 * (u - 128) - 0.714136 * (v - 128)
                val blue = y + 1.772 * (u - 128)
                synchronized(frames) { frames += SensorPrep.Sample(image.timestamp, red.toFloat(), green.toFloat(), blue.toFloat()) }
            } finally { image.close() }
        }, handler)
        manager.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                synchronized(lock) { if (stopped) { camera.close(); return }; device = camera }
                // Stop may close the camera at any moment from here on: a call on a closed camera throws, and that is
                // Stop's doing, not a failure, unless the recording is still meant to run.
                try {
                    @Suppress("DEPRECATION")
                    camera.createCaptureSession(listOf(images.surface), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            synchronized(lock) { if (stopped) { s.close(); return }; session = s }
                            try {
                                val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                                    addTarget(images.surface)
                                    if (input.torch) set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
                                    // As steady a frame rate as the camera allows near the model's clock.
                                    characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                                        ?.filter { it.upper >= input.rateHz }?.minByOrNull { it.upper - it.lower }
                                        ?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(it.lower, it.upper)) }
                                }.build()
                                s.setRepeatingRequest(request, null, handler)
                            } catch (e: Exception) {
                                if (!stopped) problem = "The camera could not start recording (${e.message ?: e.javaClass.simpleName})"
                            }
                        }
                        override fun onConfigureFailed(s: CameraCaptureSession) { if (!stopped) problem = "The camera could not start recording" }
                    }, handler)
                } catch (e: Exception) {
                    if (!stopped) problem = "The camera could not start recording (${e.message ?: e.javaClass.simpleName})"
                }
            }
            override fun onDisconnected(camera: CameraDevice) { if (!stopped) problem = "The camera was taken by another app"; camera.close(); device = null }
            override fun onError(camera: CameraDevice, error: Int) { if (!stopped) problem = "The camera stopped (error $error)"; camera.close(); device = null }
        }, handler)
    }

    /** Stops filming, turns the torch off, and hands over the recording as the "camera" sensor. */
    override fun stop(): Map<String, List<SensorPrep.Sample>> {
        synchronized(lock) {
            stopped = true
            runCatching { session?.close() }; runCatching { device?.close() }; runCatching { reader?.close() }
            thread?.quitSafely()
            session = null; device = null; reader = null; thread = null
        }
        return mapOf(SENSOR to synchronized(frames) { frames.toList() })
    }

    private fun mean(buffer: java.nio.ByteBuffer, rowStride: Int, pixelStride: Int, width: Int, height: Int): Double {
        var sum = 0L
        var count = 0L
        // Every other row and column is plenty for an average over a whole frame covered by a finger.
        for (row in 0 until height step 2) {
            val base = row * rowStride
            for (col in 0 until width step 2) {
                val at = base + col * pixelStride
                if (at < buffer.limit()) { sum += buffer.get(at).toInt() and 0xFF; count++ }
            }
        }
        return if (count == 0L) 0.0 else sum.toDouble() / count
    }

    companion object {
        const val SENSOR = "camera"

        /** A camera recording saved as CSV (`t_ns,red_mean,green_mean,blue_mean` with a header), as a model's reference is. */
        fun read(file: File): Map<String, List<SensorPrep.Sample>> = mapOf(SENSOR to file.readLines().drop(1).mapNotNull { line ->
            val parts = line.split(',')
            if (parts.size < 4) return@mapNotNull null
            val time = parts[0].trim().toLongOrNull() ?: return@mapNotNull null
            SensorPrep.Sample(time, parts[1].trim().toFloat(), parts[2].trim().toFloat(), parts[3].trim().toFloat())
        })
    }
}
