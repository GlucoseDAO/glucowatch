package trial

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.system.measureNanoTime

/**
 * One day of a 25 Hz signal (2,160,000 samples) in hourly files: as decimals, and as whole-number counts the way
 * a sensor gives them. Size, time to write the day, to read one hour, and to read a 5-second and a 10-minute
 * window (with the format's own time filter where it has one, else by reading the hour).
 */
fun dense(load: (String) -> ByteArray, out: File, println: (String) -> Unit) {
    out.deleteRecursively(); out.mkdirs()
    fun longs(n: String) = ByteBuffer.wrap(load(n)).order(ByteOrder.LITTLE_ENDIAN).asLongBuffer().let { b -> LongArray(b.remaining()).also { b.get(it) } }
    fun doubles(n: String) = ByteBuffer.wrap(load(n)).order(ByteOrder.LITTLE_ENDIAN).asDoubleBuffer().let { b -> DoubleArray(b.remaining()).also { b.get(it) } }
    val t = longs("ppg.t.bin"); val hour = 3_600_000L; val first = t[0]
    val hours = (0 until 24).map { h -> val a = (h * 90_000); a until (a + 90_000) }
    println("dense samples=${t.size} hours=${hours.size}")
    println("variant\tformat\tfiles\tbytes_day\tbytes_per_sample\twrite_day_ms\tread_one_hour_ms\tread_5s_ms\tread_10min_ms\tcheck")
    val d = DFORMAT; val f = FORMAT
    if (d != null) runCatching {
        val v = doubles("ppg.v.bin"); val dir = File(out, "decimal").apply { mkdirs() }
        fun file(h: Int) = File(dir, "h$h.${d.ext}")
        val write = measureNanoTime { hours.forEachIndexed { h, r -> d.write(file(h), t.copyOfRange(r.first, r.last + 1), v.copyOfRange(r.first, r.last + 1)) } }
        val bytes = dir.listFiles()!!.filter { it.name.endsWith(d.ext) }.sumOf { it.length() }
        var got = 0 to 0.0; val oneHour = measureNanoTime { got = d.read(file(12)) }
        val w0 = first + 12 * hour + 600_000
        fun window(ms: Long): Long = measureNanoTime { WINDOW?.invoke(file(12), w0, w0 + ms) ?: d.rows(file(12)).first.count { it >= w0 && it < w0 + ms } }
        window(5_000); val w5 = window(5_000); val w600 = window(600_000)
        val ok = got.first == 90_000 && Math.abs(got.second - v.copyOfRange(12 * 90_000, 13 * 90_000).sum()) < 1e-3
        println("decimals\t${d.name}${if (WINDOW != null) " (time filter)" else ""}\t24\t$bytes\t${"%.2f".format(bytes / 2_160_000.0)}\t${ms(write)}\t${ms(oneHour)}\t${ms(w5)}\t${ms(w600)}\t${if (ok) "ok" else "MISMATCH ${got.first}"}")
    }.onFailure { println("decimals\tFAILED ${it::class.java.simpleName}: ${it.message?.take(160)}") }
    if (f != null) runCatching {
        val c = doubles("ppg_counts.v.bin"); val dir = File(out, "counts").apply { mkdirs() }
        fun file(h: Int) = File(dir, "h$h.${f.ext}")
        val write = measureNanoTime { hours.forEachIndexed { h, r -> f.write(file(h), t.copyOfRange(r.first, r.last + 1), IntArray(90_000) { c[r.first + it].toInt() }) } }
        val bytes = dir.listFiles()!!.filter { it.name.endsWith(f.ext) }.sumOf { it.length() }
        var got = 0 to 0L; val oneHour = measureNanoTime { got = f.read(file(12)) }
        println("whole-number counts\t${f.name}\t24\t$bytes\t${"%.2f".format(bytes / 2_160_000.0)}\t${ms(write)}\t${ms(oneHour)}\t-\t-\t${if (got.first == 90_000) "ok" else "MISMATCH ${got.first}"}")
    }.onFailure { println("counts\tFAILED ${it::class.java.simpleName}: ${it.message?.take(160)}") }
}
