package glucowatch.core

import glucowatch.core.FileClock.How
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A file's local times at their real moment (Livia, 2027-01-02). All values are invented. */
class FileClockTest {
    private val berlin = ZoneId.of("Europe/Berlin"); private val bucharest = ZoneId.of("Europe/Bucharest")
    private val day = LocalDate.of(2026, 12, 5); private val zero = day.atStartOfDay(berlin).toInstant().toEpochMilli()
    private val nobody = PhoneClock(emptyList())
    private fun mgdl(at: Long) = (150 + 60 * sin(at / 5_400_000.0) + 25 * sin(at / 1_700_000.0)).toInt()
    /** What the sensor measured, each five minutes. */
    private fun times(days: Int = 1) = (0 until 288 * days).map { zero + 7_000 + it * 300_000L }
    private fun clarity(times: List<Long>, lived: (Long) -> ZoneId = { berlin }) = "Index,Timestamp (YYYY-MM-DDThh:mm:ss),Event Type,Glucose Value (mg/dL)\n" + times.withIndex().joinToString("\n") { (i, t) ->
        "${i + 1},${LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(t), lived(t)).withNano(0).format(java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss"))},EGV,${mgdl(t)}" }
    private fun read(text: String, zone: ZoneId) = HistoricalCsv.parse(text, ExportRow.SOURCE_DEXCOM_CLARITY, zone)
    private fun live(times: List<Long>, late: Long = 4_000) = times.map { ExportRow(it + late, ExportRow.SOURCE_DEXCOM_NOTIFICATIONS, ExportRow.KIND_GLUCOSE, glucoseMgdl = mgdl(it)) }
    private fun clock(vararg spans: Triple<Long, Long, Int>) = PhoneClock(spans.flatMap { (a, b, m) -> generateSequence(a) { it + 3_600_000 }.takeWhile { it <= b }.map { t -> t to m }.toList() })
    private fun filed(r: FileClock.Result) = r.rows.filter { it.source == ExportRow.SOURCE_DEXCOM_CLARITY }

    @Test fun theOffsetOfAStoredRowIsKnown() {
        val text = clarity(times().take(3)); assertEquals(listOf(60), read(text, berlin).mapNotNull(FileClock::readIn).distinct()); assertEquals(listOf(120), read(text, bucharest).mapNotNull(FileClock::readIn).distinct())
        assertEquals(listOf(-300), read(text, ZoneId.of("America/New_York")).mapNotNull(FileClock::readIn).distinct()); assertEquals(listOf(330), read(text, ZoneId.of("Asia/Kolkata")).mapNotNull(FileClock::readIn).distinct())
        assertNull(FileClock.readIn(live(times()).first()))
        assertNull(FileClock.readIn(read("Index,Timestamp (YYYY-MM-DDThh:mm:ss),Event Type,Glucose Value (mg/dL)\n1,2026-12-05T10:00:00+01:00,EGV,120", bucharest).single()))
    }

    @Test fun aFileImportedInBothCountriesIsOneLineAtItsRealTime() {
        val text = clarity(times()); val stored = (read(text, berlin) + read(text, bucharest)).distinctRows(); assertTrue(stored.size > 560) // A value that came again after an hour is stored once.
        for ((phone, others, how) in listOf(Triple(clock(Triple(zero - 86_400_000, zero + 2 * 86_400_000L, 60)), emptyList<ExportRow>(), How.RECORDED), Triple(nobody, live(times()), How.MATCHED))) {
            val got = FileClock.place(stored + others, phone); assertEquals(times(), filed(got).map { it.timeMillis }); assertEquals(listOf(how), got.days.map { it.how }.distinct()); assertEquals(60, got.days.first().minutes)
            // Once more, and with the file imported again elsewhere: the same.
            assertEquals(got.rows, FileClock.place(got.rows, phone).rows); assertEquals(got.rows, FileClock.place((stored + read(text, ZoneId.of("America/New_York")) + others), phone).rows)
        }
    }

    @Test fun oneImportInTheWrongCountryIsMovedToo() {
        val got = FileClock.place(read(clarity(times()), bucharest), clock(Triple(zero - 86_400_000, zero + 2 * 86_400_000L, 60)))
        assertEquals(times(), filed(got).map { it.timeMillis }); assertEquals(listOf(FileClock.Placed(ExportRow.SOURCE_DEXCOM_CLARITY, day, How.RECORDED, 60)), got.days)
    }

    @Test fun whereNothingIsKnownNothingMoves() {
        val once = read(clarity(times()), bucharest); val got = FileClock.place(once, nobody); assertEquals(once, got.rows); assertEquals(listOf("5 Dec: imported Dexcom files, time difference unconfirmed. No adjustment made."), FileClock.words(got.days, java.util.Locale.ENGLISH))
        val text = clarity(times()); val twice = FileClock.place((read(text, berlin) + read(text, bucharest)).distinctRows(), nobody); assertEquals((read(text, berlin) + read(text, bucharest)).distinctRows().size, twice.rows.size); assertEquals(listOf(How.UNCONFIRMED), twice.days.map { it.how })
        // A flat line fits every offset.
        val flat = once.map { it.copy(glucoseMgdl = 110) }; assertEquals(flat, FileClock.place(flat + live(times()).map { it.copy(glucoseMgdl = 110) }, nobody).rows.filter { it.source == ExportRow.SOURCE_DEXCOM_CLARITY })
    }

    /** gluco-astra, 2027-01-02: what matched in the morning moved an afternoon that was right. */
    @Test fun aMatchSaysNothingOfTheHoursAfterIt() {
        val morning = times().take(36); val later = times().drop(180).take(36); val zone = { t: Long -> if (t <= morning.last()) berlin else bucharest }
        val got = FileClock.place(read(clarity(morning + later, zone), bucharest) + live(morning), nobody)
        assertEquals(morning + later, filed(got).map { it.timeMillis }); assertEquals(listOf(FileClock.Placed(ExportRow.SOURCE_DEXCOM_CLARITY, day, How.MATCHED, 60, true)), got.days)
        // Between two matches that agree the gap is filled, a night long and no longer.
        val two = times(2); for ((gap, sure) in listOf(100 to true, 160 to false)) { val told = two.take(150) + two.drop(150 + gap)
            val r = FileClock.place(read(clarity(two), bucharest) + live(told), nobody); assertEquals(sure, filed(r).map { it.timeMillis } == two, "$gap"); assertEquals(!sure, r.days.any { it.some }, "$gap") }
        // Everything right, and nothing known of the evening.
        val right = FileClock.place(read(clarity(times()), berlin) + live(times().take(200)), nobody); assertEquals(times(), filed(right).map { it.timeMillis })
        assertEquals(listOf("5 Dec: imported Dexcom files, time difference unconfirmed for a part of the day. No adjustment made."), FileClock.words(right.days, java.util.Locale.ENGLISH))
        assertTrue(FileClock.place(read(clarity(times()), berlin) + live(times()), nobody).days.isEmpty())
    }

    @Test fun theDayOfTheJourneyHasTwoOffsets() {
        val flight = zero + 12 * 3_600_000L; val zone = { t: Long -> if (t < flight) berlin else bucharest }
        val got = FileClock.place(read(clarity(times(), zone), bucharest), clock(Triple(zero - 86_400_000, flight - 1, 60), Triple(flight, zero + 2 * 86_400_000L, 120)))
        // The hour the clock jumped over does not exist, and around the jump the notes are an hour apart: those rows stay where they were read.
        val right = filed(got).map { it.timeMillis }.toSet(); assertTrue(times().count { it in right } >= 288 - 13, "${times().count { it in right }}"); assertEquals(288, filed(got).size)
    }

    /** The emulator's trip left the hours before the flight an hour off and twice in the report. */
    @Test fun theDayOfTheJourneyIsPlacedByTheReadings() {
        for (hours in listOf(3, 11, 12, 20)) for ((a, b) in listOf(berlin to bucharest, bucharest to berlin)) for (notes in listOf(false, true)) {
            val flight = zero + hours * 3_600_000L; val zone = { t: Long -> if (t < flight) a else b }; val all = times(); val text = clarity(all, zone); val o = { z: ZoneId -> if (z == berlin) 60 else 120 }
            val phone = if (notes) PhoneClock(listOf(zero - 86_400_000L to o(a), flight - 4 * 3_600_000L to o(a), flight + 2 * 3_600_000L to o(b), zero + 2 * 86_400_000L to o(b))) else nobody
            val got = filed(FileClock.place((read(text, berlin) + read(text, bucharest)).distinctRows() + live(all), phone)); val wrong = got.count { mgdl(it.timeMillis) != it.glucoseMgdl }
            // Flying west an hour comes twice in the file, and nothing tells its two times apart but the values.
            assertTrue(wrong <= if (a == berlin) 2 else 30, "$hours ${a.id} $notes: $wrong wrong"); assertTrue(got.size <= if (a == berlin) 290 else 320, "$hours ${a.id} $notes: ${got.size} rows")
        }
    }

    private fun pump(zone: ZoneId) = HistoricalCsv.parse("Index;Date;Time;Bolus Type;Bolus Volume Selected (U);Bolus Volume Delivered (U);Bolus Number\n" +
        "1,0;2026/12/05;08:10:20;Normal;2,8;2,8;7\n2,0;2026/12/05;12:40:05;Normal;3,1;3,1;8\n3,0;2026/12/05;19:02:44;Normal;1,5;1,5;9\n", ExportRow.SOURCE_CARELINK, zone)
    private fun liveDoses() = listOf("08:10:20" to 2.8, "12:40:05" to 3.1, "19:02:44" to 1.5).map { (t, u) -> ExportRow(LocalDateTime.parse("${day}T$t").toInstant(ZoneOffset.ofHours(1)).toEpochMilli(),
        ExportRow.SOURCE_CARELINK, ExportRow.KIND_BOLUS, insulinU = u, insulinKind = "BOLUS", activationType = "MANUAL", bolusType = "FAST", programmedFastU = u, deliveredFastU = u) }
    private fun units(rows: List<ExportRow>) = BolusLedger.records(rows).sumOf { it.insulinU ?: 0.0 }

    @Test fun aPumpFileIsPlacedByItsDosesAndNotByThePhone() {
        // Imported in Romania: an hour off, so no dose met its twin.
        assertEquals(14.8, units(pump(bucharest) + liveDoses()), 0.001)
        val elsewhere = clock(Triple(zero - 86_400_000, zero + 2 * 86_400_000L, 120))
        val got = FileClock.place(pump(bucharest) + liveDoses(), elsewhere); assertEquals(7.4, units(got.rows), 0.001); assertEquals(listOf(How.MATCHED), got.days.map { it.how })
        // Without live doses the phone's zone says nothing about the pump's clock.
        assertEquals(pump(bucharest), FileClock.place(pump(bucharest), clock(Triple(zero - 86_400_000, zero + 2 * 86_400_000L, 60))).rows)
    }

    @Test fun aPumpFileIsPlacedOnlyBetweenItsMatches() {
        val head = "Index;Date;Time;Bolus Type;Bolus Volume Selected (U);Bolus Volume Delivered (U);Bolus Number;Programmed Bolus Duration (h:mm:ss)\n"
        fun more(zone: ZoneId) = HistoricalCsv.parse(head + "1,0;2026/12/05;08:10:20;Normal;2,8;2,8;7;\n2,0;2026/12/05;12:40:05;Normal;3,1;3,1;8;\n3,0;2026/12/05;19:02:44;Normal;1,5;1,5;9;\n4,0;2026/12/05;23:10:00;Normal;2,2;2,2;10;\n", ExportRow.SOURCE_CARELINK, zone)
        fun at(rows: List<ExportRow>, id: String) = rows.filter { it.bolusId != null && it.detail?.contains(id) == true }.map { it.timeMillis }.toSet()
        val got = FileClock.place(more(bucharest) + liveDoses(), nobody)
        assertEquals(at(more(berlin), "19:02:44"), at(got.rows, "19:02:44")); assertEquals(at(more(bucharest), "23:10:00"), at(got.rows, "23:10:00")); assertEquals(listOf(true), got.days.map { it.some })
        assertEquals(listOf("5 Dec: imported CareLink files, time difference unconfirmed. No adjustment made."), FileClock.words(FileClock.place(more(bucharest), nobody).days, java.util.Locale.ENGLISH))
    }

    @Test fun theReportSaysWhatWasMoved() {
        fun d(n: Int, how: How, m: Int, source: String = ExportRow.SOURCE_DEXCOM_CLARITY) = FileClock.Placed(source, LocalDate.of(2026, 12, n), how, m)
        assertEquals(listOf("3–5 Dec: imported Dexcom times moved 1 hour later, to the time zone the phone was on.", "7 Dec: imported Dexcom files, time difference unconfirmed. No adjustment made."),
            FileClock.words(listOf(d(5, How.RECORDED, 60), d(3, How.RECORDED, 60), d(4, How.RECORDED, 60), d(7, How.UNCONFIRMED, 0)), java.util.Locale.ENGLISH))
        assertEquals(listOf("3 Dec: imported CareLink times moved 5 h 30 min earlier, to match the doses read live."), FileClock.words(listOf(d(3, How.MATCHED, -330, ExportRow.SOURCE_CARELINK)), java.util.Locale.ENGLISH))
    }

    @Test fun aFileReadInAnotherCountryIsStoredAlready() {
        val text = clarity(times()); val here = read(text, berlin).groupBy(OriginalFile::day).mapValues { (_, r) -> r.mapTo(HashSet(), OriginalFile::key) as Set<String> }
        for (zone in listOf(berlin, bucharest, ZoneId.of("America/New_York"))) assertEquals(0, OriginalFile.missing(read(text, zone)) { here[it].orEmpty() }.size, zone.id)
        assertEquals(1, OriginalFile.missing(read(text + "\n289,2026-12-06T00:02:07,EGV,99", bucharest)) { here[it].orEmpty() }.size)
    }

    @Test fun aMeasurementIsCountedOnce() {
        val file = read(clarity(times()), berlin); val told = live(times()); assertEquals(times(), SensorReadings.once(told + file).map { it.timeMillis })
        // Posted again with an alert, and a gap in the file that the phone fills.
        val gap = file.filter { it.timeMillis !in times()[100]..times()[120] }; assertEquals(288, SensorReadings.once(told + told.map { it.copy(timeMillis = it.timeMillis + 60_000) } + gap).size)
        // A source with a value each minute keeps its pace where it is alone.
        val minute = (0 until 60).map { ExportRow(zero + it * 60_000L, "nightscout", ExportRow.KIND_GLUCOSE, glucoseMgdl = 100 + it) }; assertEquals(60, SensorReadings.once(minute).size)
    }
}
