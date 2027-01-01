package glucowatch.core

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.*

/** A report made without the pump's status rows, day by day, is the report made of every row at once (Livia's 270,000 rows, 2026-12-31). */
class ReportRowsTest {
    private val zone = ZoneId.of("Europe/Bucharest")
    // The clocks go back on 25 October: a day of 25 hours is among them.
    private val start = LocalDate.of(2026, 10, 23); private val end = LocalDate.of(2026, 10, 27)
    private val from = start.atStartOfDay(zone).toInstant().toEpochMilli(); private val until = end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    private fun at(day: LocalDate, clock: String) = day.atTime(LocalTime.parse(clock)).atZone(zone).toInstant().toEpochMilli()
    private fun care(time: Long, kind: String) = ExportRow(time, ExportRow.SOURCE_CARELINK, kind)

    private val rows: List<ExportRow> = buildList {
        val random = Random(7)
        val days = generateSequence(start) { it.plusDays(1) }.takeWhile { it <= end }.toList()
        for (t in from until until step 300_000) {
            add(ExportRow(t + 1_000, ExportRow.SOURCE_DEXCOM_CLARITY, ExportRow.KIND_GLUCOSE, glucoseMgdl = 90 + random.nextInt(120)))
            // What a live CareLink read leaves at every refresh.
            repeat(4) { add(care(t + 7_000 + it, ExportRow.KIND_LIMIT).copy(value = it.toDouble(), detail = """{"index":$it,"lowLimit":70}""")) }
            add(care(t + 7_000, ExportRow.KIND_ALGORITHM).copy(markerType = "THERAPY_ALGORITHM", detail = """{"autoModeReadinessState":"NO_ACTION_REQUIRED"}"""))
            add(care(t + 7_000, ExportRow.KIND_IOB).copy(iobU = random.nextInt(40) / 10.0, markerType = "ACTIVE_INSULIN"))
            add(care(t + 7_000, ExportRow.KIND_NOTIFICATION).copy(value = t % 97.0, detail = """{"messageId":"BC_${t % 13}"}"""))
            // The empty sensor places of a pump without a Medtronic sensor, at new times with every read.
            repeat(12) { add(care(t + 11_000 + it * 20_000, ExportRow.KIND_GLUCOSE).copy(value = 0.0, valueUnit = "mg/dL", sensorState = "NO_DATA_FROM_PUMP", markerType = "SG")) }
            add(ExportRow(t + 9_000, "nightscout", ExportRow.KIND_IOB, iobU = 1.0))
        }
        days.forEach { d ->
            listOf("00:00", "06:00", "12:00").forEach { add(care(at(d, it), ExportRow.KIND_REPORTED_BASAL).copy(basalRateUPerH = .8, detail = """{"Date":"x","Time":"$it"}""")) }
            add(care(at(d, "08:05"), ExportRow.KIND_BOLUS).copy(insulinU = 5.0, deliveredFastU = 5.0, bolusType = "NORMAL"))
            add(care(at(d, "08:05"), ExportRow.KIND_MEAL).copy(carbsG = 50.0))
            add(care(at(d, "13:00"), ExportRow.KIND_BOLUS).copy(insulinU = 2.0, deliveredFastU = 2.0, bolusType = "NORMAL"))
            add(care(at(d, "15:00"), ExportRow.KIND_TEMP_BASAL).copy(basalPercent = 50.0, durationMin = 60.0, percentOfProfile = true))
            add(care(at(d, "17:00"), ExportRow.KIND_SUSPEND).copy(detail = """{"Suspend":"USER_SUSPEND"}"""))
            add(care(at(d, "17:30"), ExportRow.KIND_SUSPEND).copy(detail = """{"Suspend":"NORMAL_PUMPING"}"""))
            add(care(at(d, "18:00"), ExportRow.KIND_SUSPEND).copy(detail = """{"deliverySuspended":false}"""))
            add(care(at(d, "18:01"), ExportRow.KIND_SUSPEND).copy(detail = """{"deliverySuspended":false}"""))
            add(care(at(d, "18:02"), ExportRow.KIND_SUSPEND).copy(detail = """{"deliverySuspended":false}"""))
            add(ExportRow(at(d, "19:00"), ReportBody.PHONE_LOG, ExportRow.KIND_MEAL, carbsG = 30.0))
        }
    }.distinctBy { it.source + it.identity() }.sortedBy { it.timeMillis }

    private fun day(d: LocalDate) = rows.filter { it.timeMillis >= d.atStartOfDay(zone).toInstant().toEpochMilli() && it.timeMillis < d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() }
    private val kept = ReportRows(zone).apply { generateSequence(start) { it.plusDays(1) }.takeWhile { it <= end }.forEach { add(day(it)) } }
    private val glucose = rows.mapNotNull(ExportRow::toReading)
    private val window = ExportWindow(LatestDevice.MINIMED_PUMP, start, start, end, start)
    private fun report(events: List<ExportRow>, left: Map<String, Int> = emptyMap()) = GlucoseReport.build(glucose, emptyList(), "x", zone, now = until,
        window = window, events = events).copy(leftOut = left)

    @Test fun fewRowsStayAndNoneIsUncounted() {
        assertEquals(rows.size, kept.seen); assertEquals(rows.size, kept.rows.size + kept.leftOut.values.sum())
        assertEquals(5 * 2, kept.rows.count { it.isEmptySlot }, "the first and the last of each day")
        assertTrue("carelink sensor_glucose empty ${rows.count { it.isEmptySlot }}" in kept.told(), kept.told())
        assertTrue(kept.rows.size < rows.size / 8, "${kept.rows.size} of ${rows.size}")
        // No dose, reading, setting, alarm or line of a file is ever among those left out.
        val held = kept.rows.toSet(); assertTrue(rows.filter { !ReportRows.isStatus(it) }.all { it in held })
        assertTrue(rows.filter { it.forAnalysis }.all { it in held })
    }

    /** What is not empty: a reading, and a value too low to be one. */
    @Test fun aSensorValueIsNeverLeftOut() {
        val low = care(from + 50_000, ExportRow.KIND_GLUCOSE).copy(value = 38.0, sensorState = "x"); val read = care(from + 60_000, ExportRow.KIND_GLUCOSE).copy(glucoseMgdl = 110)
        val empty = (0..9).map { care(from + it * 10_000, ExportRow.KIND_GLUCOSE).copy(value = 0.0) }
        val few = ReportRows(zone).apply { add(empty + low + read) }
        assertTrue(low in few.rows && read in few.rows); assertEquals(8, few.leftOut.getValue(ExportRow.KIND_GLUCOSE))
    }

    /** Row by row reads what the whole tree read, and anything unusual is judged by the tree. */
    @Test fun aDayReadsTheSameRowByRow() {
        val odd = care(from, ExportRow.KIND_OTHER).copy(detail = """{"a":"} ] , \\\" [{","n":[1,{"b":"\\u00e9"}]}""", markerType = "é\n\t\"}")
        val text = ExportLog.encode(rows + odd)
        assertEquals(rows + odd, ExportLog.decode(text)); assertEquals(ExportRow.decodeTree(text), ExportLog.decode(text))
        assertEquals(text, kotlinx.serialization.json.Json.parseToJsonElement(text).toString(), "the text is the plain list it was")
        assertEquals("[]", ExportLog.encode(emptyList()))
        val one = ExportLog.encode(listOf(odd)); val body = one.substring(1, one.length - 1)
        listOf("", "[]", " [ ] ", "[", "null", "{}", "[$body", "[$body,", "[$body,]", "[$body]x", "[$body $body]", "[$body,null,$body]", "[1,$body]", " [\n$body ,\r\n$body\t] ", "[{}]", "[{\"kind\":1}]",
            body, text.dropLast(9), "[{\"a\":\"\\", "[[$body]]").forEach { assertEquals(ExportRow.decodeTree(it), ExportLog.decode(it), it.take(40)) }
    }

    @Test fun eachEventOnceIsWhatTheTextsSaid() {
        val random = Random(3)
        val many = List(3_000) { care(from + random.nextInt(400) * 1_000L, if (random.nextBoolean()) ExportRow.KIND_BOLUS else ExportRow.KIND_IOB)
            .copy(source = listOf("carelink", "nightscout").random(random), insulinU = random.nextInt(3).toDouble(), iobU = random.nextInt(3).toDouble()) }
        assertEquals(many.distinctBy { it.source + it.identity() }, many.distinctRows()); assertEquals(many.distinctBy { it.identity() }, many.distinctEvents())
        assertTrue(many.distinctRows().size < many.size); assertEquals(rows, rows.distinctRows()); assertEquals(emptyList(), emptyList<ExportRow>().distinctRows())
    }

    @Test fun theReportSaysTheSame() {
        val all = report(rows); val few = report(kept.rows, kept.leftOut)
        assertEquals(all.eventCounts, few.eventCounts); assertEquals(all.summary, few.summary); assertEquals(all.days, few.days)
        val a = ReportPresentation.build(all); val b = ReportPresentation.build(few)
        assertTrue(a.schedule.isNotEmpty() && a.basalTimeline.isNotEmpty())
        fun told(p: ReportPresentation) = listOf(p.coverage, p.boluses, p.basalPulses, p.schedule, p.basalTimeline, p.pumpStart, p.pumpEnd, p.glucoseProfile, p.bolusProfile, p.basalProfile)
        assertEquals(told(a), told(b))
        assertEquals(ReportBasalEstimate.build(rows, zone, from, until), ReportBasalEstimate.build(kept.rows, zone, from, until))
        assertEquals(DayCoverage.pumpRecord(rows), DayCoverage.pumpRecord(kept.rows))
        all.days.forEach { assertEquals(ReportDayTimeline.build(all, it.date, until), ReportDayTimeline.build(few, it.date, until)) }
        assertEquals(InsulinResponse.analyse(rows, glucose), InsulinResponse.analyse(kept.rows, glucose))
        assertEquals(InsulinAnalytics.at(rows, zone, until), InsulinAnalytics.at(kept.rows, zone, until))
    }

    /** Astra's case: an older version kept "not suspended" of a live read every ten minutes, and nothing else tells of that time. */
    @Test fun contactWithThePumpStaysKnown() {
        val day = start; val live = (0..36).map { care(at(day, "09:00") + it * 600_000L, ExportRow.KIND_SUSPEND).copy(detail = """{"deliverySuspended":false}""") }
        val dose = care(at(day, "10:03"), ExportRow.KIND_BOLUS).copy(insulinU = 2.0, deliveredFastU = 2.0, bolusType = "NORMAL")
        val cgm = (0..200).map { ExportRow(at(day, "07:00") + it * 300_000L, ExportRow.SOURCE_DEXCOM_CLARITY, ExportRow.KIND_GLUCOSE, glucoseMgdl = 200 - minOf(it, 60)) }
        val all = (live + dose + cgm).sortedBy { it.timeMillis }; val few = ReportRows(zone).apply { add(all) }
        val file = listOf(at(day, "20:00")..at(day, "21:00"))
        assertEquals(3, few.rows.count { it.source == ExportRow.SOURCE_CARELINK })
        assertNotEquals(DayCoverage.pumpRecord(all, file), DayCoverage.pumpRecord(few.rows, file))
        val record = DayCoverage.pumpRecord(few.rows, file, few.pumpTimes)
        assertEquals(listOf(live.first().timeMillis..live.last().timeMillis), record); assertEquals(DayCoverage.pumpRecord(all, file), record)
        val glucose = all.mapNotNull(ExportRow::toReading)
        assertEquals(InsulinResponse.analyse(all, glucose, record = DayCoverage.pumpRecord(all, file)), InsulinResponse.analyse(few.rows, glucose, record = record))
        assertEquals(DayCoverage.pumpRecord(rows), DayCoverage.pumpRecord(kept.rows, more = kept.pumpTimes))
    }

    @Test fun theFileWrittenDayByDayIsTheSameBytes() {
        val swim = Workout("w", "swim", "Swim", at(end, "10:00"), at(end, "10:40"), null, null, null, null, null, samples = emptyList(), pumpDisconnected = true)
        val known = swim.copy(id = "k", startMillis = at(start, "23:40"), endMillis = at(start.plusDays(1), "00:30"), sport = "run", pumpDisconnected = false)
        // Over midnight.
        val run = known.copy(id = "r", startMillis = at(start.plusDays(1), "23:50"), endMillis = at(start.plusDays(2), "00:10"), distanceM = 3_000.0,
            samples = (0..1200).map { WorkoutSample(at(start.plusDays(1), "23:50") + it * 1_000L, 120 + it % 9, 2.5, 10.0, it * 2.5) })
        val body = ReportBody(heart = (from until until step 600_000).map { HeartSample(it, 60 + (it / 600_000 % 40).toInt()) },
            meals = listOf(ReportMealDetail(at(start, "19:00"), 30.0, MealOrigin.TYPED, "soup"), ReportMealDetail(at(end, "20:00"), 0.0, MealOrigin.TYPED, "tea")),
            // A night's first value may lie on the evening before the first day.
            body = listOf(ExportRow(from - 3_600_000, "watch", BodyRows.HRV, value = 40.0), ExportRow(at(end, "09:00"), "watch", BodyRows.STEPS, value = 300.0)))
        val record = listOf(from..until)
        val whole = java.io.File.createTempFile("whole", ".csv"); val parts = java.io.File.createTempFile("parts", ".csv")
        try {
            ExportCsv.writeFile(body.mealRows(MergedHealthExport.rows(WorkoutAnnotations.context(rows, listOf(known, swim, run), listOf(swim, run)), glucose, listOf(swim, run), from, until, record)), zone, whole, body.heart)
            val told = mutableListOf<Int>()
            ReportCsv(zone, start, end, body, WorkoutAnnotations.context(emptyList(), listOf(known, swim, run), listOf(swim, run)), listOf(swim, run),
                MergedHealthExport.estimates(WorkoutAnnotations.context(kept.rows, listOf(known, swim, run), listOf(swim, run)), glucose, listOf(swim, run), from, until, record))
                .write(parts, { i, n -> assertEquals(5, n); told += i }) { day(it) }
            assertEquals((1..5).toList(), told)
            assertEquals(1201, whole.readText().lines().count { "workout_heart_rate" in it }); assertTrue(whole.readText().contains("response_model"), "the estimates are in the file")
            assertContentEquals(whole.readBytes(), parts.readBytes())
        } finally { whole.delete(); parts.delete() }
    }
}
