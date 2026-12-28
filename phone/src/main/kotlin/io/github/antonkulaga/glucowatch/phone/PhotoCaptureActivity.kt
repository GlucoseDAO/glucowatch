package io.github.antonkulaga.glucowatch.phone

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

/**
 * A photo taken inside the app, on the side the caller asks for ("rear" or "front"), with a button that switches
 * sides. It writes one JPEG to the caller's file and returns RESULT_OK; a phone with no camera, or one that fails,
 * returns RESULT_CANCELED with [EXTRA_PROBLEM]. The phone's own camera app cannot be told which side to open (the
 * extras for it are unofficial and many camera apps ignore them), which is why this screen exists (the owner,
 * 2026-12-15: "some model by default ask selfie, some normal camera and both allow switching"). Camera2 directly,
 * as [CameraRecorder]: no extra library.
 */
class PhotoCaptureActivity : Activity() {
    companion object {
        const val EXTRA_OUTPUT = "output"
        const val EXTRA_CAMERA = "camera"
        const val EXTRA_TITLE = "title"
        const val EXTRA_PROBLEM = "problem"
        /** About two megapixels: a model crops to a few hundred pixels, and a meal photo is kept on the phone. */
        private const val MAX_PIXELS = 2_100_000

        fun intent(context: Context, output: File, camera: String, title: String): Intent =
            Intent(context, PhotoCaptureActivity::class.java)
                .putExtra(EXTRA_OUTPUT, output.path).putExtra(EXTRA_CAMERA, camera).putExtra(EXTRA_TITLE, title)

        /** Whether the phone has a rear or a front camera at all; without one the caller uses the camera app. */
        fun available(context: Context): Boolean = runCatching {
            val manager = context.getSystemService(CameraManager::class.java)
            manager.cameraIdList.any { facing(manager, it) != null }
        }.getOrDefault(false)

        private fun facing(manager: CameraManager, id: String): String? =
            when (manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_BACK -> "rear"
                CameraCharacteristics.LENS_FACING_FRONT -> "front"
                else -> null
            }

        private fun other(side: String) = if (side == "front") "rear" else "front"
    }

    private lateinit var manager: CameraManager
    private lateinit var preview: TextureView
    private lateinit var sideLine: TextView
    private lateinit var shutter: View
    private lateinit var flip: TextView
    private lateinit var output: File
    private var side = "rear"
    /** One camera thread for the screen's whole life, so a camera that opens after a pause still reports and is closed. */
    private val thread = HandlerThread("photo-capture").also { it.start() }
    private val handler = Handler(thread.looper)
    /** Read and written on the main thread only; every camera callback comes back there and asks it first. */
    private val turns = glucowatch.core.anymodel.PhotoTurns()
    private var opening = 0
    private var shot = 0
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var previewSize: Size? = null
    private var sensorDegrees = 90
    /** This screen stays upright, so how the phone is held comes from its sensor; [shotDegrees] is the turn for the shot being taken. */
    private val tilt = glucowatch.core.anymodel.PhotoTilt()
    private val tiltListener by lazy { object : android.view.OrientationEventListener(this) { override fun onOrientationChanged(angle: Int) = tilt.turned(angle) } }
    private var shotDegrees = 90
    private var finished = false

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        manager = getSystemService(CameraManager::class.java)
        output = File(intent.getStringExtra(EXTRA_OUTPUT) ?: run { fail("No file to save the photo in"); return })
        side = state?.getString("side") ?: intent.getStringExtra(EXTRA_CAMERA)?.takeIf { it == "front" || it == "rear" } ?: "rear"
        window.statusBarColor = Brand.BACKGROUND
        window.navigationBarColor = Brand.BACKGROUND

        val title = TextView(this).apply {
            text = intent.getStringExtra(EXTRA_TITLE) ?: "Take a photo"
            setTextColor(Brand.TEXT); textSize = 20f
        }
        sideLine = TextView(this).apply { setTextColor(Brand.MUTED); textSize = 14f }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(12))
            addView(title); addView(sideLine)
        }
        preview = TextureView(this)
        val cancel = TextView(this).apply {
            text = "Cancel"; setTextColor(Brand.TEXT); textSize = 17f; gravity = Gravity.CENTER
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setOnClickListener { close(); setResult(RESULT_CANCELED); finished = true; finish() }
        }
        shutter = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(Brand.TEXT); setStroke(dp(5), Brand.BACKGROUND)
            }
            contentDescription = "Take the photo"
            isEnabled = false
            setOnClickListener { take() }
        }
        val ring = FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(4), Brand.TEXT) }
            addView(shutter, FrameLayout.LayoutParams(dp(62), dp(62), Gravity.CENTER))
        }
        flip = TextView(this).apply {
            setTextColor(Brand.TEXT); textSize = 15f; gravity = Gravity.CENTER
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener { switchSide() }
        }
        val bar = FrameLayout(this).apply {
            addView(cancel, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = dp(12) })
            addView(ring, FrameLayout.LayoutParams(dp(78), dp(78), Gravity.CENTER))
            addView(flip, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.END).apply { marginEnd = dp(12) })
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Brand.BACKGROUND)
            addView(header)
            addView(FrameLayout(this@PhotoCaptureActivity).apply { addView(preview, FrameLayout.LayoutParams(-1, -1)) },
                LinearLayout.LayoutParams(-1, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(-1, dp(132)))
            // Clear of the status and navigation bars, which Android draws over the screen from SDK 35.
            setOnApplyWindowInsetsListener { view, insets ->
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    val b = insets.getInsets(android.view.WindowInsets.Type.systemBars()); view.setPadding(b.left, b.top, b.right, b.bottom)
                } else {
                    @Suppress("DEPRECATION") view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                insets
            }
        })
        preview.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fit() }
        showSide()
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putString("side", side)
    }

    override fun onResume() {
        super.onResume()
        shown = true
        tiltListener.enable()
        if (finished) return
        if (preview.isAvailable) open() else preview.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) { if (!finished && shown) open() }
            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = fit()
            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture) = true
            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
        }
    }

    /** Between onResume and onPause: a preview surface that comes later opens the camera only then. */
    private var shown = false

    override fun onPause() {
        shown = false
        tiltListener.disable()
        close()
        super.onPause()
    }

    override fun onDestroy() {
        close()
        thread.quitSafely()
        super.onDestroy()
    }

    private fun cameraId(want: String): String? = runCatching { manager.cameraIdList.firstOrNull { facing(manager, it) == want } }.getOrNull()

    private fun showSide() {
        sideLine.text = if (side == "front") "Front camera" else "Rear camera"
        val hasOther = cameraId(other(side)) != null
        flip.visibility = if (hasOther) View.VISIBLE else View.INVISIBLE
        flip.text = "⟳  " + if (side == "front") "Rear" else "Front"
        flip.contentDescription = "Switch to the " + (if (side == "front") "rear" else "front") + " camera"
    }

    private fun switchSide() {
        if (!turns.canSwitch || cameraId(other(side)) == null) return
        close()
        side = other(side)
        showSide()
        open()
    }

    /** The largest size of [sizes] no larger than [limit] pixels, preferring [aspect] when given. */
    private fun pick(sizes: Array<Size>, limit: Int, aspect: Size? = null): Size? {
        val fitting = sizes.filter { it.width.toLong() * it.height <= limit }
        val same = if (aspect == null) fitting else fitting.filter { it.width.toLong() * aspect.height == it.height.toLong() * aspect.width }
        return (same.ifEmpty { fitting }).maxByOrNull { it.width.toLong() * it.height } ?: sizes.minByOrNull { it.width.toLong() * it.height }
    }

    @SuppressLint("MissingPermission") // The caller asks for CAMERA before it starts this screen.
    private fun open() {
        val id = cameraId(side) ?: cameraId(other(side))?.also { side = other(side); showSide() }
            ?: return fail("This phone has no camera")
        val mine = turns.open()
        opening = mine
        try {
            val characteristics = manager.getCameraCharacteristics(id)
            sensorDegrees = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return fail("The camera gives no pictures")
            val still = pick(map.getOutputSizes(android.graphics.ImageFormat.JPEG), MAX_PIXELS) ?: return fail("The camera gives no photos")
            previewSize = pick(map.getOutputSizes(SurfaceTexture::class.java), 1920 * 1080, still)
            val stills = ImageReader.newInstance(still.width, still.height, android.graphics.ImageFormat.JPEG, 2)
            reader = stills
            stills.setOnImageAvailableListener({ r ->
                val bytes = runCatching {
                    r.acquireLatestImage()?.use { image ->
                        val buffer = image.planes[0].buffer
                        ByteArray(buffer.remaining()).also { buffer.get(it) }
                    }
                }.getOrNull() ?: return@setOnImageAvailableListener
                onMain { pictureArrived(mine, bytes, shotDegrees) }
            }, handler)
            // State callbacks on the main looper, which outlives this screen, so a camera opened late can still be closed.
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                // A camera that opens after the screen is gone is still closed.
                override fun onOpened(camera: CameraDevice) = onMain(orElse = { camera.close() }) {
                    if (!turns.current(mine)) camera.close() else { device = camera; startPreview(mine, camera, stills) }
                }
                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    onMain { if (turns.current(mine)) lost("Another app took the camera") }
                }
                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    onMain { if (turns.current(mine)) lost("The camera could not be opened (error $error). Another app may be using it") }
                }
            }, Handler(android.os.Looper.getMainLooper()))
        } catch (e: Exception) {
            if (turns.current(mine)) fail("The camera could not be opened: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Runs [block] on the main thread, unless the screen is gone. */
    private fun onMain(orElse: () -> Unit = {}, block: () -> Unit) = runOnUiThread { if (!isDestroyed) block() else orElse() }

    /** The camera went away while this opening was the current one: said, and the screen ends. */
    private fun lost(problem: String) {
        close()
        fail(problem)
    }

    @Suppress("DEPRECATION") // createCaptureSession(List<Surface>, ...) is the form API 29 has.
    private fun startPreview(mine: Int, camera: CameraDevice, stills: ImageReader) {
        val size = previewSize ?: return
        val texture = preview.surfaceTexture ?: return lost("The camera preview is not ready")
        texture.setDefaultBufferSize(size.width, size.height)
        val surface = Surface(texture)
        fit()
        try {
            camera.createCaptureSession(listOf(surface, stills.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) = onMain(orElse = { runCatching { s.close() } }) {
                    if (!turns.current(mine)) { runCatching { s.close() }; return@onMain }
                    session = s
                    // The camera may have been closed by a disconnect queued behind this: request and start together.
                    val running = runCatching {
                        val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(surface)
                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        }
                        s.setRepeatingRequest(request.build(), null, handler)
                    }.isSuccess
                    if (!running) return@onMain lost("The camera could not start")
                    if (turns.ready(mine)) { shutter.isEnabled = true; flip.isEnabled = true }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    s.close()
                    onMain { if (turns.current(mine)) lost("The camera could not start") }
                }
            }, handler)
        } catch (e: Exception) {
            lost("The camera could not start: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Scales the preview so the picture keeps its shape: the whole frame shown, as the photo will be. */
    private fun fit() {
        val size = previewSize ?: return
        val w = preview.width.toFloat(); val h = preview.height.toFloat()
        if (w <= 0f || h <= 0f) return
        // The screen is held upright; a sensor turned 90 or 270 degrees gives a frame that stands on its side.
        val turned = sensorDegrees % 180 != 0
        val content = if (turned) size.height.toFloat() / size.width else size.width.toFloat() / size.height
        val view = w / h
        val matrix = Matrix()
        if (view > content) matrix.setScale(content / view, 1f, w / 2, h / 2) else matrix.setScale(1f, view / content, w / 2, h / 2)
        preview.setTransform(matrix)
    }

    private fun take() {
        val camera = device ?: return
        val s = session ?: return
        val stills = reader ?: return
        val number = turns.take() ?: return
        val mine = opening
        shot = number
        shotDegrees = tilt.degrees(sensorDegrees, side == "front")
        shutter.isEnabled = false
        // A shot that went wrong retires its whole opening, reader included, so a late picture of it can never be
        // taken for the next one (gluco-astra on 2b33004); the camera opens afresh for the retry.
        val missed = { onMain { if (turns.missed(mine, number)) { close(); open() } } }
        try {
            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(stills.surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }
            s.capture(request.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: android.hardware.camera2.CaptureFailure) { missed() }
                override fun onCaptureSequenceAborted(session: CameraCaptureSession, sequenceId: Int) { missed() }
            }, handler)
            // A shot that reports nothing and brings no picture hands the shutter back after a while.
            handler.postDelayed({ missed() }, 8_000)
        } catch (e: Exception) {
            missed()
        }
    }

    /** The JPEG of a shot: kept when it is the one waited for, turned upright, and the screen returns it. */
    private fun pictureArrived(mine: Int, jpeg: ByteArray, degrees: Int) {
        // Saving holds the screen: no switch or second shot, and a cancel or pause in the meantime discards it.
        if (!turns.arrived(mine, shot)) return
        flip.isEnabled = false
        handler.post {
            // A file of this save's own beside the output: a screen recreated with the same output saves to another
            // (gluco-astra on bcc8745), and only the save still current is renamed into place.
            val temporary = runCatching {
                val folder = output.absoluteFile.parentFile!!.also { it.mkdirs() }
                File.createTempFile(output.name + ".", ".part", folder)
            }.getOrNull()
            val written = temporary != null && runCatching { upright(jpeg, degrees, temporary) }.getOrDefault(false)
            onMain(orElse = { temporary?.delete() }) {
                if (!turns.saved(mine) || finished) { temporary?.delete(); return@onMain }
                if (!written || !temporary!!.renameTo(output)) { temporary?.delete(); return@onMain fail("The photo could not be saved") }
                finished = true
                close()
                setResult(RESULT_OK)
                finish()
            }
        }
    }

    /**
     * The photo turned upright in its pixels, however the phone was held: not only marked so in the JPEG, since the
     * meal log and a model read the pixels as they lie (the first capture came out on its side).
     */
    private fun upright(jpeg: ByteArray, degrees: Int, output: File): Boolean {
        if (degrees % 360 == 0) { output.writeBytes(jpeg); return true }
        val picture = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: throw IllegalStateException("Not a JPEG")
        val turned = android.graphics.Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height,
            Matrix().apply { postRotate(degrees.toFloat()) }, true)
        val written = output.outputStream().use { turned.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
        if (turned !== picture) turned.recycle()
        picture.recycle()
        if (!written) output.delete()
        return written
    }

    /** Lets the camera go; anything the opening reports afterwards is stale and closes itself. */
    private fun close() {
        turns.close()
        if (::shutter.isInitialized) shutter.isEnabled = false
        runCatching { session?.close() }; session = null
        runCatching { device?.close() }; device = null
        runCatching { reader?.close() }; reader = null
    }

    private fun fail(problem: String) {
        runOnUiThread {
            if (finished) return@runOnUiThread
            finished = true
            setResult(RESULT_CANCELED, Intent().putExtra(EXTRA_PROBLEM, problem))
            finish()
        }
    }
}
