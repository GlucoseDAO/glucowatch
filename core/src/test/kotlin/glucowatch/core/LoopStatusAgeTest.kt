package glucowatch.core

import kotlin.test.*

/** A value carried through partial reports is as old as the report that gave it (issue #46). */
class LoopStatusAgeTest {
    private val now = 1_767_225_600_000L
    private fun ago(minutes: Int) = now - minutes * 60_000L

    @Test fun carbsReportedFortyMinutesAgoAreNotCurrentAfterTwoInsulinReports() {
        val first = LoopStatus(ago(40), cob = 12.0)
        val second = LoopStatus(ago(20), iob = 1.0).mergedOnto(first)
        assertEquals(12.0, second.cob)
        assertEquals(ago(40), second.cobMillis)
        assertEquals(12.0, second.fresh(ago(15))!!.cob)
        // No third report: the insulin is current, the carbs are past their own half hour.
        assertNull(second.fresh(now)!!.cob)
        assertEquals(1.0, second.fresh(now)!!.iob)
        val third = LoopStatus(now, iob = 0.8).mergedOnto(second)
        assertNull(third.cob)
        assertEquals(0.8, third.iob)
    }

    @Test fun insulinAndEventualGlucoseAgeByTheirOwnTimeToo() {
        val merged = LoopStatus(now, cob = 5.0).mergedOnto(LoopStatus(ago(20), cob = 6.0).mergedOnto(LoopStatus(ago(40), iob = 2.0, eventualMgdl = 90.0)))
        assertNull(merged.iob)
        assertNull(merged.eventualMgdl)
        assertEquals(5.0, merged.cob)
    }

    @Test fun aValueReportedAgainGetsTheNewTime() {
        val merged = LoopStatus(now, cob = 0.0).mergedOnto(LoopStatus(ago(20), iob = 1.0).mergedOnto(LoopStatus(ago(30), cob = 12.0)))
        assertEquals(0.0, merged.cob)
        assertEquals(now, merged.cobMillis)
        assertEquals(ago(20), merged.iobMillis)
    }

    @Test fun ownTimesSurviveStorageAndOlderVersionsStillReadTheRest() {
        val points = listOf(PredictedPoint(now, 110.0), PredictedPoint(now + 300_000, 115.0))
        val merged = LoopStatus(ago(10), iob = 1.0, forecast = points, forecastName = "COB").mergedOnto(LoopStatus(ago(30), cob = 12.0))
        val text = CacheFormat.encodeLoop(merged)
        assertEquals(merged, CacheFormat.decodeLoop(text))
        // What 0.1.45 does with it: five fields before the bar, and every entry after it whose key is not a time skipped.
        assertEquals(5, text.substringBefore('|').split(',').size)
        assertEquals(points.map { it.timeMillis }, text.substringAfter('|').split(';').mapNotNull { it.substringBefore(':').toLongOrNull() })
        // A status whose values are all its own is written as before, and one written before is read as such.
        val whole = LoopStatus(now, iob = 1.0, cob = 2.0, forecast = points, forecastName = "COB")
        assertFalse(CacheFormat.encodeLoop(whole).contains("iob"))
        assertEquals(whole, CacheFormat.decodeLoop("$now,1.0,2.0,,COB|$now:110.0;${now + 300_000}:115.0"))
    }

    @Test fun aCarriedValueYieldsToAFresherOneOfAnotherSource() {
        // Nightscout reported at 12:00 with insulin from 11:35; the pump's own is from 11:57.
        val nightscout = LoopStatus(now, cob = 5.0).mergedOnto(LoopStatus(ago(25), iob = 2.0))
        val pump = LoopStatus(ago(3), iob = 1.2)
        for (merged in listOf(nightscout.mergedOnto(pump), pump.mergedOnto(nightscout))) {
            assertEquals(1.2, merged.iob)
            assertEquals(ago(3), merged.iobMillis)
            assertEquals(5.0, merged.cob)
            assertEquals(1.2, merged.fresh(now + 10 * 60_000L)!!.iob)
        }
    }

    private fun status(json: String) = NightscoutClient.parseLoopStatus(
        kotlinx.serialization.json.Json.parseToJsonElement(json).let { it as kotlinx.serialization.json.JsonArray }
            .map { it as kotlinx.serialization.json.JsonObject })!!

    @Test fun aRepeatedDeterminationDoesNotMakeItsCarbsNew() {
        val at = NightscoutClient.parseTime("2026-09-25T12:00:00.000Z")!!
        val loop = status("""[{"created_at":"2026-09-25T12:00:05.000Z","openaps":{
            "suggested":{"IOB":3.0,"COB":12,"eventualBG":150,"timestamp":"2026-09-25T11:20:00.000Z"},
            "iob":{"iob":1.1,"time":"2026-09-25T12:00:00.000Z"}}}]""")
        assertEquals(at, loop.timeMillis)
        assertEquals(1.1, loop.fresh(at)!!.iob)
        assertNull(loop.fresh(at)!!.cob)
        assertNull(loop.fresh(at)!!.eventualMgdl)
    }

    @Test fun insulinFromTheDeterminationHasItsTime() {
        val loop = status("""[{"created_at":"2026-09-25T12:00:05.000Z","openaps":{
            "suggested":{"IOB":3.0,"COB":12,"timestamp":"2026-09-25T11:20:00.000Z"},"iob":{"time":"2026-09-25T12:00:00.000Z"}}}]""")
        assertNull(loop.fresh(loop.timeMillis)!!.iob)
    }

    @Test fun loopOnIosDatesItsValuesApart() {
        val loop = status("""[{"created_at":"2026-09-25T12:00:05.000Z","loop":{"timestamp":"2026-09-25T12:00:00.000Z",
            "iob":{"iob":1.5,"timestamp":"2026-09-25T12:05:00.000Z"},"cob":{"cob":20,"timestamp":"2026-09-25T11:20:00.000Z"}}}]""")
        assertEquals(loop.timeMillis, loop.iobMillis)
        assertEquals(1.5, loop.fresh(loop.timeMillis)!!.iob)
        assertNull(loop.fresh(loop.timeMillis)!!.cob)
    }
}
