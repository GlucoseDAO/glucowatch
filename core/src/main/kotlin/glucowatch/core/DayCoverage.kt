package glucowatch.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A stretch without data, from [from] until [until]. */
data class CoverageGap(val from: Long, val until: Long)

/** How much of one local day a source has: [covered] of its [length] milliseconds, and the [gaps] worth naming. */
data class SourceDay(val covered: Long, val length: Long, val gaps: List<CoverageGap> = emptyList()) {
    /** Livia, 2026-12-29: "If we do have 80% out of 24 h then it is complete". Whole numbers, so that 19 h 12 min is exactly enough. */
    val complete get() = covered * 100 >= length * COMPLETE_PERCENT
    /** Rounded down: a day a minute short of 80% must not read "80%" and count as incomplete. */
    val percent get() = (covered * 100 / length).toInt()
    val empty get() = covered == 0L
    companion object { const val COMPLETE_PERCENT = 80 }
}

/** What the phone holds of one local day. A source nobody asked for is not looked at when the day is judged. */
data class DayCoverage(val day: LocalDate, val sensor: SourceDay, val pump: SourceDay) {
    fun of(portal: ExportPortal) = if (portal == ExportPortal.CARELINK) pump else sensor
    fun missing(content: ExportContent): List<ExportPortal> = asked(content).filter { !of(it).complete }
    fun empty(content: ExportContent) = asked(content).all { of(it).empty }

    companion object {
        /** A sensor reading stands for the five minutes after it. Readings a little further apart than that are one unbroken run. */
        const val READING_MS = 5 * 60_000L
        const val RUN_MS = 7 * 60_000L + 30_000L
        /** A shorter gap than this is not named: a sensor loses a few readings on most days. */
        const val NAMED_GAP_MS = 30 * 60_000L
        /**
         * The pump writes events, not a reading every five minutes: on one basal rate a whole night may pass without one. Inside one
         * downloaded file two events up to this far apart are an unbroken record; a longer silence counts as missing.
         */
        const val PUMP_SILENCE_MS = 12 * 3_600_000L
        /** Outside a file nothing says that the time between two events was read at all, so live events must follow each other this closely. */
        const val LIVE_SILENCE_MS = 30 * 60_000L

        private val SENSOR = setOf(ExportRow.SOURCE_DEXCOM_CLARITY, ExportRow.SOURCE_DEXCOM_SHARE, ExportRow.SOURCE_DEXCOM_NOTIFICATIONS)
        /** What the pump gave or was told. Status rows of a live CareLink read say nothing of the insulin of that time. */
        private val DELIVERY = setOf(ExportRow.KIND_BOLUS, ExportRow.KIND_BASAL_DELIVERY, ExportRow.KIND_TEMP_BASAL, ExportRow.KIND_REPORTED_BASAL,
            ExportRow.KIND_SUSPEND, ExportRow.KIND_AUTO_MODE)

        fun asked(content: ExportContent) = listOfNotNull(ExportPortal.CARELINK.takeIf { content.pump }, ExportPortal.CLARITY.takeIf { content.sensor })

        /** Whether [row] says anything of a day at all. */
        fun counts(row: ExportRow) = isSensor(row) || isPump(row)
        private fun isSensor(it: ExportRow) = it.kind == ExportRow.KIND_GLUCOSE && it.glucoseMgdl != null && it.source in SENSOR
        private fun isPump(it: ExportRow) = it.source == ExportRow.SOURCE_CARELINK && it.kind in DELIVERY
        fun sensorTimes(rows: List<ExportRow>) = times(rows, ::isSensor)
        fun pumpTimes(rows: List<ExportRow>) = times(rows, ::isPump)
        private fun times(rows: List<ExportRow>, keep: (ExportRow) -> Boolean): LongArray =
            rows.asSequence().filter(keep).map { it.timeMillis }.toList().toLongArray().also { it.sort() }

        /** The days from [first] to [last]. Rows from just outside them are used too, so a run that crosses midnight covers both sides. */
        fun of(rows: List<ExportRow>, first: LocalDate, last: LocalDate, zone: ZoneId, pumpFiles: List<LongRange> = emptyList()): List<DayCoverage> {
            val sensor = runs(sensorTimes(rows), READING_MS) { a, b -> b - a <= RUN_MS }
            val pump = pumpRecord(rows, pumpFiles)
            return generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }.map { day ->
                val from = day.atStartOfDay(zone).toInstant().toEpochMilli()
                val until = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                DayCoverage(day, within(sensor, from, until), within(pump, from, until))
            }.toList()
        }

        /**
         * The stretches in which the pump's record is unbroken. Only there does silence mean that nothing else was given: one basal rate at
         * midnight and no other event says nothing of the day after it (astra's review, 2026-12-30).
         */
        fun pumpRecord(rows: List<ExportRow>, pumpFiles: List<LongRange> = emptyList()): List<LongRange> =
            runs(pumpTimes(rows), 0) { a, b -> b - a <= LIVE_SILENCE_MS || b - a <= PUMP_SILENCE_MS && pumpFiles.any { a in it && b in it } }

        /** The time one file covers: from its first event to its last, whatever dates were asked for. */
        fun fileSpan(rows: List<ExportRow>): LongRange? = if (rows.isEmpty()) null else rows.minOf { it.timeMillis }..rows.maxOf { it.timeMillis }

        /** [files] with one more; files that overlap are one stretch. */
        fun addFile(files: List<LongRange>, file: LongRange): List<LongRange> {
            val (touching, apart) = files.partition { it.first <= file.last && it.last >= file.first }
            return (apart + listOf(minOf(file.first, touching.minOfOrNull { it.first } ?: file.first)..maxOf(file.last, touching.maxOfOrNull { it.last } ?: file.last)))
                .sortedBy { it.first }
        }

        /**
         * The days the site has given whole: one file runs from their beginning to their end, so a gap in them is the site's own. A day the
         * file does not reach, or only begins or ends in, was asked for and not given.
         */
        fun given(days: List<LocalDate>, files: List<LongRange>, zone: ZoneId): Set<LocalDate> = days.filter { day ->
            val from = day.atStartOfDay(zone).toInstant().toEpochMilli() + NAMED_GAP_MS
            val until = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - NAMED_GAP_MS
            files.any { it.first <= from && it.last >= until }
        }.toSet()

        /** The unbroken runs in sorted [times]: neighbours that [join] belong together, and the last of a run stands for [tail] more. */
        internal fun runs(times: LongArray, tail: Long, join: (Long, Long) -> Boolean): List<LongRange> = buildList {
            var i = 0
            while (i < times.size) {
                var j = i
                while (j + 1 < times.size && join(times[j], times[j + 1])) j++
                add(times[i]..times[j] + tail)
                i = j + 1
            }
        }

        private fun within(runs: List<LongRange>, from: Long, until: Long): SourceDay {
            var covered = 0L; var at = from
            val gaps = mutableListOf<CoverageGap>()
            for (run in runs) {
                val start = maxOf(run.first, at); val end = minOf(run.last, until)
                if (end <= start) continue
                if (start - at > NAMED_GAP_MS) gaps += CoverageGap(at, start)
                covered += end - start; at = end
            }
            if (until - at > NAMED_GAP_MS) gaps += CoverageGap(at, until)
            return SourceDay(covered, until - from, gaps)
        }

        /**
         * What to download for [content]: the days that are not complete, joined into the longest stretches the site gives at once, newest
         * first. A day in [given] came whole and the site had no more, so it is not fetched a second time by itself.
         */
        fun toDownload(days: List<DayCoverage>, content: ExportContent, given: Map<ExportPortal, Set<LocalDate>> = emptyMap()): Map<ExportPortal, List<ExportDates>> =
            ExportPortal.entries.associateWith { portal ->
                if (portal !in asked(content)) return@associateWith emptyList()
                val limit = if (portal == ExportPortal.CARELINK) 30 else ExportWindow.MAX_DAYS
                val wanted = days.filter { !it.of(portal).complete && it.day !in given[portal].orEmpty() }.map { it.day }.sortedDescending()
                buildList {
                    var i = 0
                    while (i < wanted.size) {
                        var j = i
                        while (j + 1 < wanted.size && wanted[j + 1] == wanted[j].minusDays(1) && j + 1 - i < limit) j++
                        add(ExportDates(wanted[j], wanted[i])); i = j + 1
                    }
                }
            }
    }
}
