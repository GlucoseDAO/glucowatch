package glucowatch.core

/**
 * The runs of a forecast model since the last answer to a watch, for the phone's refresh log: how often it really ran and how long, to tell
 * a phone that computes slowly from one that computes twice (Livia's phone took 19 to over 25 s with its screen off, 28 Dec 2026).
 */
class ModelRuns {
    /** [waitedMs] behind another run, [tookMs] by the clock, [cpuMs] of the app's processor time in that while, on [cores] it may use. */
    data class Run(val waitedMs: Long, val tookMs: Long, val cpuMs: Long, val cores: Int, val screenOn: Boolean)

    private val runs = ArrayDeque<Run>()
    private var count = 0

    @Synchronized fun add(run: Run) { count++; runs.addLast(run); while (runs.size > KEPT) runs.removeFirst() }

    /** "; 2 model runs: 21 s (waited 0 s; CPU 9 s; 4 cores; screen off) + 6 s (…)", the last [KEPT] of them; empty without one. Starts anew. */
    @Synchronized fun take(): String {
        if (count == 0) return ""
        val text = "; $count model run${if (count == 1) "" else "s"}: " + runs.joinToString(" + ") {
            "${s(it.tookMs)} (waited ${s(it.waitedMs)}; CPU ${s(it.cpuMs)}; ${it.cores} cores; screen ${if (it.screenOn) "on" else "off"})"
        }
        runs.clear(); count = 0
        return text
    }

    private fun s(ms: Long) = if (ms < 10_000) "${(ms + 50) / 1000}.${(ms + 50) / 100 % 10} s" else "${ms / 1000} s"

    private companion object { const val KEPT = 3 }
}
