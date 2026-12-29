package glucowatch.core

import glucowatch.core.hrv.Beat
import glucowatch.core.hrv.HrvRules
import glucowatch.core.hrv.NightClock
import glucowatch.core.hrv.NightHrvs
import java.time.LocalDate
import java.time.ZoneId

/**
 * What a watch or a health app measured beside heart rate, as rows of a combined report's CSV (Livia, 2026-12-29: "add other info such as
 * data from watch and strava"). Each row names where it came from, and none of it is a sensor's or a pump's: a day's coverage never counts it.
 */
object BodyRows {
    const val HRV = "hrv_rmssd"
    const val RESTING = "resting_heart_rate"
    const val STEPS = "steps"

    fun steps(bins: List<StepBin>, source: String = "health_connect"): List<ExportRow> = bins.filter { it.count > 0 }
        .map { ExportRow(it.startMillis, source, STEPS, value = it.count.toDouble(), valueUnit = "steps", durationMin = MyViewSeries.BIN_MS / 60_000.0) }

    /** Values a health app worked out itself. */
    fun ready(kind: String, source: String, values: List<Pair<Long, Double>>): List<ExportRow> = values.filter { (_, v) -> v.isFinite() && v > 0 }
        .map { (at, v) -> ExportRow(at, source, kind, value = v, valueUnit = if (kind == RESTING) "bpm" else "ms") }

    /** The watch's beats of one night, by the morning card's own windows; the beats themselves, some 30,000 a night, stay on the phone. */
    fun beats(source: String, beats: List<Beat>, morning: LocalDate, zone: ZoneId, clock: NightClock = NightClock(), rules: HrvRules = HrvRules()): List<ExportRow> =
        NightHrvs.night(beats, morning, zone, clock, rules = rules).windows.mapNotNull { w ->
            w.rmssd?.takeIf { it.isFinite() }?.let { ExportRow(w.start, source, HRV, value = Math.round(it * 10) / 10.0, valueUnit = "ms", durationMin = rules.windowMinutes.toDouble(), detail = "Worked out from the watch's beats") }
        }

    /** What the finished report says it holds of these; empty when there is none. */
    fun words(heart: List<HeartSample>, rows: List<ExportRow>): String {
        val held = listOfNotNull("heart rate".takeIf { heart.isNotEmpty() }, "steps".takeIf { rows.any { it.kind == STEPS } },
            "heart rate variability".takeIf { rows.any { it.kind == HRV } }, "resting heart rate".takeIf { rows.any { it.kind == RESTING } })
        return if (held.isEmpty()) "" else "From the watch and health apps, in the CSV: ${held.joinToString(", ")}."
    }
}
