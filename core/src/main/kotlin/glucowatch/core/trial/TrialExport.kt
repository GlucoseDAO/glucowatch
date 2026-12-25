package glucowatch.core.trial

import glucowatch.core.csvField
import glucowatch.core.store.Logical
import glucowatch.core.store.ParquetColumn
import glucowatch.core.store.ParquetType
import glucowatch.core.store.ParquetValues
import glucowatch.core.store.ParquetWriter
import java.io.OutputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

/**
 * A trial's records as one file, CSV or Parquet, for the host's analysis: everyone's readings, guesses with their scores, answers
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

    /** One row of the file, the same in CSV and Parquet; an empty text or a null is an empty cell. */
    class Line(
        val person: String, val consent: String, val kind: String, val name: String, val unit: String, val timeMs: Long,
        val value: Double?, val answer: String, val guessMadeMs: Long?, val guess: Double?, val truth: Double?,
        val error: Double?, val noChangeError: Double?, val askedForMs: Long?,
    )

    /**
     * Reads [trial] from [backend] and writes it to [out] as CSV; gives the number of rows. A failure on the way is
     * thrown, so that a file cut short is never taken for the whole trial.
     *
     * `consent` is the person's latest word, "agreed" or "withdrawn", on every row of theirs: a person who withdrew is
     * still in the file, marked, until the host deletes their branch.
     */
    fun write(backend: TrialBackend, trial: TrialProtocol, out: Appendable): Int {
        out.append(HEADER).append('\n')
        val short = trial.id.take(12)
        return read(backend, trial) { r ->
            out.append(listOf(short, r.person, r.consent, r.kind, r.name, csvField(r.unit), time(r.timeMs), number(r.value), csvField(r.answer),
                r.guessMadeMs?.let(::time).orEmpty(), number(r.guess), number(r.truth), number(r.error), number(r.noChangeError),
                r.askedForMs?.let(::time).orEmpty()).joinToString(",")).append('\n')
        }
    }

    /**
     * The same rows and column names as [write], as one Parquet file: times are UTC timestamps, numbers are doubles and an
     * empty cell is a null. [out] is left open.
     */
    fun writeParquet(backend: TrialBackend, trial: TrialProtocol, out: OutputStream): Int {
        val names = HEADER.split(',')
        val types = listOf(TEXT, TEXT, TEXT, TEXT, TEXT, TEXT, TIME, NUMBER, TEXT, TIME, NUMBER, NUMBER, NUMBER, NUMBER, TIME)
        val always = setOf("trial", "person", "kind", "time_utc")
        val columns = names.zip(types) { name, type -> when (type) {
            TEXT -> ParquetColumn(name, ParquetType.BYTE_ARRAY, name !in always, Logical.STRING)
            TIME -> ParquetColumn(name, ParquetType.INT64, name !in always, Logical.TIMESTAMP_MILLIS_UTC)
            else -> ParquetColumn(name, ParquetType.DOUBLE, true)
        } }
        val short = trial.id.take(12)
        val writer = ParquetWriter(out, columns, mapOf("trial_id" to trial.id, "trial_file" to trial.canonical()))
        val part = ArrayList<Line>()
        fun texts(of: (Line) -> String) = ParquetValues.Strings(Array(part.size) { of(part[it]).ifEmpty { null } })
        fun times(of: (Line) -> Long?) = LongArray(part.size) { of(part[it]) ?: 0 }.let { v ->
            BooleanArray(part.size) { of(part[it]) != null }.let { has -> ParquetValues.Longs(v, has.takeIf { false in it }) } }
        fun numbers(of: (Line) -> Double?) = rounded(part, of)
        fun flush() {
            writer.writeRowGroup(part.size, listOf(texts { short }, texts { it.person }, texts { it.consent }, texts { it.kind }, texts { it.name },
                texts { it.unit }, times { it.timeMs }, numbers { it.value }, texts { it.answer }, times { it.guessMadeMs }, numbers { it.guess },
                numbers { it.truth }, numbers { it.error }, numbers { it.noChangeError }, times { it.askedForMs }))
            part.clear()
        }
        val count = read(backend, trial) { part += it; if (part.size >= GROUP) flush() }
        flush()
        writer.close()
        return count
    }

    private const val TEXT = 0
    private const val TIME = 1
    private const val NUMBER = 2
    /** Rows of one Parquet row group: what is held in memory at once. */
    private const val GROUP = 20_000

    private fun rounded(part: List<Line>, of: (Line) -> Double?): ParquetValues {
        val values = part.map { decimal(of(it))?.toDouble() }
        return ParquetValues.Doubles(DoubleArray(part.size) { values[it] ?: 0.0 }, BooleanArray(part.size) { values[it] != null })
    }

    /** Hands every record of [trial] to [each], person by person; gives how many there were. */
    private fun read(backend: TrialBackend, trial: TrialProtocol, each: (Line) -> Unit): Int {
        var count = 0
        val units = trial.tracks.associate { it.track to it.unit } + trial.tasks.associate { it.id to it.unit }
        val tasks = trial.tasks.associateBy { it.id }
        backend.devices(trial.id).groupBy({ it.first }, { it.second }).toSortedMap().forEach { (person, devices) ->
            val consents = if (TrialLayout.CONSENT in devices) all(backend, trial.id, person, TrialLayout.CONSENT).filter { it.values[TrialLayout.GIVEN] != null } else emptyList()
            fun word(row: TrialRow?) = row?.let { if (it.values[TrialLayout.GIVEN] == 1.0) "agreed" else "withdrawn" }.orEmpty()
            val consent = word(consents.lastOrNull())
            fun line(kind: String, name: String, timeMs: Long, value: Double? = null, answer: String = "", row: TrialRow? = null) {
                fun cell(series: String) = row?.values?.get(series)
                each(Line(person, consent, kind, name, units[name].orEmpty(), timeMs, value, answer, cell(TrialLayout.GUESS_MADE)?.toLong(),
                    cell(TrialLayout.GUESS), cell(TrialLayout.TRUTH), cell(TrialLayout.ERROR), cell(TrialLayout.BASE_ERROR), cell(TrialLayout.ASKED_FOR)?.toLong()))
                count++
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

    private fun decimal(value: Double?): BigDecimal? =
        if (value == null || !value.isFinite()) null else BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros()

    private fun number(value: Double?): String = decimal(value)?.toPlainString().orEmpty()
}
