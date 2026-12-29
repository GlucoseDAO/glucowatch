package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PortalLoginFillTest {
    private val signIn = PortalSignIn("https://signup.dexcom.eu", "https://keycloak-prod.dexcom.eu")

    @Test
    fun aPasswordCannotLeaveItsString() {
        val script = assertNotNull(PortalLoginFill.script(signIn.password, signIn, "a'b", "p\"a\\s\ns"))
        assertTrue(script.contains(""""p\"a\\s\ns""""))
        assertFalse(script.contains("submit()"))
    }

    @Test
    fun eachStepHasItsOwnAddressAndTheNameScriptHoldsNoPassword() {
        val name = assertNotNull(PortalLoginFill.script(signIn.name, signIn, "invented-user", "invented-secret"))
        val password = assertNotNull(PortalLoginFill.script(signIn.password, signIn, "invented-user", "invented-secret"))
        assertFalse(name.contains("invented-secret")); assertFalse(name.contains(signIn.password)); assertFalse(name.contains("usernameLogin"))
        assertTrue(password.contains("invented-secret")); assertFalse(password.contains(signIn.name)); assertFalse(password.contains("email-input"))
        for (other in listOf(null, "https://clarity.dexcom.eu", "http://signup.dexcom.eu", "https://signup.dexcom.com", "https://signup.dexcom.eu.example.org"))
            assertNull(PortalLoginFill.script(other, signIn, "invented-user", "invented-secret"))
    }

    @Test
    fun theSignInAddressesAreTheRegionsOwn() {
        for (region in Region.entries) {
            val at = assertNotNull(ExportPortal.CLARITY.signIn("DE", region))
            for (origin in listOf(at.name, at.password)) {
                assertEquals(origin, ExportPortal.origin("$origin/connect/authorize?x=1"))
                assertTrue(ExportPortal.CLARITY.permits(origin, "DE", region))
                assertFalse(origin == ExportPortal.CLARITY.url("DE", region))
            }
            assertFalse(at.name == at.password)
        }
    }

    @Test
    fun careLinkAsksForBothOnOnePageOfTheAccountsCountry() {
        for ((country, host) in listOf("DE" to "minimed.eu", "us" to "minimed.com", "US" to "minimed.com", "RO" to "minimed.eu")) for (region in Region.entries) {
            val at = ExportPortal.CARELINK.signIn(country, region)
            assertEquals(PortalSignIn("https://carelink-login.$host", "https://carelink-login.$host"), at)
            assertTrue(ExportPortal.CARELINK.permits(at.name, country, region))
        }
        val at = ExportPortal.CARELINK.signIn("DE", Region.OUS)
        val script = assertNotNull(PortalLoginFill.script(at.name, at, "invented-user", "p\"a\\s"))
        assertTrue(script.contains(""""p\"a\\s"""")); assertTrue(script.contains("current-password")); assertFalse(script.contains("submit()"))
        for (other in listOf(null, "https://carelink.minimed.eu", "http://carelink-login.minimed.eu", "https://carelink-login.minimed.com", "https://carelink-login.minimed.eu.example.org"))
            assertNull(PortalLoginFill.script(other, at, "invented-user", "invented-secret"))
    }
}
