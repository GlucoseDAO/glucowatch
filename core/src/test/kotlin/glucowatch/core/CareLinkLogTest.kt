package glucowatch.core

import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        val data = parse(""""basal":{"basalRate":0.8,"tempBasalName":"Maria sport","presetTempName":"MARIA","activeBasalPattern":"MARIA","deviceId":"NG9","patientId":"P-77"},"sgs":[{"sg":123,"timestamp":"2026-12-11T11:00:00Z"}],
            "tempBasalNote":"call Maria","markers":[{"type":"NEW_THING","timestamp":"2026-12-11T11:00:00Z","data":{"dataValues":{"glucose":187,"who":"Maria"}}},
            {"type":"DELIVERY_SUSPEND","timestamp":"2026-12-11T10:00:00Z","data":{"dataValues":{"sgAtSuspend":62,"fastingBg":62,"insulinPumpId":"1234567","deliverySuspended":true}}}]""")
        val log = CareLinkLog.added(emptyList(), data.notes, upload + min, ZoneOffset.UTC).joinToString("\n")
        for (secret in listOf("Maria", "MARIA", "Sample", "NG123", "NG9", "P-77", "123", "187", "62")) assertFalse(secret in log, "$secret in $log")
        assertTrue("tempBasalName=(text of 11)" in log)
        assertEquals("fields: type timestamp glucose who", data.note("marker NEW_THING").reported)
        assertTrue(data.note("marker DELIVERY_SUSPEND").reported.endsWith("sgAtSuspend=(number) fastingBg=(number) insulinPumpId=(number) deliverySuspended=true"))
        assertTrue(log.lines().all { it.split(',').size == 5 })
    }

    @Test
    fun `a low glucose suspended marker that says delivery went on is no suspend`() {
        fun answer(minute: Int, suspended: Boolean) = """"basal":{"tempBasalPercentage":130,"tempBasalDurationRemaining":60},"markers":[{"type":"LOW_GLUCOSE_SUSPENDED",
            "timestamp":"2026-12-10T12:${minute + 10}:00Z","displayTime":"2026-12-10T12:${minute + 10}:00Z","deliverySuspended":$suspended}]"""
        val first = parse(answer(0, false)); val second = parse(answer(5, false), upload + 5 * min)
        assertTrue(first.exportRows.none { it.kind == ExportRow.KIND_SUSPEND })
        val log = write(emptyList(), first, upload)
        assertEquals(1, write(log, second, upload + 5 * min).count { ",marker LOW_GLUCOSE_SUSPENDED," in it })
        assertEquals(1, parse(answer(0, true)).exportRows.count { it.isSuspend })
    }

    private fun write(old: List<String>, data: CareLinkData, at: Long): List<String> {
        val notes = CareLinkLog.decode(CareLinkLog.encode(data.notes)).also { assertEquals(data.notes, it) }
        return CareLinkLog.recent(old + CareLinkLog.added(old, notes, at, ZoneOffset.UTC), at, ZoneOffset.UTC)
    }

    @Test
    fun `the log grows only when an answer says something new, and keeps what still holds`() {
        fun quiet(index: Int) = """"basal":{"basalRate":0.8},"markers":[{"type":"DELIVERY_SUSPEND","timestamp":"2026-12-11T10:00:00Z","index":$index,"relativeOffset":-$index}]"""
        val first = write(emptyList(), parse(quiet(1)), upload)
        assertEquals(first, write(first, parse(quiet(2), upload + 5 * min), upload + 5 * min), "a marker's place in the answer is not news")
        val running = quiet(3).replace(""""basalRate":0.8""", """"basalRate":0.8,"tempBasalPercentage":130,"tempBasalDurationRemaining":30""")
        val second = write(first, parse(running, upload + 10 * min), upload + 10 * min)
        assertEquals(first.size + 1, second.size)
        val third = write(second, parse(quiet(4), upload + 50 * min), upload + 50 * min)
        assertEquals(second.size + 1, third.size, "back to no temporary basal is a change too")
        // Nine days on, old events are gone and each state's last line is still there; with nothing new, nothing stays.
        val later = upload + 9 * 24 * 60 * min
        val late = write(third, parse(""""basal":{"basalRate":0.9}""", later), later)
        assertTrue(late.none { "marker DELIVERY_SUSPEND" in it }); assertTrue(late.any { ",pump model," in it }); assertEquals(1, late.count { ",basal," in it })
        assertEquals(emptyList(), CareLinkLog.recent(third, later, ZoneOffset.UTC))
    }

    @Test
    fun `a temporary basal cancelled early ends when an answer says none runs`() {
        fun day(old: List<Treatment>, data: CareLinkData) = TempBasals.replaceDay(old, data.treatments, emptyList()).let { it + listOfNotNull(data.noTempAt?.let { at -> TempBasals.endedEarly(it, at) }) }
        val on = parse(""""basal":{"basalRate":0.8,"tempBasalPercentage":130,"tempBasalDurationRemaining":60}""")
        val at = upload + 25 * min
        fun off(basal: String, more: String = "") = parse(""""basal":{$basal}$more""", at)
        val zero = """"basalRate":0.8,"tempBasalPercentage":0,"tempBasalDurationRemaining":0"""
        val ended = day(day(emptyList(), on), off(zero))
        assertEquals(at, ended.tempBasals().single().actualEnd); assertNull(ended.basalNow(at + min, null))
        assertEquals(at, day(ended, parse(""""basal":{$zero}""", at + 5 * min)).tempBasals().single().end, "and stays ended there")
        // Not said, or said by a pump out of reach, is no end; neither is a banner that still shows it.
        val marker = ""","markers":[{"type":"TEMP_BASAL","timestamp":"2026-12-11T11:55:00Z","data":{"dataValues":{"percentage":130,"duration":90}}}]"""
        for (other in listOf(off(""""basalRate":0.8"""), off(zero, marker), off(""""basalRate":0.8,"tempBasalPercentage":130,"tempBasalDurationRemaining":0"""), off(""""basalRate":0,"tempBasalDurationRemaining":0"""), off(zero, ""","pumpBannerState":[{"type":"TEMP_BASAL","timeRemaining":35}]""")))
            assertNull(other.noTempAt)
        // A minute before its planned end it simply ends as planned.
        assertNull(TempBasals.endedEarly(on.treatments, upload + 59 * min))
    }

    @Test
    fun `a pump clock some minutes off still gives one temporary basal`() {
        val both = parse(""""basal":{"tempBasalPercentage":130,"tempBasalDurationRemaining":60},"markers":[{"type":"TEMP_BASAL","timestamp":"2026-12-11T11:26:00Z",
            "data":{"dataValues":{"percentage":130,"duration":90,"basalType":"PERCENT"}}}]""")
        assertEquals(1, TempBasals.replaceDay(emptyList(), both.treatments, emptyList()).tempBasals().size)
        assertEquals("used: the one its marker started", both.note("basal").used)
        // Two set four minutes apart are two: only a marker and its running reading are matched so loosely.
        val again = parse(""""markers":[{"type":"TEMP_BASAL","timestamp":"2026-12-11T11:40:00Z","data":{"dataValues":{"percentage":130,"duration":30}}},
            {"type":"TEMP_BASAL","timestamp":"2026-12-11T11:44:00Z","data":{"dataValues":{"percentage":130,"duration":30}}}]""")
        assertEquals(upload + 14 * min, TempBasals.replaceDay(emptyList(), again.treatments, emptyList()).tempBasals().last().end)
    }

    @Test
    fun `a journey to another time zone does not write the day again`() {
        val data = parse(""""markers":[{"type":"INSULIN","timestamp":"2026-12-11T10:00:00Z","insulinUnits":1}]""")
        val berlin = CareLinkLog.added(emptyList(), data.notes, upload, ZoneOffset.ofHours(1))
        assertEquals(emptyList(), CareLinkLog.added(berlin, data.notes, upload + min, ZoneOffset.UTC))
        assertTrue(berlin.any { ",2026-12-11T10:00:00Z," in it })
    }

    @Test
    fun `nothing is started while delivery is suspended or without an upload time`() {
        val suspended = parse(""""pumpSuspended":true,"basal":{"tempBasalPercentage":130,"tempBasalDurationRemaining":60}""")
        assertTrue(temps(suspended).isEmpty()); assertEquals("not used: insulin delivery is suspended", suspended.note("basal").used)
        val timeless = CareLinkClient.parse(Json.parseToJsonElement("""{"basal":{"tempBasalPercentage":130,"tempBasalDurationRemaining":60}}""") as JsonObject, upload)
        assertTrue(temps(timeless).isEmpty())
    }

    @Test
    fun `the forecast takes the temporary rate, not the pattern's reported beside it`() {
        val data = parse(""""basal":{"basalRate":0.8,"tempBasalType":"ABSOLUTE","tempBasalRate":0.4,"tempBasalDurationRemaining":30}""")
        val basal = ForecastFeatures.therapy(upload - 5 * min, 4, upload + 10 * min, data.treatments, ForecastTherapy(emptyList(), emptyList())).first()
        assertTrue(basal.none { it == 0.8f }, basal.toList().toString()); assertEquals(0.4f, basal[2])
    }

    @Test
    fun `an amount that is no number costs neither the answer nor the other notes`() {
        val data = parse(""""markers":[{"type":"INSULIN","timestamp":"2026-12-11T10:00:00Z","insulinUnits":"Infinity"},{"type":"INSULIN","timestamp":"2026-12-11T10:10:00Z","insulinUnits":1}]""")
        assertEquals(1.0, data.treatments.single().insulin); assertEquals(2, data.notes.count { it.entry == "marker INSULIN" })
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
        val out = CareLinkLog.recent(old + CareLinkLog.added(old, listOf(CareLinkNote("banner", null, "none", "", true)), upload + min, ZoneOffset.UTC), upload + min, ZoneOffset.UTC)
        assertTrue(out.sumOf { it.length + 1L } <= CareLinkLog.MAX_BYTES + 100); assertTrue(out.any { ",basal," in it }); assertTrue(out.last().contains("banner"))
    }
}
