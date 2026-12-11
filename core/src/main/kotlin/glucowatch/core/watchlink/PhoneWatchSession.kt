package glucowatch.core.watchlink

import glucowatch.core.GlucoseAlert
import glucowatch.core.GlucoseAlertKind
import glucowatch.core.link.LinkSnapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** An alarm the phone has told this watch about, kept so the same episode keeps its ID. */
data class IssuedAlarm(
    val id: String,
    val kind: GlucoseAlertKind,
    val source: String,
    /** When this ID was first sent; a repeat after the repeat interval takes a new ID. */
    val firstMs: Long,
    val baseMs: Long,
    val tMs: Long,
)

data class AckedAlarm(val source: String, val alarmId: String)

/**
 * The phone's side of one watch pairing. Persist it as a unit (see [PhoneWatchSession.encode]) so the send
 * order, the alarm IDs, the acknowledgements and the received packet IDs survive a restart together.
 */
data class PhoneWatchState(
    val lastSentMs: Long = 0,
    /** The watch's latest request: its capabilities and the forecast horizon it asked for. */
    val request: Request? = null,
    val seenEvents: List<WatchEventKey> = emptyList(),
    val acked: List<AckedAlarm> = emptyList(),
    val issued: IssuedAlarm? = null,
    val alarmCount: Long = 0,
    /** The last snapshot sent, to tell a change from a repeat. Not persisted: a restart sends once more. */
    val lastSent: Snapshot? = null,
)

/** What a transport does after the session looked at the phone's state or at a message from the watch. */
data class Outgoing(val state: PhoneWatchState, val snapshot: Snapshot?)

data class Incoming(
    val state: PhoneWatchState,
    /** Send the latest snapshot now, changed or not. */
    val reply: Boolean = false,
    /** A sensor or button packet that is new for this pairing and that the watch advertised. */
    val event: WatchEvent? = null,
    /** An acknowledgement seen for the first time: silence that alarm on the phone too. */
    val acknowledged: AckedAlarm? = null,
)

/**
 * What the phone does toward a watch, with no transport and no clock of its own (`docs/watch-link.md`).
 * A transport calls [snapshot] when the phone's state may have changed and [receive] for each message.
 */
object PhoneWatchSession {
    /** The phone's own limit on one logical message. */
    const val SENDER_MAX_BYTES = 1 shl 20
    /** Until a watch has said what it takes, only the smallest size every watch must accept. */
    const val UNKNOWN_WATCH_BYTES = 256
    const val ACK_ECHO = 8
    private const val KEPT_ACKS = 64
    private const val KEPT_EVENTS = 512

    /**
     * The snapshot to send now, or none when nothing changed since the last one and [force] is off, or when
     * even the smallest form does not fit the watch. The state is to be kept either way.
     */
    fun snapshot(
        state: PhoneWatchState,
        phone: LinkSnapshot,
        nowMs: Long,
        settings: Settings? = null,
        alert: GlucoseAlert? = null,
        repeatMs: Long = 15 * MINUTE_MS,
        modelResult: ModelResult? = null,
        force: Boolean = false,
    ): Outgoing {
        require(nowMs in 1..MAX_TIME_MS) { "nowMs must be a valid watch link time" }
        // Strictly increasing per watch, even when the phone's clock went back.
        val sentMs = maxOf(nowMs, state.lastSentMs + 1)
        if (sentMs > MAX_TIME_MS) return Outgoing(state, null)
        val base = fromPhone(phone, sentMs, settings, state.request?.horizonMin)

        val reading = base.reading
        val alerting = alert?.takeIf {
            base.sourceState == SourceState.OK && reading != null && reading.tMs == it.readingTime && reading.tMs <= nowMs
        }
        val previous = state.issued
        val issued = when {
            alerting == null -> null
            previous != null && previous.source == base.source && previous.kind == wireKind(alerting.kind) &&
                nowMs - previous.firstMs in 0 until repeatMs ->
                if (previous.baseMs == alerting.readingTime) previous
                else previous.copy(baseMs = alerting.readingTime, tMs = nowMs)
            else -> IssuedAlarm("a${state.alarmCount + 1}", wireKind(alerting.kind), base.source, nowMs, alerting.readingTime, nowMs)
        }
        val count = if (issued != null && issued.id != previous?.id) state.alarmCount + 1 else state.alarmCount
        val alarm = issued?.let {
            Alarm(
                it.id, it.kind,
                if (it.kind == GlucoseAlertKind.URGENT_LOW) AlarmLevel.URGENT else AlarmLevel.WARNING,
                it.tMs, it.baseMs, AckedAlarm(it.source, it.id) in state.acked,
            )
        }
        val result = modelResult?.takeIf {
            it.name.isWatchLinkText(32) && it.unit.isWatchLinkText(16) && it.value.isFinite() && it.value in -1e9..1e9
        }
        val full = base.copy(
            alarm = alarm,
            modelResult = result,
            ackIds = state.acked.map { it.alarmId }.distinct().takeLast(ACK_ECHO).ifEmpty { null },
        )
        val kept = state.copy(issued = issued, alarmCount = count)
        val fitted = WatchLinkBudget.trim(full, SENDER_MAX_BYTES, state.request?.capabilities?.maxMessageBytes ?: UNKNOWN_WATCH_BYTES)
            ?: return Outgoing(kept, null)
        val changed = fitted.copy(sentMs = 0) != state.lastSent?.copy(sentMs = 0)
        if (!force && !changed) return Outgoing(kept, null)
        return Outgoing(kept.copy(lastSentMs = sentMs, lastSent = fitted), fitted)
    }

    /** One message from the watch, as text. Anything invalid, unsupported or not a watch's to send changes nothing. */
    fun receive(state: PhoneWatchState, text: String): Incoming =
        when (val decoded = WatchLinkJson.decode(text)) {
            is WatchLinkJson.Result.Decoded -> (decoded.message as? WatchMessage)?.let { receive(state, it) } ?: Incoming(state)
            else -> Incoming(state)
        }

    fun receive(state: PhoneWatchState, message: WatchMessage): Incoming = when (message) {
        is Request -> Incoming(state.copy(request = message), reply = true)
        is AlarmAck -> {
            if (state.request?.capabilities?.alarmAck != true) Incoming(state)
            else {
                val key = AckedAlarm(message.source, message.alarmId)
                // A retry is confirmed again, and counted once.
                if (key in state.acked) Incoming(state, reply = true)
                else Incoming(state.copy(acked = (state.acked + key).takeLast(KEPT_ACKS)), reply = true, acknowledged = key)
            }
        }
        is WatchEvent -> {
            var next = state
            val accepted = state.request?.capabilities?.acceptEvent(message) { key ->
                if (key in next.seenEvents) false
                else { next = next.copy(seenEvents = (next.seenEvents + key).takeLast(KEPT_EVENTS)); true }
            } ?: false
            if (!accepted) Incoming(state)
            else Incoming(next, reply = message is Button && message.button == ButtonAction.REFRESH, event = message)
        }
    }

    fun encode(state: PhoneWatchState): String = buildJsonObject {
        put("last_sent_ms", state.lastSentMs)
        put("alarm_count", state.alarmCount)
        state.request?.let { put("request", Json.parseToJsonElement(WatchLinkJson.encode(it))) }
        put("seen", buildJsonArray { state.seenEvents.forEach { add(buildJsonObject { put("type", it.type); put("id", it.id) }) } })
        put("acked", buildJsonArray { state.acked.forEach { add(buildJsonObject { put("source", it.source); put("id", it.alarmId) }) } })
        state.issued?.let {
            put("issued", buildJsonObject {
                put("id", it.id); put("kind", it.kind.name); put("source", it.source)
                put("first_ms", it.firstMs); put("base_ms", it.baseMs); put("t_ms", it.tMs)
            })
        }
    }.toString()

    /** A file that cannot be read gives an empty state: the watch then sees a later send time and takes it. */
    fun decode(text: String): PhoneWatchState = runCatching {
        val root = Json.parseToJsonElement(text).jsonObject
        fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content
        fun JsonObject.time(name: String) = getValue(name).jsonPrimitive.long
        val request = root["request"]?.let { WatchLinkJson.decode(it.toString()) }
            ?.let { (it as? WatchLinkJson.Result.Decoded)?.message as? Request }
        PhoneWatchState(
            lastSentMs = root.time("last_sent_ms").also { require(it in 0..MAX_TIME_MS) },
            request = request,
            seenEvents = root.getValue("seen").jsonArray.map { it.jsonObject.run { WatchEventKey(text("type"), text("id")) } }.takeLast(KEPT_EVENTS),
            acked = root.getValue("acked").jsonArray.map { it.jsonObject.run { AckedAlarm(text("source"), text("id")) } }.takeLast(KEPT_ACKS),
            issued = root["issued"]?.jsonObject?.run {
                IssuedAlarm(text("id"), GlucoseAlertKind.valueOf(text("kind")), text("source"), time("first_ms"), time("base_ms"), time("t_ms"))
            },
            alarmCount = root.time("alarm_count").also { require(it >= 0) },
        )
    }.getOrDefault(PhoneWatchState())
}

/**
 * The kinds the watch link spec names (docs/watch-link.md: urgent_low, falling_low, high). A plain low, added on the phone
 * 2026-12-11, goes as falling_low, the spec's warning-level low, until the spec and both watches learn "low".
 */
internal fun wireKind(kind: GlucoseAlertKind): GlucoseAlertKind = if (kind == GlucoseAlertKind.LOW) GlucoseAlertKind.FALLING_LOW else kind
