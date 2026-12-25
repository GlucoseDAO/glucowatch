package glucowatch.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import kotlin.test.*

/** Dual and square wave boluses (issue #54). The answers are invented: none from a pump has been seen yet. */
class ExtendedBolusTest {
    private val min = 60_000L
    private val start = Instant.parse("2026-12-25T12:00:00Z").toEpochMilli()

    private fun parse(minutesLater: Int, values: String): CareLinkData {
        val at = Instant.ofEpochMilli(start + minutesLater * min)
        return CareLinkClient.parse(Json.parseToJsonElement("""{"lastConduitDateTime":"$at","lastConduitUpdateServerDateTime":"$at",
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

    @Test fun `without a duration it stays one dose, and the log says so`() {
        val data = parse(60, """"deliveredFastAmount":1.0,"deliveredExtendedAmount":2.0""")
        assertEquals(listOf(Treatment(start, insulin = 3.0)), data.treatments)
        assertTrue(data.notes.any { "has no duration" in it.used })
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
}
