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
    /** How much of the day is there, over the asked sources together: a full sensor day without its pump data is half a day. */
    fun percent(content: ExportContent) = asked(content).map { of(it).percent }.average().toInt()
    /** The strength of the day's colour in the calendar (D57): 0 nothing stored, 1 to 3 part of it, [FULL] complete. */
    fun level(content: ExportContent): Int = when {
        empty(content) -> 0
        missing(content).isEmpty() -> FULL
        else -> 1 + (percent(content) / 34).coerceIn(0, 2)
    }

    companion object {
        const val FULL = 4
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
        internal fun isPump(it: ExportRow) = it.source == ExportRow.SOURCE_CARELINK && it.kind in DELIVERY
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
        fun pumpRecord(rows: List<ExportRow>, pumpFiles: List<LongRange> = emptyList(), /** Of rows not held any more, see [ReportRows.pumpTimes]. */ more: LongArray = LongArray(0)): List<LongRange> =
            runs(if (more.isEmpty()) pumpTimes(rows) else (pumpTimes(rows) + more).also { it.sort() }, 0) { a, b -> b - a <= LIVE_SILENCE_MS || b - a <= PUMP_SILENCE_MS && pumpFiles.any { a in it && b in it } }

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

        /** The days of each asked source that are not complete and that the site may still have, newest first. */
        fun wanted(days: List<DayCoverage>, content: ExportContent, given: Map<ExportPortal, Set<LocalDate>> = emptyMap()): Map<ExportPortal, List<LocalDate>> =
            ExportPortal.entries.associateWith { portal ->
                if (portal !in asked(content)) emptyList()
                else days.filter { !it.of(portal).complete && it.day !in given[portal].orEmpty() }.map { it.day }.sortedDescending()
            }

        /**
         * Whether the sensor has every one of [days] complete. An empty download list does not say so: a day that came in a whole file with a gap
         * is not asked for again, and is still not complete (gluco-astra, 2027-01-02).
         */
        fun sensorWhole(days: List<DayCoverage>): Boolean = days.isNotEmpty() && days.all { it.of(ExportPortal.CLARITY).complete }

        /**
         * What to download for [content]: the days that are not complete, newest first, in as few downloads as the site allows. Each is a
         * sign-in, so days that fit into one download come together, with the complete days between them (D57). A day in [given] came
         * whole and the site had no more, so it is not fetched a second time by itself. With [notes] Clarity is read for all of [days]
         * at once, complete or not: a person's notes may have changed since (D57).
         */
        fun toDownload(days: List<DayCoverage>, content: ExportContent, given: Map<ExportPortal, Set<LocalDate>> = emptyMap(), notes: Boolean = false): Map<ExportPortal, List<ExportDates>> =
            wanted(days, content, given).mapValues { (portal, wanted) ->
                val limit = if (portal == ExportPortal.CARELINK) 30 else ExportWindow.MAX_DAYS
                buildList {
                    var i = 0
                    while (i < wanted.size) {
                        var j = i
                        while (j + 1 < wanted.size && wanted[j + 1] > wanted[i].minusDays(limit.toLong())) j++
                        add(ExportDates(wanted[j], wanted[i])); i = j + 1
                    }
                }
            }.let { if (notes && content.sensor && days.isNotEmpty()) it + (ExportPortal.CLARITY to listOf(ExportDates(days.minOf { d -> d.day }, days.maxOf { d -> d.day }))) else it }

        /** [days] as unbroken stretches, oldest first. */
        fun stretches(days: List<LocalDate>): List<ExportDates> = days.distinct().sorted().fold(emptyList()) { all, day ->
            val last = all.lastOrNull()
            if (last != null && last.end.plusDays(1) == day) all.dropLast(1) + ExportDates(last.start, day) else all + ExportDates(day, day)
        }
    }
}
