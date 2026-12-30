package glucowatch.core

/** Chronological event union, not a synthetic resampled table. Keep each source and blank field. */
object MergedHealthExport {
    internal val ORDER = compareBy<ExportRow> {it.timeMillis}.thenBy {it.source}.thenBy {it.kind}
    fun rows(native: List<ExportRow>, glucose: List<GlucoseReading>, workouts: List<Workout>,from: Long,until: Long,
        record: List<LongRange> = DayCoverage.pumpRecord(native)): List<ExportRow> {
        val merged=(native.filter { it.timeMillis in from until until }+workouts.flatMap { it.exportRows(from,until) })
            .distinctBy { it.source+it.identity() }
        return (merged+estimates(native,glucose,workouts,from,until,record)).sortedWith(ORDER)
    }

    /** The meal and correction responses of these days, as rows. [native] may be without a pump's status rows ([ReportRows]). */
    fun estimates(native: List<ExportRow>, glucose: List<GlucoseReading>, workouts: List<Workout>, from: Long, until: Long, record: List<LongRange>): List<ExportRow> =
        // Analyse with all supplied context, then clip output. Filtering context first can
        // invent a clean meal/correction window at the beginning of a CSV sample.
        InsulinResponse.analyse(WorkoutAnnotations.add(native,workouts),glucose,record=record).exportRows()
            .filter { it.timeMillis in from until until }
}
