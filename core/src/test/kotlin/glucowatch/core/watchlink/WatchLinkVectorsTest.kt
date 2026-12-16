package glucowatch.core.watchlink

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull

class WatchLinkVectorsTest {
    private val vectors = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
        .map { it.resolve("docs/watch-link-vectors") }
        .first { it.isDirectory }

    @Test
    fun `W1 every valid vector and every spec example round trips`() {
        val valid = filesIn("valid").associate { it.nameWithoutExtension to it.readText().trim() }
        val spec = vectors.parentFile.resolve("watch-link.md").readText()
        val blocks = Regex("(?s)```json\\n(.*?)\\n```").findAll(spec).flatMap { it.groupValues[1].lineSequence() }.toList()
        val capability = Regex("""\{"v":1,"type":"capability_request"\}""").find(spec)?.value
            ?: error("Missing capability_request example")
        val examples = (blocks + capability).associateBy { Json.parseToJsonElement(it).jsonObject.getValue("type").jsonPrimitive.content }
        assertEquals(examples.keys, valid.keys)
        for ((type, example) in examples) {
            val vector = valid.getValue(type)
            assertEquals(Json.parseToJsonElement(example), Json.parseToJsonElement(vector), type)
            val message = assertIs<WatchLinkJson.Result.Decoded>(WatchLinkJson.decode(vector), type).message
            val encoded = WatchLinkJson.encode(message)
            assertEquals(WatchLinkJson.Result.Decoded(message), WatchLinkJson.decode(encoded), type)
            // Real fields can use either decimal or integer notation in the examples.
            assertEquals(vector, encoded.replace(Regex("""(?<=\d)\.0(?=[,}])"""), ""), type)
        }
    }

    @Test
    fun `W1 every invalid vector is refused for its stated rule`() {
        val reasons = mapOf(
            "version-is-a-string" to "v must be an integer",
            "type-is-a-number" to "type must be a string",
            "missing-sent-time" to "Missing sent_ms",
            "sent-time-too-large" to "sent_ms must be from 1 to 253402300799999",
            "reading-time-zero" to "t_ms must be from 1 to 253402300799999",
            "reading-is-null" to "reading must be an object",
            "missing-trend" to "Missing trend",
            "trend-out-of-range" to "trend must be from 0 to 9",
            "glucose-below-range" to "mgdl must be from 20 to 600",
            "glucose-is-a-decimal" to "mgdl must be an integer",
            "glucose-is-a-string" to "mgdl must be an integer",
            "empty-source" to "source must have 1 to 64 printable ASCII characters",
            "source-too-long" to "source must have 1 to 64 printable ASCII characters",
            "source-state-unknown" to "source_state has an unknown value",
            "settings-unit-unknown" to "unit must be mg/dL or mmol/L",
            "target-low-equals-high" to "low_mgdl must be below high_mgdl",
            "target-high-out-of-range" to "high_mgdl must be from 20 to 600",
            "forecast-base-mismatch" to "forecast base_ms must equal the included reading time",
            "forecast-without-reading" to "forecast base_ms must equal the included reading time",
            "forecast-horizon-too-large" to "horizon_min must be from 1 to 120",
            "forecast-model-too-long" to "model must have 1 to 32 printable ASCII characters",
            "forecast-empty" to "points must have from 1 to 24 entries",
            "forecast-too-many-points" to "points must have from 1 to 24 entries",
            "forecast-point-at-base" to "Forecast points must be after the base and within the horizon",
            "forecast-point-past-horizon" to "Forecast points must be after the base and within the horizon",
            "forecast-first-point-too-late" to "The first forecast point must be within 10 minutes of the base",
            "forecast-times-descend" to "Forecast points must have strictly ascending times",
            "forecast-glucose-above-range" to "mgdl must be from 20.0 to 600.0",
            "alarm-base-mismatch" to "alarm base_ms must equal the included reading time",
            "alarm-issued-before-base" to "Alarm base time must be at or before issue time",
            "alarm-kind-unknown" to "kind has an unknown value",
            "alarm-level-unknown" to "level has an unknown value",
            "alarm-acknowledged-is-a-string" to "acknowledged must be true or false",
            "alarm-id-has-control-character" to "id must have 1 to 32 printable ASCII characters",
            "model-result-name-non-ascii" to "name must have 1 to 32 printable ASCII characters",
            "model-result-value-out-of-range" to "value must be from -1.0E9 to 1.0E9",
            "model-result-unit-too-long" to "unit must have 1 to 16 printable ASCII characters",
            "ack-ids-repeated" to "ack_ids must have distinct entries",
            "ack-ids-too-many" to "ack_ids must have from 0 to 8 entries",
            "request-negative-horizon" to "horizon_min must be from 0 to 120",
            "capabilities-missing" to "Missing capabilities",
            "capabilities-heart-rate-unknown" to "heart_rate has an unknown value",
            "capabilities-motion-unknown" to "motion has an unknown value",
            "capabilities-budget-too-small" to "max_message_bytes must be from 256 to 1048576",
            "capabilities-screens-repeated" to "screens must have distinct entries",
            "capabilities-delivery-empty" to "delivery must have from 1 to 2 entries",
            "ack-id-empty" to "alarm_id must have 1 to 32 printable ASCII characters",
            "heart-rate-bpm-too-large" to "bpm must be from 1 to 300",
            "heart-rate-empty" to "samples must have from 1 to 60 entries",
            "heart-rate-times-repeat" to "Heart rate samples must have strictly ascending times",
            "beat-intervals-too-many" to "beats must have from 1 to 60 entries",
            "beat-time-quality-unknown" to "time_quality has an unknown value",
            "beat-interval-zero" to "ibi_ms must be from 1 to 10000",
            "beat-times-descend" to "Beat intervals must have strictly ascending times",
            "motion-start-off-minute" to "start_ms must be on a UTC minute boundary",
            "motion-sample-count-zero" to "sample_count must be from 1 to 100000",
            "motion-rms-negative" to "rms_mg must be from 0.0 to 100000.0",
            "motion-rms-not-finite" to "rms_mg must be finite",
            "button-unknown" to "button has an unknown value",
            "ppg-values-empty" to "values must have from 1 to 1500 entries",
            "ppg-rate-zero" to "rate_hz must be from 1 to 1000",
            "ppg-sensor-unknown" to "sensor has an unknown value",
            "ppg-value-is-a-string" to "values[1] must be a number",
        )
        val files = filesIn("invalid")
        assertEquals(reasons.keys, files.map { it.nameWithoutExtension }.toSet())
        for (file in files) {
            val result = assertIs<WatchLinkJson.Result.Invalid>(WatchLinkJson.decode(file.readText()), file.name)
            assertEquals(reasons.getValue(file.nameWithoutExtension), result.reason, file.name)
        }
    }

    @Test
    fun `W2 W3 W4 W8 W9 W10 shared receiver steps match the display and acknowledgement queue`() {
        var state = WatchState()
        val steps = Json.parseToJsonElement(vectors.resolve("state.json").readText()).jsonArray
        assertTrue(steps.isNotEmpty())
        for ((index, item) in steps.withIndex()) {
            val step = item.jsonObject
            val nowMs = step.getValue("now_ms").jsonPrimitive.long
            val message = step.getValue("message")
            if (message != JsonNull) {
                val decoded = assertIs<WatchLinkJson.Result.Decoded>(WatchLinkJson.decode(message.toString())).message
                state = when (decoded) {
                    is Snapshot -> WatchState.apply(state, decoded, nowMs)
                    is AlarmAck -> {
                        assertEquals(state.snapshot?.source, decoded.source)
                        assertEquals(nowMs, decoded.tMs)
                        state.acknowledgeAlarm(decoded.alarmId, nowMs, alarmAckSupported = true)
                    }
                    else -> error("Unexpected state vector message")
                }
                if (decoded is AlarmAck) assertTrue(decoded in state.pendingAcks)
            }
            val expect = step.getValue("expect").jsonObject
            assertEquals(expect.getValue("age_min").jsonPrimitive.longOrNull, state.ageMinutes(nowMs), "step ${index + 1} age")
            assertEquals(expect.getValue("stale").jsonPrimitive.boolean, state.isStale(nowMs), "step ${index + 1} stale")
            assertEquals(expect.getValue("shown_mgdl").jsonPrimitive.intOrNull, state.shownReading(nowMs)?.mgdl, "step ${index + 1} reading")
            assertEquals(expect.getValue("forecast_points").jsonPrimitive.intOrNull, state.visibleForecast(nowMs)?.points.orEmpty().size, "step ${index + 1} forecast")
            assertEquals(expect.getValue("alarm_id").jsonPrimitive.contentOrNull, state.currentAlarm(nowMs)?.id, "step ${index + 1} alarm")
            assertEquals(expect.getValue("pending_acks").jsonArray.map { (it as JsonPrimitive).content },
                state.pendingAcks.map { it.alarmId }, "step ${index + 1} acknowledgement queue")
        }
    }

    private fun filesIn(directory: String): List<File> =
        vectors.resolve(directory).listFiles().orEmpty().filter { it.extension == "json" }.sortedBy { it.name }
}
