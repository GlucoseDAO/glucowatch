package glucowatch.core.link

import glucowatch.core.FetchLogText
import kotlin.test.*

class LinkTimingTest {
    private var now = 5_000L
    private fun timing() = LinkTiming { now }

    @Test fun `it tells a phone out of reach from one that never answered`() {
        val far = timing(); now += 45_000; far.ended(); now += 9_000
        assertEquals("not connected 45 s", far.toString())
        val silent = timing(); now += 12_300; silent.connected(); now += 33_000; silent.ended()
        assertEquals("connected 12 s; no answer 45 s", silent.toString())
        val good = timing(); now += 2_000; good.connected(); now += 7_000; good.answered(); good.ended()
        assertEquals("connected 2 s; answered 9 s", good.toString())
    }

    @Test fun `it is the log's last field, and lines written before it are still read`() {
        assertTrue(FetchLogText.HEADER.endsWith(",fetch_s,link"))
        val old = "2026-12-26 14:00:00,alarm,phone,ok,1,none,29,false,true,true,,0,2026-12-26 13:59:00,,true,0,45"
        val rows = FetchLogText.rows(listOf(FetchLogText.HEADER, old, "$old,not connected 45 s"))
        assertEquals(listOf(null, "not connected 45 s"), rows.map { it["link"] }); assertEquals(listOf("45", "45"), rows.map { it["fetch_s"] })
    }
}
