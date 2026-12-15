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
    fun `how long a hole waits grows with its age and ends at the source's reach`() {
        val hour = 3_600_000L; val now = 100 * hour
        assertEquals(false, SourceSync.holeWaits(now - 2 * hour, null, now, 24 * hour))
        assertEquals(true, SourceSync.holeWaits(now - 2 * hour, now - 29 * 60_000, now, 24 * hour))
        assertEquals(false, SourceSync.holeWaits(now - 2 * hour, now - 31 * 60_000, now, 24 * hour))
        assertEquals(true, SourceSync.holeWaits(now - 20 * hour, now - 4 * hour, now, 24 * hour))
        assertEquals(false, SourceSync.holeWaits(now - 20 * hour, now - 6 * hour, now, 24 * hour))
        assertEquals(true, SourceSync.holeWaits(now - 25 * hour, null, now, 24 * hour))
    }

    @Test
    fun `forecast cache format round-trips`() {
        val p = Prediction("phone", listOf(PredictedPoint(1, 100.5, 90.0, 110.0), PredictedPoint(2, 101.0)))
        assertEquals(p, CacheFormat.decodePrediction(CacheFormat.encodePrediction(p)))
        assertEquals(null, CacheFormat.decodePrediction(CacheFormat.encodePrediction(null)))
    }
}
