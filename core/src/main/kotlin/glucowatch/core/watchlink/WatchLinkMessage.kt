package glucowatch.core.watchlink

import glucowatch.core.GlucoseAlertKind
import glucowatch.core.GlucoseUnit
import glucowatch.core.Trend

internal const val MAX_TIME_MS = 253_402_300_799_999L
internal const val MINUTE_MS = 60_000L
internal const val MAX_HORIZON_MIN = 120
internal const val MAX_FORECAST_POINTS = 24
internal val GLUCOSE_RANGE = 20..600

/** The logical dictionaries shared by watches, independent of the transport that carries them. */
sealed interface WatchLinkMessage

data class Snapshot(
    val sentMs: Long,
    val source: String,
    val sourceState: SourceState,
    val reading: Reading? = null,
    val settings: Settings? = null,
    val forecast: Forecast? = null,
    val alarm: Alarm? = null,
    val modelResult: ModelResult? = null,
    val ackIds: List<String>? = null,
) : WatchLinkMessage

data object CapabilityRequest : WatchLinkMessage

enum class SourceState { OK, UNAVAILABLE, ERROR, DEMO }

data class Reading(val tMs: Long, val mgdl: Int, val trend: Trend)

data class Settings(val unit: GlucoseUnit = GlucoseUnit.MMOL, val lowMgdl: Int = 70, val highMgdl: Int = 180)

data class Forecast(val baseMs: Long, val horizonMin: Int, val model: String, val points: List<ForecastPoint>)

data class ForecastPoint(val tMs: Long, val mgdl: Double)

data class Alarm(
    val id: String,
    val kind: GlucoseAlertKind,
    val level: AlarmLevel,
    val tMs: Long,
    val baseMs: Long,
    val acknowledged: Boolean,
)

enum class AlarmLevel { WARNING, URGENT }

data class ModelResult(val name: String, val value: Double, val unit: String)

data class Request(val horizonMin: Int, val capabilities: Capabilities) : WatchMessage

data class Capabilities(
    val rawPpg: Boolean,
    val heartRate: SensorMode,
    val beatIntervals: SensorMode,
    val motion: MotionMode,
    val maxMessageBytes: Int,
    val screens: List<Screen>,
    val delivery: List<Delivery>,
    val alarmAck: Boolean,
    val buttons: Boolean,
) {
    /** Check the advertised features before sending any optional packet. */
    fun supports(message: WatchMessage): Boolean = when (message) {
        is Request -> true
        is AlarmAck -> alarmAck
        is HeartRate -> heartRate.supports(message.samples.size)
        is BeatIntervals -> beatIntervals.supports(message.beats.size)
        is Motion -> motion == MotionMode.MINUTE
        is Button -> buttons
        is Ppg -> rawPpg && message.values.size <= MAX_PPG_VALUES
    }

    /**
     * The phone calls [recordId] with a pairing-scoped store that returns true only for a new key.
     * Unsupported packets leave that store alone, so they cannot consume a valid packet's ID.
     */
    fun acceptEvent(event: WatchEvent, recordId: (WatchEventKey) -> Boolean): Boolean =
        supports(event) && recordId(WatchEventKey(event.type, event.id))
}

enum class SensorMode {
    NONE, STREAM, BATCH, BOTH;

    internal fun supports(size: Int): Boolean = when (this) {
        NONE -> false
        STREAM -> size == 1
        BATCH, BOTH -> size in 1..60
    }
}

enum class MotionMode { NONE, MINUTE }
enum class Screen { APP, GLANCE, WATCH_FACE, DATA_FIELD, COMPLICATION }
enum class Delivery { PUSH, POLL }

sealed interface WatchMessage : WatchLinkMessage

data class AlarmAck(val source: String, val alarmId: String, val tMs: Long) : WatchMessage

/** The phone deduplicates these packets by type and ID within one pairing. */
sealed interface WatchEvent : WatchMessage {
    val id: String
}

data class WatchEventKey(val type: String, val id: String)

data class HeartRate(override val id: String, val samples: List<HeartRateSample>) : WatchEvent

data class HeartRateSample(val tMs: Long, val bpm: Int)

data class BeatIntervals(override val id: String, val timeQuality: TimeQuality, val beats: List<BeatInterval>) : WatchEvent

data class BeatInterval(val tMs: Long, val ibiMs: Int)

enum class TimeQuality { MEASURED, ESTIMATED }

data class Motion(override val id: String, val startMs: Long, val sampleCount: Int, val rmsMg: Double) : WatchEvent

data class Button(override val id: String, val button: ButtonAction, val tMs: Long) : WatchEvent

enum class ButtonAction { PRIMARY, SECONDARY, REFRESH }

/**
 * A stretch of the watch's raw optical pulse signal, without a gap: [values] as the sensor gives them, the first at
 * [startMs] and one every 1/[rateHz] s after it. A gap starts a new packet. Sent only when the watch advertises
 * `raw_ppg` and the person agreed to share it.
 */
data class Ppg(override val id: String, val sensor: PpgSensor, val startMs: Long, val rateHz: Int, val values: List<Double>) : WatchEvent

enum class PpgSensor { GREEN, RED, INFRARED }

/** The most values one `ppg` packet carries: a minute at 25 Hz. */
const val MAX_PPG_VALUES = 1500
