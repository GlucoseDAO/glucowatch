package glucowatch.core

import java.net.URI
import java.net.URLDecoder
import java.time.Instant
import kotlin.test.*

/** Boluses and meals entered while the app was offline are fetched when it comes back (issue #55). */
class NightscoutGapTest {
    private val now = 1_767_225_600_000L
    private val hour = 3_600_000L
    private val cache = object : SyncCache {
        val map = mutableMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(values: Map<String, String?>) { values.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v } }
    }
    private var site = listOf<Pair<Long, Double>>()
    private val asked = mutableListOf<Long>()
    private var statusFails = false

    /** A site that, like Nightscout, answers with the newest entries since the time asked for. */
    private val transport = HttpTransport { r ->
        if ("/treatments" !in r.url) HttpResponse(if (statusFails && "/devicestatus" in r.url) 503 else 200, "[]") else {
            val query = URI(r.url).rawQuery.split('&').associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            val since = Instant.parse(query.getValue("find[created_at][\$gte]")).toEpochMilli()
            asked += since
            val until = query["find[created_at][\$lte]"]?.let { Instant.parse(it).toEpochMilli() } ?: Long.MAX_VALUE
            HttpResponse(200, site.filter { it.first in since..until }.sortedByDescending { it.first }.take(query.getValue("count").toInt())
                .joinToString(",", "[", "]") { (at, units) -> """{"eventType":"Bolus","created_at":"${Instant.ofEpochMilli(at)}","insulin":$units}""" })
        }
    }

    private fun sync(at: Long) = SourceSync(cache, transport, retainMs = 14 * SourceSync.DAY_MS)
        .fetch(SourceAccount.Nightscout("https://site.test", "", NightscoutApi.V1), 6, at)
    private fun kept() = CacheFormat.decodeTreatments(cache.map.getValue(SourceSync.TREATMENTS)).map { it.timeMillis }

    @Test fun `a bolus given early in twelve hours offline arrives`() {
        site = listOf(now - 20 * hour to 1.0)
        sync(now - 12 * hour)
        site = site + (now - 11 * hour to 2.0) + (now - 13 * hour to 0.5) + (now - hour to 3.0)
        sync(now)
        assertEquals(listOf(now - 20 * hour, now - 13 * hour, now - 11 * hour, now - hour), kept(), "one entered late for before the gap too")
        assertEquals(now - 15 * hour, asked.last())
        sync(now + hour / 12)
        assertEquals(now + hour / 12 - 6 * hour, asked.last(), "the next fetch asks for the chart's hours again")
        assertEquals(4, kept().size)
    }

    @Test fun `a gap longer than one request reaches is asked for five days back`() {
        sync(now - 10 * SourceSync.DAY_MS)
        sync(now)
        assertEquals(now - 5 * SourceSync.DAY_MS, asked.last())
    }

    @Test fun `a full answer removes no entry that was kept from before it`() {
        site = listOf(now - 25 * hour to 1.0)
        sync(now - 24 * hour)
        site = site + (1..NightscoutClient.MAX_PAGES * NightscoutClient.MAX_COUNT).map { now - it * 10_000L to 0.1 }
        sync(now)
        assertTrue(now - 25 * hour in kept())
        val covered = ForecastTherapy.read(listOf(cache)).ranges.last()
        assertEquals(kept().filter { it > now - 24 * hour }.min(), covered.start, "and covers no more than it holds")
    }

    @Test fun `a gap with more entries than one request holds is fetched whole, each entry once`() {
        sync(now - 30 * hour)
        site = (1..2 * NightscoutClient.MAX_COUNT).map { now - it * 30_000L to 0.1 }
        sync(now)
        assertEquals(site.map { it.first }.sorted(), kept())
    }

    @Test fun `after a clock that was ahead the gap is asked for`() {
        sync(now - 12 * hour)
        sync(now + 24 * hour)
        site = listOf(now - 11 * hour to 2.0)
        sync(now)
        assertEquals(listOf(now - 11 * hour), kept())
        assertTrue(ForecastTherapy.read(listOf(cache)).ranges.all { it.end <= now }, "and nothing after now is said to be known")
    }

    @Test fun `treatments are kept when the loop's report fails`() {
        sync(now - 12 * hour)
        site = listOf(now - 11 * hour to 2.0)
        statusFails = true
        assertFails { sync(now) }
        assertEquals(listOf(now - 11 * hour), kept())
        runCatching { sync(now + hour / 12) }
        assertEquals(now + hour / 12 - 6 * hour, asked.last())
    }
}
