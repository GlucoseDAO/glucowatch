package trial

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import java.io.File
import kotlin.system.measureNanoTime

interface Format {
    val name: String
    val ext: String
    fun write(file: File, t: LongArray, v: IntArray)
    fun read(file: File): Pair<Int, Long>
    fun append(file: File, t: Long, v: Int)
}

/** Writes 30 days of minute heart rate as day files, reads them back, appends a row, and logs one TRIAL line. */
class TrialActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = TextView(this).apply { textSize = 16f; setPadding(40, 120, 40, 40); text = "running" }
        setContentView(view)
        Thread {
            val line = runCatching { run(FORMAT) }.getOrElse { e ->
                Log.e("TRIAL", "failed", e)
                "TRIAL ${FORMAT?.name ?: "none"} FAILED ${e::class.java.name}: ${e.message?.take(300)} | cause: ${e.cause?.let { it::class.java.name + ": " + it.message?.take(200) }}"
            }
            Log.i("TRIAL", line); runOnUiThread { view.text = line }
            // The real record, when the build packed its tracks as assets (-PtrialAssets=DIR holding tracks-bin/).
            val names = assets.list("tracks-bin").orEmpty().toList()
            val d = DFORMAT
            if (d != null && names.isNotEmpty()) runCatching {
                real(names, { assets.open("tracks-bin/$it").use { s -> s.readBytes() } }, File(filesDir, "real-${d.ext}"), listOf(d)) { Log.i("TRIAL", "REAL $it") }
            }.onFailure { Log.e("TRIAL", "real failed", it); Log.i("TRIAL", "REAL FAILED ${it::class.java.name}: ${it.message?.take(200)}") }
            if (assets.list("ppg-bin").orEmpty().isNotEmpty()) runCatching {
                dense({ assets.open("ppg-bin/$it").use { s -> s.readBytes() } }, File(filesDir, "dense")) { Log.i("TRIAL", "DENSE $it") }
            }.onFailure { Log.e("TRIAL", "dense failed", it); Log.i("TRIAL", "DENSE FAILED ${it::class.java.name}: ${it.message?.take(200)}") }
            Log.i("TRIAL", "REAL END")
        }.start()
    }

    private fun run(f: Format?): String {
        if (f == null) return "TRIAL none ok baseline"
        val dir = File(filesDir, "trial-${f.ext}").apply { deleteRecursively(); mkdirs() }
        val rnd = java.util.Random(7); var h = 62.0; val start = 1_767_225_600_000L
        val days = (0 until 30).map { d -> LongArray(1440) { start + d * 86_400_000L + it * 60_000L } to IntArray(1440) { h = (h + rnd.nextGaussian() * 2).coerceIn(45.0, 150.0); h.toInt() } }
        fun file(d: Int) = File(dir, "day-$d.${f.ext}")
        val write = measureNanoTime { days.forEachIndexed { d, tv -> f.write(file(d), tv.first, tv.second) } }
        var n = 0; var sum = 0L
        val read = measureNanoTime { days.indices.forEach { d -> val r = f.read(file(d)); n += r.first; sum += r.second } }
        val want = days.sumOf { tv -> tv.second.indices.sumOf { tv.second[it] + tv.first[it] % 1000 } }
        val append = measureNanoTime { f.append(file(29), days[29].first.last() + 1000, 77) }
        val after = f.read(file(29)).first
        val bytes = dir.listFiles()!!.filter { it.name.endsWith(f.ext) }.sumOf { it.length() }
        val ok = n == 43_200 && sum == want && after == 1441
        return "TRIAL ${f.name} ${if (ok) "ok" else "MISMATCH n=$n after=$after"} rows=$n bytes=$bytes write_ms=${write / 1_000_000} read_ms=${read / 1_000_000} append_ms=${"%.1f".format(append / 1e6)} sdk=${android.os.Build.VERSION.SDK_INT}"
    }
}
