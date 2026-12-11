package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import glucowatch.core.anymodel.SensorPrep

/**
 * A video of a fingertip over a lens, turned into the recording a camera model takes: per frame the mean red, green and
 * blue of the whole picture, timed by the frame's index over the video's frame rate. For testing a camera model
 * without a finger (the owner, 2026-12-11), and for recordings made with another app. Nothing of the picture is kept.
 */
internal object VideoFrames {
    /** At most this many frames are read: a camera model takes up to a minute, and 60 s at 60 fps is 3600. */
    private const val MAX_FRAMES = 3600

    fun read(context: Context, uri: Uri): Map<String, List<SensorPrep.Sample>> = MediaMetadataRetriever().let { retriever ->
        try {
            retriever.setDataSource(context, uri)
            val frames = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull()
                ?: throw IllegalArgumentException("This video does not say how many frames it has")
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            require(frames >= 2) { "This video has too few frames" }
            // Frame times from the frame rate the container states, else from the duration over the frame count.
            val fps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toDoubleOrNull()?.takeIf { it > 0 }
                ?: durationMs?.takeIf { it > 0 }?.let { frames * 1000.0 / it }
                ?: throw IllegalArgumentException("This video does not say its frame rate")
            val count = minOf(frames, MAX_FRAMES)
            val samples = ArrayList<SensorPrep.Sample>(count)
            var index = 0
            while (index < count) {
                val batch = minOf(64, count - index)
                val bitmaps = retriever.getFramesAtIndex(index, batch)
                bitmaps.forEachIndexed { k, bitmap ->
                    val (red, green, blue) = mean(bitmap)
                    samples += SensorPrep.Sample(((index + k) * 1_000_000_000.0 / fps).toLong(), red, green, blue)
                    bitmap.recycle()
                }
                index += batch
            }
            mapOf(CameraRecorder.SENSOR to samples)
        } finally {
            retriever.release()
        }
    }

    /** The mean red, green and blue of a frame, on 0..255 as the live camera's means are. */
    private fun mean(bitmap: Bitmap): Triple<Float, Float, Float> {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        var r = 0L; var g = 0L; var b = 0L
        for (p in pixels) { r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF }
        val n = pixels.size.toFloat()
        return Triple(r / n, g / n, b / n)
    }
}
