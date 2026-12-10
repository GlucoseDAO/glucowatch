package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConnectionLightsTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L

    private fun sensor(problem: String? = null, error: String? = null, fetched: Long = now - min, latest: Long? = now - 2 * min, demo: Boolean = false) =
        ConnectionLights.sensor(demo, "Dexcom", problem, error, fetched, latest, now)

    @Test fun `a fresh reading with no failure is green`() = assertEquals(Light.GREEN, sensor().light)

    @Test fun `demo data has no lamp`() = assertEquals(Light.OFF, sensor(demo = true).light)

    @Test fun `a missing login is red before anything is fetched`() =
        assertEquals(Light.RED, sensor(problem = "Enter the Dexcom username and password", fetched = 0, latest = null).light)

    @Test fun `a source never checked is yellow`() = assertEquals(Light.YELLOW, sensor(fetched = 0, latest = null).light)

    @Test fun `a failed check with a reading still fresh is yellow and says why`() {
        val status = sensor(error = "timeout")
        assertEquals(Light.YELLOW, status.light)
        assertTrue("timeout" in status.text)
    }

    @Test fun `a late reading is yellow, a lost sensor red`() {
        assertEquals(Light.YELLOW, sensor(latest = now - 20 * min).light)
        assertEquals(Light.RED, sensor(latest = now - 3 * 60 * min).light)
        assertTrue("3 h" in sensor(latest = now - 3 * 60 * min).text)
    }

    @Test fun `a fetch that brought nothing is red`() = assertEquals(Light.RED, sensor(latest = null, error = "HTTP 401").light)

    @Test fun `pumps are judged by their own last fetch`() {
        assertEquals(Light.OFF, ConnectionLights.pump(emptyList()).light)
        assertEquals(Light.YELLOW, ConnectionLights.pump(listOf(ConnectionLights.Pump("CareLink", null, 0))).light)
        assertEquals(Light.GREEN, ConnectionLights.pump(listOf(ConnectionLights.Pump("CareLink", null, now - min))).light)
        val failing = ConnectionLights.pump(listOf(ConnectionLights.Pump("Nightscout", null, now), ConnectionLights.Pump("CareLink", "Sign in to CareLink in Connect", now)))
        assertEquals(Light.RED, failing.light)
        assertEquals("CareLink: Sign in to CareLink in Connect", failing.text)
        // A pump added to an account the sensor has fetched for is not connected until it was asked itself.
        val added = ConnectionLights.pump(listOf(ConnectionLights.Pump("Nightscout", null, now - min), ConnectionLights.Pump("CareLink", null, 0)))
        assertEquals(Light.YELLOW, added.light)
        assertEquals("CareLink: not checked yet. Tap Save & test.", added.text)
    }

    @Test fun `a watch is green while it syncs and yellow once it has stopped, since it may fetch on its own`() {
        assertEquals(Light.OFF, ConnectionLights.watch(0, false, null, null, now).light)
        assertEquals(Light.YELLOW, ConnectionLights.watch(0, true, null, null, now).light)
        assertEquals(Light.YELLOW, ConnectionLights.watch(1, false, null, null, now).light)
        assertEquals(Light.GREEN, ConnectionLights.watch(1, false, null, now - 4 * min, now).light)
        assertEquals(Light.YELLOW, ConnectionLights.watch(1, false, null, now - 30 * min, now).light)
        assertEquals(Light.YELLOW, ConnectionLights.watch(1, false, null, now - 2 * 60 * min, now).light)
    }

    @Test fun `a Bluetooth fault is red only when a watch is paired or pairing`() {
        assertEquals(Light.RED, ConnectionLights.watch(1, false, "Bluetooth is off on this phone.", now, now).light)
        assertEquals(Light.OFF, ConnectionLights.watch(0, false, "Bluetooth is off on this phone.", null, now).light)
    }
}
