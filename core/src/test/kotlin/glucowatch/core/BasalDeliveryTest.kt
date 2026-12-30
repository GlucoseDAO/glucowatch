package glucowatch.core

import kotlin.test.*

/** Basal changes stay in the analysis and count as insulin (D52, Livia 2026-12-27). */
class BasalDeliveryTest {
    /** The record of these cases is unbroken; [FoodZonesTest] has those where it is not. */
    private val whole=listOf(Long.MIN_VALUE..Long.MAX_VALUE)
    private fun analyse(rows: List<ExportRow>,glucose: List<GlucoseReading>,now: Long=Long.MAX_VALUE)=InsulinResponse.analyse(rows,glucose,now,whole)
    private val start = 1_767_225_600_000L
    private val hour = 3_600_000L
    private fun row(at: Long, kind: String) = ExportRow(at, ExportRow.SOURCE_CARELINK, kind)
    private fun rate(at: Long, u: Double) = row(at, ExportRow.KIND_REPORTED_BASAL).copy(basalRateUPerH = u)
    private fun temp(at: Long, percent: Double, minutes: Double) = row(at, ExportRow.KIND_TEMP_BASAL).copy(basalPercent = percent, percentOfProfile = true, durationMin = minutes)
    private val bolus = row(start, ExportRow.KIND_BOLUS).copy(insulinU = 2.0)
    private val none = rate(start - 7 * hour, 0.0)
    /** Glucose falling by 50 mg/dL per unit of all insulin: a 2 U correction, and a basal of [basal] U/h at each minute from it. */
    private fun glucose(basal: (Int) -> Double = { 0.0 }) = (-72..48).map { i ->
        val t = i * 5.0
        val more = (-419 until 240).sumOf { m -> basal(m) / 60 * (InsulinResponse.effect(t - m - .5) - InsulinResponse.effect(-m - .5)) }
        GlucoseReading(start + i * 300_000L, Math.round(350 - 50 * (2 * InsulinResponse.effect(t) + more)).toInt(), Trend.None)
    }

    @Test fun allBasalThatRanCountsAndAChangeIsShown() {
        val rows = listOf(rate(start - 7 * hour, 1.0), bolus, temp(start, 200.0, 60.0))
        val last = analyse(rows, glucose { if (it in 0 until 60) 2.0 else 1.0 }).estimates.last()
        assertEquals(50.0, last.isf!!, 1.0)
        assertEquals(1.0, last.basalAboveU, .001); assertEquals(0.0, last.basalBelowU, .001); assertTrue(last.basalChanged)
        // Without any change the pattern's own insulin counts the same way (D58).
        val plain = analyse(rows.dropLast(1), glucose { 1.0 }).estimates.last()
        assertEquals(50.0, plain.isf!!, 1.0); assertFalse(plain.basalChanged); assertTrue(plain.effectiveBasalU > 2)
    }

    @Test fun aSuspendWithItsLengthTakesInsulinAwayAndOneWithoutGivesNoNumber() {
        val stop = row(start, ExportRow.KIND_SUSPEND).copy(durationMin = 60.0)
        val last = analyse(listOf(rate(start - 7 * hour, .8), bolus, stop), glucose { if (it in 0 until 60) 0.0 else .8 }).estimates.last()
        assertEquals(50.0, last.isf!!, 1.2); assertEquals(.8, last.basalBelowU, .001); assertTrue(last.basalNetU < 0)
        val open = analyse(listOf(rate(start - 7 * hour, .8), bolus, stop.copy(durationMin = null)), glucose { .8 })
        assertTrue(open.estimates.isEmpty()); assertEquals(InsulinResponse.Reason.BASAL, open.windows.single().reason)
    }

    @Test fun allThatRanHasNoGapsAndSaysWhereItIsNotKnown() {
        val rows = listOf(rate(start, 1.0), rate(start + hour, 2.0), temp(start + 2 * hour, 50.0, 60.0), row(start + 4 * hour, ExportRow.KIND_SUSPEND))
        val all = BasalDelivery.delivered(rows, start + 30 * hour)
        assertEquals(listOf(1.0, 2.0, 1.0, 2.0, null, null), all.map { it.delivered })
        assertEquals(start, all.first().start); assertEquals(start + 30 * hour, all.last().end); assertTrue(all.zipWithNext().all { (a, b) -> a.end == b.start })
        assertTrue(BasalDelivery.delivered(emptyList(), start).isEmpty())
        // The stop has no end. What shows that the pump gives again ends what is unknown; a live answer's rate, the pattern's, does not.
        fun again(row: ExportRow) = BasalDelivery.delivered(rows + row, start + 24 * hour).last { it.delivered == null }.end - start
        assertEquals(9 * hour, again(row(start + 9 * hour, ExportRow.KIND_BOLUS).copy(insulinU = 1.0)))
        assertEquals(9 * hour, again(rate(start + 9 * hour, 2.0))); assertEquals(24 * hour, again(rate(start + 9 * hour, 2.0).copy(markerType = "BASAL_RATE")))
        assertEquals(24 * hour, again(row(start + 9 * hour, ExportRow.KIND_BOLUS).copy(insulinU = .4, deliveredFastU = .4, programmedFastU = 3.0)), "a bolus cut off is no sign")
    }

    private fun state(at: Long, suspended: Boolean) = row(at, ExportRow.KIND_SUSPEND)
        .copy(markerType = ExportRow.PUMP_STATE, detail = if (suspended) """{"Suspend":"SUSPENDED"}""" else """{"Suspend":"NORMAL_PUMPING"}""")

    @Test fun aStopByHandLastsFromTheFirstAnswerThatSaysItToTheOneThatSaysItWentOn() {
        val live = (0..5).map { state(start + it * 300_000L, true) } + state(start + 30 * 60_000L, false)
        val span = BasalDelivery.changes(live + rate(start - hour, 1.0), start + 6 * hour).single()
        assertEquals(start to start + hour / 2, span.start to span.end); assertEquals(-.5, span.netU, .001)
        // The phone was out of reach after the first answer: when it went on is not known, and not guessed.
        val lost = BasalDelivery.changes(listOf(rate(start - hour, 1.0), state(start, true), state(start + hour, false)), start + 6 * hour).single()
        assertTrue(lost.unknown); assertEquals(start + hour, lost.end)
        // An imported CareLink file gives both moments itself, however far apart.
        val file = listOf(rate(start - hour, 1.0), state(start, true).copy(markerType = null), state(start + hour, false).copy(markerType = null))
        assertEquals(-1.0, BasalDelivery.changes(file, start + 6 * hour).single().netU, .001)
    }

    @Test fun aCareLinkReportsRateIsWhatRanNotThePattern() {
        // The stop's own 0 U/h, given at its start, is no pattern of 0.
        val csv = "Date,Time,Basal Rate (U/h),Suspend\n2026/01/02,06:00:00,0.8,\n2026/01/02,07:00:00,0,\n2026/01/02,07:00:00,0,USER_SUSPEND\n2026/01/02,08:00:00,0.8,NORMAL_PUMPING"
        val file = HistoricalCsv.parse(csv, ExportRow.SOURCE_CARELINK, java.time.ZoneId.of("UTC"))
        val stop = BasalDelivery.changes(file, file.last().timeMillis + 6 * hour).single()
        assertEquals(.8, stop.scheduled); assertEquals(0.0, stop.delivered); assertEquals(-.8, stop.netU, .001)
        // The doubled rate of a 200 % temporary basal is not doubled again; its pattern may step meanwhile.
        fun ran(at: Long, u: Double) = rate(at, u)
        val rows = listOf(ran(start - hour, 1.0), temp(start, 200.0, 120.0), ran(start, 2.0), ran(start + hour, 1.6), ran(start + 2 * hour, .8))
        assertEquals(listOf(1.0 to 2.0, .8 to 1.6), BasalDelivery.changes(rows, start + 3 * hour).map { it.scheduled to it.delivered })
        // CareLink's live answer gives the pattern beside the temporary basal.
        val live = listOf(rate(start - hour, 1.0), temp(start, 200.0, 60.0), rate(start + 60_000, 1.9).copy(markerType = "BASAL_RATE"))
        assertEquals(1.9, BasalDelivery.rates(live).last().second)
    }

    @Test fun nightscoutGivesAChangeOfThePatternAndAPumpItsShare() {
        fun delivered(percent: Double, ofProfile: Boolean?) = BasalDelivery.changes(listOf(rate(start - hour, 1.0),
            temp(start, percent, 60.0).copy(percentOfProfile = ofProfile)), start + 2 * hour).single().delivered!!
        assertEquals(1.3, delivered(30.0, false), 1e-9); assertEquals(.5, delivered(-50.0, false), 1e-9); assertEquals(0.0, delivered(-100.0, false), 1e-9)
        assertEquals(1.3, delivered(130.0, true), 1e-9); assertEquals(1.3, delivered(130.0, null), 1e-9)
        // Backwards too: 1.3 U/h that ran at +30 % is a pattern of 1.0, and the next 1.04 one of 0.8.
        val ran = listOf(rate(start - hour, 1.0), temp(start, 30.0, 120.0).copy(percentOfProfile = false), rate(start, 1.3), rate(start + hour, 1.04))
        assertEquals(listOf(1.0, 1.0, .8), BasalDelivery.rates(ran).map { Math.round(it.second * 1000) / 1000.0 })
        // From a treatment as Nightscout gives it, through the export's row.
        val row = with(CareLinkRows) { Treatment(start, insulinKind = InsulinKind.BASAL, basalPercent = 30.0, durationMinutes = 60.0).toTempRow() }
        assertEquals(1.3, row.basalFactor!!, 1e-9)
    }

    @Test fun aStopEndsATemporaryBasalAndItDoesNotComeBack() {
        val min = 60_000L
        fun row(at: Long, stopped: Boolean, live: Boolean) = state(at, stopped).let { if (live) it else it.copy(markerType = null) }
        for (live in listOf(false, true)) {
            // 150 % for an hour, stopped at minute 20, on again at minute 30.
            val stop = if (live) listOf(row(start + 20 * min, true, true), row(start + 25 * min, true, true), row(start + 30 * min, false, true))
                else listOf(row(start + 20 * min, true, false), row(start + 30 * min, false, false))
            val rows = listOf(rate(start - hour, 1.0), temp(start, 150.0, 60.0)) + stop
            val spans = BasalDelivery.changes(rows, start + 3 * hour)
            assertEquals(listOf(Triple(start, start + 20 * min, 1.5), Triple(start + 20 * min, start + 30 * min, 0.0)), spans.map { Triple(it.start, it.end, it.delivered!!) })
            assertEquals(listOf(false, true), spans.map { it.stopped }); assertEquals(0.0, spans.sumOf { it.netU }, 1e-9)
            // Set again after it: that one counts.
            val again = BasalDelivery.changes(rows + temp(start + 35 * min, 150.0, 30.0), start + 3 * hour)
            assertEquals(start + 35 * min to start + 65 * min, again.last().start to again.last().end); assertEquals(.25, again.last().netU, 1e-9)
        }
        // In a CareLink report, the rate after the stop is the pattern's again.
        val file = listOf(rate(start - hour, 1.0), temp(start, 150.0, 60.0), rate(start, 1.5), rate(start + 20 * min, 0.0), row(start + 20 * min, true, false),
            row(start + 30 * min, false, false), rate(start + 30 * min, 1.0))
        assertTrue(BasalDelivery.rates(file).all { it.second == 1.0 }); assertEquals(2, BasalDelivery.changes(file, start + 3 * hour).size)
        // Its end unknown: the start stays, marked as a stop.
        val open = BasalDelivery.changes(listOf(rate(start - hour, 1.0), temp(start, 150.0, 60.0), row(start + 20 * min, true, true)), start + 3 * hour).last()
        assertTrue(open.unknown && open.stopped); assertEquals(start + 20 * min, open.start)
    }

    @Test fun aLaterNotSuspendedNeverErasesAnEarlierStop() {
        fun roll(old: List<ExportRow>, vararg fresh: ExportRow) = ExportLog.roll(old, fresh.toList(), start + 2 * hour, 30 * 24 * hour)
        var kept = roll(emptyList(), state(start, true)); kept = roll(kept, state(start + 600_000L, false)); kept = roll(kept, bolus)
        assertEquals(listOf(true, false), kept.filter { it.kind == ExportRow.KIND_SUSPEND }.map { it.isSuspend })
        assertEquals(start to start + 600_000L, BasalDelivery.changes(kept + rate(start - hour, 1.0), start + hour).single().let { it.start to it.end })
    }

    @Test fun aMarkerSayingDeliveryWasNotSuspendedIsNoSuspend() {
        val saved = row(start - hour, ExportRow.KIND_SUSPEND).copy(markerType = "LOW_GLUCOSE_SUSPENDED", detail = """{"deliverySuspended":false}""")
        assertFalse(saved.isSuspend); assertTrue(saved.copy(detail = """{"deliverySuspended":true}""").isSuspend); assertTrue(saved.copy(detail = null).isSuspend)
        val plain = analyse(listOf(none, bolus), glucose()).estimates
        assertEquals(plain, analyse(listOf(none, bolus, saved), glucose()).estimates)
        assertTrue(plain.isNotEmpty())
    }

    @Test fun anAutomaticLoopsOwnDosesAreComparedWithThePattern() {
        // 0.15 U each 5 minutes is 1.8 U/h beside a pattern of 1.0 U/h.
        val pulses = (1..12).map { row(start + it * 300_000L, ExportRow.KIND_BASAL_DELIVERY).copy(insulinU = .15, automatic = true) }
        val known = BasalDelivery.changes(pulses + rate(start - hour, 1.0), start + 2 * hour)
        assertEquals(.8, known.sumOf { it.netU }, .001)
        val unknown = BasalDelivery.changes(pulses, start + 2 * hour)
        assertTrue(unknown.isNotEmpty() && unknown.all { it.unknown && it.netU == 0.0 })
        // A long-acting injection noted on the phone is no pump basal.
        assertTrue(BasalDelivery.changes(pulses.map { it.copy(source = "phone_log") }, start + 2 * hour).isEmpty())
    }

    @Test fun aTemporaryBasalEndsAtItsCancelAndFollowsThePattern() {
        val rows = listOf(rate(start, 1.0), rate(start + hour, 2.0), temp(start + hour / 2, 150.0, 240.0), temp(start + 2 * hour, 100.0, 0.0))
        val spans = BasalDelivery.changes(rows, start + 6 * hour)
        assertEquals(listOf(1.0 to 1.5, 2.0 to 3.0), spans.map { it.scheduled to it.delivered })
        assertEquals(.25 + 1.0, spans.sumOf { it.netU }, .001)
        // What comes later does not change what was said before it.
        assertEquals(spans.first(), BasalDelivery.changes(rows.dropLast(1), start + hour).single())
    }

    @Test fun everyDoseAndMealSaysWhyItGaveNoPoint() {
        val meal = row(start + hour, ExportRow.KIND_MEAL).copy(carbsG = 30.0)
        val windows = analyse(listOf(none, bolus, meal), glucose()).windows
        assertEquals(InsulinResponse.Reason.FOOD, windows.single { !it.food }.reason)
        assertTrue(windows.single { it.food }.time == meal.timeMillis)
        val gave = analyse(listOf(none, bolus), glucose())
        assertNull(gave.windows.single().reason)
        assertEquals(InsulinResponse.Reason.TOO_RECENT, analyse(listOf(none, bolus), glucose(), start + hour).windows.single().reason)
    }

    @Test fun aMissingLengthAndAMissingRateAreNotTheSame() {
        val stop = row(start, ExportRow.KIND_SUSPEND).copy(durationMin = 10.0)
        val noRate = BasalDelivery.changes(listOf(stop), start + 6 * hour).single()
        assertTrue(noRate.unknown); assertFalse(noRate.openEnd); assertEquals(0.0, noRate.delivered); assertNull(noRate.scheduled)
        assertTrue(BasalDelivery.changes(listOf(rate(start - hour, 1.0), stop.copy(durationMin = null)), start + 6 * hour).single().openEnd)
        val share = BasalDelivery.changes(listOf(temp(start, 150.0, 60.0)), start + 6 * hour).single()
        assertTrue(share.unknown); assertFalse(share.openEnd)
    }
}
