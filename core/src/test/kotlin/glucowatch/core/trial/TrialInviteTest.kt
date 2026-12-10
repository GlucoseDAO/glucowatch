package glucowatch.core.trial

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class TrialInviteTest {
    private val id = "e1fec5b02b6cf93561fb22a3442740f34ae5bb072835a7fa66f1ce9cca1780f2"
    private val invite = TrialInvite(TrialEndpoint("https://trials.example:8443/iotdb", "phone", "p&ss w=rd+1/é"), id)

    @Test fun `a link carries the server, the trial and the login, and reads back the same`() {
        val link = invite.link()
        assertEquals("glucowatch://trial?s=https%3A%2F%2Ftrials.example%3A8443%2Fiotdb&t=$id&u=phone&p=p%26ss%20w%3Drd%2B1%2F%C3%A9", link)
        assertEquals(invite, TrialInvite.parse(link))
        assertEquals(invite, TrialInvite.parse("  \n$link \n"))
    }

    @Test fun `a short id is enough to join, and upper case is the same trial`() {
        val short = TrialInvite.parse("GlucoWatch://trial?s=http://10.0.2.2:18080&t=E1FEC5B02B6C&u=phone&p=x")!!
        assertEquals("e1fec5b02b6c", short.trialId)
        assertEquals(TrialEndpoint("http://10.0.2.2:18080", "phone", "x"), short.endpoint)
    }

    @Test fun `what is not a trial link is refused`() {
        for (bad in listOf("", "https://example.org", "glucowatch://trial?t=$id", "glucowatch://trial?s=ftp://x&t=$id",
            "glucowatch://trial?s=https://x&t=nothex", "glucowatch://trial?s=https://x&t=abc", "glucowatch://pair?s=https://x&t=$id",
            "glucowatch://trial?s=https://x&t=$id%zz")) assertNull(TrialInvite.parse(bad), bad)
    }

    @Test fun `a link without a backend is an IoTDB one, and another backend is named and read back`() {
        assertEquals(TrialBackends.IOTDB, TrialInvite.parse(invite.link())!!.endpoint.kind)
        val other = TrialInvite(TrialEndpoint("https://x", "u", "p", kind = "timescale"), id)
        assertEquals("glucowatch://trial?s=https%3A%2F%2Fx&t=$id&u=u&p=p&k=timescale", other.link())
        assertEquals(other, TrialInvite.parse(other.link()))
        assertNull(TrialInvite.parse("glucowatch://trial?s=https://x&t=$id&k=Not%20A%20Name"))
        assertFalse(TrialBackends.knows("timescale"))
        val refused = kotlin.test.assertFailsWith<TrialFailure> { TrialBackends.open(other.endpoint) }
        assertEquals(true, "does not know" in refused.message!!)
        assertEquals(true, TrialBackends.open(invite.endpoint) is IotdbClient)
    }

    @Test fun `a login may be missing, and the password never shows in a log line`() {
        assertEquals(TrialEndpoint("https://x", "", ""), TrialInvite.parse("glucowatch://trial?s=https://x&t=$id")!!.endpoint)
        assertFalse("p&ss" in invite.toString())
    }
}
