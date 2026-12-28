package glucowatch.core.anymodel

/**
 * How the phone is held at the shot, so a photo taken sideways is kept upright. The photo screen itself stays upright
 * whatever the phone does, so the picture cannot follow the screen. [held] is 0, 90, 180 or 270: how far the phone is
 * turned clockwise from upright. Flat over a plate a phone has no such angle, and the last one stays.
 */
class PhotoTilt {
    var held = 0
        private set

    /** [angle] is the sensor's 0 to 359, or negative when the phone lies flat. A new side counts only once the phone is well past the diagonal. */
    fun turned(angle: Int) {
        if (angle < 0) return
        val away = ((angle - held) % 360 + 360) % 360
        if (minOf(away, 360 - away) > 45 + SLACK) held = (angle + 45) / 90 * 90 % 360
    }

    /** How far to turn the camera's pixels clockwise: the front camera looks the other way, so there the phone's turn counts backwards. */
    fun degrees(sensor: Int, front: Boolean): Int = ((sensor + if (front) -held else held) % 360 + 360) % 360

    private companion object { const val SLACK = 10 }
}
