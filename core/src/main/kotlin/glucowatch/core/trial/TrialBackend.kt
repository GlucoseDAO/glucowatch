package glucowatch.core.trial

import glucowatch.core.HttpTransport
import glucowatch.core.UrlConnectionTransport
import java.io.IOException

/**
 * Where a trial runs: the kind of server, its address and a login that may write there. The person or the
 * trial's link gives it; the app knows no server by name. [kind] names the backend that speaks to it.
 */
data class TrialEndpoint(val url: String, val user: String, val password: String, val kind: String = TrialBackends.IOTDB) {
    override fun toString() = "TrialEndpoint(kind=$kind, url=$url, user=$user, password=redacted)"
}

/** One row of a track for the server: a time in epoch milliseconds and the series written at it. A null value is left out. */
data class TrialRow(val timeMs: Long, val values: Map<String, Double?>)

/**
 * One person's line on a trial's leaderboard for one track: how many points of their guesses were scored, the mean
 * distance of those points from what really happened, and the same for "no change" on the same points.
 */
data class TrialStanding(val person: String, val scored: Int, val meanError: Double?, val meanBaseError: Double?) {
    /** True when this person's guesses were closer than "no change" on average. */
    val beatNoChange: Boolean get() = meanError != null && meanBaseError != null && meanError < meanBaseError
}

/**
 * How much one person of a trial has done, for its host: guesses locked, how many of them have a score, the questions
 * their phone reported ([Completion]), when they last sent anything, and whether they withdrew their consent.
 */
data class TrialProgress(val person: String, val guesses: Int, val scored: Int, val completion: Completion?, val lastMs: Long?, val withdrawn: Boolean = false)

/**
 * The trial's server refused or could not be reached; the text is for the person. [refused] when the server answered
 * and would not take this one thing: others may still go through.
 */
open class TrialFailure(message: String, val refused: Boolean = false) : IOException(message)

/**
 * What a trial needs from the place its records go (docs/citizen-trials.md). The rules of a trial, what may
 * be shared and how a guess is scored, live in [TrialSession] and know nothing of any server; a backend
 * only stores and returns. Apache IoTDB is the first one ([IotdbClient]).
 *
 * Every backend keeps the same things under the same names, so analysis does not depend on the server:
 * per person and track the series of [TrialLayout] (`value`, `guess`, `guess_made`, `truth`, `error`,
 * `base_error`), and per trial its file as canonical text.
 */
interface TrialBackend {
    /** True when the server answers at the address. */
    fun reachable(): Boolean

    /**
     * Why the server, though it answers, cannot store anything now (a storage half that is not running), or null
     * when it can or this backend cannot tell. Asked by the host's test before a trial is made.
     */
    fun storageProblem(): String? = null

    /** Stores the trial file, so everyone who knows its id reads the same rules. */
    fun register(trial: TrialProtocol, nowMs: Long)

    /** The trial file kept for [trialId] (its full id or its first 12 digits), or null when there is none. */
    fun protocol(trialId: String): TrialProtocol?

    /** Writes [rows] of one track for one person of one trial. */
    fun insert(trialId: String, person: String, track: String, rows: List<TrialRow>)

    /**
     * The readings ([TrialLayout.VALUE]) one [person] of a trial sent for [track], taken at [fromMs] or later, oldest
     * first: what a participant of a streamed trial guesses, read from the host's branch.
     */
    fun readings(trialId: String, person: String, track: String, fromMs: Long): List<TrialReading>

    /**
     * Everyone's standing on [track] in the trial, best first (smallest mean error); people with nothing scored yet come
     * last. The host's own stream in a streamed trial ([TrialProtocol.HOST]) is not a player and is left out. Any login
     * that may read the trial may read this: every invitation can.
     */
    fun standings(trialId: String, track: String): List<TrialStanding>

    /**
     * How much of the trial's questions each person did, as their phone last reported it ([Completion.rows]), by
     * made-up id; a person whose phone reported nothing yet is not in it.
     */
    fun completions(trialId: String): Map<String, ReportedCompletion> = emptyMap()

    /**
     * How much each person who has sent anything has done, by made-up id; the host's own stream is left out. A streamed
     * trial's players send no readings, so [TrialProgress.lastMs] also counts the moment a guess was locked.
     */
    fun progress(trial: TrialProtocol): List<TrialProgress> = throw TrialFailure("This trial's server cannot say who has done how much")

    /** What each person of the trial has sent anything under, as (made-up id, track, question or [TrialLayout.CONSENT]). */
    fun devices(trialId: String): List<Pair<String, String>> = throw TrialFailure("This trial's server cannot export its results")

    /**
     * Up to [limit] rows of one [device] of a person ([devices]) later than [afterMs] (null: from the first), oldest
     * first, each with the series it holds ([TrialExport.SERIES]). Fewer rows than [limit] means there are no more.
     */
    fun rows(trialId: String, person: String, device: String, afterMs: Long?, limit: Int): List<TrialRow> = throw TrialFailure("This trial's server cannot export its results")

    /** The made-up ids of the people who have sent something to the trial so far. */
    fun participants(trialId: String): Set<String>

    /**
     * A host's step: makes a login for one invited [person] that may write only into that person's branch
     * of [trial] and read the rest of it, and returns the endpoint with that login. Needs a login that may
     * create others; a [TrialFailure] says so when this one may not.
     */
    fun invite(trial: TrialProtocol, person: String, password: String): TrialEndpoint

    /**
     * Marks an invitation as taken by this phone ([device], a random token the phone keeps; the server gets only a
     * mark made from it, another one in every trial) and says whether
     * this phone holds it: the first phone to claim an invitation does, a second one does not. It guards
     * against one string used on two phones by mistake, not against a person who means to cheat.
     */
    fun claim(trialId: String, person: String, device: String, nowMs: Long): Boolean
}

/** The backends this build of the app can speak to. A link names one by its kind; no name means IoTDB. */
object TrialBackends {
    const val IOTDB = "iotdb"
    private val KIND = Regex("^[a-z0-9_-]{1,24}$")

    /** A kind as a link may name it: lower-case letters, digits, _ and -. Null for anything else. */
    fun kind(text: String?): String? = when {
        text.isNullOrBlank() -> IOTDB
        else -> text.trim().lowercase().takeIf { KIND.matches(it) }
    }

    fun knows(kind: String): Boolean = kind == IOTDB

    /** The backend for [endpoint], or a [TrialFailure] that says this app does not know its kind. */
    fun open(endpoint: TrialEndpoint, transport: HttpTransport = UrlConnectionTransport(8_000, 15_000)): TrialBackend = when (endpoint.kind) {
        IOTDB -> IotdbClient(endpoint, transport)
        else -> throw TrialFailure("This trial runs on \"${endpoint.kind}\", which this version of the app does not know. Update the app.")
    }
}
