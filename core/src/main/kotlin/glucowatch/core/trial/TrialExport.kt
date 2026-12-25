package glucowatch.core.trial

import glucowatch.core.csvField
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

/**
 * A trial's records as one CSV file for the host's analysis: everyone's readings, guesses with their scores, answers
 * and consent, one row for each thing that happened. People appear by the made-up id the server holds, never by name.
 */
object TrialExport {
    const val HEADER = "trial,person,consent,kind,name,unit,time_utc,value,answer,guess_made_utc,guess,truth,error,no_change_error,asked_for_utc"
    const val READING = "reading"
    const val GUESS = "guess"
    const val ANSWER = "answer"
    const val CONSENT = "consent"

    /** How many rows are asked for at once: under the 10,000 IoTDB's REST service gives by default. */
    const val PAGE = 5_000
    /** What a row can hold, by the names of [TrialLayout]. */
    val SERIES = listOf(TrialLayout.VALUE, TrialLayout.GUESS, TrialLayout.GUESS_MADE, TrialLayout.TRUTH, TrialLayout.ERROR, TrialLayout.BASE_ERROR,
        TrialLayout.ASKED_FOR, TrialLayout.GIVEN)

    /**
     * Reads [trial] from [backend] and writes it to [out]; gives the number of rows. A failure on the way is thrown, so
     * that a file cut short is never taken for the whole trial.
     *
     * `consent` is the person's latest word, "agreed" or "withdrawn", on every row of theirs: a person who withdrew is
     * still in the file, marked, until the host deletes their branch.
     */
    fun write(backend: TrialBackend, trial: TrialProtocol, out: Appendable): Int {
        out.append(HEADER).append('\n')
        var count = 0
        val units = trial.tracks.associate { it.track to it.unit } + trial.tasks.associate { it.id to it.unit }
        val tasks = trial.tasks.associateBy { it.id }
        val short = trial.id.take(12)
        backend.devices(trial.id).groupBy({ it.first }, { it.second }).toSortedMap().forEach { (person, devices) ->
            val consents = if (TrialLayout.CONSENT in devices) all(backend, trial.id, person, TrialLayout.CONSENT).filter { it.values[TrialLayout.GIVEN] != null } else emptyList()
            fun word(row: TrialRow?) = row?.let { if (it.values[TrialLayout.GIVEN] == 1.0) "agreed" else "withdrawn" }.orEmpty()
            val consent = word(consents.lastOrNull())
            fun line(kind: String, name: String, timeMs: Long, value: Double? = null, answer: String = "", row: TrialRow? = null) {
                val cells = listOf(short, person, consent, kind, name, csvField(units[name].orEmpty()), time(timeMs), number(value), csvField(answer),
                    row?.values?.get(TrialLayout.GUESS_MADE)?.let { time(it.toLong()) }.orEmpty(),
                    number(row?.values?.get(TrialLayout.GUESS)), number(row?.values?.get(TrialLayout.TRUTH)), number(row?.values?.get(TrialLayout.ERROR)),
                    number(row?.values?.get(TrialLayout.BASE_ERROR)), row?.values?.get(TrialLayout.ASKED_FOR)?.let { time(it.toLong()) }.orEmpty())
                out.append(cells.joinToString(",")).append('\n'); count++
            }
            consents.forEach { line(CONSENT, "", it.timeMs, answer = word(it)) }
            devices.filter { it !in TrialLayout.RESERVED }.sorted().forEach { device ->
                val task = tasks[device]
                all(backend, trial.id, person, device).forEach { row ->
                    val value = row.values[TrialLayout.VALUE]
                    if (task != null) { if (value != null) line(ANSWER, device, row.timeMs, value, task.choices.getOrNull(value.toInt()).orEmpty(), row) }
                    else {
                        // A reading and a point of a guess can fall on the same moment: each has its own row.
                        if (value != null) line(READING, device, row.timeMs, value)
                        if (row.values[TrialLayout.GUESS] != null || row.values[TrialLayout.ERROR] != null) line(GUESS, device, row.timeMs, row = row)
                    }
                }
            }
        }
        return count
    }

    /** Every row of one device, oldest first, read page by page. */
    private fun all(backend: TrialBackend, trialId: String, person: String, device: String): List<TrialRow> {
        val rows = mutableListOf<TrialRow>()
        while (true) {
            val page = backend.rows(trialId, person, device, rows.lastOrNull()?.timeMs, PAGE)
            rows += page
            if (page.size < PAGE) return rows
        }
    }

    private fun time(ms: Long) = Instant.ofEpochMilli(ms).toString()

    private fun number(value: Double?): String =
        if (value == null || !value.isFinite()) "" else BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}
