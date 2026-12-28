package glucowatch.core.anymodel

import kotlin.test.*

class PhotoTiltTest {
    @Test fun uprightIsTurnedByTheSensorAloneAsBefore() {
        val tilt = PhotoTilt(); assertEquals(90, tilt.degrees(90, false)); assertEquals(270, tilt.degrees(270, true))
    }

    @Test fun sidewaysFollowsAndroidsRuleForBothCameras() {
        // CaptureRequest.JPEG_ORIENTATION: (sensor + device) % 360, the device's angle negated for a front camera.
        val tilt = PhotoTilt()
        tilt.turned(90); assertEquals(180, tilt.degrees(90, false)); assertEquals(180, tilt.degrees(270, true))
        tilt.turned(270); assertEquals(0, tilt.degrees(90, false)); assertEquals(0, tilt.degrees(270, true))
        tilt.turned(180); assertEquals(270, tilt.degrees(90, false)); assertEquals(90, tilt.degrees(270, true))
    }

    @Test fun flatOverAPlateKeepsTheLastSideAndTheDiagonalDoesNotFlicker() {
        val tilt = PhotoTilt(); tilt.turned(268); assertEquals(270, tilt.held)
        tilt.turned(-1); assertEquals(270, tilt.held)
        tilt.turned(318); assertEquals(270, tilt.held); tilt.turned(330); assertEquals(0, tilt.held)
        tilt.turned(50); assertEquals(0, tilt.held); tilt.turned(359); assertEquals(0, tilt.held); tilt.turned(60); assertEquals(90, tilt.held)
    }
}
