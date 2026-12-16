package glucowatch.core.watchlink

import glucowatch.core.GlucoseAlertKind
import glucowatch.core.GlucoseUnit
import glucowatch.core.Trend
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object WatchLinkJson {
    const val VERSION = 1

    sealed interface Result {
        data class Decoded(val message: WatchLinkMessage) : Result
        data class Invalid(val reason: String) : Result
        data class Ignored(val reason: String) : Result
    }

    /** Encode a message whose fields already satisfy the contract. */
    fun encode(message: WatchLinkMessage): String = buildJsonObject {
        put("v", VERSION)
        put("type", message.type)
        when (message) {
            is Snapshot -> {
                put("sent_ms", message.sentMs)
                put("source", message.source)
                put("source_state", message.sourceState.wireName)
                message.reading?.let { put("reading", it.toJson()) }
                message.settings?.let { put("settings", it.toJson()) }
                message.forecast?.let { put("forecast", it.toJson()) }
                message.alarm?.let { put("alarm", it.toJson()) }
                message.modelResult?.let { put("model_result", it.toJson()) }
                message.ackIds?.let { put("ack_ids", JsonArray(it.map(::JsonPrimitive))) }
            }
            CapabilityRequest -> Unit
            is Request -> {
                put("horizon_min", message.horizonMin)
                put("capabilities", message.capabilities.toJson())
            }
            is AlarmAck -> {
                put("source", message.source)
                put("alarm_id", message.alarmId)
                put("t_ms", message.tMs)
            }
            is HeartRate -> {
                put("id", message.id)
                put("samples", JsonArray(message.samples.map { sample ->
                    buildJsonObject {
                        put("t_ms", sample.tMs)
                        put("bpm", sample.bpm)
                    }
                }))
            }
            is BeatIntervals -> {
                put("id", message.id)
                put("time_quality", message.timeQuality.wireName)
                put("beats", JsonArray(message.beats.map { beat ->
                    buildJsonObject {
                        put("t_ms", beat.tMs)
                        put("ibi_ms", beat.ibiMs)
                    }
                }))
            }
            is Ppg -> {
                put("id", message.id)
                put("sensor", message.sensor.wireName)
                put("start_ms", message.startMs)
                put("rate_hz", message.rateHz)
                put("values", JsonArray(message.values.map { JsonPrimitive(if (it == Math.rint(it) && kotlin.math.abs(it) < 1e15) it.toLong() as Number else it) }))
            }
            is Motion -> {
                put("id", message.id)
                put("start_ms", message.startMs)
                put("sample_count", message.sampleCount)
                put("rms_mg", message.rmsMg)
            }
            is Button -> {
                put("id", message.id)
                put("button", message.button.wireName)
                put("t_ms", message.tMs)
            }
        }
    }.toString()

    /** Validate the payload before handing it to a receiver. New versions and types can pass by. */
    fun decode(text: String): Result {
        if (text.hasRawStringControl()) return Result.Invalid("Message must be valid JSON")
        val root = try {
            Json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            return Result.Invalid("Message must be valid JSON")
        } catch (_: StackOverflowError) {
            // The tree reader uses the JVM stack for nested arrays.
            return Result.Invalid("Message has too many nested JSON arrays")
        }
        if (!root.hasJsonLiterals()) return Result.Invalid("Message must be valid JSON")
        return try {
            val body = root.asObject("Message")
            val version = body.required("v").numberToken("v", INTEGER, "an integer")
            if (version != VERSION.toString()) return Result.Ignored("Unsupported watch link version")
            val message = when (body.string("type")) {
                "snapshot" -> body.snapshot()
                "capability_request" -> CapabilityRequest
                "request" -> Request(body.integer("horizon_min", 0..MAX_HORIZON_MIN), body.obj("capabilities").capabilities())
                "alarm_ack" -> AlarmAck(body.text("source", 64), body.text("alarm_id", 32), body.time("t_ms"))
                "heart_rate" -> body.heartRate()
                "beat_intervals" -> body.beatIntervals()
                "motion" -> body.motion()
                "button" -> Button(body.text("id", 32), body.choice<ButtonAction>("button"), body.time("t_ms"))
                "ppg" -> body.ppg()
                else -> return Result.Ignored("Unsupported watch link message type")
            }
            Result.Decoded(message)
        } catch (e: InvalidMessage) {
            Result.Invalid(e.message.orEmpty())
        }
    }
}

internal val WatchLinkMessage.type: String
    get() = when (this) {
        is Snapshot -> "snapshot"
        CapabilityRequest -> "capability_request"
        is Request -> "request"
        is AlarmAck -> "alarm_ack"
        is HeartRate -> "heart_rate"
        is BeatIntervals -> "beat_intervals"
        is Motion -> "motion"
        is Button -> "button"
        is Ppg -> "ppg"
    }

private val Enum<*>.wireName: String get() = name.lowercase()

private fun Reading.toJson() = buildJsonObject {
    put("t_ms", tMs)
    put("mgdl", mgdl)
    put("trend", trend.ordinal)
}

private fun Settings.toJson() = buildJsonObject {
    put("unit", unit.label)
    put("low_mgdl", lowMgdl)
    put("high_mgdl", highMgdl)
}

private fun Forecast.toJson() = buildJsonObject {
    put("base_ms", baseMs)
    put("horizon_min", horizonMin)
    put("model", model)
    put("points", JsonArray(points.map { point ->
        buildJsonObject {
            put("t_ms", point.tMs)
            put("mgdl", point.mgdl)
        }
    }))
}

private fun Alarm.toJson() = buildJsonObject {
    put("id", id)
    put("kind", wireKind(kind).wireName)
    put("level", level.wireName)
    put("t_ms", tMs)
    put("base_ms", baseMs)
    put("acknowledged", acknowledged)
}

private fun ModelResult.toJson() = buildJsonObject {
    put("name", name)
    put("value", value)
    put("unit", unit)
}

private fun Capabilities.toJson() = buildJsonObject {
    put("raw_ppg", rawPpg)
    put("heart_rate", heartRate.wireName)
    put("beat_intervals", beatIntervals.wireName)
    put("motion", motion.wireName)
    put("max_message_bytes", maxMessageBytes)
    put("screens", JsonArray(screens.map { JsonPrimitive(it.wireName) }))
    put("delivery", JsonArray(delivery.map { JsonPrimitive(it.wireName) }))
    put("alarm_ack", alarmAck)
    put("buttons", buttons)
}

private fun JsonObject.snapshot(): Snapshot {
    val reading = optionalObj("reading")?.let {
        Reading(it.time("t_ms"), it.integer("mgdl", GLUCOSE_RANGE), Trend.entries[it.integer("trend", 0..9)])
    }
    val ackIds = get("ack_ids")?.let { raw ->
        distinct("ack_ids", raw.asArray("ack_ids", 0..8).map { it.asText("ack_ids entry", 32) })
    }
    return Snapshot(
        sentMs = time("sent_ms"),
        source = text("source", 64),
        sourceState = choice<SourceState>("source_state"),
        reading = reading,
        settings = optionalObj("settings")?.settings(),
        forecast = optionalObj("forecast")?.forecast(reading),
        alarm = optionalObj("alarm")?.alarm(reading),
        modelResult = optionalObj("model_result")?.let {
            ModelResult(it.text("name", 32), it.real("value", -1e9..1e9), it.text("unit", 16))
        },
        ackIds = ackIds,
    )
}

private fun JsonObject.settings(): Settings {
    val label = string("unit")
    val unit = GlucoseUnit.entries.firstOrNull { it.label == label } ?: invalid("unit must be mg/dL or mmol/L")
    val low = integer("low_mgdl", GLUCOSE_RANGE)
    val high = integer("high_mgdl", GLUCOSE_RANGE)
    if (low >= high) invalid("low_mgdl must be below high_mgdl")
    return Settings(unit, low, high)
}

private fun JsonObject.forecast(reading: Reading?): Forecast {
    val baseMs = time("base_ms")
    if (baseMs != reading?.tMs) invalid("forecast base_ms must equal the included reading time")
    val horizonMin = integer("horizon_min", 1..MAX_HORIZON_MIN)
    val model = text("model", 32)
    val points = array("points", 1..MAX_FORECAST_POINTS).map {
        val point = it.asObject("forecast point")
        ForecastPoint(point.time("t_ms"), point.real("mgdl", 20.0..600.0))
    }
    val endMs = baseMs + horizonMin * MINUTE_MS
    if (points.any { it.tMs <= baseMs || it.tMs > endMs }) {
        invalid("Forecast points must be after the base and within the horizon")
    }
    if (points.first().tMs - baseMs > 10 * MINUTE_MS) {
        invalid("The first forecast point must be within 10 minutes of the base")
    }
    requireAscending("Forecast points", points.map { it.tMs })
    return Forecast(baseMs, horizonMin, model, points)
}

private fun JsonObject.alarm(reading: Reading?): Alarm {
    val baseMs = time("base_ms")
    val tMs = time("t_ms")
    if (baseMs != reading?.tMs) invalid("alarm base_ms must equal the included reading time")
    if (baseMs > tMs) invalid("Alarm base time must be at or before issue time")
    // Spec v1 names three kinds; the phone's plain LOW goes out as falling_low (wireKind), so "low" is unknown here.
    val kind = choice<GlucoseAlertKind>("kind").also { if (it == GlucoseAlertKind.LOW) invalid("kind has an unknown value") }
    return Alarm(text("id", 32), kind, choice<AlarmLevel>("level"), tMs, baseMs, boolean("acknowledged"))
}

private fun JsonObject.capabilities() = Capabilities(
    rawPpg = boolean("raw_ppg"),
    heartRate = choice<SensorMode>("heart_rate"),
    beatIntervals = choice<SensorMode>("beat_intervals"),
    motion = choice<MotionMode>("motion"),
    maxMessageBytes = integer("max_message_bytes", 256..1_048_576),
    screens = choices<Screen>("screens"),
    delivery = choices<Delivery>("delivery"),
    alarmAck = boolean("alarm_ack"),
    buttons = boolean("buttons"),
)

private fun JsonObject.heartRate(): HeartRate {
    val id = text("id", 32)
    val samples = array("samples", 1..60).map {
        val sample = it.asObject("heart rate sample")
        HeartRateSample(sample.time("t_ms"), sample.integer("bpm", 1..300))
    }
    requireAscending("Heart rate samples", samples.map { it.tMs })
    return HeartRate(id, samples)
}

private fun JsonObject.beatIntervals(): BeatIntervals {
    val id = text("id", 32)
    val quality = choice<TimeQuality>("time_quality")
    val beats = array("beats", 1..60).map {
        val beat = it.asObject("beat interval")
        BeatInterval(beat.time("t_ms"), beat.integer("ibi_ms", 1..10_000))
    }
    requireAscending("Beat intervals", beats.map { it.tMs })
    return BeatIntervals(id, quality, beats)
}

private fun JsonObject.ppg(): Ppg {
    val id = text("id", 32)
    val sensor = choice<PpgSensor>("sensor")
    val startMs = time("start_ms")
    val rate = integer("rate_hz", 1..1000)
    val values = array("values", 1..MAX_PPG_VALUES).mapIndexed { i, element ->
        val value = element.numberToken("values[$i]", NUMBER, "a number").toDoubleOrNull()
        if (value == null || !value.isFinite() || kotlin.math.abs(value) > 1e9) invalid("values must be finite numbers within 1e9")
        value
    }
    return Ppg(id, sensor, startMs, rate, values)
}

private fun JsonObject.motion(): Motion {
    val startMs = time("start_ms")
    if (startMs % MINUTE_MS != 0L) invalid("start_ms must be on a UTC minute boundary")
    return Motion(text("id", 32), startMs, integer("sample_count", 1..100_000), real("rms_mg", 0.0..100_000.0))
}

private class InvalidMessage(reason: String) : IllegalArgumentException(reason)

private fun invalid(reason: String): Nothing = throw InvalidMessage(reason)

private val INTEGER = Regex("-?(0|[1-9][0-9]*)")
private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

// The tree parser accepts raw controls inside quoted strings and arbitrary bare value tokens.
// Check both so ignoring unknown fields still requires a valid JSON dictionary.
private fun String.hasRawStringControl(): Boolean {
    var quoted = false
    var escaped = false
    for (char in this) {
        if (quoted && char < ' ') return true
        when {
            escaped -> escaped = false
            quoted && char == '\\' -> escaped = true
            char == '"' -> quoted = !quoted
        }
    }
    return false
}

private fun JsonElement.hasJsonLiterals(): Boolean {
    val pending = ArrayDeque<JsonElement>()
    pending.addLast(this)
    while (pending.isNotEmpty()) {
        when (val item = pending.removeLast()) {
            is JsonObject -> pending.addAll(item.values)
            is JsonArray -> pending.addAll(item)
            is JsonPrimitive -> {
                if (!item.isString && item !is JsonNull &&
                    item.content != "true" && item.content != "false" && !NUMBER.matches(item.content)
                ) return false
            }
        }
    }
    return true
}

private fun JsonObject.required(name: String): JsonElement = get(name) ?: invalid("Missing $name")

private fun JsonElement.asObject(name: String): JsonObject = this as? JsonObject ?: invalid("$name must be an object")

private fun JsonObject.obj(name: String) = required(name).asObject(name)

private fun JsonObject.optionalObj(name: String) = get(name)?.asObject(name)

private fun JsonElement.asArray(name: String, size: IntRange): JsonArray {
    val array = this as? JsonArray ?: invalid("$name must be an array")
    if (array.size !in size) invalid("$name must have from ${size.first} to ${size.last} entries")
    return array
}

private fun JsonObject.array(name: String, size: IntRange) = required(name).asArray(name, size)

private fun JsonElement.asString(name: String): String =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid("$name must be a string")

private fun JsonObject.string(name: String) = required(name).asString(name)

internal fun String.isWatchLinkText(max: Int): Boolean = length in 1..max && all { it in ' '..'~' }

private fun JsonElement.asText(name: String, max: Int): String =
    asString(name).takeIf { it.isWatchLinkText(max) } ?: invalid("$name must have 1 to $max printable ASCII characters")

private fun JsonObject.text(name: String, max: Int) = required(name).asText(name, max)

private fun JsonElement.numberToken(name: String, grammar: Regex, expected: String): String =
    (this as? JsonPrimitive)?.takeIf { !it.isString && grammar.matches(it.content) }?.content
        ?: invalid("$name must be $expected")

private fun JsonObject.whole(name: String, range: LongRange): Long {
    val number = required(name).numberToken(name, INTEGER, "an integer").toLongOrNull()
    if (number == null || number !in range) invalid("$name must be from ${range.first} to ${range.last}")
    return number
}

private fun JsonObject.integer(name: String, range: IntRange) =
    whole(name, range.first.toLong()..range.last.toLong()).toInt()

private fun JsonObject.time(name: String) = whole(name, 1..MAX_TIME_MS)

private fun JsonObject.real(name: String, range: ClosedFloatingPointRange<Double>): Double {
    val value = required(name).numberToken(name, NUMBER, "a number").toDoubleOrNull()
    if (value == null || !value.isFinite()) invalid("$name must be finite")
    if (value !in range) invalid("$name must be from ${range.start} to ${range.endInclusive}")
    return value
}

private fun JsonObject.boolean(name: String): Boolean {
    val value = required(name) as? JsonPrimitive
    return value?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()
        ?: invalid("$name must be true or false")
}

private inline fun <reified E : Enum<E>> JsonElement.asChoice(name: String): E {
    val value = asString(name)
    return enumValues<E>().firstOrNull { it.wireName == value } ?: invalid("$name has an unknown value")
}

private inline fun <reified E : Enum<E>> JsonObject.choice(name: String): E = required(name).asChoice<E>(name)

private inline fun <reified E : Enum<E>> JsonObject.choices(name: String): List<E> =
    distinct(name, array(name, 1..enumValues<E>().size).map { it.asChoice<E>("$name entry") })

private fun <T> distinct(name: String, values: List<T>): List<T> {
    if (values.toSet().size != values.size) invalid("$name must have distinct entries")
    return values
}

private fun requireAscending(name: String, times: List<Long>) {
    if (times.zipWithNext().any { (first, next) -> first >= next }) {
        invalid("$name must have strictly ascending times")
    }
}
