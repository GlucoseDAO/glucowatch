package glucowatch.core.hrv

import kotlin.test.Test
import kotlin.test.assertEquals

class AsleepTest {
    private val h = 3_600_000L
    // Night from 20:00 (t = 20 h) to 12:00 next day (t = 36 h).
    private val nights = listOf(20 * h to 36 * h)

    @Test fun anAwakeEveningSampleIsDroppedWhenSleepStartsLater() {
        val sleeps = listOf(25 * h to 32 * h) // 01:00 to 08:00
        val samples = listOf(21 * h, 26 * h, 33 * h)
        assertEquals(listOf(26 * h), Asleep.keep(samples, { it }, sleeps, nights))
    }

    @Test fun aNightWithoutSleepKeepsItsSamples() {
        val samples = listOf(21 * h, 26 * h)
        assertEquals(samples, Asleep.keep(samples, { it }, emptyList(), nights))
    }

    @Test fun samplesOutsideEveryNightAreLeftAlone() {
        assertEquals(listOf(14 * h), Asleep.keep(listOf(14 * h), { it }, listOf(25 * h to 32 * h), nights))
    }
}
