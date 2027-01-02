package glucowatch.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class EmptySlotsTest {
    private val hour = 3_600_000L
    private fun slot(t: Long, state: String? = "NO_DATA_FROM_PUMP", mgdl: Int? = null, value: Double? = 0.0, source: String = ExportRow.SOURCE_CARELINK) =
        ExportRow(t, source, ExportRow.KIND_GLUCOSE, glucoseMgdl = mgdl, value = value.takeIf { mgdl == null }, sensorState = state, markerType = "SG")
    /** A day of reads, each five minutes, each leaving 280 places at times of its own. */
    private fun reads() = (0 until 24).flatMap { r -> (0 until 280).map { slot(r * 7_001L + it * 300_000L) } }

    @Test fun anHourKeepsOne() {
        val kept = EmptySlots.thin(reads()); assertEquals(24, kept.size); assertEquals(0, kept.first().timeMillis)
        assertSame(kept, EmptySlots.thin(kept)); assertEquals(kept, EmptySlots.thin(kept + reads().drop(1)).sortedBy { it.timeMillis })
    }
    @Test fun nothingElseGoes() {
        val real = listOf(slot(1000, mgdl = 120), slot(1001, mgdl = 121), slot(1002, value = 30.0), slot(1003, source = "dexcom_share"), slot(1004).copy(markerType = null),
            ExportRow(1005, ExportRow.SOURCE_CARELINK, ExportRow.KIND_BOLUS, insulinU = 1.0), ExportRow(1006, ExportRow.SOURCE_CARELINK, ExportRow.KIND_IOB, iobU = 1.0))
        val kept = EmptySlots.thin(reads() + real); assertTrue(kept.containsAll(real)); assertEquals(24 + real.size, kept.size)
        assertSame(real, EmptySlots.thin(real))
    }
    /** gluco-astra, 2027-01-02: a place with a field of its own went with the others. */
    @Test fun aPlaceThatSaysMoreStays() {
        val place = """{"timeChange":"false","version":"1","relativeOffset":"-300"}"""
        assertEquals(1, EmptySlots.thin(listOf(slot(0), slot(1).copy(detail = place), slot(2).copy(detail = "{}"), slot(3).copy(detail = """{"index":4,"timeChange":false}"""))).size)
        val more = listOf("""{"quality":"B"}""", """{"version":"1","quality":"B"}""", """{"quality":"B","version":"1"}""", """{"timeChange":"true"}""", """{"relativeOffset":"x"}""", """{"version":"1""", "text").mapIndexed { i, d -> slot(10L + i).copy(detail = d) } +
            listOf(slot(30).copy(trend = "UP"), slot(31).copy(iobU = 1.0), slot(32).copy(bolusId = "4"), slot(33).copy(durationMin = 5.0), slot(34).copy(carbsG = 0.0))
        val kept = EmptySlots.thin(listOf(slot(0), slot(1)) + more); assertEquals(listOf(slot(0)) + more, kept); assertEquals(setOf("quality", "timeChange"), EmptySlots.keptFor(kept))
        // As CareLink's answer is read: the state again, one place with a quality, a value.
        val told = Json.parseToJsonElement("""{"sgs":[{"sg":0,"timestamp":"2026-01-01T00:00:00Z","sensorState":"NO_DATA_FROM_PUMP","version":1,"timeChange":false},{"sg":0,"timestamp":"2026-01-01T00:05:00Z","sensorState":"NO_DATA_FROM_PUMP","quality":"B"},{"sg":0,"timestamp":"2026-01-01T00:07:00Z","sensorState":"NO_DATA_FROM_PUMP","version":1,"timeChange":false},{"sg":120,"timestamp":"2026-01-01T00:10:00Z"}]}""") as JsonObject
        val rows = CareLinkClient.parse(told, java.time.Instant.parse("2026-01-01T01:00:00Z").toEpochMilli()).exportRows.filter { it.markerType == "SG" }.sortedBy { it.timeMillis }; assertEquals(4, rows.size)
        assertEquals(listOf(rows[0], rows[1], rows[3]), EmptySlots.thin(rows))
    }
    @Test fun anotherStateIsSaid() {
        assertEquals(2, EmptySlots.thin(listOf(slot(0), slot(10), slot(20, "WARM_UP"), slot(30, "WARM_UP"))).size)
        // The reading before and after a gap, and the gap itself, stay.
        assertEquals(listOf(120, null, 130), EmptySlots.thin(listOf(slot(0, mgdl = 120), slot(300_000), slot(600_000), slot(hour - 1, mgdl = 130))).map { it.glucoseMgdl })
    }
}
