package glucowatch.core

import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** The running temporary basal in CareLink's `basal` object and the CareLink log (issue #41). The answers here are written by hand. */
class CareLinkLogTest {
    private val upload = NightscoutClient.parseTime("2026-12-11T12:00:00Z")!!
    private val min = 60_000L

    private fun parse(extra: String, at: Long = upload, now: Long = at + 2 * min) =
        CareLinkClient.parse(Json.parseToJsonElement("""{"lastMedicalDeviceDataUpdateServerTime":$at,"firstName":"Maria","lastName":"Sample",
            "medicalDeviceInformation":{"modelNumber":"MMT-1885","deviceSerialNumber":"NG123"},$extra}""") as JsonObject, now)

    private fun temps(data: CareLinkData) = data.treatments.filter { it.startsTemp }
    private fun CareLinkData.note(entry: String) = notes.single { it.entry == entry }

    @Test
    fun `a percentage running in the basal object is a temporary basal from the pump's upload`() {
        val data = parse(""""basal":{"activeBasalPattern":"BASAL1","basalRate":0.8,"tempBasalType":"PERCENT","tempBasalPercentage":130,"tempBasalRate":1.04,"tempBasalDurationRemaining":45}""")
        val temp = temps(data).single()
        assertEquals(130.0, temp.basalPercent); assertNull(temp.basalRate); assertTrue(temp.percentOfProfile)
        assertEquals(upload, temp.timeMillis); assertEquals(45.0, temp.durationMinutes)
        assertEquals("Temp basal on · 130% · 43m left", data.treatments.basalNow(upload + 2 * min, null))
        assertEquals(0.8, data.treatments.single { it.basalRate != null }.basalRate, "the pattern's own rate stays the reported one")
        assertEquals("used: 130% for 45 min", data.note("basal").used)
        assertEquals(1, data.exportRows.count { it.kind == ExportRow.KIND_TEMP_BASAL })
    }

    @Test
    fun `an absolute rate counts, a zero percentage beside it does not`() {
        val data = parse(""""basal":{"basalRate":0.8,"tempBasalPercentage":0,"tempBasalRate":0.4,"tempBasalDurationRemaining":30}""")
        assertEquals(0.4, temps(data).single().basalRate); assertNull(temps(data).single().basalPercent)
        // Named as a percentage, 0 is a basal switched off for a while.
        assertEquals(0.0, temps(parse(""""basal":{"tempBasalType":"PERCENT","tempBasalPercentage":0,"tempBasalDurationRemaining":30}""")).single().basalPercent)
    }

    @Test
    fun `the banner gives the time left when the basal object does not`() {
        val data = parse(""""basal":{"basalRate":0.8,"tempBasalPercentage":150},"pumpBannerState":[{"type":"TEMP_BASAL","timeRemaining":20}]""")
        assertEquals(20.0, temps(data).single().durationMinutes)
        assertEquals("type=TEMP_BASAL timeRemaining=20", data.note("banner").reported)
    }

    @Test
    fun `no temporary basal when none runs, and what cannot be used says why`() {
        val none = parse(""""basal":{"activeBasalPattern":"BASAL1","basalRate":0.8,"tempBasalPercentage":0,"tempBasalRate":0,"tempBasalDurationRemaining":0}""")
        assertTrue(temps(none).isEmpty()); assertEquals("no temporary basal in it", none.note("basal").used)
        val banner = parse(""""basal":{"basalRate":0.8},"pumpBannerState":[{"type":"TEMP_BASAL","timeRemaining":20}]""")
        assertTrue(temps(banner).isEmpty()); assertEquals("not used: it has no rate", banner.note("basal").used)
        val marker = parse(""""markers":[{"type":"TEMP_BASAL","timestamp":"2026-12-11T11:00:00Z","data":{"dataValues":{"percentage":130}}}]""")
        assertTrue(temps(marker).isEmpty()); assertEquals("not used: it has no duration", marker.note("marker TEMP_BASAL").used)
        assertEquals("absent", marker.note("basal").reported)
    }

    @Test
    fun `one temporary basal read at every refresh stays one, from when it was first seen`() {
        var kept = emptyList<Treatment>()
        for (step in 0..6) {
            val at = upload + step * 5 * min + step * 7_000L
            val data = parse(""""basal":{"tempBasalPercentage":130,"tempBasalDurationRemaining":${60 - step * 5}}""", at)
            kept = TempBasals.replaceDay(kept, data.treatments, emptyList())
        }
        val temp = kept.tempBasals().single()
        assertEquals(upload, temp.start); assertEquals(upload + 60 * min, temp.end)
        // Read beside the marker that started it, it is still one.
        val both = parse(""""basal":{"tempBasalPercentage":130,"tempBasalDurationRemaining":60},"markers":[{"type":"TEMP_BASAL","timestamp":"2026-12-11T11:30:00Z",
            "data":{"dataValues":{"percentage":130,"duration":90,"basalType":"PERCENT"}}}]""")
        assertEquals(upload - 30 * min, TempBasals.replaceDay(emptyList(), both.treatments, emptyList()).tempBasals().single().start)
    }

    @Test
    fun `the log holds no name, serial, glucose or free text`() {
        val data = parse(""""basal":{"basalRate":0.8,"tempBasalName":"Maria sport","patientId":"P-77"},"sgs":[{"sg":123,"timestamp":"2026-12-11T11:00:00Z"}],
            "tempBasalNote":"call Maria","markers":[{"type":"NEW_THING","timestamp":"2026-12-11T11:00:00Z","data":{"dataValues":{"glucose":187,"who":"Maria"}}},
            {"type":"DELIVERY_SUSPEND","timestamp":"2026-12-11T10:00:00Z","data":{"dataValues":{"reason":"USER"}}}]""")
        val log = CareLinkLog.appended(emptyList(), data.notes, upload, ZoneOffset.UTC)!!.joinToString("\n")
        for (secret in listOf("Maria", "Sample", "NG123", "P-77", "123", "187")) assertFalse(secret in log, "$secret in $log")
        assertTrue("tempBasalName=(text of 11)" in log)
        assertEquals("fields: type timestamp glucose who", data.note("marker NEW_THING").reported)
        assertTrue(data.note("marker DELIVERY_SUSPEND").reported.endsWith("reason=USER"))
        assertTrue(log.lines().all { it.split(',').size == 5 })
    }

    @Test
    fun `the log grows only when an answer says something new, and keeps what still holds`() {
        val quiet = """"basal":{"basalRate":0.8},"markers":[{"type":"DELIVERY_SUSPEND","timestamp":"2026-12-11T10:00:00Z"}]"""
        fun notes(data: CareLinkData) = CareLinkLog.decode(CareLinkLog.encode(data.notes)).also { assertEquals(data.notes, it) }
        val first = CareLinkLog.appended(emptyList(), notes(parse(quiet)), upload, ZoneOffset.UTC)!!
        assertEquals(CareLinkLog.HEADER, first.first())
        assertNull(CareLinkLog.appended(first, notes(parse(quiet, upload + 5 * min)), upload + 5 * min, ZoneOffset.UTC))
        val running = """"basal":{"basalRate":0.8,"tempBasalPercentage":130,"tempBasalDurationRemaining":30},"markers":[{"type":"DELIVERY_SUSPEND","timestamp":"2026-12-11T10:00:00Z"}]"""
        val second = assertNotNull(CareLinkLog.appended(first, notes(parse(running, upload + 10 * min)), upload + 10 * min, ZoneOffset.UTC))
        assertEquals(first.size + 1, second.size)
        val third = CareLinkLog.appended(second, notes(parse(quiet, upload + 50 * min)), upload + 50 * min, ZoneOffset.UTC)!!
        assertEquals(second.size + 1, third.size, "back to no temporary basal is a change too")
        // Nine days on, old events are gone and each state's last line is still there.
        val later = upload + 9 * 24 * 60 * min
        val late = CareLinkLog.appended(third, notes(parse(""""basal":{"basalRate":0.9}""", later)), later, ZoneOffset.UTC)!!
        assertTrue(late.none { "marker DELIVERY_SUSPEND" in it }); assertTrue(late.any { ",pump model," in it }); assertEquals(1, late.count { ",basal," in it })
    }

    @Test
    fun `a bolus and a basal pulse are written with every field and what they became`() {
        val data = parse(""""markers":[{"type":"INSULIN","timestamp":"2026-12-11T10:00:00Z","data":{"dataValues":{"deliveredFastAmount":"2.5","activationType":"AUTOCORRECTION"}}},
            {"type":"INSULIN","timestamp":"2026-12-11T10:30:00Z","data":{"dataValues":{"programmedFastAmount":1.0,"deliveredFastAmount":0}}},
            {"type":"AUTO_BASAL_DELIVERY","timestamp":"2026-12-11T10:05:00Z","data":{"dataValues":{"bolusAmount":"0.075","maxAutoBasalRate":"0.72"}}}]""")
        assertEquals(listOf("used: automatic bolus 2.5 U", "not used: no insulin was delivered"), data.notes.filter { it.entry == "marker INSULIN" }.map { it.used })
        assertEquals("type=AUTO_BASAL_DELIVERY timestamp=2026-12-11T10:05:00Z bolusAmount=0.075 maxAutoBasalRate=0.72", data.note("marker AUTO_BASAL_DELIVERY").reported)
        assertEquals("used: basal 0.075 U", data.note("marker AUTO_BASAL_DELIVERY").used)
    }

    @Test
    fun `the log stays under its size`() {
        val line = "2026-12-11 12:00:00,marker X,," + "a".repeat(200) + ","
        val old = List(6_000) { line + it } + "2026-12-11 12:00:00,basal,,basalRate=0.8,"
        val out = CareLinkLog.appended(old, listOf(CareLinkNote("banner", null, "none", "", true)), upload + min, ZoneOffset.UTC)!!
        assertTrue(out.sumOf { it.length + 1L } <= CareLinkLog.MAX_BYTES + 100); assertTrue(out.any { ",basal," in it }); assertTrue(out.last().contains("banner"))
    }
}
