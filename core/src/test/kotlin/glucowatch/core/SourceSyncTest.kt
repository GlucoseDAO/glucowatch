package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SourceSyncTest {
    private class MapCache : SyncCache {
        val map = mutableMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(values: Map<String, String?>) = values.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
    }

    private fun reading(t: Long, v: Int) =
        """{"WT":"Date($t)","ST":"Date($t)","DT":"Date($t-0000)","Value":$v,"Trend":"Flat"}"""

    @Test
    fun `share keeps the session and merges new readings onto the cache`() {
        val now = 1_745_000_000_000L
        var batch = listOf(reading(now - 600_000, 100), reading(now - 300_000, 105))
        val minutes = mutableListOf<String>()
        val transport = HttpTransport { request ->
            when {
                "AuthenticatePublisherAccount" in request.url -> HttpResponse(200, "\"11111111-2222-3333-4444-555555555555\"")
                "LoginPublisherAccountById" in request.url -> HttpResponse(200, "\"66666666-7777-8888-9999-000000000000\"")
                else -> {
                    minutes += request.url.substringAfter("minutes=").substringBefore("&")
                    HttpResponse(200, batch.joinToString(",", "[", "]"))
                }
            }
        }
        val cache = MapCache()
        val sync = SourceSync(cache, transport)
        val account = SourceAccount.Share(Region.OUS, "user", "pass")

        sync.fetch(account, chartHours = 3, now = now)
        batch = listOf(reading(now + 300_000, 110))
        sync.fetch(account, chartHours = 3, now = now + 320_000)

        assertEquals(listOf(100, 105, 110), CacheFormat.decodeReadings(cache.map.getValue(SourceSync.READINGS)).map { it.mgdl })
        assertEquals("66666666-7777-8888-9999-000000000000", cache.map["session:OUS:user"])
        // First run asks for the whole day, the second only for what is new.
        assertEquals("1440", minutes[0])
        assertTrue(minutes[1].toInt() < 30)
    }

    @Test
    fun `share asks back across a hole instead of only past the newest reading`() {
        val now = 1_745_000_000_000L
        val minutes = mutableListOf<String>()
        val transport = HttpTransport { request ->
            when {
                "AuthenticatePublisherAccount" in request.url -> HttpResponse(200, "\"11111111-2222-3333-4444-555555555555\"")
                "LoginPublisherAccountById" in request.url -> HttpResponse(200, "\"66666666-7777-8888-9999-000000000000\"")
                else -> {
                    minutes += request.url.substringAfter("minutes=").substringBefore("&")
                    HttpResponse(200, listOf(reading(now - 2 * 3_600_000, 90), reading(now - 5 * 60_000, 110)).joinToString(",", "[", "]"))
                }
            }
        }
        val sync = SourceSync(MapCache(), transport)
        val account = SourceAccount.Share(Region.OUS, "user", "pass")
        sync.fetch(account, chartHours = 3, now = now)
        sync.fetch(account, chartHours = 3, now = now)
        assertTrue(minutes[1].toInt() > 100)
    }

    @Test
    fun `a hole the source does not fill is asked about once, then again only after a wait`() {
        val start = 1_745_000_000_000L
        var now = start
        val minutes = mutableListOf<Int>()
        // The source never has the two hours before its newest readings.
        val transport = HttpTransport { request ->
            when {
                "AuthenticatePublisherAccount" in request.url -> HttpResponse(200, "\"11111111-2222-3333-4444-555555555555\"")
                "LoginPublisherAccountById" in request.url -> HttpResponse(200, "\"66666666-7777-8888-9999-000000000000\"")
                else -> {
                    minutes += request.url.substringAfter("minutes=").substringBefore("&").toInt()
                    val fresh = generateSequence(start - 300_000) { it + 300_000 }.takeWhile { it <= now }.map { reading(it, 110) }
                    HttpResponse(200, (listOf(reading(start - 2 * 3_600_000, 90)) + fresh).joinToString(",", "[", "]"))
                }
            }
        }
        val sync = SourceSync(MapCache(), transport, retainMs = 3 * SourceSync.DAY_MS)
        val account = SourceAccount.Share(Region.OUS, "user", "pass")
        sync.fetch(account, chartHours = 3, now = now)            // first run: the whole day
        sync.fetch(account, chartHours = 3, now = now)            // the hole is seen and asked about
        assertTrue(minutes[1] > 100)
        repeat(5) { now += 300_000; sync.fetch(account, chartHours = 3, now = now) }
        assertEquals(List(5) { 20 }, minutes.drop(2), "the next refreshes ask only past the newest reading")
        now += 20 * 60_000; sync.fetch(account, chartHours = 3, now = now)   // 45 min after the hole was asked about
        assertTrue(minutes.last() > 100, "a hole is asked about again after its wait")
        now += 300_000; sync.fetch(account, chartHours = 3, now = now)
        assertEquals(20, minutes.last())
        // Past the day Share can return, the hole is left alone for good.
        now = start + 26 * 3_600_000L; sync.fetch(account, chartHours = 3, now = now)
        val before = minutes.size
        now += 7 * 3_600_000L; sync.fetch(account, chartHours = 3, now = now)
        now += 300_000; sync.fetch(account, chartHours = 3, now = now)
        assertEquals(20, minutes.last()); assertEquals(before + 2, minutes.size)
    }

    @Test
    fun `how long a hole waits grows with its age`() {
        val hour = 3_600_000L; val now = 100 * hour
        assertEquals(false, SourceSync.holeWaits(now - 2 * hour, null, now))
        assertEquals(true, SourceSync.holeWaits(now - 2 * hour, now - 29 * 60_000, now))
        assertEquals(false, SourceSync.holeWaits(now - 2 * hour, now - 31 * 60_000, now))
        assertEquals(true, SourceSync.holeWaits(now - 20 * hour, now - 4 * hour, now))
        assertEquals(false, SourceSync.holeWaits(now - 20 * hour, now - 6 * hour, now))
    }

    private fun shareRun(kept: List<Long>, now: Long, fail: Int = 0, fetches: Int = 3): List<Int> {
        val minutes = mutableListOf<Int>()
        var failures = fail
        val transport = HttpTransport { request ->
            when {
                "AuthenticatePublisherAccount" in request.url -> HttpResponse(200, "\"11111111-2222-3333-4444-555555555555\"")
                "LoginPublisherAccountById" in request.url -> HttpResponse(200, "\"66666666-7777-8888-9999-000000000000\"")
                failures-- > 0 -> HttpResponse(503, "busy")
                else -> { minutes += request.url.substringAfter("minutes=").substringBefore("&").toInt(); HttpResponse(200, "[${reading(now - 60_000, 110)}]") }
            }
        }
        val cache = MapCache().apply { map[SourceSync.READINGS] = CacheFormat.encodeReadings(kept.map { GlucoseReading(it, 100, Trend.None) }) }
        val sync = SourceSync(cache, transport, retainMs = 7 * SourceSync.DAY_MS)
        repeat(fetches) { runCatching { sync.fetch(SourceAccount.Share(Region.OUS, "user", "pass"), chartHours = 3, now = now) } }
        return minutes
    }
    private fun every5(from: Long, until: Long) = generateSequence(from) { it + 300_000 }.takeWhile { it <= until }.toList()

    @Test
    fun `a hole that begins before the source's reach and ends inside it is asked for from the limit`() {
        val hour = 3_600_000L; val now = 1_745_000_000_000L
        // Kept up to 30 h ago, then the latest hour: Share still has the last 24 h of that hole.
        val minutes = shareRun(every5(now - 40 * hour, now - 30 * hour) + every5(now - hour, now - 120_000), now)
        assertEquals(DexcomShareClient.MAX_MINUTES, minutes[0])
        assertTrue(minutes[1] < 30, "asked once, then only past the newest reading: ${minutes}")
    }

    @Test
    fun `a failed fetch marks no hole as asked about`() {
        val hour = 3_600_000L; val now = 1_745_000_000_000L
        val minutes = shareRun(every5(now - 20 * hour, now - 12 * hour) + every5(now - hour, now - 120_000), now, fail = 2)
        assertTrue(minutes[0] > 700, "the first answered request still reaches back over the hole: $minutes")
    }

    @Test
    fun `one request over several holes marks them all`() {
        val hour = 3_600_000L; val now = 1_745_000_000_000L
        val kept = every5(now - 20 * hour, now - 12 * hour) + every5(now - 11 * hour - 1_800_000, now - 11 * hour) +
            every5(now - 10 * hour - 1_800_000, now - 10 * hour) + every5(now - hour, now - 120_000)
        val minutes = shareRun(kept, now)
        assertTrue(minutes[0] > 700); assertTrue(minutes[1] < 30 && minutes[2] < 30, "the later holes were covered by the first request: $minutes")
    }

    @Test
    fun `forecast cache format round-trips`() {
        val p = Prediction("phone", listOf(PredictedPoint(1, 100.5, 90.0, 110.0), PredictedPoint(2, 101.0)))
        assertEquals(p, CacheFormat.decodePrediction(CacheFormat.encodePrediction(p)))
        assertEquals(null, CacheFormat.decodePrediction(CacheFormat.encodePrediction(null)))
    }
}
