package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Days this phone saved under earlier settings. The history is filed by the connected sources, so reading Dexcom from the G6 app's
 * notifications instead of the login, or handing CareLink to the watch, began a new one, and every screen showed the days before as empty
 * (Livia, 2026-12-31). They are copied into the history in use, day by day; the earlier files stay as they are. Days that share time with the
 * present ones and agree come by themselves, any others only when the person says that they are theirs.
 */
internal class EarlierDays(private val context: Context) {
    /** Earlier days of one setting. [match] compares them with the history in use; [asked] is the history an answer holds for. */
    data class Group(internal val key: String, val days: List<LocalDate>, val match: FileOwner.Match, internal val asked: String) {
        val first get() = days.first(); val last get() = days.last()
    }
    data class Look(val added: Int, val waiting: List<Group>, val left: List<Group>, val failed: Boolean)

    private val history = ExerciseHistoryStore(context)
    private val prefs = context.getSharedPreferences("earlier-days", Context.MODE_PRIVATE)
    private val tracks by lazy { PhoneTracks(context) }
    /** What was joined to or left out of the history in use, each with the state it had then: days written since are looked at again. */
    private fun noted(what: String, now: String) = prefs.getStringSet("$what-$now", emptySet()).orEmpty()
    private fun note(what: String, now: String, mark: String) = prefs.edit().putStringSet("$what-$now", noted(what, now) + mark).apply()
    private fun mark(key: String) = "$key|" + Workout.digest(history.stateOf(key).toString().toByteArray()).take(16)

    /** The person said no: the days stay where they are, and More options on Export still leads to them. */
    fun leave(group: Group) { if (group.asked == history.accountKey(PhoneSettingsStore(context).load())) { note("left", group.asked, mark(group.key)); ExportDiagnostics.event(context, "earlier_days_left_out", stage = "${group.days.size} days") } }

    /** A refusal holds for the days of that setting, whatever agrees with them later, until the person adds them under More options. */
    private fun refused(key: String, now: String) = noted("left", now).any { it.startsWith("$key|") }
    private fun recall(key: String, now: String) = prefs.edit().putStringSet("left-$now", noted("left", now).filterNot { it.startsWith("$key|") }.toSet()).apply()

    /** Finds earlier days and adds those that are this person's, [allow] among them. [onDay] is told which day of how many is copied. */
    suspend fun look(allow: Set<Group> = emptySet(), onDay: (Int, Int) -> Unit = { _, _ -> }): Look? = lock.withLock { withContext(Dispatchers.IO) {
        val settings = PhoneSettingsStore(context).load(); if (settings.demo) return@withContext null
        val now = history.accountKey(settings); var here = history.days(settings).toSet()
        val groups = history.keys().filter { it != now }
        if (groups.isEmpty() && compared.put(now, FileOwner.Match.NOTHING) == null) ExportDiagnostics.event(context, "earlier_days", stage = "none, here ${words(here.sorted())}")
        if (groups.isEmpty()) return@withContext Look(0, emptyList(), emptyList(), false)
        val waiting = mutableListOf<Group>(); val out = mutableListOf<Group>(); var added = 0; var failed = false
        // Days just added may tell whose the days of another setting are, so those are compared again rather than asked about.
        val todo = ArrayDeque(groups)
        while (todo.isNotEmpty()) {
            ensureActive()
            val key = todo.removeFirst(); val mark = mark(key); if (mark in noted("joined", now)) continue
            try {
                val days = history.daysOf(key); if (days.isEmpty()) continue
                val yes = allow.any { it.key == key && it.asked == now }
                // Once while the app runs: the screen looks each time it comes to the front, and this reads every day that both have.
                val at = "$now|$mark|${noted("joined", now).size}|${here.size}"; val known = compared[at]
                val match = if (yes) FileOwner.Match.SAME else known ?: compare(key, days, now, here).also { compared[at] = it }
                val group = Group(key, days, match, now); val no = refused(key, now)
                if (yes && no) recall(key, now)
                if (match != FileOwner.Match.SAME || no && !yes) {
                    // Also when the values contradict: days are never kept from the person without a word (D64).
                    if (no) out += group else waiting += group
                    if (known == null) ExportDiagnostics.event(context, "earlier_days", stage = "${words(days)}, ${match.name.lowercase()}, here ${words(here.sorted())}")
                    continue
                }
                ExportDiagnostics.event(context, "earlier_days_adding", stage = "${words(days)}, ${if (yes) "said to be the same person" else "same person"}, here ${words(here.sorted())}")
                val rows = copy(key, days, settings, now, onDay)
                StoredDays(context).join(key, settings); HistoryImports.added()
                note("joined", now, mark); added += days.size; here = history.days(settings).toSet()
                (waiting + out).forEach { todo += it.key }; waiting.clear(); out.clear()
                ExportDiagnostics.event(context, "earlier_days_added", stage = "${days.size} days, $rows rows")
            } catch (e: CancellationException) { throw e }
            // What was copied so far stays; the group is not marked, so the next look goes on with it.
            catch (e: Exception) { failed = true; ExportDiagnostics.event(context, "earlier_days_failed", error = e) }
            catch (e: OutOfMemoryError) { failed = true; ExportDiagnostics.event(context, "earlier_days_failed", error = e) }
        }
        Look(added, waiting.sortedBy { it.match == FileOwner.Match.OTHER }, out, failed)
    } }

    private fun words(days: List<LocalDate>) = if (days.isEmpty()) "no days" else "${days.size} days ${days.first()}..${days.last()}"
    private fun time(day: LocalDate) = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    /** Every day that both have, whole history: only times and values are held, not the rows' words. */
    private fun compare(key: String, days: List<LocalDate>, now: String, here: Set<LocalDate>): FileOwner.Match {
        fun values(of: String, day: LocalDate) = history.loadOf(of, time(day), time(day) + PhoneTracks.DAY) { FileOwner.telling(it) }
            .map { ExportRow(it.timeMillis, it.source, it.kind, glucoseMgdl = it.glucoseMgdl, insulinU = it.insulinU, automatic = it.automatic) }
        return FileOwner.match(days.filter { it in here }.flatMap { values(key, it) }, here) { values(now, it) }
    }

    private suspend fun copy(key: String, days: List<LocalDate>, settings: PhoneSettings, now: String, onDay: (Int, Int) -> Unit): Int {
        var rows = 0
        days.forEachIndexed { i, day ->
            kotlin.coroutines.coroutineContext.ensureActive(); withContext(Dispatchers.Main) { onDay(i + 1, days.size) }
            check(history.accountKey(PhoneSettingsStore(context).load()) == now) { "The connected accounts changed." }
            // As the earlier history showed them: with the corrections made then, and without what the person had deleted.
            val shown = tracks.healthRowsOf(key, history.loadOf(key, time(day), time(day) + PhoneTracks.DAY), time(day), time(day) + PhoneTracks.DAY)
                .filter { it.source != ReportBody.PHONE_LOG && it.timeMillis in time(day) until time(day) + PhoneTracks.DAY }
            val kept = tracks.without(shown, now)
            history.save(kept, settings); rows += kept.size
        }
        return rows
    }

    companion object { private val lock = Mutex(); private val compared = java.util.concurrent.ConcurrentHashMap<String, FileOwner.Match>() }
}
