package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PortalLoginFillTest {
    @Test
    fun aPasswordCannotLeaveItsString() {
        val script = PortalLoginFill.script("a'b", "p\"a\\s\ns", setOf("https://signup.dexcom.eu"))
        assertTrue(script.contains(""""p\"a\\s\ns""""))
        assertTrue(script.contains("""origins = ["https://signup.dexcom.eu"]"""))
        assertFalse(script.contains("submit()"))
    }

    @Test
    fun onlyTheSignInAddressesOfTheRegionTakeTheLogin() {
        for (region in Region.entries) {
            val origins = ExportPortal.CLARITY.signInOrigins(region)
            assertTrue(origins.isNotEmpty())
            for (origin in origins) {
                assertEquals(origin, ExportPortal.origin("$origin/connect/authorize?x=1"))
                assertTrue(ExportPortal.CLARITY.permits(origin, "DE", region))
            }
            assertFalse(ExportPortal.CLARITY.url("DE", region) in origins)
            assertTrue(ExportPortal.CARELINK.signInOrigins(region).isEmpty())
        }
        assertFalse(ExportPortal.origin("http://signup.dexcom.eu/") in ExportPortal.CLARITY.signInOrigins(Region.OUS))
    }
}
