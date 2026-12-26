package glucowatch.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import kotlin.test.*

/** Dual and square wave boluses (issue #54). The amounts are invented; [silent] has the fields a MiniMed 780G really sends. */
class ExtendedBolusTest {
    private val min = 60_000L
    private val start = Instant.parse("2026-12-25T12:00:00Z").toEpochMilli()

    private fun parse(minutesLater: Int, values: String, banner: String = ""): CareLinkData {
        val at = Instant.ofEpochMilli(start + minutesLater * min)
        return CareLinkClient.parse(Json.parseToJsonElement("""{"lastConduitDateTime":"$at","lastConduitUpdateServerDateTime":"$at",$banner
            "markers":[{"type":"INSULIN","timestamp":"2026-12-25T12:00:00Z","data":{"dataValues":{"activationType":"MANUAL",$values}}}]}""") as JsonObject, at.toEpochMilli())
    }
    private fun dual(given: Double, more: String = "") =
        """"deliveredFastAmount":1.0,"programmedFastAmount":1.0,"programmedExtendedAmount":2.0,"deliveredExtendedAmount":$given,"programmedDuration":30$more"""

    @Test fun `a finished dual bolus is a direct dose and an extended one over its time`() {
        val doses = parse(60, dual(2.0)).treatments
        assertEquals(listOf(Treatment(start, insulin = 1.0), Treatment(start, insulin = 2.0, durationMinutes = 30.0)), doses)
        assertEquals(3.0, doses.lastManualBolus(start + 60 * min)!!.insulin, "the last bolus is the one the person set")
        assertEquals("used: bolus 1 U and extended bolus 2 U over 30 min", parse(60, dual(2.0)).notes.single { it.used.startsWith("used: bolus") }.used)
    }

    @Test fun `while it runs, what was given so far stands beside the plan`() {
        val running = parse(18, dual(1.2, ""","completed":false""")).treatments.single { it.isExtended }
        assertEquals(1.2, running.insulin); assertEquals(18.0, running.durationMinutes)
        assertEquals(ExtendedPlan(2.0, 30.0), running.plan)
    }

    @Test fun `a slow part of which the pump has reported nothing yet is shown from its plan`() {
        for (given in listOf(""""deliveredExtendedAmount":0""", """"deliveredExtendedAmount":null""", """"completed":false""")) {
            val doses = parse(6, """"deliveredFastAmount":1.0,"programmedFastAmount":1.0,"programmedExtendedAmount":2.0,"programmedDuration":30,$given""").treatments
            assertEquals(listOf(Treatment(start, insulin = 1.0), Treatment(start, insulin = 0.0, durationMinutes = 0.0, plan = ExtendedPlan(2.0, 30.0))), doses, given)
            val slow = doses.single { it.isExtended }
            assertEquals("Extended bolus 2 U in 30 min, about 1 of 2 U so far", slow.extendedDescription(start + 15 * min))
            assertEquals("0 of 2 U at the last report", slow.extendedAt(start + 40 * min).label(slow.plan), "never said as given without a report")
            assertEquals(1.0, doses.lastManualBolus(start + 6 * min)!!.insulin)
            assertEquals(doses, LogFollow.reported(doses, emptyList()), "both parts stand in Home's list")
            assertEquals(doses, CacheFormat.decodeTreatments(CacheFormat.encodeTreatments(doses)))
            val first = start - 10 * min
            val context = ForecastTherapy(listOf(TherapyRange(first - 60 * min, start + 60 * min)), emptyList())
            val bolus = ForecastFeatures.therapy(first, 6, start + 15 * min, doses, context)[1]
            assertEquals(1f, bolus.sum(), 1e-3f, "the forecast counts only what was reported"); assertTrue(bolus.all { it.isFinite() })
        }
        val square = parse(6, """"deliveredFastAmount":0,"programmedExtendedAmount":2.0,"deliveredExtendedAmount":0,"programmedDuration":30""").treatments
        assertEquals(ExtendedPlan(2.0, 30.0), square.single().plan)
    }

    @Test fun `a planned slow part that never came is not drawn`() {
        val nothing = """"deliveredFastAmount":1.0,"programmedExtendedAmount":2.0,"deliveredExtendedAmount":0,"programmedDuration":30"""
        assertEquals(listOf(Treatment(start, insulin = 1.0)), parse(60, nothing).treatments, "its time is over")
        assertEquals(listOf(Treatment(start, insulin = 1.0)), parse(6, "$nothing,\"completed\":true").treatments, "cancelled at once")
    }

    @Test fun `one cut short ran for its share of the time, or for the time the pump says`() {
        assertEquals(15.0, parse(60, dual(1.0)).treatments.single { it.isExtended }.durationMinutes)
        assertEquals(12.0, parse(60, dual(1.0, ""","effectiveDuration":12""")).treatments.single { it.isExtended }.durationMinutes)
        assertEquals(15.0, parse(18, dual(1.0, ""","completed":true""")).treatments.single { it.isExtended }.durationMinutes)
        assertTrue(parse(60, dual(1.0)).treatments.all { it.plan == null })
    }

    @Test fun `a square bolus has no direct part, and a normal one no extended part`() {
        val square = parse(60, """"deliveredFastAmount":0,"programmedExtendedAmount":2.0,"deliveredExtendedAmount":2.0,"programmedDuration":60""").treatments
        assertEquals(listOf(Treatment(start, insulin = 2.0, durationMinutes = 60.0)), square)
        val normal = parse(60, """"deliveredFastAmount":4.5,"deliveredExtendedAmount":0,"programmedDuration":0,"effectiveDuration":0""").treatments
        assertEquals(listOf(Treatment(start, insulin = 4.5)), normal)
    }

    /** A dual bolus of 1.5 and 2 U as a 780G reports it: no duration, and nothing given until it is over. */
    private fun silent(over: Boolean, slow: Double = 2.0) = """"insulinType":"UNKNOWN","programmedFastAmount":1.5,"programmedExtendedAmount":2.0,""" +
        """"deliveredFastAmount":${if (over) 1.5 else 0.0},"deliveredExtendedAmount":${if (over) slow else 0.0},"completed":$over,"bolusType":"MULTIWAVE""""
    private fun said(data: CareLinkData) = data.notes.single { it.entry == "marker INSULIN" }.used

    private fun banner(left: Int?) = """"pumpBannerState":[{"type":"DUAL_BOLUS"${if (left == null) "" else ",\"timeRemaining\":$left"}}],"activeInsulin":{"amount":2.4},"""
    private val context = ForecastTherapy(listOf(TherapyRange(start - 70 * min, start + 120 * min)), emptyList())
    private fun counted(doses: List<Treatment>, minute: Int) = ForecastFeatures.therapy(start - 10 * min, 24, start + minute * min, doses, context)[1].filter { it.isFinite() }.sum()

    @Test fun `with no length from the pump, 30 minutes are taken while it runs, and counted`() {
        val data = parse(10, silent(false))
        val (direct, slow) = data.treatments
        assertEquals(Treatment(start, insulin = 1.5, length = ExtendedLength.ASSUMED), direct)
        assertEquals(Treatment(start, durationMinutes = 10.0, plan = ExtendedPlan(2.0, 30.0), length = ExtendedLength.ASSUMED), slow)
        assertFalse(direct.isExtended)
        assertEquals("used: bolus 1.5 U, set and not reported yet and extended bolus 0 U over 10 min so far, of 2 U in 30 min; no duration in it, 30 min assumed", said(data))
        assertEquals("Extended bolus 2 U in about 30 min, about 1 of 2 U so far", slow.extendedDescription(start + 15 * min))
        assertEquals(2.5f, counted(data.treatments, 15), 1e-3f, "the direct part and half of the slow one")
        assertEquals(3.5f, counted(data.treatments, 40), 1e-3f)
        assertEquals("about 2 of 2 U so far", slow.extendedAt(start + 30 * min).label(slow.plan))
        assertEquals("about 2 U, end not reported", slow.extendedAt(start + 45 * min).label(slow.plan)); assertEquals(start + 30 * min, slow.extendedAt(start + 45 * min).until)
        val doses = data.treatments
        val last = doses.lastManualBolus(start + 12 * min)!!
        assertEquals(3.5, last.insulin); assertNotNull(last.plan, "the amount is what was set, and the line says so")
        assertNull(doses.lastManualBolus(start + 60 * min)!!.plan)
        assertEquals(doses, CacheFormat.decodeTreatments(CacheFormat.encodeTreatments(doses)))
        assertTrue(CacheFormat.encodeTreatments(doses).split(';').all { it.split(',').size == 9 }, "an older version takes such rows")
        assertEquals(doses, LogFollow.reported(doses, emptyList()))
        assertEquals(emptyList(), LogFollow.reported(doses, listOf(Treatment(start + min, insulin = 3.5))), "logged by hand as one amount")
        val rows = ExportRow.fromCareLinkCache(emptyList(), doses, null)
        assertEquals(0.0, rows.sumOf { it.insulinU ?: 0.0 }, "an export holds only what the pump reported"); assertTrue(rows.all { it.durationMin == null })
        // Still running after 30 minutes: all of it is counted, and it still runs.
        val late = parse(50, silent(false)).treatments.last()
        assertEquals(50.0, late.plan!!.minutes); assertTrue(late.extendedAt(start + 55 * min).running); assertEquals(2.0, late.extendedAt(start + 55 * min).units)
        // The pump's clock some seconds ahead of the upload's.
        assertEquals(0.0, ExtendedBolus.parts(start, 0.0, 0.0, 2.0, null, null, false, start - 3_000, programmedDirect = 1.5).last().durationMinutes)
    }

    @Test fun `the time left on the pump's banner gives the length`() {
        val data = parse(10, silent(false), banner(50))
        assertEquals(ExtendedPlan(2.0, 60.0), data.treatments.last().plan); assertEquals(ExtendedLength.BANNER, data.treatments.last().length)
        assertEquals("Extended bolus 2 U in 60 min, about 1 of 2 U so far", data.treatments.last().extendedDescription(start + 30 * min))
        assertTrue(said(data).endsWith("the length is from the pump's banner"))
        assertTrue("timeRemaining=50" in data.notes.single { it.entry == "banner" }.reported, "the log shows it")
        assertEquals("amount=2.4", data.notes.single { it.entry == "activeInsulin" }.reported)
        assertTrue(parse(180, silent(true), banner(null)).notes.none { it.entry == "activeInsulin" }, "two hours from the start only")
        for (none in listOf(null, 0, 600)) assertEquals(ExtendedLength.ASSUMED, parse(10, silent(false), banner(none)).treatments.last().length, "$none")
        fun over(minute: Int, slow: Double = 2.0) = ExtendedBolus.seen(data.treatments, parse(minute, silent(true, slow)).treatments, start + minute * min).last()
        assertEquals(60.0, over(90).durationMinutes); assertEquals(ExtendedLength.BANNER, over(90).length)
        assertEquals(0.5, over(20, 0.5).insulin); assertEquals(ExtendedLength.SEEN, over(20, 0.5).length, "stopped early")
    }

    @Test fun `a running one hides its logged copy from the forecast, and is counted once`() {
        val logged = listOf(Treatment(start + min, insulin = 3.5))
        fun sum(doses: List<Treatment>, origin: Int, at: Int) = LoggedTreatments.forForecast(doses, logged, start + origin * min, start + at * min, false).treatments.sumOf { it.insulin }
        assertEquals(2.5, sum(parse(10, silent(false)).treatments, 14, 15), 1e-9)
        assertEquals(1.9, sum(parse(5, silent(false)).treatments, -2, 6), 1e-9, "begun after the last reading")
        assertEquals(3.5, sum(parse(40, silent(true)).treatments, 40, 41), 1e-9)
    }

    @Test fun `over, the pump's amounts replace the estimate`() {
        val data = parse(60, silent(true))
        val doses = data.treatments
        assertEquals(listOf(Treatment(start, insulin = 1.5), Treatment(start, insulin = 2.0, durationMinutes = 30.0, length = ExtendedLength.ASSUMED)), doses)
        assertEquals("used: bolus 1.5 U and extended bolus 2 U over 30 min; no duration in it, 30 min assumed", said(data))
        assertEquals("Extended bolus 2 U in about 30 min", doses.last().extendedDescription(now)); assertEquals("2 U extended", doses.last().extendedAt(now).label(null))
        assertEquals(doses, CacheFormat.decodeTreatments(CacheFormat.encodeTreatments(doses)))
        assertEquals(3.5, doses.lastManualBolus(now)!!.insulin)
        assertEquals(3.5, mergeTreatments(listOf(doses, listOf(Treatment(start + min, insulin = 3.5)))).sumOf { it.insulin }, "the same bolus on a site")
        assertTrue(ExportRow.fromCareLinkCache(emptyList(), doses, null).all { it.durationMin == null })
        assertEquals(0.5, parse(60, silent(true, slow = 0.5)).treatments.last().insulin, "stopped early: only what was given")
        assertEquals(7.5, parse(60, silent(true, slow = 0.5)).treatments.last().durationMinutes)
        assertEquals(20.0, parse(20, silent(true)).treatments.last().durationMinutes, "over after 20 minutes: it did not run for 30")
        assertEquals(listOf(Treatment(start, insulin = 1.5)), parse(60, silent(true, slow = 0.0)).treatments)
    }

    @Test fun `the end is taken from the two answers around it, and kept`() {
        fun at(minute: Int, over: Boolean) = parse(minute, silent(over)).treatments
        fun next(old: List<Treatment>, minute: Int) = ExtendedBolus.seen(old, at(minute, true), start + minute * min)
        val ended = next(at(30, false), 35)
        assertEquals(Treatment(start, insulin = 2.0, durationMinutes = 32.5, length = ExtendedLength.SEEN), ended.last())
        val cached = CacheFormat.decodeTreatments(CacheFormat.encodeTreatments(ended)); assertEquals(ended, cached)
        assertEquals(ended, next(cached, 60), "every later answer lists it without a length again")
        val unseen = next(at(50, false), 95).last()
        assertEquals(ExtendedLength.ASSUMED, unseen.length); assertEquals(50.0, unseen.durationMinutes, "it was still running then")
        assertEquals(30.0, next(emptyList(), 35).last().durationMinutes)
        val moved = at(30, false).map { it.copy(timeMillis = it.timeMillis - 10 * min) }
        assertEquals(ExtendedLength.ASSUMED, next(moved, 35).last().length, "another bolus")
    }

    @Test fun `the forecast gets the extended part spread over its time`() {
        val first = start - 10 * min
        val context = ForecastTherapy(listOf(TherapyRange(first - 60 * min, start + 60 * min)), emptyList())
        val doses = parse(60, dual(2.0)).treatments
        val bolus = ForecastFeatures.therapy(first, 13, first + 60 * min, doses, context)[1]
        // Slots end at 11:50, 11:55, 12:00, 12:05 …: the direct unit counts in the one that ends at 12:00.
        assertEquals(1f, bolus[2], 1e-4f)
        for (i in 3..8) assertEquals(2f / 6, bolus[i], 1e-4f)
        assertEquals(0f, bolus[9]); assertEquals(3f, bolus.sum(), 1e-3f)
        val early = ForecastFeatures.therapy(first, 6, start + 15 * min, doses, context)[1]
        assertEquals(2f, early.sum(), 1e-3f, "at 12:15 half of the extended part was given")
    }

    @Test fun `it survives the cache, and a version before it still reads the doses`() {
        val doses = parse(18, dual(1.2)).treatments
        val text = CacheFormat.encodeTreatments(doses)
        assertEquals(doses, CacheFormat.decodeTreatments(text))
        assertTrue(text.split(';').all { it.split(',').size in setOf(8, 9) }, "0.1.45 takes rows of eight or nine fields only")
    }

    @Test fun `it is no temporary basal, in the export or in the report`() {
        val data = parse(60, dual(2.0))
        assertTrue(data.exportRows.none { it.kind == ExportRow.KIND_TEMP_BASAL })
        assertEquals(1, data.exportRows.count { it.kind == ExportRow.KIND_BOLUS })
        assertTrue(data.treatments.tempBasals().isEmpty())
        val rows = ExportRow.fromCareLinkCache(emptyList(), data.treatments, null)
        assertEquals(listOf(null, 2.0), rows.map { it.deliveredExtendedU }); assertEquals(listOf(1.0, 2.0), rows.map { it.insulinU })
    }

    private val now = start + 60 * min
    private val parts get() = parse(60, dual(2.0)).treatments

    @Test fun `the same bolus as one dose on another source is not counted again, in either order`() {
        val site = listOf(Treatment(start + min, insulin = 3.0, carbs = 40.0), Treatment(start + 50 * min, insulin = 3.0))
        for (sources in listOf(listOf(parts, site), listOf(site, parts))) {
            val all = mergeTreatments(sources)
            assertEquals(6.0, all.sumOf { it.insulin }, "the dual bolus once, and the later dose of its own")
            assertEquals(40.0, all.sumOf { it.carbs }); assertEquals(1, all.count { it.isExtended })
        }
        val running = parse(18, dual(1.2)).treatments
        for (same in listOf(2.2, 3.0)) assertEquals(2.2, mergeTreatments(listOf(running, listOf(Treatment(start, insulin = same)))).sumOf { it.insulin }, 1e-9)
        assertEquals(3.2, mergeTreatments(listOf(running, listOf(Treatment(start + min, insulin = 1.0, carbs = 5.0)))).sumOf { it.insulin }, 1e-9, "another amount is a dose of its own")
        val square = Treatment(start + min, insulin = 0.4, durationMinutes = 6.0, plan = ExtendedPlan(2.0, 30.0))
        assertEquals(1.9, mergeTreatments(listOf(listOf(Treatment(start, insulin = 1.5), square), listOf(Treatment(start, insulin = 1.5), Treatment(start + min, insulin = 2.0)))).sumOf { it.insulin }, 1e-9)
        assertEquals(6.0, mergeTreatments(listOf(parts + Treatment(start + min, insulin = 3.0), emptyList())).sumOf { it.insulin }, "one source's own doses are all doses")
        assertEquals(6.0, mergeTreatments(listOf(parts, listOf(Treatment(start, insulin = 3.0), Treatment(start + min, insulin = 3.0)))).sumOf { it.insulin })
    }

    @Test fun `logged by hand as one amount, it hides both parts of the reported one`() {
        val logged = listOf(Treatment(start + 2 * min, insulin = 3.0))
        assertEquals(emptyList(), LogFollow.reported(parts, logged))
        assertEquals(emptyList(), LogFollow.reported(parse(18, dual(1.2)).treatments, logged), "while it runs, too")
        assertEquals(parts, LogFollow.reported(parts, listOf(Treatment(start, insulin = 1.0))), "another amount is another dose")
    }

    @Test fun `the export counts each bolus once, from the pump's row and the cache`() {
        for ((values, units) in listOf(dual(2.0) to 3.0, """"deliveredFastAmount":4.5,"programmedFastAmount":4.5,"bolusType":"FAST"""" to 4.5,
            """"deliveredExtendedAmount":2.0,"programmedExtendedAmount":2.0,"programmedDuration":60,"bolusType":"SQUARE"""" to 2.0,
            """"deliveredExtendedAmount":2.0,"programmedExtendedAmount":2.0,"programmedDuration":60""" to 2.0, silent(true) to 3.5)) {
            val data = parse(60, values)
            val cached = ExportRow.fromCareLinkCache(emptyList(), data.treatments, null)
            for (rows in listOf(ExportLog.prefer(data.exportRows, cached), ExportLog.prefer(cached, data.exportRows)))
                assertEquals(units, rows.filter { it.kind == ExportRow.KIND_BOLUS }.sumOf { it.insulinU ?: 0.0 }, values)
            assertEquals(units, BolusLedger.unitsBetween(BolusLedger.records(data.exportRows + cached), start, now), 1e-9, "rows already stored twice")
            assertEquals(units, ExportLog.prefer(emptyList(), cached).sumOf { it.insulinU ?: 0.0 }, "the cache alone")
            assertEquals(cached.size, cached.map { glucowatch.core.store.HealthTracks.recordId(it) }.toSet().size)
        }
    }

    @Test fun `a time that only repeats the plan does not end a running bolus, and milliseconds are minutes`() {
        val running = parse(18, dual(1.2, ""","effectiveDuration":30,"completed":false""")).treatments.single { it.isExtended }
        assertEquals(18.0, running.durationMinutes!!, 1e-9); assertEquals(ExtendedPlan(2.0, 30.0), running.plan)
        assertNotNull(parse(18, dual(1.2, ""","effectiveDuration":30""")).treatments.single { it.isExtended }.plan)
        assertNull(parse(18, dual(1.0, ""","effectiveDuration":15""")).treatments.single { it.isExtended }.plan, "stopped after 15 minutes")
        val millis = parse(60, dual(2.0).replace("\"programmedDuration\":30", "\"programmedDuration\":1800000"))
        assertEquals(30.0, millis.treatments.single { it.isExtended }.durationMinutes)
    }

    @Test fun `between two reports the amount so far is an estimate and says so`() {
        val running = parse(18, dual(1.2)).treatments.single { it.isExtended }
        fun said(minute: Int) = running.extendedAt(start + minute * min).label(running.plan)
        assertEquals("1.2 of 2 U so far", said(18)); assertEquals("about 1.5 of 2 U so far", said(23))
        assertEquals("1.2 of 2 U at the last report", said(45), "past its end, with no report since")
        assertEquals("Extended bolus 2 U in 30 min, about 1.5 of 2 U so far", running.extendedDescription(start + 23 * min))
        val over = parts.single { it.isExtended }
        assertEquals("2 U extended", over.extendedAt(now).label(null)); assertEquals("Extended bolus 2 U in 30 min", over.extendedDescription(now))
    }

    @Test fun `begun after the last reading, what went in by now reaches the forecast`() {
        val routed = LoggedTreatments.forForecast(parts, emptyList(), start - 2 * min, start + 6 * min, false).treatments
        assertTrue(routed.all { it.timeMillis == start - 2 * min }); assertEquals(1.4, routed.sumOf { it.insulin }, 1e-9)
    }
}
