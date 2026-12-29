package glucowatch.core

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DayCoverageTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val day = LocalDate.of(2026, 12, 15)
    private val M = 60_000L; private val H = 60 * M
    private fun at(d: LocalDate, ms: Long = 0) = d.atStartOfDay(zone).toInstant().toEpochMilli() + ms
    private fun glucose(ms: Long, source: String = ExportRow.SOURCE_DEXCOM_CLARITY) = ExportRow(ms, source, ExportRow.KIND_GLUCOSE, glucoseMgdl = 120)
    private fun sensor(d: LocalDate, from: Long, until: Long) = (from until until step 5 * M).map { glucose(at(d, it)) }
    private fun pump(ms: Long, kind: String = ExportRow.KIND_BOLUS) = ExportRow(ms, ExportRow.SOURCE_CARELINK, kind, insulinU = 1.0)
    private fun one(rows: List<ExportRow>, d: LocalDate = day, files: List<LongRange> = emptyList()) = DayCoverage.of(rows, d, d, zone, files).single()

    @Test fun nineteenHoursTwelveIsExactlyEnough() {
        val enough = one(sensor(day, 0, 19 * H + 10 * M) + sensor(day, 0, H)).sensor
        assertEquals(19 * H + 10 * M, enough.covered); assertEquals(79, enough.percent); assertFalse(enough.complete)
        assertTrue(SourceDay(19 * H + 12 * M, 24 * H).complete); assertEquals(80, SourceDay(19 * H + 12 * M, 24 * H).percent)
        assertFalse(SourceDay(19 * H + 12 * M - 1, 24 * H).complete)
        assertTrue(one(sensor(day, 0, 19 * H + 15 * M)).sensor.complete)
    }

    @Test fun aCompleteDayStillNamesItsLongGapsAtBothEndsToo() {
        val d = one(sensor(day, 40 * M, 3 * H + 10 * M) + sensor(day, 4 * H + 25 * M, 10 * H) + sensor(day, 10 * H + 20 * M, 23 * H)).sensor
        assertTrue(d.complete)
        assertEquals(listOf(0L to 40 * M, 3 * H + 10 * M to 4 * H + 25 * M, 23 * H to 24 * H), d.gaps.map { it.from - at(day) to it.until - at(day) })
    }

    @Test fun aWholeDayIsWholeAndReadingsACoupleOfMinutesLateDoNotBreakIt() {
        val d = one(sensor(day.minusDays(1), 23 * H, 24 * H) + sensor(day, 2 * M, 24 * H).filterIndexed { i, _ -> i % 50 != 7 || i == 0 }).sensor
        assertTrue(d.complete); assertTrue(d.gaps.isEmpty()); assertTrue(d.percent in 97..100)
        assertEquals(100, one(sensor(day, 0, 24 * H)).sensor.percent)
    }

    @Test fun theDaysTheClockChangesAreJudgedByTheirOwnLength() {
        val short = LocalDate.of(2026, 3, 29); val long = LocalDate.of(2026, 10, 25)
        assertEquals(23 * H, one(emptyList(), short).sensor.length); assertEquals(25 * H, one(emptyList(), long).sensor.length)
        assertEquals(100, one(sensor(short, 0, 23 * H), short).sensor.percent); assertEquals(100, one(sensor(long, 0, 25 * H), long).sensor.percent)
    }

    @Test fun aQuietPumpNightIsCoveredAndAMissingHalfDayIsNot() {
        val quiet = one(listOf(-2 * H, 8 * H, 13 * H, 22 * H, 33 * H).map { pump(at(day, it)) }, files = listOf(at(day, -2 * H)..at(day, 33 * H))).pump
        assertEquals(100, quiet.percent)
        val ends = one(listOf(1 * H, 8 * H, 15 * H).map { pump(at(day, it)) }, files = listOf(at(day, H)..at(day, 15 * H))).pump
        assertEquals(14 * H, ends.covered); assertFalse(ends.complete); assertEquals(2, ends.gaps.size)
        assertTrue(one(listOf(pump(at(day, 1 * H)), pump(at(day, 20 * H))), files = listOf(at(day)..at(day, 24 * H))).pump.empty, "nineteen silent hours are not covered")
    }

    @Test fun aFewLiveBolusesAreNoRecordOfTheDayButCloseEventsAre() {
        val three = listOf(0L, 12 * H, 23 * H).map { pump(at(day, it)) }
        assertTrue(one(three).pump.empty, "nothing says what the pump did between them")
        assertEquals(95, one(three, files = listOf(at(day)..at(day, 23 * H))).pump.percent)
        assertTrue(one(three, files = listOf(at(day, -24 * H)..at(day, 13 * H))).pump.covered == 12 * H, "only the part the file reaches")
        assertEquals(100, one((0L..24 * H step 5 * M).map { pump(at(day, it), ExportRow.KIND_REPORTED_BASAL) }).pump.percent)
    }

    @Test fun aFileWithOnlyTheLastDayDoesNotAnswerForTheWeek() {
        val week = (0L..6).map { day.plusDays(it) }; val last = sensor(week.last(), 0, 24 * H)
        val files = DayCoverage.addFile(emptyList(), DayCoverage.fileSpan(last)!!)
        assertEquals(setOf(week.last()), DayCoverage.given(week, files, zone))
        val days = DayCoverage.of(last, week.first(), week.last(), zone)
        assertEquals(listOf(ExportDates(week[0], week[5])), DayCoverage.toDownload(days, ExportContent.SENSOR, mapOf(ExportPortal.CLARITY to DayCoverage.given(week, files, zone))).getValue(ExportPortal.CLARITY))
        // Then the whole week comes, and the site itself has nothing for the third day: that day is not asked for again.
        val all = week.filter { it != week[2] }.flatMap { sensor(it, 0, 24 * H) }; val both = DayCoverage.addFile(files, DayCoverage.fileSpan(all)!!)
        assertEquals(1, both.size); assertEquals(week.toSet(), DayCoverage.given(week, both, zone))
        assertTrue(DayCoverage.toDownload(DayCoverage.of(all, week.first(), week.last(), zone), ExportContent.SENSOR, mapOf(ExportPortal.CLARITY to DayCoverage.given(week, both, zone))).getValue(ExportPortal.CLARITY).isEmpty())
    }

    @Test fun aDayAFileOnlyBeginsOrEndsInIsNotGivenWhole() {
        val file = at(day, 9 * H)..at(day.plusDays(2), 15 * H); val days = (0L..3).map { day.plusDays(it) }
        assertEquals(setOf(day.plusDays(1)), DayCoverage.given(days, listOf(file), zone))
        assertEquals(2, DayCoverage.addFile(listOf(file), at(day.plusDays(3), H)..at(day.plusDays(3), 2 * H)).size, "files that do not meet stay apart")
        assertTrue(DayCoverage.given(days, emptyList(), zone).isEmpty())
    }

    @Test fun onlyTheRightRowsCount() {
        val status = (0L until 24 * H step 5 * M).map { ExportRow(at(day, it), ExportRow.SOURCE_CARELINK, ExportRow.KIND_DEVICE) }
        val pumpGlucose = (0L until 24 * H step 5 * M).map { glucose(at(day, it), ExportRow.SOURCE_CARELINK) }
        val watch = (0L until 24 * H step M).map { ExportRow(at(day, it), "watch", ReportHeart) }
        val d = one(status + pumpGlucose + watch)
        assertTrue(d.sensor.empty); assertTrue(d.pump.empty); assertTrue(d.empty(ExportContent.SENSOR_AND_PUMP))
    }

    @Test fun onlyMissingDaysOfTheChosenSourceAreDownloadedAndNeverTwice() {
        val first = day; val last = day.plusDays(4)
        val rows = listOf(0L, 1, 4).flatMap { sensor(day.plusDays(it), 0, 24 * H) } + sensor(day.plusDays(2), 0, 6 * H) +
            (0L..40).map { pump(at(day, it * 3 * H)) }
        val days = DayCoverage.of(rows, first, last, zone, listOf(at(day)..at(day, 120 * H)))
        assertEquals(listOf(ExportDates(day.plusDays(2), day.plusDays(3))), DayCoverage.toDownload(days, ExportContent.SENSOR).getValue(ExportPortal.CLARITY))
        assertTrue(DayCoverage.toDownload(days, ExportContent.SENSOR).getValue(ExportPortal.CARELINK).isEmpty())
        assertTrue(DayCoverage.toDownload(days, ExportContent.PUMP).values.all { it.isEmpty() })
        val again = DayCoverage.toDownload(days, ExportContent.SENSOR_AND_PUMP, mapOf(ExportPortal.CLARITY to setOf(day.plusDays(2), day.plusDays(3))))
        assertTrue(again.values.all { it.isEmpty() }); assertEquals(listOf(ExportPortal.CLARITY), days[2].missing(ExportContent.SENSOR_AND_PUMP))
    }

    @Test fun aLongStretchIsCutToWhatEachSiteGives() {
        val days = DayCoverage.of(emptyList(), day.minusDays(69), day, zone)
        val wanted = DayCoverage.toDownload(days, ExportContent.SENSOR_AND_PUMP)
        assertEquals(listOf(30, 30, 10), wanted.getValue(ExportPortal.CARELINK).map { it.days }); assertEquals(listOf(70), wanted.getValue(ExportPortal.CLARITY).map { it.days })
        assertEquals(day, wanted.getValue(ExportPortal.CARELINK).first().end)
    }

    private companion object { const val ReportHeart = "heart_rate" }
}

class DayWordsTest {
    private val zone = ZoneId.of("Europe/Berlin"); private val day = LocalDate.of(2026, 12, 22); private val en = java.util.Locale.ENGLISH
    private val H = 3_600_000L
    private fun at(ms: Long) = day.atStartOfDay(zone).toInstant().toEpochMilli() + ms
    private val full = SourceDay(24 * H, 24 * H); private val none = SourceDay(0, 24 * H)

    @Test fun datesReadShort() {
        assertEquals("22 Dec", DayWords.range(ExportDates(day, day), en)); assertEquals("16–17 Dec", DayWords.range(ExportDates(day.minusDays(6), day.minusDays(5)), en))
        assertEquals("28 Nov – 22 Dec", DayWords.range(ExportDates(LocalDate.of(2026, 11, 28), day), en))
    }

    @Test fun theMarkCountsOnlyTheChosenSource() {
        val d = DayCoverage(day, full, SourceDay(6 * H, 24 * H))
        assertEquals("P", DayWords.mark(d, ExportContent.SENSOR_AND_PUMP)); assertEquals("✓", DayWords.mark(d, ExportContent.SENSOR))
        assertEquals("P S", DayWords.mark(DayCoverage(day, SourceDay(H, 24 * H), none), ExportContent.SENSOR_AND_PUMP))
        assertEquals("–", DayWords.mark(DayCoverage(day, none, none), ExportContent.SENSOR_AND_PUMP))
    }

    @Test fun aGapThatIsLeftIsNamedAlsoOnACompleteDay() {
        val gaps = listOf(CoverageGap(at(3 * H + H / 6), at(4 * H)), CoverageGap(at(23 * H), at(24 * H)))
        val text = DayWords.made(listOf(DayCoverage(day, SourceDay(22 * H, 24 * H, gaps), none)), ExportContent.SENSOR_AND_PUMP, zone, en)
        assertEquals("Pump: nothing is stored for these days.\nSensor: the day is complete.\nSensor gaps over 30 minutes: 22 Dec, 03:10 to 04:00, 22 Dec, 23:00 to 24:00.", text)
    }
}
