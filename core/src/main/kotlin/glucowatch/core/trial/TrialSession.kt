package glucowatch.core.trial

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** Selected tracks and guesses. In a local-only session, share selects data for the phone, never a server. */
data class TrackChoice(val share: Boolean, val predict: Boolean)

/**
 * A curve the person drew and locked, waiting for what really happens. [base] is the value they saw when they
 * locked it, kept so that "no change" is judged on what was on the screen then.
 */
data class OpenCurve(val lockedMs: Long, val guesses: List<Double>, val base: Double? = null)

/** A finished curve as the person's history keeps it. [error] is null when too few readings came to score it. */
data class CurveResult(val track: String, val lockedMs: Long, val endsMs: Long, val error: Double?, val baseError: Double?, val known: Int, val of: Int)

/**
 * A model's curve for the guess the person locked at [lockedMs], scored beside it: [error] null when too few readings
 * came, [personError] the person's own error on the same guess, so the two are compared on identical occasions.
 */
data class ModelResult(val track: String, val model: String, val lockedMs: Long, val error: Double?, val personError: Double?, val known: Int, val of: Int)

/** How a model did over a person's guesses on one track: its mean error, and how often the person was closer. */
data class ModelStanding(val model: String, val error: Double?, val scored: Int, val personCloser: Int, val paired: Int)

/**
 * What the person did with one asking of a task (x-tasks): an answer, or a skip. [value] is the number a scale,
 * number or measurement took, or a choice's position from 0; [text] a text answer or the choice's words. [guessMs]
 * ties an answer asked with a guess to that guess's lock time.
 */
data class TaskAnswer(val task: String, val timeMs: Long, val value: Double?, val text: String?, val guessMs: Long?, val skipped: Boolean = false,
                      /** The asking it answers: the time of day it was due at, for an "at" task, or the event's time, for an "after" task. */
                      val forMs: Long? = null)

/**
 * A task the person is asked now; [guessMs] is the lock time of the guess it is asked with, for a "guess" task or one
 * asked after a guess. [forMs] is the asking: the time of day it fell due, for an "at" task, or the event's time, for an
 * "after" task.
 */
data class DueTask(val task: TrialTask, val guessMs: Long?, val forMs: Long? = null) {
    /** Tells one asking from the next, for a screen that keeps typed answers while the same questions stay. */
    val key: String get() = task.id + "@" + (forMs ?: guessMs)
}

/** Of the [asked] askings so far, how many the person [answered] and [skipped]; the rest were left. */
data class Completion(val asked: Int, val answered: Int, val skipped: Int) {
    /** Answered, as a whole percentage of those asked; null before anything was asked. */
    val percent: Int? get() = if (asked == 0) null else answered * 100 / asked

    /**
     * The rows a participant's phone sends so the study team sees the same count ([TrialLayout.COMPLETION_ASKED] and
     * the others), each its number under [TrialLayout.VALUE] at [nowMs]. A skip is sent only as this count.
     */
    fun rows(nowMs: Long): List<Outgoing> = listOf(
        TrialLayout.COMPLETION_ASKED to asked, TrialLayout.COMPLETION_ANSWERED to answered, TrialLayout.COMPLETION_SKIPPED to skipped,
    ).map { (device, n) -> Outgoing(device, listOf(TrialRow(nowMs, mapOf(TrialLayout.VALUE to n.toDouble())))) }
}

/** A person's [Completion] as the study team reads it from the server, and when their phone last reported it. */
data class ReportedCompletion(val completion: Completion, val atMs: Long)

/** Rows of one track that are ready to be written to the trial's server. */
data class Outgoing(val track: String, val rows: List<TrialRow>)

/** Why a guess was not taken; the text is shown to the person. */
class GuessRefused(message: String) : IllegalStateException(message)

/**
 * One person's part in one trial, on their phone (docs/citizen-trials.md). It holds what the person agreed
 * to share and to guess, decides what is sent, locks a drawn curve and scores it when its time has passed.
 * It keeps no connection and no clock: the app hands it readings and the time, takes the rows it returns,
 * and writes them to the server, so every rule here can be tested without a phone.
 *
 * Nothing is taken for sharing before [start] or after [stop]. Only a track the trial names and the person
 * ticked is shared, and only readings taken while the session runs: the person's earlier history, and what
 * happened while the session was stopped, stay on the phone.
 * A curve can be locked only on fresh data, so it is a guess about the future and never a replay.
 * With [localOnly], the same rules run and the same rows come out, so the phone keeps them for good (D19);
 * the phone never sends a local-only session's rows.
 */
class TrialSession(
    val trial: TrialProtocol,
    val person: String,
    choices: Map<String, TrackChoice>,
    /** Solo sessions keep readings, curves and scores locally and never produce rows for a server. */
    val localOnly: Boolean = false,
) {
    /** The person's choices, held to what the trial asks: a track it does not name is never shared or guessed. */
    val choices: Map<String, TrackChoice> = trial.tracks.associate { rules ->
        val choice = choices[rules.track] ?: TrackChoice(share = false, predict = false)
        rules.track to TrackChoice(choice.share, choice.predict && choice.share && rules.predict)
    }

    var startedMs: Long? = null
        private set
    var stoppedMs: Long? = null
        private set
    val running: Boolean get() = startedMs != null && stoppedMs == null

    /**
     * True when this person's own glucose goes into the trial: only then does sharing need a connected glucose source,
     * and only then is the trial tied to that source's account. Heart rate is this phone's, whatever source it has.
     */
    val sharesGlucose: Boolean get() = !follows && choices["glucose"]?.share == true

    /**
     * True for a participant of a streamed trial ([TrialProtocol.streamed]): the readings handed to this session
     * are the host's, read back from the trial's server, so none of them is sent again; only this person's
     * guesses and scores are. The host's own session in such a trial is the one that sends the readings.
     */
    val follows: Boolean get() = trial.streamed && person != trial.subject

    /** The questions this session asks: the trial's, but none of a host who only streams, since they are the participants'. */
    private val asks: List<TrialTask> get() = if (trial.streamed && !follows) emptyList() else trial.tasks

    /** When sharing was last turned on. A reading from before it is never sent, whatever happened earlier. */
    var sharingSince: Long? = null
        private set

    private val readings = mutableMapOf<String, MutableList<TrialReading>>()

    /** The times of the readings already handed out, per track, so each goes once even when they arrive out of order. */
    private val sent = mutableMapOf<String, MutableSet<Long>>()
    private val open = mutableMapOf<String, OpenCurve>()
    private val finished = mutableListOf<CurveResult>()
    /** The models' curves locked with the person's open curve, by track and model name. */
    private val modelOpen = mutableMapOf<String, MutableMap<String, List<Double>>>()
    private val modelFinished = mutableListOf<ModelResult>()
    private val answered = mutableListOf<TaskAnswer>()
    /**
     * What [trimAnswers] dropped, per task: how many answers and skips, the latest asking they were for and the latest
     * time one was recorded. [completion] adds these, so dropping old answers never changes the count.
     */
    private class Dropped(var answered: Int = 0, var skipped: Int = 0, var upToMs: Long = Long.MIN_VALUE, var recordedMs: Long = Long.MIN_VALUE)
    private val dropped = mutableMapOf<String, Dropped>()
    /**
     * Times of the events "after" tasks follow, by kind ([TrialTask.EVENTS]). All of them are kept, one number each:
     * [completion] counts what was asked from this list, so a shortened one would forget a question left unanswered.
     */
    private val events = mutableMapOf<String, java.util.TreeSet<Long>>()
    /**
     * The askings of "at" and "after" tasks that came due while the session shared, by task (an [DueTask.forMs] each),
     * written down at every answer, skip and stop, and how far they are written. What was asked is then a record, not
     * worked out again later: a pause between two starts asks nothing, and another time zone changes no past asking.
     */
    private val askings = mutableMapOf<String, java.util.TreeSet<Long>>()
    private var askingsToMs: Long? = null

    /**
     * Hands the session the times of [kind] events the phone knows of (a meal: carbs logged; a bolus: an insulin dose
     * the person gave; a workout: its end). Kept only for a kind one of the trial's "after" tasks follows, and only
     * events while the session shares; a time already known is kept once.
     */
    fun noteEvents(kind: String, timesMs: Collection<Long>, nowMs: Long) {
        if (kind == TrialTask.GUESS || asks.none { it.`when` == TrialTask.AFTER && it.after == kind }) return
        val since = sharingSince ?: return
        if (!running) return
        val known = events.getOrPut(kind) { java.util.TreeSet() }
        timesMs.filter { it in since..nowMs }.forEach { known += it }
    }

    /** The event times of [kind] the session knows; for [TrialTask.GUESS], the lock times of this session's guesses. */
    fun events(kind: String): List<Long> =
        if (kind == TrialTask.GUESS) (events[kind].orEmpty() + open.values.map { it.lockedMs } + finished.map { it.lockedMs }).distinct().sorted()
        else events[kind].orEmpty().toList()

    /** The person's answers and skips, oldest first. */
    val answers: List<TaskAnswer> get() = answered.toList()

    /** The lock time of the person's latest guess on any track, open or scored, made in this session. */
    private fun latestLock(): Long? = (open.values.map { it.lockedMs } + finished.map { it.lockedMs }).maxOrNull()

    /**
     * The tasks the person is asked at [nowMs], in the trial's order: a "join" task until it is answered or skipped,
     * a "guess" task for the latest guess until it is answered or skipped, and an "every" task at the start and then
     * [TrialTask.everyS] after its last answer or skip. An "at" task is asked at its latest time of day passed while the
     * session shares, until that asking is answered or skipped or the next time comes (the later time replaces it); an
     * "after" task once its delay has passed after each event of its kind while the session shares, for at most
     * [AFTER_WINDOW_MS], one asking per event, oldest first, so two meals an hour apart are both asked. Only
     * "join" tasks are asked while the session does not run. Times of day are read in [zone].
     */
    fun due(nowMs: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): List<DueTask> = asks.flatMap { task ->
        val mine = answered.filter { it.task == task.id }
        if (task.`when` == TrialTask.AFTER) {
            val since = sharingSince
            val delayMs = task.delayS * 1000L
            return@flatMap if (!running || since == null) emptyList()
                else events(task.after).filter { it >= since && it + delayMs <= nowMs && nowMs - it - delayMs <= AFTER_WINDOW_MS && mine.none { a -> a.forMs == it } }
                    .sorted().map { event -> DueTask(task, if (task.after == TrialTask.GUESS) event else null, event) }
        }
        listOfNotNull(when (task.`when`) {
            TrialTask.JOIN -> if (mine.isEmpty()) DueTask(task, null) else null
            TrialTask.GUESS -> {
                val lock = latestLock()
                if (!running || lock == null || lock < (sharingSince ?: Long.MAX_VALUE) || mine.any { it.guessMs == lock }) null else DueTask(task, lock)
            }
            TrialTask.EVERY -> {
                val since = sharingSince
                if (!running || since == null) null
                else {
                    val last = mine.maxOfOrNull { it.timeMs }?.takeIf { it >= since }
                    if (last == null || nowMs - last >= task.everyS * 1000L) DueTask(task, null) else null
                }
            }
            TrialTask.AT -> {
                val since = sharingSince
                val occasion = if (!running || since == null) null else lastOccasion(task, since, nowMs, zone)
                if (occasion == null || mine.any { it.forMs == occasion }) null else DueTask(task, null, occasion)
            }
            else -> null
        })
    }

    /** The askings of an "at" or "after" [task] that came due by [end]: the ones written down, and those since then. */
    private fun cameDue(task: TrialTask, end: Long, zone: java.time.ZoneId): Set<Long> {
        val delayMs = if (task.`when` == TrialTask.AFTER) task.delayS * 1000L else 0L
        val written = askings[task.id].orEmpty().filter { it + delayMs <= end }
        val since = sharingSince ?: return written.toSet()
        if (task.`when` == TrialTask.AFTER) return written.toSet() + events(task.after).filter { it >= since && it + delayMs <= end }
        val from = maxOf(since, askingsToMs?.plus(1) ?: since)
        val last = java.time.Instant.ofEpochMilli(end).atZone(zone).toLocalDate()
        return written.toSet() + generateSequence(java.time.Instant.ofEpochMilli(from).atZone(zone).toLocalDate()) { it.plusDays(1) }
            .takeWhile { !it.isAfter(last) }
            .flatMap { day -> task.times.asSequence().map { day.atTime(it).atZone(zone).toInstant().toEpochMilli() } }.filter { it in from..end }
    }

    /** Writes down what came due by [nowMs], while the session runs. */
    private fun writeAskings(nowMs: Long, zone: java.time.ZoneId) {
        if (!running) return
        for (task in asks) if (task.`when` == TrialTask.AT || task.`when` == TrialTask.AFTER) {
            val due = cameDue(task, nowMs, zone)
            if (due.isNotEmpty()) askings.getOrPut(task.id) { java.util.TreeSet() } += due
        }
        askingsToMs = maxOf(askingsToMs ?: nowMs, nowMs)
    }

    /**
     * How much of what the trial asked the person they answered, from the start to [nowMs] (or to the stop): every
     * asking of a "join", "at" or "after" task that came due while the session shared, each counted once whether it was answered, skipped or
     * left; an "every" or "guess" task by its answers and skips, plus one still due. Before the start only "join"
     * tasks count. A written answer ([TrialTask.TEXT]) never leaves the phone, so a text question is not counted: a
     * private note cannot make the phone's count differ from what the study team reads. Answers dropped past
     * [KEPT_ANSWERS] are kept as tallies ([dropped]), so the count does not depend on how many answers the phone keeps.
     * [nowMs] is also the cutoff for what the person did: only answers and skips recorded by then count, so a count
     * for a past date says what was done by that date. A cutoff earlier than the latest dropped answer of a task does
     * not count that task's dropped answers. Times of day are read in [zone].
     */
    fun completion(nowMs: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Completion {
        val start = startedMs
        val end = minOf(nowMs, stoppedMs ?: nowMs)
        // "Still due" is only known at the present: a count for a past cutoff leaves it out.
        val dueNow = if (answered.any { it.timeMs > nowMs }) emptyList() else due(nowMs, zone).map { it.task.id }
        var asked = 0; var done = 0; var skipped = 0
        for (task in asks.filter { it.answer != TrialTask.TEXT }) {
            val mine = answered.filter { it.task == task.id && it.timeMs <= nowMs }
            val gone = dropped[task.id]?.takeIf { it.recordedMs <= nowMs }
            done += gone?.answered ?: 0; skipped += gone?.skipped ?: 0
            fun count(askings: Collection<Long>) {
                asked += askings.size
                done += askings.count { at -> mine.any { it.forMs == at && !it.skipped } }
                skipped += askings.count { at -> mine.none { it.forMs == at && !it.skipped } && mine.any { it.forMs == at && it.skipped } }
            }
            when (task.`when`) {
                TrialTask.JOIN -> { asked += 1; if (mine.any { !it.skipped }) done += 1 else if (mine.isNotEmpty()) skipped += 1 }
                TrialTask.AT, TrialTask.AFTER -> if (start != null) count(cameDue(task, end, zone))
                else -> if (start != null) {
                    asked += mine.size + (gone?.let { it.answered + it.skipped } ?: 0) + if (task.id in dueNow) 1 else 0
                    done += mine.count { !it.skipped }; skipped += mine.count { it.skipped }
                }
            }
        }
        return Completion(asked, done, skipped)
    }

    /**
     * The asking an answer or a skip is for: the one shown as [asking] (a [DueTask.key]), refused when it is no longer
     * asked (its time passed or a later one replaced it while the person typed), or else the first asking of [taskId].
     */
    private fun asking(taskId: String, asking: String?, nowMs: Long, zone: java.time.ZoneId): DueTask {
        val due = due(nowMs, zone)
        return if (asking != null) due.firstOrNull { it.key == asking }
            ?: throw GuessRefused("This one is no longer asked: its time passed or a newer one took its place. Nothing was saved for it; read the questions again")
        else due.firstOrNull { it.task.id == taskId } ?: throw GuessRefused("This question is not asked now")
    }

    /** The latest of [task]'s times of day at or before [nowMs], if it is not before [since]. */
    private fun lastOccasion(task: TrialTask, since: Long, nowMs: Long, zone: java.time.ZoneId): Long? {
        val today = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        for (day in listOf(today, today.minusDays(1))) {
            for (time in task.times.sortedDescending()) {
                val at = day.atTime(time).atZone(zone).toInstant().toEpochMilli()
                if (at <= nowMs) return at.takeIf { it >= since }
            }
        }
        return null
    }

    /**
     * Takes the person's [input] for [taskId], for the asking [asking] (a [DueTask.key]; the first one due when null),
     * asked as [due] said, and returns its row to send: the number under
     * [TrialLayout.VALUE], with [TrialLayout.GUESS_MADE] for one asked with a guess and [TrialLayout.ASKED_FOR] for an
     * "at" or "after" task, the asking it answers. A text answer stays on the phone
     * and sends nothing. Refused, with the reason, for a task not due, a blank input or a value out of range.
     */
    fun answer(taskId: String, input: String, nowMs: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), asking: String? = null): Outgoing {
        val asked = asking(taskId, asking, nowMs, zone)
        val task = asked.task
        val typed = input.trim()
        if (typed.isEmpty()) throw GuessRefused("Nothing was typed for \"${task.prompt}\"")
        var text: String? = null
        val value: Double? = when (task.answer) {
            TrialTask.SCALE -> typed.toIntOrNull()?.takeIf { it in task.min..task.max }?.toDouble()
                ?: throw GuessRefused("Pick a whole number from ${task.min} to ${task.max}")
            TrialTask.NUMBER -> typed.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= task.min && it <= task.max }
                ?: throw GuessRefused("Type a number from ${task.min} to ${task.max}${if (task.unit.isEmpty()) "" else " " + task.unit}")
            TrialTask.CHOICE -> task.choices.indexOf(typed).takeIf { it >= 0 }?.also { text = typed }?.toDouble()
                ?: throw GuessRefused("Pick one of the choices")
            else -> { if (typed.length > 200) throw GuessRefused("An answer here is at most 200 characters"); text = typed; null }
        }
        // Each answer of a task is its own point in that task's series: two saved together (two meals answered in one
        // Save) would otherwise share a time, and the server would keep only the last. The time is fixed here and goes
        // out in the row, so a retry of the send carries the same one.
        val atMs = freeTime(task.id, nowMs)
        answered += TaskAnswer(task.id, atMs, value, text, asked.guessMs, forMs = asked.forMs)
        writeAskings(nowMs, zone)
        trimAnswers()
        if (value == null) return Outgoing(task.id, emptyList())
        val columns = buildMap<String, Double?> { put(TrialLayout.VALUE, value); asked.guessMs?.let { put(TrialLayout.GUESS_MADE, it.toDouble()) }; asked.forMs?.takeIf { it != asked.guessMs }?.let { put(TrialLayout.ASKED_FOR, it.toDouble()) } }
        return Outgoing(task.id, listOf(TrialRow(atMs, columns)))
    }

    /**
     * Skips [taskId] for this asking ([asking], the [DueTask.key] shown, refused like [answer] when it is no longer
     * asked): it is not asked again until its next time. A skip never touches a guess.
     */
    fun skip(taskId: String, nowMs: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), asking: String? = null) {
        val asked = try { asking(taskId, asking, nowMs, zone) } catch (e: GuessRefused) { if (asking != null) throw e else return }
        answered += TaskAnswer(asked.task.id, freeTime(asked.task.id, nowMs), null, null, asked.guessMs, skipped = true, forMs = asked.forMs)
        writeAskings(nowMs, zone)
        trimAnswers()
    }

    /** The first millisecond from [nowMs] on that no answer or skip of [taskId] in this session holds. */
    private fun freeTime(taskId: String, nowMs: Long): Long {
        val taken = answered.filter { it.task == taskId }.map { it.timeMs }.toSet()
        var t = nowMs
        while (t in taken) t++
        return t
    }

    private fun trimAnswers() {
        while (answered.size > KEPT_ANSWERS) {
            val a = answered.removeAt(answered.indexOfFirst { t -> trial.tasks.none { it.id == t.task && it.`when` == TrialTask.JOIN } }.coerceAtLeast(0))
            dropped.getOrPut(a.task) { Dropped() }.apply {
                if (a.skipped) skipped++ else answered++
                upToMs = maxOf(upToMs, a.forMs ?: a.timeMs); recordedMs = maxOf(recordedMs, a.timeMs)
            }
        }
    }

    /** Finished model curves, oldest first. */
    val modelResults: List<ModelResult> get() = modelFinished.toList()

    /** The model curves waiting with the open curve on [track], by model name. */
    fun openModels(track: String): Map<String, List<Double>> = modelOpen[track].orEmpty().toMap()

    /** The curve waiting on [track], if any. */
    fun openCurve(track: String): OpenCurve? = open[track]

    /** Finished curves, oldest first. */
    val results: List<CurveResult> get() = finished.toList()

    /** The readings of [track] this session holds, oldest first: what a chart draws and a score reads. */
    fun readings(track: String): List<TrialReading> = readings[track].orEmpty()

    fun start(nowMs: Long) {
        if (running) return
        if (startedMs == null) startedMs = nowMs
        stoppedMs = null
        sharingSince = nowMs
    }

    /** Stops sharing and guessing. An open curve is dropped: its truth would have to be sent after the stop. */
    fun stop(nowMs: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()) {
        writeAskings(nowMs, zone)
        if (running) stoppedMs = nowMs
        open.clear()
        modelOpen.clear()
    }

    /**
     * When an open curve is scored: one step after its last truth could be known. A sensor's readings reach
     * the phone minutes late, and a curve scored the moment it ends would count its last points as missing.
     */
    fun settlesAt(rules: TrialRules, lockedMs: Long): Long = rules.ends(lockedMs) + rules.stepS * 1000L

    /** How old the newest reading of a track may be for a guess to count as made on live data. */
    fun freshMs(rules: TrialRules): Long = maxOf(2 * rules.stepS, if (rules.smoothS == 0) 600 else 2 * rules.smoothS) * 1000L

    /**
     * Takes the latest readings of [track] (any overlap with earlier calls is fine) and returns the rows to
     * send: readings taken since the session started that were not sent yet, and, once an open curve can be
     * scored ([settlesAt]), each of its points with what really was and the errors. Nothing while the session is not
     * running or the track is not shared.
     */
    fun onReadings(track: String, latest: List<TrialReading>, nowMs: Long): Outgoing {
        val rules = trial.track(track)
        val since = sharingSince
        if (rules == null || since == null || !running || choices[track]?.share != true) return Outgoing(track, emptyList())
        val kept = readings.getOrPut(track) { mutableListOf() }
        val known = kept.mapTo(HashSet()) { it.timeMs }
        // History from before the start is kept for the chart and for "no change", and never sent.
        latest.filter { it.timeMs <= nowMs && it.value.isFinite() && it.timeMs !in known }.distinctBy { it.timeMs }.forEach { kept += it }
        kept.sortBy { it.timeMs }
        val oldest = nowMs - KEEP_MS
        kept.removeAll { it.timeMs < oldest }

        // A sensor fills gaps late, so a reading may arrive after a newer one: what was sent is remembered by
        // time, not by a high-water mark, and an older reading that turns up still goes out once.
        val done = sent.getOrPut(track) { mutableSetOf() }
        done.removeAll { it < oldest }
        // The host of a streamed trial agreed to show the readings it is guessed on: the last hours go too, so the
        // participants have a line to guess from at once, not an empty chart.
        val from = if (trial.streamed && !follows) since - STREAM_HISTORY_MS else since
        val fresh = kept.filter { it.timeMs >= from && it.timeMs !in done && it.value >= rules.low && it.value <= rules.high }
        val rows = if (follows) mutableListOf() else fresh.map { TrialRow(it.timeMs, mapOf(TrialLayout.VALUE to it.value)) }.toMutableList()
        fresh.forEach { done += it.timeMs }

        val curve = open[track]
        // A follower scores on the host's stream, which may come in late (a host sending hourly, a phone offline): its
        // guess waits until the stream reaches the guess's last moment, or until FOLLOW_WAIT_MS after it is due.
        val streamCaughtUp = !follows || curve == null || (kept.lastOrNull()?.timeMs ?: Long.MIN_VALUE) >= rules.grid(curve.lockedMs).last() ||
            nowMs >= settlesAt(rules, curve.lockedMs) + FOLLOW_WAIT_MS
        if (curve != null && nowMs >= settlesAt(rules, curve.lockedMs) && streamCaughtUp) {
            val score = TrialScoring.score(rules, curve.lockedMs, curve.guesses, kept, curve.base)
            // A curve that is not scored sends no errors: a dashboard must not average what the phone refused to count.
            if (score.scored) score.points.filter { it.truth != null }.forEach {
                rows += TrialRow(it.timeMs, mapOf(TrialLayout.TRUTH to it.truth, TrialLayout.ERROR to it.error, TrialLayout.BASE_ERROR to it.baseError))
            }
            finished += CurveResult(track, curve.lockedMs, rules.ends(curve.lockedMs), score.error, score.baseError, score.known, score.points.size)
            if (finished.size > KEPT_RESULTS) finished.removeAt(0)
            // The models are scored on the same readings and the same "no change" as the person: one occasion, all players.
            modelOpen.remove(track)?.forEach { (model, values) ->
                val modelScore = TrialScoring.score(rules, curve.lockedMs, values, kept, curve.base)
                modelFinished += ModelResult(track, model, curve.lockedMs, modelScore.error, score.error, modelScore.known, modelScore.points.size)
            }
            while (modelFinished.size > KEPT_RESULTS * 4) modelFinished.removeAt(0)
            open.remove(track)
        }
        return Outgoing(track, rows)
    }

    /**
     * Locks the curve the person drew for [track]: one value per moment of the track's grid from [nowMs].
     * Returns its points as rows to send. Refused, with the reason, when the session is not running, the
     * track is not guessed, a curve is still open, the data is not fresh, or a value is not one of this track.
     */
    fun lock(track: String, guesses: List<Double>, nowMs: Long): Outgoing {
        val rules = trial.track(track) ?: throw GuessRefused("This trial has no track \"$track\"")
        if (!running) throw GuessRefused("Start the trial first")
        if (choices[track]?.predict != true) throw GuessRefused("Guessing is off for ${rules.track} in this trial")
        if (open[track] != null) throw GuessRefused("Your last guess is still running")
        if (guesses.size != rules.points) throw GuessRefused("A guess here has ${rules.points} points")
        if (guesses.any { !it.isFinite() || it < rules.low || it > rules.high }) throw GuessRefused("A guess stays between ${rules.low} and ${rules.high} ${rules.unit}")
        val newest = readings[track]?.lastOrNull { it.timeMs <= nowMs }
        if (newest == null || nowMs - newest.timeMs > freshMs(rules)) throw GuessRefused("No fresh reading yet: a guess needs live data, at most ${freshMs(rules) / 60_000} min old")
        open[track] = OpenCurve(nowMs, guesses.toList(), TrialScoring.lastValue(rules, readings[track].orEmpty(), nowMs))
        // Kept beside the results, of which only the latest [KEPT_RESULTS] stay.
        if (trial.tasks.any { it.`when` == TrialTask.AFTER && it.after == TrialTask.GUESS }) events.getOrPut(TrialTask.GUESS) { java.util.TreeSet() } += nowMs
        val moments = rules.grid(nowMs)
        return Outgoing(track, moments.indices.map { TrialRow(moments[it], mapOf(TrialLayout.GUESS to guesses[it], TrialLayout.GUESS_MADE to nowMs.toDouble())) })
    }

    /**
     * Sets the models' curves beside the person's guess just locked on [track], by model name: each a value per moment
     * of the same grid (see [TrialModels.curve]). Taken only right after [lock], while that guess is open, so a model
     * never sees more than the person did. Refused with the reason otherwise, or for a curve of the wrong length.
     */
    fun lockModels(track: String, curves: Map<String, List<Double>>, nowMs: Long) {
        val rules = trial.track(track) ?: throw GuessRefused("This trial has no track \"$track\"")
        val curve = open[track] ?: throw GuessRefused("Lock your own guess first")
        if (nowMs - curve.lockedMs > MODEL_LOCK_MS) throw GuessRefused("The models run when you lock your guess, not later")
        if (track in modelOpen) throw GuessRefused("The models already have a guess beside yours")
        curves.forEach { (name, values) ->
            if (values.size != rules.points || values.any { !it.isFinite() }) throw GuessRefused("$name's curve does not fit this trial's grid")
        }
        if (curves.isNotEmpty()) modelOpen[track] = curves.toMutableMap()
    }

    /** Each model's standing on [track]: its mean error, and on how many of the guesses both scored the person was closer. */
    fun modelStanding(track: String): List<ModelStanding> = modelFinished.filter { it.track == track }.groupBy { it.model }.map { (model, results) ->
        val scored = results.filter { it.error != null }
        val paired = scored.filter { it.personError != null }
        ModelStanding(model, scored.map { it.error!! }.average().takeIf { scored.isNotEmpty() }, scored.size,
            paired.count { it.personError!! < it.error!! }, paired.size)
    }.sortedBy { it.model }

    /** The mean error of the person's scored curves on [track] and of "no change" on the same curves, with their count. */
    fun standing(track: String): Triple<Double?, Double?, Int> {
        val scored = finished.filter { it.track == track && it.error != null }
        val paired = scored.filter { it.baseError != null }
        return Triple(scored.map { it.error!! }.average().takeIf { scored.isNotEmpty() }, paired.map { it.baseError!! }.average().takeIf { paired.isNotEmpty() }, scored.size)
    }

    // ---- kept across restarts of the app ----

    fun toJson(): String = buildJsonObject {
        put("trial", trial.canonical())
        put("person", person)
        if (localOnly) put("localOnly", true)
        startedMs?.let { put("started", it) }
        stoppedMs?.let { put("stopped", it) }
        put("choices", buildJsonObject { choices.forEach { (track, choice) -> put(track, buildJsonObject { put("share", choice.share); put("predict", choice.predict) }) } })
        sharingSince?.let { put("since", it) }
        put("sent", buildJsonObject { sent.forEach { (track, times) -> put(track, buildJsonArray { times.sorted().forEach { add(JsonPrimitive(it)) } }) } })
        put("open", buildJsonObject { open.forEach { (track, curve) -> put(track, buildJsonObject {
            put("locked", curve.lockedMs); put("guesses", buildJsonArray { curve.guesses.forEach { add(JsonPrimitive(it)) } })
            curve.base?.let { put("base", it) }
        }) } })
        put("readings", buildJsonObject { readings.forEach { (track, list) -> put(track, buildJsonArray {
            list.forEach { add(buildJsonArray { add(JsonPrimitive(it.timeMs)); add(JsonPrimitive(it.value)) }) }
        }) } })
        put("results", buildJsonArray { finished.forEach { result -> add(buildJsonObject {
            put("track", result.track); put("locked", result.lockedMs); put("ends", result.endsMs)
            result.error?.let { put("error", it) }; result.baseError?.let { put("base_error", it) }
            put("known", result.known); put("of", result.of)
        }) } })
        if (modelOpen.isNotEmpty()) put("model_open", buildJsonObject { modelOpen.forEach { (track, curves) -> put(track, buildJsonObject {
            curves.forEach { (model, values) -> put(model, buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }) }
        }) } })
        if (modelFinished.isNotEmpty()) put("model_results", buildJsonArray { modelFinished.forEach { result -> add(buildJsonObject {
            put("track", result.track); put("model", result.model); put("locked", result.lockedMs)
            result.error?.let { put("error", it) }; result.personError?.let { put("person_error", it) }
            put("known", result.known); put("of", result.of)
        }) } })
        if (answered.isNotEmpty()) put("answers", buildJsonArray { answered.forEach { a -> add(buildJsonObject {
            put("task", a.task); put("time", a.timeMs)
            a.value?.let { put("value", it) }; a.text?.let { put("text", it) }; a.guessMs?.let { put("guess", it) }
            if (a.skipped) put("skipped", true)
            a.forMs?.let { put("for", it) }
        }) } })
        if (dropped.isNotEmpty()) put("dropped", buildJsonObject { dropped.forEach { (task, d) ->
            put(task, buildJsonArray { add(JsonPrimitive(d.answered)); add(JsonPrimitive(d.skipped)); add(JsonPrimitive(d.upToMs)); add(JsonPrimitive(d.recordedMs)) })
        } })
        if (events.isNotEmpty()) put("events", buildJsonObject { events.forEach { (kind, times) -> put(kind, buildJsonArray { times.forEach { add(JsonPrimitive(it)) } }) } })
        if (askings.isNotEmpty()) put("askings", buildJsonObject { askings.forEach { (task, times) -> put(task, buildJsonArray { times.forEach { add(JsonPrimitive(it)) } }) } })
        askingsToMs?.let { put("askingsTo", it) }
    }.toString()

    companion object {
        /** Readings older than this are dropped from the session: more than any curve's truth or chart needs. */
        const val KEEP_MS = 26 * 3_600_000L
        const val KEPT_RESULTS = 200
        /** Answers and skips kept on the phone; the oldest go first, a "join" answer last. */
        const val KEPT_ANSWERS = 2000
        /** How long an "after" task stays asked once due: a day, then the asking lapses unanswered. */
        const val AFTER_WINDOW_MS = 24 * 3_600_000L
        /** How long after the person's lock the models' curves may still be set beside it: the time a forecast takes, no more. */
        const val MODEL_LOCK_MS = 60_000L

        /** How far back the host of a streamed trial sends readings when streaming starts: the three hours a chart shows. */
        const val STREAM_HISTORY_MS = 3 * 3_600_000L
        /** How long past its due time a follower's guess waits for the host's readings before it is scored on what came. */
        const val FOLLOW_WAIT_MS = 2 * 3_600_000L

        /** A pseudonym for a new participant: eight hex digits, new for every trial, so trials cannot be linked. */
        fun newPerson(random: java.util.Random = java.security.SecureRandom()): String = "%08x".format(random.nextInt())

        /** A password for an invited person's login, made by the host's phone and carried only in that person's string. */
        fun newPassword(random: java.util.Random = java.security.SecureRandom()): String =
            "T-" + (1..20).map { "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"[random.nextInt(56)] }.joinToString("") + "-9x"

        /** A random token this phone keeps, to tell "my claim" from another phone's. */
        fun newDevice(random: java.util.Random = java.security.SecureRandom()): String = "%08x%08x".format(random.nextInt(), random.nextInt())

        fun fromJson(text: String): TrialSession {
            val json = Json.parseToJsonElement(text).jsonObject
            fun entries(key: String): Map<String, kotlinx.serialization.json.JsonElement> = (json[key] as? JsonObject).orEmpty()
            val session = TrialSession(TrialProtocol.parse(json["trial"]!!.jsonPrimitive.content), json["person"]!!.jsonPrimitive.content,
                entries("choices").mapValues { (_, v) -> TrackChoice(v.jsonObject["share"]!!.jsonPrimitive.boolean, v.jsonObject["predict"]!!.jsonPrimitive.boolean) },
                localOnly = json["localOnly"]?.jsonPrimitive?.boolean ?: false)
            session.startedMs = json["started"]?.jsonPrimitive?.long
            session.stoppedMs = json["stopped"]?.jsonPrimitive?.long
            session.sharingSince = json["since"]?.jsonPrimitive?.long ?: session.startedMs
            entries("sent").forEach { (track, v) -> session.sent[track] = (v as? JsonArray).orEmpty().map { it.jsonPrimitive.long }.toMutableSet() }
            entries("open").forEach { (track, v) ->
                session.open[track] = OpenCurve(v.jsonObject["locked"]!!.jsonPrimitive.long, v.jsonObject["guesses"]!!.jsonArray.map { it.jsonPrimitive.double },
                    v.jsonObject["base"]?.jsonPrimitive?.double)
            }
            entries("readings").forEach { (track, v) ->
                session.readings[track] = (v as JsonArray).map { TrialReading(it.jsonArray[0].jsonPrimitive.long, it.jsonArray[1].jsonPrimitive.double) }.toMutableList()
            }
            (json["results"] as? JsonArray).orEmpty().forEach { item ->
                val o = item.jsonObject
                session.finished += CurveResult(o["track"]!!.jsonPrimitive.content, o["locked"]!!.jsonPrimitive.long, o["ends"]!!.jsonPrimitive.long,
                    o["error"]?.jsonPrimitive?.double, o["base_error"]?.jsonPrimitive?.double, o["known"]!!.jsonPrimitive.content.toInt(), o["of"]!!.jsonPrimitive.content.toInt())
            }
            entries("model_open").forEach { (track, v) ->
                session.modelOpen[track] = v.jsonObject.mapValues { (_, values) -> values.jsonArray.map { it.jsonPrimitive.double } }.toMutableMap()
            }
            (json["model_results"] as? JsonArray).orEmpty().forEach { item ->
                val o = item.jsonObject
                session.modelFinished += ModelResult(o["track"]!!.jsonPrimitive.content, o["model"]!!.jsonPrimitive.content, o["locked"]!!.jsonPrimitive.long,
                    o["error"]?.jsonPrimitive?.double, o["person_error"]?.jsonPrimitive?.double, o["known"]!!.jsonPrimitive.content.toInt(), o["of"]!!.jsonPrimitive.content.toInt())
            }
            (json["answers"] as? JsonArray).orEmpty().forEach { item ->
                val o = item.jsonObject
                session.answered += TaskAnswer(o["task"]!!.jsonPrimitive.content, o["time"]!!.jsonPrimitive.long, o["value"]?.jsonPrimitive?.double,
                    o["text"]?.jsonPrimitive?.content, o["guess"]?.jsonPrimitive?.long, o["skipped"]?.jsonPrimitive?.boolean ?: false,
                    o["for"]?.jsonPrimitive?.long)
            }
            entries("events").forEach { (kind, v) -> session.events[kind] = java.util.TreeSet((v as? JsonArray).orEmpty().map { it.jsonPrimitive.long }) }
            entries("askings").forEach { (task, v) -> session.askings[task] = java.util.TreeSet((v as? JsonArray).orEmpty().map { it.jsonPrimitive.long }) }
            session.askingsToMs = json["askingsTo"]?.jsonPrimitive?.long
            entries("dropped").forEach { (task, v) -> (v as? JsonArray)?.map { it.jsonPrimitive.long }?.takeIf { it.size == 4 }?.let { n ->
                session.dropped[task] = Dropped(n[0].toInt(), n[1].toInt(), n[2], n[3])
            } }
            return session
        }
    }
}
