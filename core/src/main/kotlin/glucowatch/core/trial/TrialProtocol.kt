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
 * A model a trial compares every guess on [track] against (docs/trial-protocol.md, `x-models`): its forecast for the
 * same moment is scored beside the person's. [sha256] is the hash of the model's file (an ONNX model the participant
 * imports), so everyone compares against the same weights; empty names one of the app's own predictors by [name].
 */
data class TrialModel(val track: String, val name: String, val sha256: String = "") {
    init {
        if (name.isBlank()) throw BadTrial("A model in x-models needs a name")
        if (sha256.isNotEmpty() && !SHA256.matches(sha256)) throw BadTrial("x-models.sha256 is 64 lowercase hex digits or left out")
    }
    /** True for one of the app's own predictors, false for a model file the participant brings. */
    val builtIn: Boolean get() = sha256.isEmpty()

    private companion object { val SHA256 = Regex("^[0-9a-f]{64}$") }
}

/**
 * Something a trial asks a person besides their readings (docs/trial-protocol.md, `x-tasks`). A [QUESTION] is
 * answered on a [SCALE] from [min] to [max], as a [NUMBER], one of [choices], or as a short [TEXT]. A [MEASURE] asks
 * for a value the person takes themselves ("type your fingerstick glucose") in [unit]; it is always a [NUMBER] and
 * is kept as a track of its own. Asked [JOIN] once, with each [GUESS], [EVERY] [everyS] seconds while the
 * session runs, [AT] each local time of day in [at] ("08:00"), or [AFTER] each event of kind [after] (a meal, an
 * insulin dose, a workout or a locked guess) once [delayS] seconds have passed. Each answer is stored in the
 * person's branch as series [id].
 */
data class TrialTask(
    val id: String,
    val kind: String,
    val prompt: String,
    val answer: String,
    val `when`: String,
    val min: Int = 0,
    val max: Int = 0,
    val choices: List<String> = emptyList(),
    val unit: String = "",
    val everyS: Int = 0,
    /** For an [AT] task, the local times of day it is asked at, "HH:MM", sorted. */
    val at: List<String> = emptyList(),
    /** For an [AFTER] task, the event that starts it: [MEAL], [BOLUS], [WORKOUT] or [GUESS]. */
    val after: String = "",
    /** For an [AFTER] task, how long after the event it is asked, 0 to a day. */
    val delayS: Int = 0,
) {
    init {
        if (!ID.matches(id)) throw BadTrial("A task's id is a short name of letters, digits and _")
        if (kind !in setOf(QUESTION, MEASURE)) throw BadTrial("$id.kind is \"$QUESTION\" or \"$MEASURE\"")
        if (prompt.isBlank()) throw BadTrial("$id.prompt is the text a person answers")
        if (answer !in setOf(SCALE, NUMBER, CHOICE, TEXT)) throw BadTrial("$id.answer is scale, number, choice or text")
        if (`when` !in setOf(JOIN, GUESS, EVERY, AT, AFTER)) throw BadTrial("$id.when is join, guess, every, at or after")
        if (kind == MEASURE && (answer != NUMBER || unit.isBlank())) throw BadTrial("$id: a measurement is a number with a unit")
        if (answer == SCALE && (min >= max || max - min > 100)) throw BadTrial("$id: a scale runs from min to a higher max, at most 100 apart")
        if (answer == NUMBER && min >= max) throw BadTrial("$id: a number has a min below its max")
        if (answer in setOf(TEXT, CHOICE) && (min != 0 || max != 0)) throw BadTrial("$id: min and max belong to a scale or a number")
        if (answer == CHOICE && (choices.size !in 2..8 || choices.any { it.isBlank() } || choices.toSet().size != choices.size)) throw BadTrial("$id: a choice has 2 to 8 different options")
        if (answer != CHOICE && choices.isNotEmpty()) throw BadTrial("$id: choices belong to a choice")
        if (`when` == EVERY && everyS !in 900..604800) throw BadTrial("$id.every_s is 900 to 604800 seconds (a week)")
        if (`when` != EVERY && everyS != 0) throw BadTrial("$id.every_s belongs to a task asked every so often")
        if (`when` == AT && (at.size !in 1..8 || at.any { !TIME.matches(it) } || at.toSet().size != at.size || at != at.sorted()))
            throw BadTrial("$id.at is 1 to 8 different times of day, each HH:MM from 00:00 to 23:59")
        if (`when` != AT && at.isNotEmpty()) throw BadTrial("$id.at belongs to a task asked at times of day")
        if (`when` == AFTER && after !in EVENTS) throw BadTrial("$id.after is meal, bolus, workout or guess")
        if (`when` == AFTER && delayS !in 0..86400) throw BadTrial("$id.delay_s is 0 to 86400 seconds (a day)")
        if (`when` != AFTER && (after.isNotEmpty() || delayS != 0)) throw BadTrial("$id.after and delay_s belong to a task asked after an event")
    }

    /** The local times of [at] as hours and minutes. */
    val times: List<java.time.LocalTime> get() = at.map { java.time.LocalTime.parse(it) }

    companion object {
        const val QUESTION = "question"
        const val MEASURE = "measure"
        const val SCALE = "scale"
        const val NUMBER = "number"
        const val CHOICE = "choice"
        const val TEXT = "text"
        const val JOIN = "join"
        const val GUESS = "guess"
        const val EVERY = "every"
        const val AT = "at"
        const val AFTER = "after"
        /** Events an [AFTER] task follows: carbs logged, an insulin dose the person gave, the end of a workout, a locked guess. */
        const val MEAL = "meal"
        const val BOLUS = "bolus"
        const val WORKOUT = "workout"
        val EVENTS = setOf(MEAL, BOLUS, WORKOUT, GUESS)
        /** "08:00", "08:00 and 20:00", "08:00, 12:00 and 20:00". */
        fun spoken(items: List<String>): String = if (items.size <= 1) items.joinToString("") else items.dropLast(1).joinToString(", ") + " and " + items.last()

        /** "2 h after each meal", "right after each insulin dose", "90 min after each workout". */
        fun afterWords(task: TrialTask): String {
            val event = when (task.after) { MEAL -> "meal"; BOLUS -> "insulin dose"; WORKOUT -> "workout"; else -> "locked guess" }
            val d = task.delayS
            val delay = when {
                d == 0 -> "right"
                d % 3600 == 0 -> "${d / 3600} h"
                d % 60 == 0 -> "${d / 60} min"
                else -> "$d s"
            }
            return "$delay after each $event"
        }

        private val TIME = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$")
        private val ID = Regex("^[A-Za-z0-9_]{1,32}$")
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
    /**
     * The id of the trial this one is an edited version of, or empty for a first version. Part of the file, so a
     * version's id fixes its whole line of descent, and a group can see which trial it replaced and what changed
     * ([changesFrom]).
     */
    val previous: String = "",
    /** The models every guess is compared against, sorted by track, name and hash; written only when there are some. */
    val models: List<TrialModel> = emptyList(),
    /** The questions and measurement requests, sorted by id; written only when there are some. */
    val tasks: List<TrialTask> = emptyList(),
    /**
     * False when the host turned the leaderboard off: the app then shows a participant only their own results, and the
     * host everyone's. Written only when off, so trials made before it keep their ids. It hides the ranking in the
     * app and nothing more: what an invitation may read on the server is not changed by it.
     */
    val leaderboard: Boolean = true,
) {

    /** True when every participant guesses the [subject]'s readings rather than their own. */
    val streamed: Boolean get() = subject.isNotEmpty()

    /** A questionnaire: questions and measurements only, no readings, no guesses and no scores. */
    val questionsOnly: Boolean get() = tracks.isEmpty()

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
        if (!leaderboard) append(",\"x-leaderboard\":").append(quote(OFF))
        if (models.isNotEmpty()) {
            append(",\"x-models\":[")
            models.forEachIndexed { index, model ->
                if (index > 0) append(',')
                append("{\"name\":").append(quote(model.name))
                append(",\"sha256\":").append(quote(model.sha256))
                append(",\"track\":").append(quote(model.track)).append('}')
            }
            append(']')
        }
        append(",\"x-nonce\":").append(quote(nonce))
        if (previous.isNotEmpty()) append(",\"x-previous\":").append(quote(previous))
        if (subject.isNotEmpty()) append(",\"x-subject\":").append(quote(subject))
        if (tasks.isNotEmpty()) {
            append(",\"x-tasks\":[")
            tasks.forEachIndexed { index, task ->
                if (index > 0) append(',')
                // "after", "at" and "delay_s" are written only for the tasks that use them, so files made before them keep their ids.
                append('{')
                if (task.`when` == TrialTask.AFTER) append("\"after\":").append(quote(task.after)).append(',')
                append("\"answer\":").append(quote(task.answer))
                if (task.`when` == TrialTask.AT) append(",\"at\":[").append(task.at.joinToString(",") { quote(it) }).append(']')
                append(",\"choices\":[").append(task.choices.joinToString(",") { quote(it) }).append(']')
                if (task.`when` == TrialTask.AFTER) append(",\"delay_s\":").append(task.delayS)
                append(",\"every_s\":").append(task.everyS)
                append(",\"id\":").append(quote(task.id))
                append(",\"kind\":").append(quote(task.kind))
                append(",\"max\":").append(task.max)
                append(",\"min\":").append(task.min)
                append(",\"prompt\":").append(quote(task.prompt))
                append(",\"unit\":").append(quote(task.unit))
                append(",\"when\":").append(quote(task.`when`)).append('}')
            }
            append(']')
        }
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

    /** This trial as an edit of [earlier]: the same rules until changed, and [previous] set to [earlier]'s id. */
    fun editOf(earlier: TrialProtocol): TrialProtocol = copy(previous = earlier.id)

    /**
     * Where this version stands among the trials a phone already holds ([known]): the same trial, the version it
     * replaces, or a version that replaces it. Only direct links are seen: a phone that skipped a version in
     * between holds neither end of that link.
     */
    fun lineage(known: Collection<TrialProtocol>): Lineage = Lineage(
        same = known.any { it.id == id },
        replaces = previous.takeIf { it.isNotEmpty() }?.let { p -> known.firstOrNull { it.id == p } },
        replacedBy = known.firstOrNull { it.previous == id },
    )

    /** How a trial file relates to the versions a phone holds; see [lineage]. */
    data class Lineage(val same: Boolean, val replaces: TrialProtocol?, val replacedBy: TrialProtocol?)

    /**
     * This trial's rules for a person to play on their own: the same tracks, models and questions, under a new
     * [nonce] so it is a trial of its own, never the shared one. No consent form and no subject, since nothing leaves
     * the phone and there is no host's stream; not an edit of anything, and no leaderboard to turn off.
     */
    fun soloCopy(nonce: String = newNonce()): TrialProtocol =
        parse(copy(nonce = nonce, previous = "", consent = null, subject = "", leaderboard = true).canonical())

    /**
     * What changed from [earlier] to this version, one plain line each, in a fixed order, for a join page or a
     * group's chat: empty when the two are the same trial. Says nothing of [nonce] and [previous], which are not rules.
     */
    fun changesFrom(earlier: TrialProtocol, label: (String) -> String = { it }): List<String> = buildList {
        if (title != earlier.title) add("Title: \"${earlier.title}\" is now \"$title\"")
        if (summary != earlier.summary) add("The description changed")
        if (organizer != earlier.organizer) add("Organiser: \"${earlier.organizer}\" is now \"$organizer\"")
        if (subject != earlier.subject) add(if (streamed) "Everyone now guesses the host's readings" else "Everyone now guesses their own readings")
        if (consent != earlier.consent) add(when {
            earlier.consent == null -> "A consent form was added"
            consent == null -> "The consent form was removed"
            else -> "The consent form changed: read it again before you join"
        })
        if (leaderboard != earlier.leaderboard) add(if (leaderboard) "The leaderboard is now on: everyone sees how everyone did, by number" else "The leaderboard is now off: you see only your own results")
        val before = earlier.tracks.associateBy { it.track }
        val after = tracks.associateBy { it.track }
        for (name in (before.keys + after.keys).sorted()) {
            val old = before[name]
            val new = after[name]
            when {
                old == null -> add("Track added: ${label(name)}${if (new!!.predict) ", guessed" else ", shared only"}")
                new == null -> add("Track removed: ${label(name)}")
                old != new -> add("Track ${label(name)}: " + trackChanges(old, new).joinToString(", "))
            }
        }
        val oldModels = earlier.models.associateBy { it.track to it.name }
        val newModels = models.associateBy { it.track to it.name }
        for (key in (oldModels.keys + newModels.keys).sortedWith(compareBy({ it.first }, { it.second }))) {
            val old = oldModels[key]
            val new = newModels[key]
            when {
                old == null -> add("Model added: ${new!!.name} on ${label(new.track)}")
                new == null -> add("Model removed: ${old.name} on ${label(old.track)}")
                old != new -> add("Model ${new.name} on ${label(new.track)}: " + when {
                    new.builtIn -> "now the app's own"
                    old.builtIn -> "now a model file you import"
                    else -> "a different model file"
                })
            }
        }
        val oldTasks = earlier.tasks.associateBy { it.id }
        val newTasks = tasks.associateBy { it.id }
        for (taskId in (oldTasks.keys + newTasks.keys).sorted()) {
            val old = oldTasks[taskId]
            val new = newTasks[taskId]
            when {
                old == null -> add("${if (new!!.kind == TrialTask.MEASURE) "Measurement" else "Question"} added: ${new.prompt}")
                new == null -> add("${if (old.kind == TrialTask.MEASURE) "Measurement" else "Question"} removed: ${old.prompt}")
                old != new -> add("${if (new.kind == TrialTask.MEASURE) "Measurement" else "Question"} \"${new.prompt}\": " + taskChanges(old, new).joinToString(", "))
            }
        }
    }

    private fun trackChanges(old: TrialRules, new: TrialRules): List<String> = buildList {
        if (old.predict != new.predict) add(if (new.predict) "now guessed" else "now shared only")
        if (old.horizonS != new.horizonS) add("guesses cover ${minutes(new.horizonS)} (was ${minutes(old.horizonS)})")
        if (old.stepS != new.stepS) add("a point every ${minutes(new.stepS)} (was ${minutes(old.stepS)})")
        if (old.startInS != new.startInS) add("a guess starts ${minutes(new.startInS)} ahead (was ${minutes(old.startInS)})")
        if (old.smoothS != new.smoothS) add("judged on ${if (new.smoothS > 0) "a ${minutes(new.smoothS)} average" else "the nearest reading"}")
        if (old.low != new.low || old.high != new.high) add("values ${new.low} to ${new.high} ${new.unit}")
        if (old.unit != new.unit) add("unit ${new.unit} (was ${old.unit})")
    }

    private fun taskChanges(old: TrialTask, new: TrialTask): List<String> = buildList {
        if (old.prompt != new.prompt) add("was \"${old.prompt}\"")
        if (old.kind != new.kind) add(if (new.kind == TrialTask.MEASURE) "now a measurement" else "now a question")
        if (old.`when` != new.`when` || old.everyS != new.everyS || old.at != new.at || old.after != new.after || old.delayS != new.delayS) add("asked ${asked(new)} (was ${asked(old)})")
        if (old.answer != new.answer) add("answered as ${new.answer} (was ${old.answer})")
        if (old.min != new.min || old.max != new.max) add("from ${new.min} to ${new.max} (was ${old.min} to ${old.max})")
        if (old.choices != new.choices) add("options: ${new.choices.joinToString(" / ")} (was ${old.choices.joinToString(" / ")})")
        if (old.unit != new.unit) add("unit ${new.unit} (was ${old.unit})")
    }

    private fun asked(task: TrialTask): String = when (task.`when`) {
        TrialTask.JOIN -> "once, when joining"
        TrialTask.GUESS -> "with each guess"
        TrialTask.AT -> "at " + TrialTask.spoken(task.at)
        TrialTask.AFTER -> TrialTask.afterWords(task)
        else -> when {
            task.everyS % 86400 == 0 -> if (task.everyS == 86400) "every day" else "every ${task.everyS / 86400} days"
            task.everyS % 3600 == 0 -> if (task.everyS == 3600) "every hour" else "every ${task.everyS / 3600} hours"
            else -> "every ${minutes(task.everyS)}"
        }
    }

    private fun minutes(seconds: Int): String = if (seconds % 60 == 0) "${seconds / 60} min" else "$seconds s"

    companion object {
        /** The [subject] of a trial whose host streams the readings everyone guesses; also the host's branch on the server. */
        const val HOST = "host"
        /** The one value of "x-leaderboard" that says something; a trial with a leaderboard leaves the field out. */
        const val OFF = "off"
        private val TRACK = Regex("^[A-Za-z0-9_]{1,32}$")
        private val BLANKS = Regex("[ \t\n\r]+")
        private val WHOLE = Regex("^-?[0-9]{1,9}$")
        private val NONCE = Regex("^[A-Za-z0-9]{0,32}$")
        private val PREVIOUS = Regex("^([0-9a-f]{64})?$")
        /** The extension fields this app reads. A trial with another one is refused: its rules would be ignored. */
        val KNOWN_EXTENSIONS = setOf("x-consent", "x-leaderboard", "x-models", "x-nonce", "x-prediction", "x-previous", "x-subject", "x-tasks", "x-tracks")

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
            if (listed == null && named != null) throw BadTrial("x-tracks is a list")
            // A questionnaire has no track: "x-tracks" is then empty or left out, and "x-tasks" holds its questions.
            if (listed.isNullOrEmpty() && list(body["x-tasks"], "x-tasks", 20).isEmpty())
                throw BadTrial("A trial needs \"x-tracks\", a list of at least one track, or \"x-tasks\", at least one question")
            if ((listed?.size ?: 0) > 16) throw BadTrial("A trial has at most 16 tracks")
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
            val leaderboard = when (val raw = body["x-leaderboard"]) {
                null -> true
                else -> (raw as? JsonPrimitive)?.takeIf { it.isString && it.content in setOf("", OFF) }?.content?.isEmpty() ?: throw BadTrial("x-leaderboard is \"$OFF\" or left out")
            }
            val previous = when (val raw = body["x-previous"]) {
                null -> ""
                else -> (raw as? JsonPrimitive)?.takeIf { it.isString && PREVIOUS.matches(it.content) }?.content ?: throw BadTrial("x-previous is the id of an earlier version: 64 lowercase hex digits")
            }
            val models = list(body["x-models"], "x-models", 8).map { item ->
                val raw = item as? JsonObject ?: throw BadTrial("A model in x-models is a JSON object")
                TrialModel(text(raw["track"], 32), text(raw["name"], 60), text(raw["sha256"], 64))
            }
            val tasks = list(body["x-tasks"], "x-tasks", 20).map(::task)
            return of(title, text(body["summary"], 400), text(body["organizer"], 80), listed.orEmpty().map(::track), nonce, subject, consent,
                previous, models, tasks, leaderboard)
        }

        private fun list(value: JsonElement?, key: String, most: Int): List<JsonElement> = when (value) {
            null, is JsonNull -> emptyList()
            is JsonArray -> value.toList().also { if (it.size > most) throw BadTrial("$key has at most $most entries") }
            else -> throw BadTrial("$key is a list")
        }

        private fun task(item: JsonElement): TrialTask {
            val raw = item as? JsonObject ?: throw BadTrial("A task in x-tasks is a JSON object")
            fun whole(key: String): Int {
                val value = raw[key] ?: return 0
                return (value as? JsonPrimitive)?.takeIf { !it.isString && WHOLE.matches(it.content) }?.content?.toInt()
                    ?: throw BadTrial("x-tasks.$key is a whole number")
            }
            val choices = list(raw["choices"], "x-tasks.choices", 8).map { text(it, 40) }
            val kind = text(raw["kind"], 16)
            return TrialTask(text(raw["id"], 32), kind, text(raw["prompt"], 200),
                text(raw["answer"], 16).ifEmpty { if (kind == TrialTask.MEASURE) TrialTask.NUMBER else "" },
                text(raw["when"], 16), whole("min"), whole("max"), choices, text(raw["unit"], 24), whole("every_s"),
                list(raw["at"], "x-tasks.at", 8).map { text(it, 5) }.sorted(), text(raw["after"], 16), whole("delay_s"))
        }

        /** A trial from its parts, as the app's own screens make one: the tracks sorted by name, each named once. */
        fun of(
            title: String, summary: String, organizer: String, tracks: List<TrialRules>, nonce: String = "", subject: String = "",
            consent: TrialConsent? = null, previous: String = "", models: List<TrialModel> = emptyList(), tasks: List<TrialTask> = emptyList(),
            leaderboard: Boolean = true,
        ): TrialProtocol {
            val sorted = tracks.sortedBy { it.track }
            if (sorted.isEmpty() && tasks.isEmpty()) throw BadTrial("A trial needs a track or a question")
            if (sorted.isEmpty() && subject.isNotEmpty()) throw BadTrial("A trial that streams the host's readings needs a track")
            if (sorted.map { it.track }.toSet().size != sorted.size) throw BadTrial("A track is named once in a trial")
            // These names are the app's own devices beside a person's tracks: their agreement and how much they answered.
            (sorted.map { it.track } + tasks.map { it.id }).firstOrNull { it in TrialLayout.RESERVED }?.let { throw BadTrial("$it is a name the app keeps for itself; choose another") }
            if (!NONCE.matches(nonce)) throw BadTrial("x-nonce is at most 32 letters and digits")
            if (subject !in setOf("", HOST)) throw BadTrial("x-subject is \"$HOST\" or left out")
            if (!PREVIOUS.matches(previous)) throw BadTrial("x-previous is the id of an earlier version: 64 lowercase hex digits")
            val guessed = sorted.filter { it.predict }.map { it.track }.toSet()
            models.firstOrNull { it.track !in guessed }?.let { throw BadTrial("Model ${it.name} compares on ${it.track}, which this trial does not guess") }
            val sortedModels = models.sortedWith(compareBy({ it.track }, { it.name }, { it.sha256 }))
            if (sortedModels.toSet().size != sortedModels.size) throw BadTrial("A model is listed once in a trial")
            // Results name a model by its name: two models of one name on a track would be one row (gluco-astra, 654441786).
            if (sortedModels.map { it.track to it.name.lowercase() }.toSet().size != sortedModels.size) throw BadTrial("Two models on one track need different names")
            val sortedTasks = tasks.sortedBy { it.id }
            if (sortedTasks.map { it.id }.toSet().size != sortedTasks.size) throw BadTrial("A task's id is used once in a trial")
            sortedTasks.firstOrNull { it.id in sorted.map { t -> t.track } }?.let { throw BadTrial("Task ${it.id} has the name of a track") }
            return TrialProtocol(title, summary, organizer, sorted, nonce, subject, consent, previous, sortedModels, sortedTasks, leaderboard)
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
