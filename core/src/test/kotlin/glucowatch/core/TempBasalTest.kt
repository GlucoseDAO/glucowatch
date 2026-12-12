package glucowatch.core

import glucowatch.core.store.HealthTracks
import glucowatch.core.store.StoreTracks
import glucowatch.core.store.TrackImports
import glucowatch.core.store.TrackStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Issue #41: a temporary basal is an interval, kept across syncs, apart from the scheduled rate. All numbers are made up. */
class TempBasalTest {
    private val minute = 60_000L
    private val step = ForecastFeatures.STEP
    private val t0 = 1_790_000_000_000L / step * step
    private fun iso(at: Long) = Instant.ofEpochMilli(at).toString()
    private fun temp(at: Long, minutes: Double, percent: Double? = null, rate: Double? = null) =
        Treatment(at, insulinKind = InsulinKind.BASAL, basalRate = rate, basalPercent = percent, durationMinutes = minutes, percentOfProfile = percent != null)
    private fun schedule(vararg entries: Pair<Int, Float>, effective: Long = 0) =
        BasalProfile(effective, "UTC", entries.map { BasalEntry(it.first, it.second) })

    // ---- the interval and its real end

    @Test fun `a temporary basal runs to its planned end unless a cancel, a newer one or a suspend comes first`() {
        val planned = listOf(temp(t0, 30.0, percent = 130.0)).tempBasals().single()
        assertEquals(TempBasal(t0, t0 + 30 * minute, null, null, 1.3), planned)
        assertTrue(planned.runningAt(t0 + 29 * minute)); assertTrue(!planned.runningAt(t0 + 30 * minute))

        val cancelled = listOf(temp(t0, 30.0, rate = 1.25), temp(t0 + 10 * minute, 0.0)).tempBasals().single()
        assertEquals(t0 + 10 * minute, cancelled.actualEnd); assertEquals(t0 + 30 * minute, cancelled.plannedEnd)

        val replaced = listOf(temp(t0, 30.0, percent = 130.0), temp(t0 + 20 * minute, 60.0, percent = 50.0)).tempBasals()
        assertEquals(listOf(t0 + 20 * minute, t0 + 80 * minute), replaced.map { it.end })
        assertEquals(listOf(1.3, 0.5), replaced.map { it.factor })

        val late = listOf(temp(t0, 30.0, percent = 130.0), temp(t0 + 40 * minute, 0.0)).tempBasals().single()
        assertNull(late.actualEnd, "an event after the planned end ends nothing")
    }

    @Test fun `a suspend ends the temporary basal running then, once, and adds nothing when none runs`() {
        val list = listOf(temp(t0, 30.0, percent = 150.0), Treatment(t0 + 5 * minute, insulin = 0.05, insulinKind = InsulinKind.BASAL, automatic = true))
        val ended = list.endedBy(listOf(t0 + 12 * minute, t0 + 14 * minute))
        assertEquals(t0 + 12 * minute, ended.tempBasals().single().actualEnd)
        assertEquals(list.size + 1, ended.size)
        assertEquals(ended, ended.endedBy(listOf(t0 + 12 * minute, t0 + 14 * minute)), "a second pass adds nothing")
        assertEquals(list, list.endedBy(listOf(t0 - minute, t0 + 31 * minute)))
        assertNull(ended.activeTempBasal(t0 + 17 * minute))
        assertNotNull(list.activeTempBasal(t0 + 17 * minute))
    }

    @Test fun `a percentage needs the scheduled rate and an absolute rate does not`() {
        val percent = TempBasal(t0, t0 + 30 * minute, factor = 1.3)
        assertNull(percent.unitsPerHour(null)); assertEquals(1.3, percent.unitsPerHour(1.0)!!, 1e-9)
        assertEquals("130%", percent.setting()); assertEquals("130% · 1.3 U/h", percent.setting(1.0))
        val absolute = TempBasal(t0, t0 + 30 * minute, rate = 1.25)
        assertEquals(1.25, absolute.unitsPerHour(null)); assertEquals("1.25 U/h", absolute.setting(0.8))
        // Nightscout writes an adjustment: +30 is the pump's 130 %.
        val adjusted = listOf(Treatment(t0, insulinKind = InsulinKind.BASAL, basalPercent = 30.0, durationMinutes = 30.0)).tempBasals().single()
        assertEquals(1.3, adjusted.factor!!, 1e-9)
    }

    // ---- the forecast's basal input (gluco-astra's case 3 and its replay)

    private fun basal(treatments: List<Treatment>, profiles: List<BasalProfile>, steps: Int = 6) =
        ForecastFeatures.therapy(t0 + step, steps, t0 + steps * step, treatments, ForecastTherapy(profiles = profiles))[0]

    @Test fun `the forecast takes the effective rate for each slot a temporary basal covers`() {
        val percent = listOf(temp(t0, 30.0, percent = 130.0))
        assertTrue(basal(percent, emptyList()).all { it.isNaN() }, "a percentage without a schedule stays unknown")
        assertContentEquals(FloatArray(6) { 1.3f }, basal(percent, listOf(schedule(0 to 1f))), "130 % of 1.0 U/h")
        assertContentEquals(FloatArray(6) { 1.25f }, basal(listOf(temp(t0, 30.0, rate = 1.25)), emptyList()), "an absolute rate passes through")
        // A lone reported rate is no schedule: the percentage after it stays unknown.
        val reported = Treatment(t0 - step, insulinKind = InsulinKind.BASAL, basalRate = 0.8)
        assertTrue(basal(percent + reported, emptyList()).all { it.isNaN() })
    }

    @Test fun `a percentage follows a change of the scheduled rate`() {
        val clock = Instant.ofEpochMilli(t0 + 15 * minute).atZone(ZoneId.of("UTC")).toLocalTime().toSecondOfDay()
        val values = basal(listOf(temp(t0, 30.0, percent = 150.0)), listOf(schedule(0 to 1f, clock to 0.8f)))
        assertContentEquals(floatArrayOf(1.5f, 1.5f, 1.5f, 1.2f, 1.2f, 1.2f), values)
    }

    @Test fun `expiry, a cancel, a replacement and a suspend each give the schedule back at the right minute`() {
        val one = listOf(schedule(0 to 1f))
        val expired = ForecastFeatures.therapy(t0 + step, 8, t0 + 8 * step, listOf(temp(t0, 30.0, percent = 150.0)), ForecastTherapy(profiles = one))[0]
        assertContentEquals(floatArrayOf(1.5f, 1.5f, 1.5f, 1.5f, 1.5f, 1.5f, 1f, 1f), expired)
        val suspended = listOf(temp(t0, 30.0, percent = 120.0)).endedBy(listOf(t0 + 12 * minute))
        // Minutes 10 to 15 hold two minutes of 1.2 and three of 1.0; from minute 15 on the schedule alone.
        assertContentEquals(floatArrayOf(1.2f, 1.2f, 1.08f, 1f, 1f, 1f), basal(suspended, one), 1e-5f)
        val cancelled = listOf(temp(t0, 30.0, rate = 2.0), temp(t0 + 10 * minute, 0.0))
        assertContentEquals(floatArrayOf(2f, 2f, 1f, 1f, 1f, 1f), basal(cancelled, one))
        val replaced = listOf(temp(t0, 30.0, percent = 150.0), temp(t0 + 10 * minute, 30.0, rate = 0.4))
        assertContentEquals(floatArrayOf(1.5f, 1.5f, 0.4f, 0.4f, 0.4f, 0.4f), basal(replaced, one))
    }

    private fun assertContentEquals(expected: FloatArray, actual: FloatArray, tolerance: Float) =
        expected.zip(actual).forEachIndexed { i, (e, a) -> assertEquals(e, a, tolerance, "slot $i of ${actual.toList()}") }

    // ---- a scheduled rate and a temporary basal at one timestamp (case 1)

    private val csv = "Date,Time,Temp Basal Amount,Temp Basal Type,Temp Basal Duration (h:mm:ss),Basal Rate (U/h)\n"

    private fun stored(rows: List<ExportRow>): List<ExportRow> {
        val folder = Files.createTempDirectory("temp-basal")
        HealthTracks.provider(rows, arrived = 1).forEach { (source, tracks) -> TrackImports(TrackStore.open(folder)).member("account", source, "day", "input", "batch", tracks) }
        val reopened = TrackStore.open(folder)
        val tracks = StoreTracks(reopened, reopened.refresh(), setOf("account"))
        val result = rows.toMutableList()
        // PhoneTracks.healthRows, signal by signal.
        for ((signal, kind) in listOf("basal" to ExportRow.KIND_REPORTED_BASAL, "temp_basal" to ExportRow.KIND_TEMP_BASAL)) {
            tracks.read(signal, 0, Long.MAX_VALUE).rows.groupBy { it.time }.forEach { (time, read) ->
                val originals = result.filter { it.timeMillis == time && it.kind == kind }
                val temps = if (signal == "basal") result.filter { it.timeMillis == time && it.kind == ExportRow.KIND_TEMP_BASAL } else emptyList()
                result.removeAll { it in originals }
                result += HealthTracks.restore(signal, kind, time, rows.first().source, originals, read, temps)
            }
        }
        return result
    }

    @Test fun `a scheduled rate and a temporary basal of the same minute both survive the store in either order`() {
        val zone = ZoneId.of("UTC")
        for (percent in listOf(true, false)) {
            val amount = if (percent) "130,Percent" else "1.25,Rate"
            val rows = HistoricalCsv.parse(csv + "13/10/2026,12:00:00,$amount,0:30:00,0.8\n", ExportRow.SOURCE_CARELINK, zone)
            assertEquals(setOf(ExportRow.KIND_TEMP_BASAL, ExportRow.KIND_REPORTED_BASAL), rows.map { it.kind }.toSet())
            for (order in listOf(rows, rows.reversed())) {
                val back = stored(order)
                assertEquals(2, back.size, "$amount ${order.map { it.kind }}")
                val rate = back.single { it.kind == ExportRow.KIND_REPORTED_BASAL }
                assertEquals(0.8, rate.basalRateUPerH); assertNull(rate.basalPercent); assertNull(rate.durationMin)
                val set = back.single { it.kind == ExportRow.KIND_TEMP_BASAL }
                assertEquals(30.0, set.durationMin)
                if (percent) { assertEquals(130.0, set.basalPercent); assertNull(set.basalRateUPerH); assertEquals(true, set.percentOfProfile) }
                else { assertEquals(1.25, set.basalRateUPerH); assertNull(set.basalPercent) }
            }
        }
    }

    @Test fun `a temporary basal is stored as an interval to its planned end with its kind`() {
        val rows = HistoricalCsv.parse(csv + "13/10/2026,12:00:00,130,Percent,0:30:00,\n", ExportRow.SOURCE_CARELINK, ZoneId.of("UTC"))
        val track = HealthTracks.provider(rows, arrived = 1).getValue(ExportRow.SOURCE_CARELINK).single { it.signal == "temp_basal" }.rows.single()
        assertEquals(130.0, track.value); assertEquals(HealthTracks.PERCENT, track.label)
        assertEquals(track.time + 30 * minute, track.end)
        // With nothing but the track left, the row comes back whole.
        val rebuilt = HealthTracks.restore("temp_basal", ExportRow.KIND_TEMP_BASAL, track.time, ExportRow.SOURCE_CARELINK, emptyList(), listOf(track)).single()
        assertEquals(130.0, rebuilt.basalPercent); assertEquals(30.0, rebuilt.durationMin); assertEquals(true, rebuilt.percentOfProfile)
    }

    @Test fun `an absolute temporary basal an older store kept as a basal number does not come back as a scheduled rate`() {
        val at = t0
        val set = ExportRow(at, ExportRow.SOURCE_CARELINK, ExportRow.KIND_TEMP_BASAL, basalRateUPerH = 1.25, durationMin = 30.0)
        val old = glucowatch.core.store.TrackRow(at, 1, 1.25, recordId = "$at:")
        assertEquals(emptyList(), HealthTracks.restore("basal", ExportRow.KIND_REPORTED_BASAL, at, ExportRow.SOURCE_CARELINK, emptyList(), listOf(old), listOf(set)))
        val rate = ExportRow(at, ExportRow.SOURCE_CARELINK, ExportRow.KIND_REPORTED_BASAL, basalRateUPerH = 0.8)
        assertEquals(listOf(rate), HealthTracks.restore("basal", ExportRow.KIND_REPORTED_BASAL, at, ExportRow.SOURCE_CARELINK, listOf(rate), listOf(old), listOf(set)))
    }

    // ---- CareLink: what a marker keeps, and what a later answer may not erase (case 2)

    @Test fun `a marker keeps both raw durations and a suspend marker ends the temporary basal`() {
        val patient = Json.parseToJsonElement("""{"markers":[
            {"type":"TEMP_BASAL","timestamp":"${iso(t0)}","data":{"dataValues":{"percentage":120,"programmedDuration":30,"effectiveDuration":10,"basalType":"PERCENT"}}},
            {"type":"SUSPEND","timestamp":"${iso(t0 + 12 * minute)}","data":{"dataValues":{"reason":"USER"}}}
        ]}""") as JsonObject
        val data = CareLinkClient.parse(patient, t0 + 17 * minute)
        val row = data.exportRows.single { it.kind == ExportRow.KIND_TEMP_BASAL }
        assertTrue("programmedDuration" in row.detail.orEmpty() && "effectiveDuration" in row.detail.orEmpty(), row.detail)
        val interval = data.treatments.tempBasals().single()
        assertEquals(t0 + 30 * minute, interval.plannedEnd, "the programmed length is the plan; the effective one is kept raw, unread")
        assertEquals(t0 + 12 * minute, interval.actualEnd)
        assertNull(data.treatments.activeTempBasal(t0 + 17 * minute))
        assertEquals(1, data.exportRows.count { it.kind == ExportRow.KIND_SUSPEND })
    }

    @Test fun `carrying keeps a temporary basal the fresh day lacks and the earliest start of one read again`() {
        val shown = temp(t0 + 10 * minute, 20.0, percent = 130.0)
        val pulse = Treatment(t0 + 35 * minute, insulin = 0.05, insulinKind = InsulinKind.BASAL, automatic = true)
        assertEquals(listOf(pulse, shown), TempBasals.carry(listOf(shown), listOf(pulse), TempBasals::key))
        // Read again five minutes later with fifteen left: the same temporary basal, not a second one.
        val again = temp(t0 + 15 * minute, 15.0, percent = 130.0)
        assertEquals(listOf(shown), TempBasals.carry(listOf(shown), listOf(again), TempBasals::key))
        // The marker that started it has the true, earlier start: the fresh record stays.
        val marker = temp(t0, 30.0, percent = 130.0)
        assertEquals(listOf(marker), TempBasals.carry(listOf(shown), listOf(marker), TempBasals::key))
        // Another setting at another time is another temporary basal.
        val other = temp(t0 + 60 * minute, 20.0, percent = 130.0)
        assertEquals(listOf(other, shown), TempBasals.carry(listOf(shown), listOf(other), TempBasals::key))
    }

    private fun jwt(sub: String) = "e30." + Base64.getUrlEncoder().withoutPadding().encodeToString("""{"sub":"$sub"}""".toByteArray()) + ".sig"
    private class MemoryLogin(var token: CareLinkToken?) : CareLinkLogin {
        override fun load() = token
        override fun replace(old: CareLinkToken, new: CareLinkToken) { if (token?.refreshToken == old.refreshToken) token = new }
    }
    private class MapCache : SyncCache {
        val map = mutableMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(values: Map<String, String?>) { values.forEach { (key, value) -> if (value == null) map.remove(key) else map[key] = value } }
    }

    /** One sync of a phone (a history longer than a day) against a CareLink answer with [inner] inside patientData. */
    private fun sync(cache: MapCache, now: Long, inner: String) {
        val body = """{"patientData":{"lastConduitDateTime":"${iso(now)}","lastConduitUpdateServerDateTime":"${iso(now)}",$inner}}"""
        val disco = """{"supportedCountries":[{"DE":{"region":"EU"}}],"CP":[{"region":"EU","UseSSOConfiguration":"Auth0SSOConfiguration",
          "SSOConfiguration":"https://old/sso.json","Auth0SSOConfiguration":"https://cfg.example/auth0.json",
          "baseUrlCareLink":"https://cl.example/api/carepartner/v2","baseUrlCumulus":"https://cloud.example/connect/carepartner/v13"}]}"""
        val sso = """{"server":{"hostname":"login.example","port":443,"prefix":""},"system_endpoints":{"token_endpoint_path":"/oauth/token"}}"""
        val transport = HttpTransport { request ->
            when {
                request.url.startsWith(CareLinkClient.DISCOVERY_URL) -> HttpResponse(200, disco)
                request.url == "https://cfg.example/auth0.json" -> HttpResponse(200, sso)
                request.url.endsWith("/users/me") -> HttpResponse(200, """{"role":"PATIENT","username":"person"}""")
                request.url.endsWith("/display/message") -> HttpResponse(200, body)
                else -> HttpResponse(404, "")
            }
        }
        val token = CareLinkToken("DE", "client", jwt("auth0|abc"), "refresh", Long.MAX_VALUE)
        SourceSync(cache, transport, retainMs = 2 * SourceSync.DAY_MS).fetch(SourceAccount.CareLink(MemoryLogin(token)), 6, now)
    }
    private fun treatments(cache: MapCache) = CacheFormat.decodeTreatments(cache.map[SourceSync.TREATMENTS].orEmpty())
    private fun exported(cache: MapCache) = ExportLog.decode(cache.map.getValue(SourceSync.CARELINK_EXPORT))
    private fun pulse(at: Long) = """{"type":"AUTO_BASAL_DELIVERY","timestamp":"${iso(at)}","data":{"dataValues":{"bolusAmount":0.05}}}"""

    @Test fun `a temporary basal CareLink showed only while it ran survives the syncs after it`() {
        val cache = MapCache()
        sync(cache, t0 + 10 * minute, """"markers":[],"tempBasal":{"percentage":130,"remainingDuration":20}""")
        assertEquals(1, treatments(cache).count { it.startsTemp }); assertEquals(1, exported(cache).count { it.kind == ExportRow.KIND_TEMP_BASAL })

        sync(cache, t0 + 15 * minute, """"markers":[],"tempBasal":{"percentage":130,"remainingDuration":15}""")
        assertEquals(TempBasal(t0 + 10 * minute, t0 + 30 * minute, factor = 1.3), treatments(cache).tempBasals().single(), "read again, it is one temporary basal from its first sight")
        assertEquals(1, exported(cache).count { it.kind == ExportRow.KIND_TEMP_BASAL })

        sync(cache, t0 + 35 * minute, """"markers":[${pulse(t0 + 33 * minute)}]""")
        assertEquals(TempBasal(t0 + 10 * minute, t0 + 30 * minute, factor = 1.3), treatments(cache).tempBasals().single())
        val row = exported(cache).single { it.kind == ExportRow.KIND_TEMP_BASAL }
        assertEquals(130.0, row.basalPercent); assertEquals(20.0, row.durationMin); assertEquals(t0 + 10 * minute, row.timeMillis)
        assertEquals(1, treatments(cache).count { it.isBasal && it.insulin == 0.05 })

        sync(cache, t0 + 40 * minute, """"markers":[${pulse(t0 + 33 * minute)},${pulse(t0 + 38 * minute)}]""")
        assertEquals(1, treatments(cache).count { it.startsTemp }, "and it is not multiplied by later syncs")
        assertEquals(1, exported(cache).count { it.kind == ExportRow.KIND_TEMP_BASAL })
    }

    @Test fun `a suspend in a later answer ends the temporary basal the earlier answer showed`() {
        val cache = MapCache()
        sync(cache, t0 + 10 * minute, """"markers":[],"tempBasal":{"percentage":120,"remainingDuration":20}""")
        sync(cache, t0 + 17 * minute, """"markers":[{"type":"SUSPEND","timestamp":"${iso(t0 + 12 * minute)}","data":{"dataValues":{}}}]""")
        val interval = treatments(cache).tempBasals().single()
        assertEquals(t0 + 12 * minute, interval.actualEnd); assertEquals(t0 + 30 * minute, interval.plannedEnd)
        assertNull(treatments(cache).activeTempBasal(t0 + 17 * minute))
        sync(cache, t0 + 22 * minute, """"markers":[{"type":"SUSPEND","timestamp":"${iso(t0 + 12 * minute)}","data":{"dataValues":{}}}]""")
        assertEquals(2, treatments(cache).count { it.endsTemp }, "the temporary basal and one end, however many syncs")
    }

    @Test fun `a later pulse does not hide a temporary basal that still runs`() {
        val list = listOf(temp(t0, 30.0, percent = 130.0), Treatment(t0 + 8 * minute, insulin = 0.05, insulinKind = InsulinKind.BASAL, automatic = true))
        val now = t0 + 10 * minute
        assertEquals(0.05, list.lastBasal(now)!!.insulin)
        assertEquals("Temp basal on · 130% · 20m left", list.basalNow(now, null))
        assertEquals("Temp basal on · 130% · 1.3 U/h · 20m left", list.basalNow(now, 1.0))
        assertNull(list.basalNow(t0 + 31 * minute, 1.0))
    }
}
