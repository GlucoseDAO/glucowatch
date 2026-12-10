package glucowatch.core.trial

import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A trial file the rules do not accept; the text says which field. */
class BadTrial(message: String) : IllegalArgumentException(message)

/**
 * What a prediction trial asks of a person and how a guess is judged (docs/citizen-trials.md). The person
 * sees one of their own tracks up to now and draws how it will go on; the drawing snaps to a grid.
 *
 * A curve starts [startInS] seconds after it is locked, covers [horizonS] seconds and has a point every
 * [stepS]. The truth at a point is the nearest reading within half a step, or, when [smoothS] is above
 * zero, the mean of the readings in a window that wide around it: heart rate is noisy and is judged
 * smoothed. A value outside [low]..[high] is not a value of this track.
 */
data class TrialRules(
    val track: String,
    val unit: String,
    val startInS: Int,
    val horizonS: Int,
    val stepS: Int,
    val smoothS: Int,
    val low: Int,
    val high: Int,
) {
    /** How many points a curve has: both ends of the horizon count. */
    val points: Int get() = horizonS / stepS + 1

    /** The moments, in epoch milliseconds, that a curve locked at [lockedMs] has a point for. */
    fun grid(lockedMs: Long): LongArray = LongArray(points) { lockedMs + (startInS + it.toLong() * stepS) * 1000 }

    /** Half the window, in milliseconds, that a point's truth is read from. */
    val halfWindowMs: Long get() = maxOf(smoothS, stepS) * 500L

    /** When the last point's truth can be known: its moment plus half the window its truth is read from. */
    fun ends(lockedMs: Long): Long = lockedMs + (startInS + horizonS) * 1000L + halfWindowMs
}

/**
 * A trial file. Its [id] is the SHA-256 of its canonical JSON, so everyone who runs a trial runs the same
 * rules, and a changed rule is another trial. `scripts/trial_rules.py` is the same thing in Python; both are
 * tested on the same files and must give the same canonical text and id.
 */
data class TrialProtocol(val title: String, val summary: String, val organizer: String, val rules: TrialRules) {

    /** Canonical JSON (RFC 8785 for this file's shapes): keys sorted, no spaces, strings escaped minimally. */
    fun canonical(): String = buildString {
        append("{\"dot\":\"0.1\",\"organizer\":").append(quote(organizer))
        append(",\"summary\":").append(quote(summary))
        append(",\"title\":").append(quote(title))
        append(",\"type\":\"Protocol\",\"x-prediction\":{\"baseline\":\"last_value\"")
        append(",\"high\":").append(rules.high)
        append(",\"horizon_s\":").append(rules.horizonS)
        append(",\"low\":").append(rules.low)
        append(",\"metric\":\"mean_absolute_error\"")
        append(",\"smooth_s\":").append(rules.smoothS)
        append(",\"start_in_s\":").append(rules.startInS)
        append(",\"step_s\":").append(rules.stepS)
        append(",\"track\":").append(quote(rules.track))
        append(",\"unit\":").append(quote(rules.unit))
        append("}}")
    }

    val id: String by lazy {
        MessageDigest.getInstance("SHA-256").digest(canonical().toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private val TRACK = Regex("^[A-Za-z0-9_]{1,32}$")
        private val BLANKS = Regex("[ \t\n\r]+")
        private val WHOLE = Regex("^-?[0-9]{1,9}$")

        private class Defaults(val unit: String, val startInS: Int, val horizonS: Int, val stepS: Int, val smoothS: Int, val low: Int, val high: Int)

        private val defaults = mapOf(
            "heart_rate" to Defaults("beats/min", 60, 180, 15, 30, 30, 230),
            "glucose" to Defaults("mg/dL", 0, 1800, 300, 0, 30, 450),
        )

        /** Reads a trial file, checks it and fills its defaults, so the same choices always give the same id. */
        fun parse(json: String): TrialProtocol {
            val body = runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonObject
                ?: throw BadTrial("A trial is a JSON object")
            val title = text(body["title"], 80)
            if (title.isEmpty()) throw BadTrial("A trial needs a title")
            val rules = body["x-prediction"] as? JsonObject ?: throw BadTrial("A trial needs an \"x-prediction\" object")
            val track = (rules["track"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (track == null || !TRACK.matches(track)) throw BadTrial("x-prediction.track is a short name such as heart_rate or glucose")
            val base = defaults[track]

            fun whole(key: String, fallback: Int, least: Int, most: Int): Int {
                val raw = rules[key] ?: return fallback.also { if (it !in least..most) throw BadTrial("x-prediction.$key is a whole number from $least to $most") }
                val value = (raw as? JsonPrimitive)?.takeIf { !it.isString && WHOLE.matches(it.content) }?.content?.toInt()
                if (value == null || value !in least..most) throw BadTrial("x-prediction.$key is a whole number from $least to $most")
                return value
            }

            val horizon = whole("horizon_s", base?.horizonS ?: 1800, 30, 24 * 3600)
            val step = whole("step_s", base?.stepS ?: 300, 5, 3600)
            if (horizon % step != 0 || horizon / step > 240) throw BadTrial("x-prediction.horizon_s is a whole number of steps, at most 240 of them")
            val low = whole("low", base?.low ?: 0, -100000, 100000)
            val high = whole("high", base?.high ?: 1000, -100000, 100000)
            if (high <= low) throw BadTrial("x-prediction.high must be above x-prediction.low")
            val unit = if ("unit" in rules) text(rules["unit"], 24) else base?.unit.orEmpty()
            if (unit.isEmpty()) throw BadTrial("x-prediction.unit is needed for a track the rules do not know")
            return TrialProtocol(title, text(body["summary"], 400), text(body["organizer"], 80), TrialRules(
                track, unit, whole("start_in_s", base?.startInS ?: 0, 0, 3600), horizon, step,
                whole("smooth_s", base?.smoothS ?: 0, 0, 3600), low, high))
        }

        /**
         * A text field as the file keeps it: runs of spaces, tabs and line ends become one space, the ends
         * are trimmed, and it is cut to [most] characters (code points). Anything that is not a string counts
         * as empty. Spelled out so that every language normalises the same way.
         */
        private fun text(value: JsonElement?, most: Int): String {
            val raw = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return ""
            val clean = BLANKS.replace(raw, " ").trim(' ')
            return if (clean.codePointCount(0, clean.length) <= most) clean else clean.substring(0, clean.offsetByCodePoints(0, most))
        }

        /** A JSON string as RFC 8785 writes it: only the quote, the backslash and control characters are escaped. */
        private fun quote(text: String): String = buildString(text.length + 2) {
            append('"')
            for (c in text) when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\b' -> append("\\b")
                c == '\u000C' -> append("\\f")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c < ' ' -> append("\\u%04x".format(c.code))
                else -> append(c)
            }
            append('"')
        }
    }
}
