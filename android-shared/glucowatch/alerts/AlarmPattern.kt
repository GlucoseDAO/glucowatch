package glucowatch.alerts

enum class AlarmPattern(val key: String, val title: String, val styleTitle: String) {
    LOW("low", "Predicted low", "Low alert style"),
    HIGH("high", "Predicted high", "High alert style"),
    FALL("fall", "Rapid fall", "Rapid fall style"),
    RISE("rise", "Rapid rise", "Rapid rise style");

    companion object { fun fromKey(key: String?) = entries.firstOrNull { it.key == key } }
}

fun AlarmDeliverySettings.styleSummary(): String {
    val soundText = if (!sound) "Sound off" else when (tone) {
        AlarmSound.SYSTEM -> systemName ?: tone.label
        AlarmSound.CUSTOM -> customName ?: tone.label
        else -> tone.label
    } + if (tone !in setOf(AlarmSound.SYSTEM, AlarmSound.CUSTOM)) {
        if (beepEverySeconds == 0) " once" else " every ${beepEverySeconds}s"
    } else ""
    val vibrationText = if (!vibration) "Vibration off" else pattern.label +
        if (vibrateEverySeconds == 0) " once" else " every ${vibrateEverySeconds}s"
    return "$soundText · $vibrationText"
}
