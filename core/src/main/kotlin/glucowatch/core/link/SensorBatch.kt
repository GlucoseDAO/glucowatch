package glucowatch.core.link

import java.io.DataInputStream
import java.io.DataOutputStream

/** One heartbeat: [tMs] is when the beat ended (ms since the epoch), [ibiMs] the interval since the beat before it. */
data class BeatInterval(val tMs: Long, val ibiMs: Int)

/**
 * What a watch recorded and sends the phone in one [PhoneLink.SENSOR] request (D43). Only [KIND_BEATS] for now; the
 * kind is a word so that a later kind (raw PPG) is a new word, and a phone that does not know it refuses the batch
 * and the watch keeps it. [id] is the watch's own name for the batch, the same on every resend, so the phone keeps a
 * batch once however often it comes. [measured] says whether every beat time was measured, or (false) estimated from
 * the intervals, as `docs/watch-link.md`'s `time_quality` does.
 */
class SensorBatch(val id: String, val kind: String, val measured: Boolean, val beats: List<BeatInterval>) {
    init {
        require(id.isNotEmpty() && id.length <= ID_MAX && id.all { it.isLetterOrDigit() || it in "-_." }) { "A batch id of 1 to $ID_MAX letters, digits, '-', '_' or '.'" }
        require(kind.isNotEmpty() && kind.length <= 32) { "A kind of 1 to 32 characters" }
        require(beats.size in 1..MAX_BEATS) { "A batch of 1 to $MAX_BEATS beats" }
        require(beats.all { it.ibiMs in 1..10_000 }) { "Beat intervals of 1 to 10000 ms" }
        require(beats.zipWithNext().all { (a, b) -> b.tMs > a.tMs }) { "Beat times strictly increasing" }
    }

    /** From the start of the first beat to the end of the last. */
    val spanMs: Long get() = beats.last().tMs - beats.first().tMs + beats.first().ibiMs

    companion object {
        const val KIND_BEATS = "beat_intervals"
        const val ID_MAX = 64

        /**
         * 12 bytes a beat: 50 000 beats (about 12 hours at 70 a minute) make a 600 kB body, well inside the link's
         * [PhoneLink.MAX_MESSAGE] of 1 MiB after the challenge and the seal. A watch sends smaller batches anyway.
         */
        const val MAX_BEATS = 50_000
    }
}

internal fun DataOutputStream.writeSensorBatch(b: SensorBatch) {
    writeText(b.id)
    writeText(b.kind)
    writeBoolean(b.measured)
    writeInt(b.beats.size)
    b.beats.forEach { writeLong(it.tMs); writeInt(it.ibiMs) }
}

/** Reads a batch; a body that breaks [SensorBatch]'s rules is a [LinkException], never kept in part. */
internal fun DataInputStream.readSensorBatch(): SensorBatch {
    val id = readText()
    val kind = readText()
    val measured = readBoolean()
    val count = readInt()
    if (count !in 1..SensorBatch.MAX_BEATS) throw LinkException("The watch sent a batch of $count beats")
    val beats = List(count) { BeatInterval(readLong(), readInt()) }
    return try { SensorBatch(id, kind, measured, beats) } catch (e: IllegalArgumentException) { throw LinkException("The watch sent a wrong batch: ${e.message}") }
}
