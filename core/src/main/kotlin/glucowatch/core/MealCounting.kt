package glucowatch.core

import kotlin.math.abs

/**
 * Where a meal's carbohydrates were written down. A person may enter one meal in two places: an estimate from a
 * photo on the phone, and the amount the pump was told so it could dose. [place] says which belong together: the
 * phone's two ways of logging are one place, so two phone entries are always two meals (a meal and a snack).
 */
enum class MealSource(val place: String, val label: String) {
    PHONE_MANUAL("phone", "GlucoPhone · Manual"),
    PHONE_PHOTO("phone", "GlucoPhone · Photo"),
    PUMP("pump", "Pump · CareLink"),
    NIGHTSCOUT("nightscout", "Nightscout / Nocturne"),
    SENSOR_CSV("sensor", "Sensor app · Clarity"),
}

/**
 * Which record an entry is: its [id] means something only inside its [source] and the [account] it was read under
 * (the source's account key; empty for the phone's own log). Two sources that hand out the same id are two records.
 */
data class MealKey(val source: MealSource, val account: String, val id: String)

/**
 * One written entry, kept as it was written. A source may hand the same record over again, or changed: the entry
 * with the highest [revision] is the record as it stands, and an amount of zero there means it was taken back.
 * [copyOf] is set only when the source itself says this entry repeats another place's record (a pump event a
 * Nightscout site uploaded under the pump's own id); nearness in time never sets it.
 */
data class MealEntry(
    val id: String,
    val source: MealSource,
    val timeMillis: Long,
    val carbs: Double,
    val account: String = "",
    val revision: Long = 0,
    val copyOf: MealKey? = null,
) {
    val key: MealKey get() = MealKey(source, account, id)
}

/** How a person takes insulin: it suggests where their meals are most likely written, and decides nothing by itself. */
enum class InsulinSetup(val label: String, val usualLog: MealSource) {
    LOOP("Automated loop", MealSource.NIGHTSCOUT),
    PUMP("Pump without a loop", MealSource.PUMP),
    PENS("Insulin pens", MealSource.PHONE_PHOTO),
    OTHER("Other or no insulin", MealSource.PHONE_PHOTO),
}

enum class CountingRule(val label: String) { LARGER("Use the larger amount"), MAIN_LOG("Prefer my main log") }

/**
 * A person's answer, given once in Settings (D41): how they take insulin, the log they use most, any other places
 * they also write carbohydrates, and one rule for a meal written in two places. Without one, only the phone's own
 * log counts, as before.
 */
data class MealProfile(
    val setup: InsulinSetup = InsulinSetup.OTHER,
    val main: MealSource = MealSource.PHONE_PHOTO,
    val also: Set<MealSource> = setOf(MealSource.PHONE_MANUAL),
    val rule: CountingRule = CountingRule.LARGER,
) {
    val sources: Set<MealSource> get() = also + main
}

/** How sure it is that a counted meal's entries are one meal. Listed from surest to least sure. */
enum class MealMatch {
    /** One entry: nothing was joined. */
    SINGLE,

    /** The person said so in history. */
    PERSON,

    /** The source says one entry repeats the other. */
    LINKED,

    /** Only close in time: a guess, shown as one in history, where the person can part the entries. */
    NEAR,
}

/**
 * What a person corrected in history, never asked for meal by meal: groups of records that are [separate] meals
 * although they lie close together (one group per "These were separate meals", holding every entry of the meal
 * that was parted, so that it can be taken back whole), and pairs that are the [same] meal although nothing else
 * says so. The person's word stands over a source's link and over nearness; where both name two records, separate
 * wins.
 */
data class MealCorrections(val separate: Set<Set<MealKey>> = emptySet(), val same: Set<Set<MealKey>> = emptySet()) {
    /** Whether the person said these two records are separate meals. */
    fun parted(a: MealKey, b: MealKey): Boolean = a != b && separate.any { a in it && b in it }

    /** Whether [key] is in something the person parted. */
    fun parted(key: MealKey): Boolean = separate.any { key in it }

    /** The entries of one meal, parted: one group, and no earlier word that two of them are the same meal. */
    fun split(meal: Collection<MealKey>): MealCorrections {
        val keys = meal.toSet()
        return if (keys.size < 2) this else copy(separate = separate + setOf(keys), same = same.filterNot { keys.containsAll(it) }.toSet())
    }

    /** Takes back, whole, every parting [key] is in, from whichever of its entries the person does it. Others stay. */
    fun rejoined(key: MealKey): MealCorrections = copy(separate = separate.filterNot { key in it }.toSet())
}

/**
 * One meal as it is counted: [counted] gives the amount, [entries] are every original in the order of time, [match]
 * says how sure the joining is (the least sure step that built the meal), [why] says the amount in words.
 */
data class CountedMeal(
    val timeMillis: Long,
    val counted: MealEntry,
    val entries: List<MealEntry>,
    val match: MealMatch,
    val why: String,
) {
    val carbs: Double get() = counted.carbs
}

object MealCounting {
    /** Entries of two places this close together are taken for one meal, unless the person said otherwise. */
    const val SAME_MEAL_MS = 15 * 60_000L

    /**
     * How long after a meal logged on the phone a pump entry may still be that meal's bolus. Without a loop a person
     * may photograph a meal and bolus 30 to 60 minutes later, telling the pump the carbohydrates still on board, which
     * the pump then reports as a meal of its own (Livia, 2026-12-26). Only in that order: a pump entry before the
     * phone's, or two other places, keep [SAME_MEAL_MS].
     */
    const val LATE_BOLUS_MS = 2 * 60 * 60_000L

    /** Whether two entries are close enough in time to be guessed one meal: [SAME_MEAL_MS], or [LATE_BOLUS_MS]. */
    private fun near(a: MealEntry, b: MealEntry): Boolean {
        val (first, second) = if (ORDER.compare(a, b) <= 0) a to b else b to a
        val window = if (first.source.place == "phone" && second.source == MealSource.PUMP) LATE_BOLUS_MS else SAME_MEAL_MS
        return second.timeMillis - first.timeMillis <= window
    }

    /** One order for everything, so that neither the order of a list nor an equal time decides a result. */
    private val ORDER = compareBy<MealEntry>({ it.timeMillis }, { it.source.ordinal }, { it.account }, { it.id })

    /** Two entries that may be one meal: how far [apart] in time, and how [unlike] in amount (0 is the same amount). */
    private class Candidate(val a: MealEntry, val b: MealEntry, val match: MealMatch) {
        val apart = abs(a.timeMillis - b.timeMillis)
        val unlike = abs(a.carbs - b.carbs) / maxOf(a.carbs, b.carbs)
    }

    private class Group(first: MealEntry) {
        val entries = mutableListOf(first)
        var match = MealMatch.SINGLE
    }

    private val LINK = compareBy<MealKey>({ it.source.ordinal }, { it.account }, { it.id })

    /**
     * Which of one record's entries stands: the highest revision. Entries alike in revision, time and amount are the
     * same writing handed over again, and the one that carries a link is kept; of two different links, one fixed one.
     */
    private val STANDING = compareBy<MealEntry> { it.revision }.then(ORDER).thenBy { it.carbs }
        .thenBy { it.copyOf != null }.thenBy(nullsFirst(LINK.reversed())) { it.copyOf }

    /**
     * The records in [entries] as they stand at [now]: of the profile's sources only, one per [MealKey], without
     * those taken back. Nothing timed after [now] is read, a later revision included: a correction timed four
     * minutes ahead neither changes nor hides the record until its time comes. Of what is left the highest revision
     * stands; an amount that is no number is no revision, so the one before it stands.
     */
    fun current(entries: List<MealEntry>, profile: MealProfile, now: Long): List<MealEntry> =
        entries.filter { it.source in profile.sources && it.carbs.isFinite() && it.timeMillis <= now }
            .groupBy { it.key }.values
            .map { revisions -> revisions.maxWith(STANDING) }
            .filter { it.carbs > 0 }
            .sortedWith(ORDER)

    /**
     * The meals written down up to [now], each counted once. Entries are read as [current] gives them. Two entries
     * can be one meal only when they come from different places, and a meal holds at most one entry of a place: two
     * phone entries are always two meals. Entries are joined, surest first:
     *
     * 1. the person said in history that they are the same meal ([MealCorrections.same]);
     * 2. the source says one repeats the other ([MealEntry.copyOf]);
     * 3. they lie within [SAME_MEAL_MS] of each other, or a pump entry follows a phone entry by up to [LATE_BOLUS_MS]. This is a guess, and the meal says so ([MealMatch.NEAR]).
     *    Where one entry has several partners to choose from (a meal and a snack on the phone, one amount on the
     *    pump), the partner nearest in amount is taken, then the nearest in time.
     *
     * A pair the person called separate is never in one meal. Every original stays in the result, and the result
     * does not depend on the order of [entries].
     */
    fun count(
        entries: List<MealEntry>,
        profile: MealProfile,
        now: Long,
        corrections: MealCorrections = MealCorrections(),
    ): List<CountedMeal> {
        val records = current(entries, profile, now)
        val byKey = records.associateBy { it.key }
        fun parted(a: MealEntry, b: MealEntry) = corrections.parted(a.key, b.key)

        val pairs = mutableListOf<Candidate>()
        fun pair(a: MealEntry?, b: MealEntry?, match: MealMatch) {
            if (a == null || b == null || a.source.place == b.source.place || parted(a, b)) return
            pairs += if (ORDER.compare(a, b) <= 0) Candidate(a, b, match) else Candidate(b, a, match)
        }
        for (same in corrections.same) if (same.size == 2) pair(byKey[same.first()], byKey[same.last()], MealMatch.PERSON)
        for (entry in records) entry.copyOf?.let { pair(entry, byKey[it], MealMatch.LINKED) }
        for ((i, a) in records.withIndex()) {
            for (b in records.subList(i + 1, records.size)) {
                if (b.timeMillis - a.timeMillis > maxOf(SAME_MEAL_MS, LATE_BOLUS_MS)) break
                if (near(a, b)) pair(a, b, MealMatch.NEAR)
            }
        }
        pairs.sortWith(
            compareBy<Candidate>({ it.match }, { it.unlike }, { it.apart })
                .thenBy(ORDER) { it.a }.thenBy(ORDER) { it.b },
        )

        val groupOf = records.associateWith { Group(it) }.toMutableMap()
        for (p in pairs) {
            val one = groupOf.getValue(p.a)
            val other = groupOf.getValue(p.b)
            if (one === other) continue
            val fits = one.entries.all { a ->
                other.entries.all { b ->
                    a.source.place != b.source.place && !parted(a, b) &&
                        (p.match != MealMatch.NEAR || near(a, b))
                }
            }
            if (!fits) continue
            one.match = maxOf(p.match, one.match, other.match)
            one.entries += other.entries
            other.entries.forEach { groupOf[it] = one }
        }

        return records.map { groupOf.getValue(it) }.distinct().map { group ->
            val originals = group.entries.sortedWith(ORDER)
            val main = originals.firstOrNull { it.source == profile.main }
            val counted = when {
                profile.rule == CountingRule.MAIN_LOG && main != null -> main
                else -> originals.sortedByDescending { it.source == profile.main }.maxBy { it.carbs }
            }
            val why = when {
                originals.size == 1 -> "One entry"
                profile.rule == CountingRule.MAIN_LOG && main != null -> "Counted · Main log"
                else -> "Counted · Larger amount"
            }
            CountedMeal(originals.first().timeMillis, counted, originals, group.match, why)
        }.sortedWith(compareBy<CountedMeal> { it.timeMillis }.thenBy(ORDER) { it.entries.first() })
    }

    /**
     * Carbohydrates on board at [now] from the meals counted up to [now], by the plain rule of [LoggedCarbs]. It
     * counts for itself, so that a caller cannot hand it meals counted at another moment.
     */
    fun onBoard(
        entries: List<MealEntry>,
        profile: MealProfile,
        now: Long,
        corrections: MealCorrections = MealCorrections(),
    ): Double? = LoggedCarbs.onBoard(count(entries, profile, now, corrections).map { Treatment(it.timeMillis, carbs = it.carbs) }, now)
}

/**
 * Meal entries made from what the phone already holds. None of these places hands out an id of its own that the
 * phone keeps, so an entry's id is its time in milliseconds: the phone's log already names its entries so, and a
 * source's entry read again, live or from stored history, is the same record. Two entries of one source in the
 * same millisecond are therefore one record, and an entry whose time was changed at its source is a new one.
 */
object MealGathering {
    /** An entry of the phone's own log; [fromPhoto] when it has a picture or began as a model's estimate. */
    fun phone(timeMillis: Long, carbs: Double, fromPhoto: Boolean) =
        MealEntry(timeMillis.toString(), if (fromPhoto) MealSource.PHONE_PHOTO else MealSource.PHONE_MANUAL, timeMillis, carbs)

    /** The carbohydrate entries among a source's [treatments], read under [account] (the source's account key). */
    fun source(source: MealSource, account: String, treatments: List<Treatment>): List<MealEntry> =
        treatments.filter { it.carbs > 0 }.map { MealEntry(it.timeMillis.toString(), source, it.timeMillis, it.carbs, account) }

    /** Which place a stored row's source is, or null for one that carries no meals (a sensor's own readings). */
    fun place(rowSource: String): MealSource? = when (rowSource) {
        ExportRow.SOURCE_CARELINK -> MealSource.PUMP
        ExportRow.SOURCE_DEXCOM_CLARITY -> MealSource.SENSOR_CSV
        "nightscout" -> MealSource.NIGHTSCOUT
        else -> null
    }

    /** The meals among stored history [rows]; [account] gives the account key a place's rows were read under. */
    fun stored(rows: List<ExportRow>, account: (MealSource) -> String): List<MealEntry> = rows.mapNotNull { row ->
        val source = place(row.source) ?: return@mapNotNull null
        val carbs = row.carbsG?.takeIf { row.kind == ExportRow.KIND_MEAL } ?: return@mapNotNull null
        MealEntry(row.timeMillis.toString(), source, row.timeMillis, carbs, account(source))
    }

    /**
     * [live] entries and [stored] ones as one list, the live cache having the last word where it was refreshed:
     * a stored entry of a place is left out when its time lies in an interval that place's account was refreshed
     * for ([refreshed]), since the cache then says what the source holds there now. So an amount corrected at its
     * source, or an entry removed there, no longer comes back from stored history, also offline after the refresh.
     * Stored entries outside those intervals, and those of places with no live cache (an imported file), stay.
     */
    fun merged(live: List<MealEntry>, stored: List<MealEntry>, refreshed: Map<MealSource, List<LongRange>>): List<MealEntry> =
        live + stored.filter { entry -> refreshed[entry.source].orEmpty().none { entry.timeMillis in it } }
}

/** A person's meal profile and corrections as text, for the phone's private settings. Unknown text reads as nothing. */
object MealFormat {
    private const val FIELD = '\u001f'
    private const val KEY = '\u001e'

    fun encode(profile: MealProfile): String =
        listOf(profile.setup.name, profile.main.name, profile.also.map { it.name }.sorted().joinToString(","), profile.rule.name).joinToString("|")

    fun decodeProfile(text: String?): MealProfile? = runCatching {
        val (setup, main, also, rule) = text!!.split('|')
        MealProfile(InsulinSetup.valueOf(setup), MealSource.valueOf(main),
            also.split(',').filter { it.isNotEmpty() }.map(MealSource::valueOf).toSet() - MealSource.valueOf(main), CountingRule.valueOf(rule))
    }.getOrNull()

    private fun key(key: MealKey) = listOf(key.source.name, key.account, key.id).joinToString(FIELD.toString())
    private fun key(text: String): MealKey = text.split(FIELD).let { (source, account, id) -> MealKey(MealSource.valueOf(source), account, id) }
    private fun groups(groups: Set<Set<MealKey>>) = groups.filter { it.size >= 2 }.map { group -> group.map(::key).sorted().joinToString(KEY.toString()) }.sorted()

    /** One line per group, "s" for separate (two records or more) and "j" for joined (the same meal, two records). */
    fun encode(corrections: MealCorrections): String =
        (groups(corrections.separate).map { "s$KEY$it" } + groups(corrections.same.filter { it.size == 2 }.toSet()).map { "j$KEY$it" }).joinToString("\n")

    fun decodeCorrections(text: String?): MealCorrections {
        val separate = mutableSetOf<Set<MealKey>>()
        val same = mutableSetOf<Set<MealKey>>()
        text.orEmpty().lines().forEach { line ->
            runCatching {
                val parts = line.split(KEY)
                val group = parts.drop(1).map(::key).toSet()
                if (parts[0] == "s" && group.size >= 2) separate += group else if (parts[0] == "j" && group.size == 2) same += group
            }
        }
        return MealCorrections(separate, same)
    }
}

/**
 * Meals read from stored history for one account, kept a few minutes so that a screen need not read the files at
 * every redraw. It belongs to one [key] (the complete history key: the accounts in use): asked under another key
 * it holds nothing, starts over, and refuses what a read begun under the old key brings back late.
 */
class StoredMealCache(private val maxAgeMs: Long = 5 * 60_000L) {
    private var key: String? = null
    private var readAt = 0L
    private var held: List<MealEntry> = emptyList()

    /** What is held for [key]; nothing when the account changed since it was read. */
    fun meals(key: String): List<MealEntry> = if (key == this.key) held else emptyList()

    /** Whether a read for [key] should start at [now]; saying yes notes it as started, and a new key empties the cache. */
    fun due(key: String, now: Long): Boolean {
        if (key != this.key) { this.key = key; held = emptyList(); readAt = now; return true }
        if (now - readAt < maxAgeMs) return false
        readAt = now
        return true
    }

    /** Takes what a read begun under [key] found. False, and nothing kept, when the account changed meanwhile or nothing differs. */
    fun put(key: String, fresh: List<MealEntry>): Boolean {
        if (key != this.key || fresh == held) return false
        held = fresh
        return true
    }
}
