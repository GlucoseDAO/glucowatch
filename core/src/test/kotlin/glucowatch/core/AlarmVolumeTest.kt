package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AlarmVolumeTest {
    @Test fun percentOfTheDeviceSteps() {
        assertEquals(0, AlarmVolume.percent(0, 7))
        assertEquals(43, AlarmVolume.percent(3, 7))
        assertEquals(100, AlarmVolume.percent(7, 7))
        assertEquals(100, AlarmVolume.percent(3, 0))
    }

    @Test fun belowHalfIsTooLow() {
        assertTrue(AlarmVolume.tooLow(43))
        assertFalse(AlarmVolume.tooLow(57))
    }
}
