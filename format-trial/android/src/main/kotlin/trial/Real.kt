package trial

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.system.measureNanoTime

fun ms(nanos: Long) = "%.1f".format(nanos / 1e6)

interface DFormat {
    val name: String; val ext: String
    fun write(file: File, t: LongArray, v: DoubleArray)
    fun read(file: File): Pair<Int, Double>
    /** Every row as stored, in file order. */
    fun rows(file: File): Pair<LongArray, DoubleArray>
    /** Add rows to an existing file as they are, whatever their times. */
    fun appendRows(file: File, t: LongArray, v: DoubleArray)
}

/** DIR holds NAME.t.bin (int64 epoch ms, little-endian) and NAME.v.bin (float64) per track, written by the Python step. */
fun real(names: List<String>, load: (String) -> ByteArray, out: File, formats: List<DFormat>, println: (String) -> Unit) {
    out.deleteRecursively(); out.mkdirs()
    val tracks = names.filter { it.endsWith(".t.bin") }.map { it.removeSuffix(".t.bin") }.sorted().associateWith { id ->
        val tb = ByteBuffer.wrap(load("$id.t.bin")).order(ByteOrder.LITTLE_ENDIAN).asLongBuffer()
        val vb = ByteBuffer.wrap(load("$id.v.bin")).order(ByteOrder.LITTLE_ENDIAN).asDoubleBuffer()
        LongArray(tb.remaining()).also { tb.get(it) } to DoubleArray(vb.remaining()).also { vb.get(it) }
    }
    val rows = tracks.values.sumOf { it.first.size }
    println("tracks=${tracks.size} rows=$rows span_days=${tracks.values.maxOf { it.first.last() } / 86_400_000 - tracks.values.minOf { it.first.first() } / 86_400_000}")
    val month = 30L * 86_400_000
    println("layout\tformat\tfiles\tbytes\tbytes_per_row\twrite_ms\tread_everything_ms\tread_one_month_all_tracks_ms\tread_glucose_all_years_ms\tcheck")
    for (layout in listOf("one file per track", "one file per track per month")) for (f in formats) {
        val base = File(out, "${layout.replace(' ', '_')}/${f.ext}")
        // Split each track into its files once, outside the timings.
        val parts = tracks.mapValues { (_, tv) ->
            if (layout == "one file per track") listOf(0L to tv) else tv.first.indices.groupBy { tv.first[it] / month }.map { (m, idx) ->
                m to (LongArray(idx.size) { tv.first[idx[it]] } to DoubleArray(idx.size) { tv.second[idx[it]] }) }
        }
        fun file(id: String, m: Long) = File(base, "$id/$m.${f.ext}").apply { parentFile.mkdirs() }
        try {
            File(base, "warm.${f.ext}").let { w -> w.parentFile.mkdirs(); val p = tracks.values.first(); f.write(w, p.first.copyOf(500), p.second.copyOf(500)); f.read(w); w.delete(); File(w.parent, "." + w.name + ".crc").delete() }
            val write = measureNanoTime { parts.forEach { (id, ps) -> ps.forEach { (m, tv) -> f.write(file(id, m), tv.first, tv.second) } } }
            val files = base.walkTopDown().filter { it.isFile && it.name.endsWith("." + f.ext) }.toList()
            val bytes = files.sumOf { it.length() }
            var n = 0; var sum = 0.0
            val readAll = measureNanoTime { parts.forEach { (id, ps) -> ps.forEach { (m, _) -> val r = f.read(file(id, m)); n += r.first; sum += r.second } } }
            val want = tracks.values.sumOf { it.second.sum() }
            val midMonth = parts.getValue("glucose").let { it[it.size / 2].first }
            val oneMonth = if (layout == "one file per track") -1L else measureNanoTime { parts.forEach { (id, ps) -> if (ps.any { it.first == midMonth }) f.read(file(id, midMonth)) } }
            val glucose = measureNanoTime { parts.getValue("glucose").forEach { (m, _) -> f.read(file("glucose", m)) } }
            val ok = n == rows && Math.abs(sum - want) < 1e-6 * Math.abs(want)
            println("$layout\t${f.name}\t${files.size}\t$bytes\t${"%.2f".format(bytes.toDouble() / rows)}\t${ms(write)}\t${ms(readAll)}\t${if (oneMonth < 0) "-" else ms(oneMonth)}\t${ms(glucose)}\t${if (ok) "ok" else "MISMATCH n=$n/$rows"}")
        } catch (e: Throwable) { println("$layout\t${f.name}\tFAILED: ${e::class.simpleName}: ${e.message?.take(200)}") }
    }
}
