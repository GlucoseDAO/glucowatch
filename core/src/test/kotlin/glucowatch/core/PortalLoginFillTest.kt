package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PortalLoginFillTest {
    @Test
    fun aPasswordCannotLeaveItsString() {
        val script = PortalLoginFill.script("a'b", "p\"a\\s\ns", listOf("dexcom.eu"))
        assertTrue(script.contains(""""p\"a\\s\ns""""))
        assertTrue(script.contains("""hosts = ["dexcom.eu"]"""))
        assertFalse(script.contains("submit()"))
    }

    @Test
    fun onlyDexcomsPagesTakeTheDexcomLogin() {
        assertEquals(listOf("dexcom.com", "dexcom.eu", "dexcom.jp"), ExportPortal.CLARITY.domains)
        assertFalse(ExportPortal.CARELINK.domains.any { it.contains("dexcom") })
    }
}
