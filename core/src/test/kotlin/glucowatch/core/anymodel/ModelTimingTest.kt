package glucowatch.core.anymodel

import kotlin.test.Test
import kotlin.test.assertEquals

class ModelTimingTest {
    @Test
    fun `the line names the three parts in seconds`() {
        assertEquals("Input ready in 0.12 s · model opened in 0.34 s · run took 0.83 s", ModelTiming(120, 340, 830).line)
    }

    @Test
    fun `long times lose a decimal and a clock that went back reads as zero`() {
        assertEquals("12.5 s", ModelTiming.seconds(12_530))
        assertEquals("9.99 s", ModelTiming.seconds(9_994))
        assertEquals("0.00 s", ModelTiming.seconds(-5))
    }
}
