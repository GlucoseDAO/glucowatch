package trial

import java.io.File
import kotlin.system.measureNanoTime

/**
 * A batch re-import: the phone holds 100 one-hour workouts of heart rate, one sample a second, in one track file.
 * The same archive is imported again, as a Strava export would be: 60 workouts unchanged, 20 with corrected values,
 * 20 trimmed (their last ten minutes removed by the person), and 20 new ones. Two ways to take the batch in:
 * row by row (latest arrival wins at each time), and workout by workout (a re-imported workout retires every row
 * the old one had). Each is checked against the truth.
 */
fun batch(out: File) {
    out.deleteRecursively(); out.mkdirs()
    val rnd = java.util.Random(11); val day = 86_400_000L; val start = 1_767_225_600_000L
    data class Workout(val id: Int, val t: LongArray, val v: DoubleArray)
    fun make(id: Int, seconds: Int = 3600): Workout { var h = 110.0
        return Workout(id, LongArray(seconds) { start + id * 3 * day + 61_200_000L + it * 1000L }, DoubleArray(seconds) { h = (h + rnd.nextGaussian() * 1.2).coerceIn(80.0, 190.0); Math.rint(h) }) }
    val old = (0 until 100).map { make(it) }
    val again = old.map { w -> when {
        w.id in 60 until 80 -> Workout(w.id, w.t, DoubleArray(w.v.size) { w.v[it] + 3.0 })          // corrected
        w.id in 80 until 100 -> Workout(w.id, w.t.copyOf(3000), w.v.copyOf(3000))                    // trimmed
        else -> w } } + (100 until 120).map { make(it) }                                            // new
    fun flat(ws: List<Workout>) = ws.sortedBy { it.t[0] }.let { s -> s.flatMap { it.t.asList() }.toLongArray() to s.flatMap { it.v.asList() }.toDoubleArray() }
    val (oldT, oldV) = flat(old); val (newT, newV) = flat(again); val (truthT, truthV) = flat(again)
    println("stored_rows=${oldT.size} batch_rows=${newT.size} truth_rows=${truthT.size} workouts: 60 same, 20 corrected, 20 trimmed, 20 new")

    fun rowMerge(a: Pair<LongArray, DoubleArray>, b: Pair<LongArray, DoubleArray>): Pair<LongArray, DoubleArray> {
        val m = java.util.TreeMap<Long, Double>(); for (i in a.first.indices) m[a.first[i]] = a.second[i]; for (i in b.first.indices) m[b.first[i]] = b.second[i]
        return m.keys.toLongArray() to m.values.toDoubleArray() }
    // What the store would keep beside the track: each imported workout's id and the time span of its rows.
    val spans = old.associate { it.id to (it.t.first()..it.t.last()) }
    fun batchMerge(a: Pair<LongArray, DoubleArray>): Pair<LongArray, DoubleArray> {
        val retire = again.mapNotNull { spans[it.id] }.sortedBy { it.first }
        val keep = a.first.indices.filter { i -> val x = a.first[i]; retire.none { x in it } }
        return rowMerge(LongArray(keep.size) { a.first[keep[it]] } to DoubleArray(keep.size) { a.second[keep[it]] }, newT to newV) }
    fun verdict(r: Pair<LongArray, DoubleArray>): String {
        if (r.first.contentEquals(truthT) && r.second.contentEquals(truthV)) return "correct"
        val truth = truthT.toHashSet(); val ghosts = r.first.count { it !in truth }
        return "WRONG: $ghosts rows that no longer exist are still there, ${r.first.size} rows against ${truthT.size}" }

    println("format\tway\ttake_in_ms\tbytes_before\tbytes_after\tresult")
    for (f in listOf(AvroD, TsFileD, ParquetD)) {
        fun fresh(name: String) = File(out, "$name.${f.ext}").apply { delete() }.also { f.write(it, oldT, oldV) }
        fresh("warm").let { f.rows(it) }
        for ((way, merge) in listOf<Pair<String, (Pair<LongArray, DoubleArray>) -> Pair<LongArray, DoubleArray>>>(
            "row by row, latest wins" to { a -> rowMerge(a, newT to newV) }, "workout by workout, old one retired" to { a -> batchMerge(a) })) {
            try {
                val file = fresh(way.take(3)); val before = file.length()
                val takeIn = measureNanoTime { val m = merge(f.rows(file)); f.write(file, m.first, m.second) }
                println("${f.name}\t$way\t${ms(takeIn)}\t$before\t${file.length()}\t${verdict(f.rows(file))}")
            } catch (e: Throwable) { println("${f.name}\t$way\tFAILED: ${e::class.simpleName}: ${e.message?.take(160)}") }
        }
    }
}
