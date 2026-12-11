package glucowatch.core.trial

import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A trial file the rules do not accept; the text says which field. */
class BadTrial(message: String) : IllegalArgumentException(message)

/**
 * One track a trial asks people for, and how a guess on it is judged (docs/citizen-trials.md). Every track
 * of a trial is shared while a person's session runs. One marked [predict] is also guessed: the person sees
 * their own line up to now and draws how it will go on; the drawing snaps to a grid.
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
    val predict: Boolean = true,
) {
    /** How many points a curve has: both ends of the horizon count. */
    val points: Int get() = horizonS / stepS + 1

    /** The moments, in epoch milliseconds, that a curve locked at [lockedMs] has a point for. */
    fun grid(lockedMs: Long): LongArray = LongArray(points) { lockedMs + (startInS + it.toLong() * stepS) * 1000 }

    /**
     * Half the window, in milliseconds, that a point's truth is read from: half the smoothing window when the
     * track is smoothed, else half a step, which is how far the nearest reading may be.
     */
    val halfWindowMs: Long get() = (if (smoothS > 0) smoothS else stepS) * 500L

    /** When the last point's truth can be known: its moment plus half the window its truth is read from. */
    fun ends(lockedMs: Long): Long = lockedMs + (startInS + horizonS) * 1000L + halfWindowMs
}

/**
 * What a host whose institution asks for it states before anyone joins (docs/citizen-trials.md, "Trial designs"):
 * who is responsible for the data ([controller]), where to ask, withdraw or ask for deletion ([contact]), what the
 * data is for ([purpose]) and how long it is kept ([retentionDays]), with the legal basis and a link to the full
 * information sheet when the host has them. Part of the trial file, so the trial's id says which text was agreed to.
 */
data class TrialConsent(
    val controller: String,
    val contact: String,
    val purpose: String,
    val retentionDays: Int,
    val legalBasis: String = "",
    val link: String = "",
) {
    init {
        if (controller.isBlank() || contact.isBlank() || purpose.isBlank()) throw BadTrial("Consent needs who is responsible, a contact and the purpose")
        if (retentionDays !in 1..3650) throw BadTrial("Consent keeps data for 1 to 3650 days")
        if (link.isNotEmpty() && !link.startsWith("https://") && !link.startsWith("http://")) throw BadTrial("The information link is a web address")
    }
}

/**
 * A trial file: the tracks it asks people for, sorted by name. Its [id] is the SHA-256 of its canonical JSON, so everyone who runs a trial runs the same
 * rules, and a changed rule is another trial. `scripts/trial_rules.py` is the same thing in Python; both are
 * tested on the same files and must give the same canonical text and id.
 */
data class TrialProtocol(
    val title: String,
    val summary: String,
    val organizer: String,
    val tracks: List<TrialRules>,
    val nonce: String = "",
    /**
     * Whose readings everyone guesses: empty for a trial where each person guesses their own, or [HOST] for one
     * where the host streams a track from their phone and every participant guesses that stream (for people
     * without a sensor). Written into the file only when set, so trials made before it keep their ids.
     */
    val subject: String = "",
    /** The host's consent form, or null for a trial that asks for none. */
    val consent: TrialConsent? = null,
) {

    /** True when every participant guesses the [subject]'s readings rather than their own. */
    val streamed: Boolean get() = subject.isNotEmpty()

    /** The tracks people draw guesses for; the others are only shared. */
    val predicted: List<TrialRules> get() = tracks.filter { it.predict }

    /** The rules of one track, or null when this trial does not name it. */
    fun track(name: String): TrialRules? = tracks.firstOrNull { it.track == name }

    /** Canonical JSON (RFC 8785 for this file's shapes): keys sorted, no spaces, strings escaped minimally. */
    fun canonical(): String = buildString {
        append("{\"dot\":\"0.1\",\"organizer\":").append(quote(organizer))
        append(",\"summary\":").append(quote(summary))
        append(",\"title\":").append(quote(title))
        append(",\"type\":\"Protocol\"")
        consent?.let {
            append(",\"x-consent\":{\"contact\":").append(quote(it.contact))
            append(",\"controller\":").append(quote(it.controller))
            append(",\"legal_basis\":").append(quote(it.legalBasis))
            append(",\"link\":").append(quote(it.link))
            append(",\"purpose\":").append(quote(it.purpose))
            append(",\"retention_days\":").append(it.retentionDays).append('}')
        }
        append(",\"x-nonce\":").append(quote(nonce))
        if (subject.isNotEmpty()) append(",\"x-subject\":").append(quote(subject))
        append(",\"x-tracks\":[")
        tracks.forEachIndexed { index, rules ->
            if (index > 0) append(',')
            append("{\"high\":").append(rules.high)
            append(",\"horizon_s\":").append(rules.horizonS)
            append(",\"low\":").append(rules.low)
            append(",\"predict\":").append(rules.predict)
            append(",\"smooth_s\":").append(rules.smoothS)
            append(",\"start_in_s\":").append(rules.startInS)
            append(",\"step_s\":").append(rules.stepS)
            append(",\"track\":").append(quote(rules.track))
            append(",\"unit\":").append(quote(rules.unit))
            append('}')
        }
        append("]}")
    }

    val id: String by lazy {
        MessageDigest.getInstance("SHA-256").digest(canonical().toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** The [subject] of a trial whose host streams the readings everyone guesses; also the host's branch on the server. */
        const val HOST = "host"
        private val TRACK = Regex("^[A-Za-z0-9_]{1,32}$")
        private val BLANKS = Regex("[ \t\n\r]+")
        private val WHOLE = Regex("^-?[0-9]{1,9}$")
        private val NONCE = Regex("^[A-Za-z0-9]{0,32}$")
        /** The extension fields this app reads. A trial with another one is refused: its rules would be ignored. */
        val KNOWN_EXTENSIONS = setOf("x-consent", "x-nonce", "x-prediction", "x-subject", "x-tracks")

        private class Defaults(val unit: String, val startInS: Int, val horizonS: Int, val stepS: Int, val smoothS: Int, val low: Int, val high: Int)

        private val defaults = mapOf(
            // An hour ahead in five-minute steps for both (the owner, 2026-12-10: sugar-sugar guessed an hour);
            // heart rate is judged against a five-minute average.
            "heart_rate" to Defaults("beats/min", 0, 3600, 300, 300, 30, 230),
            "glucose" to Defaults("mg/dL", 0, 3600, 300, 0, 30, 450),
        )

        /** Reads a trial file, checks it and fills its defaults, so the same choices always give the same id. */
        fun parse(json: String): TrialProtocol {
            val body = runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonObject
                ?: throw BadTrial("A trial is a JSON object")
            body.keys.filter { it.startsWith("x-") && it !in KNOWN_EXTENSIONS }.sorted().firstOrNull()?.let {
                throw BadTrial("This trial uses \"$it\", which this version of the app does not know. Update the app.")
            }
            val title = text(body["title"], 80)
            if (title.isEmpty()) throw BadTrial("A trial needs a title")
            // One "x-prediction" object in place of the list is a trial of that one predicted track.
            val named = body["x-tracks"]?.takeIf { it !is JsonNull }
            val listed = if (named != null) (named as? JsonArray)?.toList() else (body["x-prediction"] as? JsonObject)?.let { listOf(it) }
            if (listed.isNullOrEmpty()) throw BadTrial("A trial needs \"x-tracks\", a list of at least one track")
            if (listed.size > 16) throw BadTrial("A trial has at most 16 tracks")
            val nonce = when (val raw = body["x-nonce"]) {
                null -> ""
                else -> (raw as? JsonPrimitive)?.takeIf { it.isString && NONCE.matches(it.content) }?.content ?: throw BadTrial("x-nonce is at most 32 letters and digits")
            }
            val subject = when (val raw = body["x-subject"]) {
                null -> ""
                else -> (raw as? JsonPrimitive)?.takeIf { it.isString && it.content in setOf("", HOST) }?.content ?: throw BadTrial("x-subject is \"$HOST\" or left out")
            }
            val consent = when (val raw = body["x-consent"]) {
                null, is JsonNull -> null
                is JsonObject -> {
                    val days = (raw["retention_days"] as? JsonPrimitive)?.takeIf { !it.isString && WHOLE.matches(it.content) }?.content?.toInt()
                        ?: throw BadTrial("x-consent.retention_days is a whole number of days")
                    TrialConsent(text(raw["controller"], 200), text(raw["contact"], 200), text(raw["purpose"], 1000), days,
                        text(raw["legal_basis"], 200), text(raw["link"], 400))
                }
                else -> throw BadTrial("x-consent is an object")
            }
            return of(title, text(body["summary"], 400), text(body["organizer"], 80), listed.map(::track), nonce, subject, consent)
        }

        /** A trial from its parts, as the app's own screens make one: the tracks sorted by name, each named once. */
        fun of(title: String, summary: String, organizer: String, tracks: List<TrialRules>, nonce: String = "", subject: String = "", consent: TrialConsent? = null): TrialProtocol {
            val sorted = tracks.sortedBy { it.track }
            if (sorted.map { it.track }.toSet().size != sorted.size) throw BadTrial("A track is named once in a trial")
            if (!NONCE.matches(nonce)) throw BadTrial("x-nonce is at most 32 letters and digits")
            if (subject !in setOf("", HOST)) throw BadTrial("x-subject is \"$HOST\" or left out")
            return TrialProtocol(title, summary, organizer, sorted, nonce, subject, consent)
        }

        /**
         * The random part a host's app gives a new trial, so that two trials with the same title and rules,
         * on one server, are still two trials: ten letters and digits.
         */
        fun newNonce(random: java.util.Random = java.security.SecureRandom()): String =
            (1..10).map { "abcdefghijklmnopqrstuvwxyz0123456789"[random.nextInt(36)] }.joinToString("")

        /** The rules a known track gets when a trial says nothing else; null for a track the rules do not know. */
        fun defaultsFor(track: String, predict: Boolean = true): TrialRules? = defaults[track]?.let {
            TrialRules(track, it.unit, it.startInS, it.horizonS, it.stepS, it.smoothS, it.low, it.high, predict)
        }

        private fun track(item: JsonElement): TrialRules {
            val rules = item as? JsonObject ?: throw BadTrial("A track is a JSON object")
            val track = (rules["track"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (track == null || !TRACK.matches(track)) throw BadTrial("track is a short name such as heart_rate or glucose")
            val base = defaults[track]

            fun whole(key: String, fallback: Int, least: Int, most: Int): Int {
                val raw = rules[key] ?: return fallback
                val value = (raw as? JsonPrimitive)?.takeIf { !it.isString && WHOLE.matches(it.content) }?.content?.toInt()
                if (value == null || value !in least..most) throw BadTrial("$track.$key is a whole number from $least to $most")
                return value
            }

            val predict = when (val raw = rules["predict"]) {
                null -> true
                else -> (raw as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull() ?: throw BadTrial("$track.predict is true or false")
            }
            val horizon = whole("horizon_s", base?.horizonS ?: 1800, 30, 24 * 3600)
            val step = whole("step_s", base?.stepS ?: 300, 5, 3600)
            if (horizon % step != 0 || horizon / step > 240) throw BadTrial("$track.horizon_s is a whole number of steps, at most 240 of them")
            val low = whole("low", base?.low ?: 0, -100000, 100000)
            val high = whole("high", base?.high ?: 1000, -100000, 100000)
            if (high <= low) throw BadTrial("$track.high must be above $track.low")
            val unit = if ("unit" in rules) text(rules["unit"], 24) else base?.unit.orEmpty()
            if (unit.isEmpty()) throw BadTrial("$track.unit is needed for a track the rules do not know")
            return TrialRules(track, unit, whole("start_in_s", base?.startInS ?: 0, 0, 3600), horizon, step,
                whole("smooth_s", base?.smoothS ?: 0, 0, 3600), low, high, predict)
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
