package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import glucowatch.core.anymodel.SensorPrep

/**
 * A video of a fingertip over a lens, turned into the recording a camera model takes: per frame the mean red, green and
 * blue of the whole picture, at the frame's own presentation time. For testing a camera model without a finger (the
 * owner, 2026-12-11), and for recordings made with another app. Nothing of the picture is kept.
 */
internal object VideoFrames {
    /** At most this many frames are read: a camera model takes up to a minute, and 60 s at 60 fps is 3600. */
    private const val MAX_FRAMES = 3600

    /**
     * [active] is asked before every frame: once it says no, the import was cancelled (a live recording started, the
     * screen closed), and reading stops with a [kotlinx.coroutines.CancellationException] instead of decoding the rest.
     */
    fun read(context: Context, uri: Uri, active: () -> Boolean = { true }): Map<String, List<SensorPrep.Sample>> {
        val times = presentationTimesUs(context, uri)
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val frames = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull()
                ?: throw IllegalArgumentException("This video does not say how many frames it has")
            require(frames >= 2) { "This video has too few frames" }
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            // Frame times from the container's own timestamps; a constant rate only when they cannot be read.
            val fps = durationMs?.takeIf { it > 0 }?.let { frames * 1000.0 / it }
            if (times.size != frames && fps == null) throw IllegalArgumentException("This video does not say when its frames were taken")
            val count = minOf(frames, MAX_FRAMES)
            val samples = ArrayList<SensorPrep.Sample>(count)
            // One frame at a time, recycled at once: a batch of full-size frames would not fit in memory.
            for (index in 0 until count) {
                if (!active()) throw kotlinx.coroutines.CancellationException("The video import was cancelled")
                val bitmap = retriever.getFrameAtIndex(index)
                    ?: throw IllegalArgumentException("The video could not be decoded after frame $index of $frames")
                try {
                    val (red, green, blue) = mean(bitmap)
                    val ns = if (times.size == frames) (times[index] - times[0]) * 1000L else (index * 1_000_000_000.0 / fps!!).toLong()
                    samples += SensorPrep.Sample(ns, red, green, blue)
                } finally { bitmap.recycle() }
            }
            return mapOf(CameraRecorder.SENSOR to samples)
        } finally {
            retriever.release()
        }
    }

    /** The video track's frame times in display order, in microseconds; empty when they cannot be read. */
    private fun presentationTimesUs(context: Context, uri: Uri): List<Long> = runCatching {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: return@runCatching emptyList()
            extractor.selectTrack(track)
            val times = ArrayList<Long>()
            while (times.size <= MAX_FRAMES * 2) {
                val t = extractor.sampleTime
                if (t < 0) break
                times += t
                if (!extractor.advance()) break
            }
            times.sorted()
        } finally { extractor.release() }
    }.getOrDefault(emptyList())

    /** The mean red, green and blue of a frame, on 0..255 as the live camera's means are; every other pixel is plenty. */
    private fun mean(bitmap: Bitmap): Triple<Float, Float, Float> {
        val row = IntArray(bitmap.width)
        var r = 0L; var g = 0L; var b = 0L; var n = 0L
        for (y in 0 until bitmap.height step 2) {
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            for (x in row.indices step 2) { val p = row[x]; r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF; n++ }
        }
        return Triple(r.toFloat() / n, g.toFloat() / n, b.toFloat() / n)
    }
}
