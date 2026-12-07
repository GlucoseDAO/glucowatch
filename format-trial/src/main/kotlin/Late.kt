package trial

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.system.measureNanoTime

/**
 * Data that arrives late: the phone holds a month of glucose with three days missing (it was offline), plus 50
 * readings a provider later corrected. Then the missing days and the corrections arrive. Three ways to take them
 * in, each checked against the true month: the file must end up holding every reading once, corrected, in order.
 */
fun late(dir: File, out: File) {
    out.deleteRecursively(); out.mkdirs()
    val tb = ByteBuffer.wrap(File(dir, "glucose.t.bin").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asLongBuffer()
    val vb = ByteBuffer.wrap(File(dir, "glucose.v.bin").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asDoubleBuffer()
    val allT = LongArray(tb.remaining()).also { tb.get(it) }; val allV = DoubleArray(vb.remaining()).also { vb.get(it) }
    // The last 30 days of the record, times made unique so a correction is told from a reading.
    val end = allT.last(); val from = end - 30L * 86_400_000
    val idx = allT.indices.filter { allT[it] > from }.distinctBy { allT[it] }
    val t = LongArray(idx.size) { allT[idx[it]] }; val truth = DoubleArray(idx.size) { allV[idx[it]] }
    val gapFrom = from + 12L * 86_400_000; val gapTo = gapFrom + 3L * 86_400_000
    val gap = t.indices.filter { t[it] in gapFrom until gapTo }
    val corrected = t.indices.filter { t[it] < gapFrom }.filterIndexed { i, _ -> i % 60 == 7 }.take(50)
    val have = t.indices.filter { it !in gap.toSet() }
    val firstT = LongArray(have.size) { t[have[it]] }
    val firstV = DoubleArray(have.size) { if (have[it] in corrected) truth[have[it]] + 9.0 else truth[have[it]] } // the uncorrected values
    val lateIdx = (gap + corrected).sorted()
    val lateT = LongArray(lateIdx.size) { t[lateIdx[it]] }; val lateV = DoubleArray(lateIdx.size) { truth[lateIdx[it]] }
    println("month_rows=${t.size} on_phone_first=${firstT.size} arrive_late=${gap.size} corrections=${corrected.size}")

    /** Later rows win over earlier ones at the same time; the result is in time order. */
    fun merge(parts: List<Pair<LongArray, DoubleArray>>): Pair<LongArray, DoubleArray> {
        val m = java.util.TreeMap<Long, Double>(); parts.forEach { (pt, pv) -> for (i in pt.indices) m[pt[i]] = pv[i] }
        return m.keys.toLongArray() to m.values.toDoubleArray()
    }
    fun right(r: Pair<LongArray, DoubleArray>) = r.first.contentEquals(t) && r.second.contentEquals(truth)
    fun inOrder(r: Pair<LongArray, DoubleArray>) = (1 until r.first.size).all { r.first[it] > r.first[it - 1] }

    println("format\tway\ttake_in_ms\tread_merged_ms\tbytes_after\tresult")
    for (f in listOf(AvroD, TsFileD, ParquetD)) {
        fun fresh(name: String) = File(out, "${f.ext}/$name.${f.ext}").apply { parentFile.mkdirs(); delete() }.also { f.write(it, firstT, firstV) }
        fresh("warm").let { f.rows(it) }
        // 1. Rewrite: read the month, merge, write it again.
        run {
            val file = fresh("rewrite")
            val takeIn = measureNanoTime { val m = merge(listOf(f.rows(file), lateT to lateV)); f.write(file, m.first, m.second) }
            var r = f.rows(file); val read = measureNanoTime { r = f.rows(file) }
            println("${f.name}\trewrite the month\t${ms(takeIn)}\t${ms(read)}\t${file.length()}\t${if (right(r)) "correct, in order" else "WRONG"}")
        }
        // 2. A second file beside it, merged whenever the month is read.
        run {
            val file = fresh("side"); val side = File(file.path.replace(".${f.ext}", ".late.${f.ext}"))
            val takeIn = measureNanoTime { f.write(side, lateT, lateV) }
            var r = merge(listOf(f.rows(file), f.rows(side))); val read = measureNanoTime { r = merge(listOf(f.rows(file), f.rows(side))) }
            println("${f.name}\tkeep a second file, merge on read\t${ms(takeIn)}\t${ms(read)}\t${file.length() + side.length()}\t${if (right(r)) "correct after merge" else "WRONG"}")
        }
        // 3. Append the late rows to the same file and see what the format does with them.
        run {
            val file = fresh("append")
            try {
                val takeIn = measureNanoTime { f.appendRows(file, lateT, lateV) }
                var raw = f.rows(file); val read = measureNanoTime { raw = f.rows(file) }
                val merged = merge(listOf(raw))
                val what = when {
                    right(raw) -> "correct, in order, with no work of ours"
                    right(merged) -> "every row is there, ${if (inOrder(raw)) "in order" else "out of order"}, ${raw.first.size - t.size} duplicate times: correct only after our own merge on read"
                    else -> "WRONG even after a merge: rows=${raw.first.size} want=${t.size}"
                }
                println("${f.name}\tappend to the same file\t${ms(takeIn)}\t${ms(read)}\t${file.length()}\t$what")
            } catch (e: Throwable) {
                println("${f.name}\tappend to the same file\t-\t-\t-\trefused: ${e::class.simpleName}: ${(e.message ?: e.cause?.message)?.take(160)}")
            }
        }
    }
}
