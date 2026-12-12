package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LargeImportGateTest {
    private val mib = 1024L * 1024
    private val asks = mutableListOf<Pair<Long, Boolean>>()
    private fun gate(answer: Boolean) = LargeImportGate(50 * mib) { bytes, known -> asks += bytes to known; answer }

    @Test fun `a stated size above the threshold is asked before anything is read`() {
        assertFalse(gate(false).starting(84 * mib))
        assertEquals(listOf(84 * mib to true), asks)
    }

    @Test fun `a size at the threshold or below is not asked`() {
        val gate = gate(false)
        assertTrue(gate.starting(50 * mib))
        assertTrue(gate.reading(50 * mib))
        assertTrue(asks.isEmpty())
    }

    @Test fun `an unstated size is asked once, as unknown, when the bytes cross the threshold`() {
        val gate = gate(true)
        assertTrue(gate.starting(null))
        assertTrue(gate.reading(50 * mib))
        assertTrue(gate.reading(50 * mib + 8192))
        assertTrue(gate.reading(114 * mib))
        assertEquals(listOf(50 * mib + 8192 to false), asks)
    }

    @Test fun `a no on an unstated size stops at the threshold`() {
        val gate = gate(false)
        assertTrue(gate.reading(50 * mib))
        assertFalse(gate.reading(50 * mib + 1))
    }

    @Test fun `two graphs of 30 MiB are one model of 60 and asked once, before the second is written`() {
        val gate = gate(true)
        assertTrue(gate.starting(30 * mib))
        assertTrue(gate.reading(30 * mib))
        gate.finished(30 * mib)
        assertTrue(asks.isEmpty())
        assertTrue(gate.starting(30 * mib))
        assertEquals(listOf(60 * mib to true), asks)
        assertTrue(gate.reading(30 * mib))
        assertEquals(1, asks.size)
    }

    @Test fun `a second graph of unstated size counts on top of the first`() {
        val gate = gate(false)
        assertTrue(gate.starting(30 * mib))
        gate.finished(30 * mib)
        assertTrue(gate.starting(null))
        assertTrue(gate.reading(20 * mib))
        assertFalse(gate.reading(20 * mib + 1))
        assertEquals(listOf(50 * mib + 1 to false), asks)
    }

    @Test fun `a first graph above the threshold with another to come is asked as of unknown total`() {
        val gate = gate(true)
        assertTrue(gate.starting(60 * mib, more = true))
        assertEquals(listOf(60 * mib to false), asks)
        gate.finished(60 * mib)
        assertTrue(gate.starting(30 * mib))
        assertEquals(1, asks.size)
    }

    @Test fun `with nobody to ask a large model goes through`() {
        val gate = LargeImportGate(50 * mib, null)
        assertTrue(gate.starting(84 * mib))
        assertTrue(gate.reading(84 * mib))
    }
}
