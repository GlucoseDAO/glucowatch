package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NocturneLinkTest {
    @Test fun `a share link becomes its public site with no credential`() {
        val site = NocturneLink.parse("https://abc123def.share.nocturne.example.org/some/view?token=x")
        assertEquals(NocturneLink.Site("https://abc123def.share.nocturne.example.org", null, true), site)
    }

    @Test fun `an own address keeps its access token`() {
        assertEquals(NocturneLink.Site("https://me.nocturne.example.org", "reader-0123", false),
            NocturneLink.parse(" me.nocturne.example.org/?token=reader-0123 "))
    }

    @Test fun `the account invitation and plain http are refused plainly`() {
        val invite = assertFailsWith<NocturneLink.Refused> { NocturneLink.parse("https://nocturne.example.org/start?token=abc") }
        assertTrue("creates a Nocturne account" in invite.message!!)
        assertFailsWith<NocturneLink.Refused> { NocturneLink.parse("http://me.nocturne.example.org") }
    }
}
