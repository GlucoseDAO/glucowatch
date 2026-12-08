package io.github.antonkulaga.glucowatch.phone

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import glucowatch.core.store.Channel
import glucowatch.core.store.DenseRecorder
import glucowatch.core.store.DenseTracks
import glucowatch.core.store.Forecast
import glucowatch.core.store.Forecasts
import glucowatch.core.store.ImportedTrack
import glucowatch.core.store.Kind
import glucowatch.core.store.SegmentSpec
import glucowatch.core.store.Signals
import glucowatch.core.store.StoreTracks
import glucowatch.core.store.TrackGrid
import glucowatch.core.store.TrackImports
import glucowatch.core.store.TrackRow
import glucowatch.core.store.TrackExport
import glucowatch.core.store.TrackStore
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.random.Random

/**
 * Debug only: runs the track store on this device with a simulated week of every channel and shows one line
 * per check, pass or fail, with timings and the bytes on disk. Nothing here is real data; the store lives in
 * its own folder, removed before each run. Started from the launcher of a debug build or by
 * `adb shell am start -n <package>/.StoreCheckActivity`; every line also goes to the log under the tag StoreCheck.
 */
class StoreCheckActivity : Activity() {
    private lateinit var text: TextView
    private val lines = StringBuilder()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        text = TextView(this).apply { setPadding(24, 24, 24, 24); textSize = 12f; setTextIsSelectable(true) }
        setContentView(ScrollView(this).apply { addView(text) })
        // One run per process: a second start of the screen shows the first run's lines instead of starting
        // another, which would share the device and could pass or fail for reasons of its own.
        if (!started.compareAndSet(false, true)) { say("Store check: already ran in this process; see the lines above in the log"); return }
        say("Store check: simulated data only")
        thread(name = "store-check") {
            // Each run in a folder of its own; older runs are removed first.
            val parent = filesDir.resolve("store-check")
            parent.listFiles()?.forEach { it.deleteRecursively() }
            val folder = parent.resolve("run-${System.currentTimeMillis()}")
            val passed = try { StoreCheck(folder, ::say).run() } catch (e: Throwable) {
                say("FAIL unexpected ${e.javaClass.simpleName}: ${e.message}"); Log.e(TAG, "store check", e); false
            }
            say(if (passed) "ALL PASSED" else "SOME FAILED")
        }
    }

    private fun say(line: String) {
        Log.i(TAG, line)
        runOnUiThread { lines.append(line).append('\n'); text.text = lines }
    }

    companion object {
        const val TAG = "StoreCheck"
        private val started = java.util.concurrent.atomic.AtomicBoolean(false)
    }
}

/** The checks themselves, with no Android class in them beyond the folder they are given. */
internal class StoreCheck(private val root: File, private val say: (String) -> Unit) {
    private val minute = 60_000L
    private val five = 5 * minute
    private val day = 24 * 60 * minute
    private val start = 1_764_547_200_000L   // 2025-12-01 00:00 UTC: a fixed week, so every run writes the same data
    private val days = 7
    private val account = "account-check"
    private val body = "body"
    private var failures = 0

    private fun check(name: String, ok: Boolean, detail: String = "") {
        if (!ok) failures++
        say("${if (ok) "PASS" else "FAIL"} $name${if (detail.isEmpty()) "" else ": $detail"}")
    }

    private inline fun <T> timed(block: () -> T): Pair<T, Long> {
        val t0 = System.nanoTime(); val value = block(); return value to (System.nanoTime() - t0) / 1_000_000
    }

    private fun bytes() = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun run(): Boolean {
        root.deleteRecursively()
        val random = Random(20261208)
        val (store, openMs) = timed { TrackStore.open(root.toPath()) }
        check("open an empty store", store.generation().sequence == 0L && store.problems().isEmpty(), "$openMs ms")

        // A week of every channel.
        val glucose = (0 until days * 288).map { TrackRow(start + it * five, start + it * five + 20_000, value = 90.0 + 60 * kotlin.math.sin(it / 40.0) + random.nextInt(10)) }
        val basal = (0 until days * 288).map { TrackRow(start + it * five, start + it * five, value = 0.05 + random.nextInt(3) * 0.025) }
        val meals = (0 until days).flatMap { d -> listOf(8, 13, 19).map { h -> start + d * day + h * 60 * minute } }
        val bolus = meals.mapIndexed { i, t -> TrackRow(t, t, value = 2.0 + i % 4, recordId = "b$i") }
        val carbs = meals.map { TrackRow(it, it, value = 30.0 + random.nextInt(50)) }
        val heart = (0 until days * 1440).map { TrackRow(start + it * minute, start + it * minute + 30 * minute, value = 55.0 + random.nextInt(30)) }
        val steps = (0 until days * 144).map { TrackRow(start + it * 10 * minute, start + (it + 1) * 10 * minute, end = start + (it + 1) * 10 * minute, value = random.nextInt(800).toDouble()) }
        val sleep = (0 until days).flatMap { d ->
            val night = start + d * day - 2 * 60 * minute
            listOf("light" to 90, "deep" to 60, "rem" to 40, "awake" to 10, "light" to 140).runningFold(night to ("" to 0)) { (t, _), stage -> t + stage.second * minute to stage }
                .zipWithNext { (t0, _), (t1, stage) -> TrackRow(t0, t1 + 5 * minute, end = t1, label = stage.first) }
        }
        val covered = listOf(TrackRow(start, start + days * day, end = start + days * day))

        val (_, writeMs) = timed {
            fun publish(owner: String, signal: String, source: String, rows: List<TrackRow>, coverage: Boolean = false) {
                val s = Signals[signal]
                val spec = SegmentSpec(owner, signal, source, s.unit, s.shape, "simulated")
                val adds = listOf(store.writeSegment(spec, rows)) + if (coverage) listOf(store.writeSegment(spec.copy(kind = Kind.COVERAGE), covered)) else emptyList()
                store.publish(adds)
            }
            publish(account, "glucose", "dexcom_share", glucose)
            publish(account, "basal_delivered", "carelink", basal)
            publish(account, "bolus", "carelink", bolus, coverage = true)
            publish(account, "carbs", "carelink", carbs, coverage = true)
            publish(body, "heartrate", "health_connect", heart)
            publish(body, "steps", "health_connect", steps, coverage = true)
            publish(body, "sleep_stage", "health_connect", sleep, coverage = true)
        }
        check("write a week of 7 channels", store.generation().segments.size == 11,
            "${glucose.size + basal.size + bolus.size + carbs.size + heart.size + steps.size + sleep.size} rows, $writeMs ms, ${bytes() / 1024} KB on disk")

        // A workout at one sample a second, imported as a member, then the same archive again.
        val workoutStart = start + 2 * day + 17 * 60 * minute
        fun workout(seconds: Int) = listOf(
            ImportedTrack("heartrate", (0 until seconds).map { TrackRow(workoutStart + it * 1000L, 0, value = 120.0 + (it % 300) / 10.0) }),
            ImportedTrack("exercise", listOf(TrackRow(workoutStart, 0, end = workoutStart + seconds * 1000L, label = "Run"))),
        )
        val imports = TrackImports(store)
        val (first, importMs) = timed { imports.member(body, "workout", "w1", "hash-a", "import-1", workout(3600)) }
        check("import a one-hour workout at 1 Hz", first, "3,600 samples, $importMs ms")
        check("the same workout again is skipped", !imports.member(body, "workout", "w1", "hash-a", "import-2", workout(3600)))
        val (changed, reimportMs) = timed { imports.member(body, "workout", "w1", "hash-b", "import-2", workout(3000)) }
        val workoutRows = StoreTracks(store, store.refresh(), setOf(body)).read("heartrate", workoutStart, workoutStart + 2 * 3600_000L, source = "workout").rows
        check("a trimmed workout replaces the old one whole", changed && workoutRows.size == 3000, "${workoutRows.size} samples left, $reimportMs ms")

        // A forecast, kept whole.
        val madeAt = start + 3 * day
        Forecasts.save(store, account, Forecast("check-model", "0000000", madeAt, store.generation().sequence,
            LongArray(24) { madeAt + (it + 1) * five }, DoubleArray(24) { 120.0 + it }))
        val forecasts = Forecasts.load(store, store.generation(), account, madeAt, madeAt + 1)
        check("a forecast reads back whole", forecasts.size == 1 && forecasts[0].values.size == 24 && forecasts[0].values[23] == 143.0)

        // Delete one day of everything for the person, and that day's glucose for the account.
        val deleted = start + 4 * day
        val (removed, deleteMs) = timed {
            imports.delete(body, null, deleted, deleted + day) + imports.delete(account, "glucose", deleted, deleted + day)
        }
        check("delete a day", removed > 0, "$removed rows, $deleteMs ms, ${bytes() / 1024} KB on disk after")

        // Reopen, as after the app was killed, and read the grid.
        val sequence = store.generation().sequence
        val (reopened, reopenMs) = timed { TrackStore.open(root.toPath()) }
        check("reopen finds the same state and no problem",
            reopened.generation().sequence == sequence && reopened.problems().isEmpty(), "commit $sequence, $reopenMs ms")
        val tracks = StoreTracks(reopened, reopened.generation(), setOf(account, body))

        val (fiveMin, gridMs) = timed {
            TrackGrid.align(tracks, listOf(Channel("glucose", five), Channel("bolus", five), Channel("heartrate", five), Channel("sleep_stage", five, exclude = setOf("awake"))),
                start, start + days * day)
        }
        check("grid at 5 minutes, 4 channels, a week", fiveMin.all { it.values.size == days * 288 }, "$gridMs ms")
        val written = glucose.associate { it.time to it.value!! }
        val glucoseColumn = fiveMin[0]
        var compared = 0; var wrong = 0; var keptInDeletedDay = 0
        for (i in glucoseColumn.times.indices) {
            val t = glucoseColumn.times[i]
            // Readings fall on the step boundaries, so the step ending at t holds the reading taken at t.
            val expected = written[t]
            // A deletion is half-open, [deleted, deleted + day); a step is (t - five, t]. Count steps wholly inside it.
            val inDeleted = t - five >= deleted && t < deleted + day
            if (inDeleted) { if (!glucoseColumn.values[i].isNaN()) keptInDeletedDay++; continue }
            if (expected == null) continue
            compared++
            if (abs(glucoseColumn.values[i] - expected) > 1e-9) wrong++
        }
        check("glucose at 5 minutes equals what was written", compared > 1500 && wrong == 0, "$compared steps compared, $wrong differ")
        fun inDeletedDay(column: glucowatch.core.store.Column) =
            column.times.indices.filter { column.times[it] - five >= deleted && column.times[it] < deleted + day }.map { column.values[it] }
        val heartLeft = inDeletedDay(fiveMin[2]).count { !it.isNaN() }
        val sleepLeft = inDeletedDay(fiveMin[3]).count { !it.isNaN() }
        check("the deleted day reads as missing, never as zero", keptInDeletedDay == 0 && heartLeft == 0 && sleepLeft == 0,
            "glucose $keptInDeletedDay, heart rate $heartLeft, sleep $sleepLeft steps left")
        // The person's day was deleted, not the account's insulin: bolus stays whole.
        val bolusSum = fiveMin[1].values.filter { !it.isNaN() }.sum()
        val bolusWritten = bolus.sumOf { it.value!! }
        check("bolus sums to what was written, zero between doses", abs(bolusSum - bolusWritten) < 1e-6 && fiveMin[1].values.count { it == 0.0 } > 1000,
            "%.1f U".format(bolusSum))

        val (oneMin, oneMs) = timed { TrackGrid.align(tracks, listOf(Channel("heartrate", minute)), start, start + day) }
        val heartWritten = heart.filter { it.time < start + day }.associate { it.time to it.value!! }
        val heartWrong = oneMin[0].times.indices.count { i -> heartWritten[oneMin[0].times[i]]?.let { abs(oneMin[0].values[i] - it) > 1e-9 } ?: false }
        check("heart rate at 1 minute equals what was written", heartWrong == 0 && oneMin[0].values.count { !it.isNaN() } >= 1430, "$oneMs ms for a day")

        val sleepShare = fiveMin[3].values.filter { !it.isNaN() }
        check("sleep reads as a share of each step", sleepShare.isNotEmpty() && sleepShare.all { it in 0.0..1.0 } && sleepShare.any { it == 1.0 })

        // Dense signals (step 7): two hours of raw pulse signal and three axes at 25 a second, as a watch records them.
        val hour = 60 * minute
        val denseStart = start + 5 * day
        val samples = 2 * 3600 * 25
        fun pulse(i: Int) = (20_000 + 3_000 * kotlin.math.sin(2 * Math.PI * 1.2 * i / 25.0)).toInt() + (i * 7919) % 101 - 50
        val axes = listOf("accel_x", "accel_y", "accel_z")
        val before = bytes()
        val (_, recordMs) = timed {
            val recorder = DenseRecorder(reopened, body, "watch", mapOf("ppg_green" to 25.0) + axes.associateWith { 25.0 })
            for (i in 0 until samples) {
                val t = denseStart + i * 40L
                recorder.add("ppg_green", t, pulse(i).toDouble())
                axes.forEachIndexed { k, axis -> recorder.add(axis, t, (if (k == 2) 9.81 else 0.0) + 0.01 * (i % 50)) }
            }
            recorder.flush()
        }
        val denseSegments = { reopened.generation().segments.count { it.dense } }
        check("record two hours of pulse signal and three axes at 25 Hz", denseSegments() == 48,
            "${4 * samples} samples in ${denseSegments()} ten-minute chunks, $recordMs ms, ${(bytes() - before) / 1024} KB")
        val dense = DenseTracks(reopened)
        val (merged, mergeMs) = timed { dense.compact(denseStart + 2 * hour) }
        check("merge each finished hour into one segment per signal", merged == 8 && denseSegments() == 8, "$merged segments, $mergeMs ms")
        val pulseBytes = reopened.generation().segments.filter { it.spec.signal == "ppg_green" }.sumOf { it.bytes }
        check("pulse signal under three bytes a sample", pulseBytes < 3L * samples, "%.2f bytes a sample".format(pulseBytes.toDouble() / samples))
        val (window, windowMs) = timed { dense.read(setOf(body), "ppg_green", denseStart + 30 * minute, denseStart + 30 * minute + 5_000) }
        check("a 5-second window reads 125 samples", window.samples.size == 125 && window.samples.rateHz == 25.0, "$windowMs ms")
        val (all, allMs) = timed { dense.read(setOf(body), "ppg_green", denseStart, denseStart + 2 * hour) }
        val pulseWrong = (0 until samples).count { i -> all.samples.times.getOrNull(i) != denseStart + i * 40L || all.samples.values[i] != pulse(i).toDouble() }
        check("two hours of pulse signal equal what was recorded", all.samples.size == samples && pulseWrong == 0, "$pulseWrong differ, $allMs ms")
        val again = TrackStore.open(root.toPath())
        check("reopen after recording finds no problem", again.problems().isEmpty() && again.generation().sequence == reopened.generation().sequence)

        // The Parquet export (step 8): the simulated week and the two dense hours, every signal of the registry.
        val exportDir = File(root.parentFile, "${root.name}-export").also { it.deleteRecursively() }
        val storeBytes = bytes()
        val (export, exportMs) = timed {
            TrackExport(again).export(setOf(account, body), Signals.all.keys.toList(), start, start + days * day, exportDir.toPath())
        }
        val exported = export.files.associateBy { it.path.toFile().relativeTo(exportDir).path.replace(File.separatorChar, '/') }
        val glucoseKept = glucose.count { it.time < deleted || it.time >= deleted + day }
        val pulseRows = export.files.filter { it.signal == "ppg_green" }.sumOf { it.rows }
        val framed = export.files.all { file -> file.path.toFile().readBytes().let { String(it, 0, 4, Charsets.US_ASCII) == "PAR1" && String(it, it.size - 4, 4, Charsets.US_ASCII) == "PAR1" } }
        check("export the week and the dense hours as Parquet", framed && exported["glucose.parquet"]?.rows == glucoseKept.toLong() && pulseRows == samples.toLong(),
            "${export.files.size} files, ${export.rows} rows, ${export.bytes / 1024} KB (store ${storeBytes / 1024} KB), $exportMs ms")
        check("the export leaves the store as it was", bytes() == storeBytes && TrackStore.open(root.toPath()).generation().sequence == again.generation().sequence)
        exportDir.deleteRecursively()

        say("bytes on disk: ${bytes()} (${bytes() / 1024} KB) in ${root.walkTopDown().count { it.isFile }} files")
        return failures == 0
    }
}
