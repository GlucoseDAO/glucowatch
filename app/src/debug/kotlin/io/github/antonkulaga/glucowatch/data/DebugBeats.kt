package io.github.antonkulaga.glucowatch.data

import android.content.Context
import android.util.Log
import glucowatch.core.link.BeatInterval
import io.github.antonkulaga.glucowatch.extras.NightBeats
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Development only: synthetic beat intervals for the link path on emulators, which have no Samsung Health Platform
 * (D43). `adb shell run-as io.github.antonkulaga.glucowatch touch files/debug-beats` asks for one; the next sync
 * with the paired phone queues an hour of beats ending now, seals it and sends it like a recorded night, and the
 * request file goes. The phone keeps it as `beat_interval` rows of the source "watch".
 */
object DebugBeats {
    fun seed(context: Context, now: Long = System.currentTimeMillis()) {
        val request = context.filesDir.resolve("debug-beats")
        if (!request.isFile) return
        request.delete()
        val random = Random(now)
        val ibis = ArrayList<Int>()
        var span = 0L
        // About 62 a minute, with breathing (a 4 s wave) and some noise: an RMSSD in the 30s.
        while (span < 3_600_000L) {
            val ibi = (965 + 35 * sin(2 * PI * span / 4_000.0) + random.nextInt(-20, 21)).toInt()
            ibis += ibi; span += ibi
        }
        var t = now - span
        val beats = ibis.map { t += it; BeatInterval(t, it) }
        NightBeats.append(context, beats)
        NightBeats.seal(context)
        Log.i("GlucoBeats", "Queued ${beats.size} synthetic beats")
    }
}
