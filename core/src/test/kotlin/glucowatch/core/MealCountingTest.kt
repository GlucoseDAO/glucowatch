package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MealCountingTest {
    private val min = 60_000L
    private val later = 60 * min
    private val both = MealProfile(InsulinSetup.PUMP, MealSource.PUMP, setOf(MealSource.PHONE_PHOTO, MealSource.PHONE_MANUAL), CountingRule.LARGER)
    private val photo = MealEntry("p1", MealSource.PHONE_PHOTO, 0, 37.0)
    private val pump = MealEntry("c1", MealSource.PUMP, 4 * min, 70.0, account = "pump-a")
    private fun snack(minute: Long) = MealEntry("p2", MealSource.PHONE_MANUAL, minute * min, 20.0)
    private fun carbs(entries: List<MealEntry>, profile: MealProfile = both, now: Long = later, corrections: MealCorrections = MealCorrections()) =
        MealCounting.count(entries, profile, now, corrections).map { it.carbs }

    @Test
    fun `a photo estimate and the pump's entry for the same meal count once, at the larger amount`() {
        val meal = MealCounting.count(listOf(photo, pump), both, later).single()
        assertEquals(70.0, meal.carbs)
        assertEquals(listOf(photo, pump), meal.entries)
        assertEquals("Counted · Larger amount", meal.why)
        assertEquals(MealMatch.NEAR, meal.match, "joined by time alone is a guess, and says so")
    }

    @Test
    fun `prefer my main log takes the main log's amount even when it is smaller`() {
        val phoneFirst = both.copy(main = MealSource.PHONE_PHOTO, also = setOf(MealSource.PUMP), rule = CountingRule.MAIN_LOG)
        assertEquals(listOf(37.0), carbs(listOf(photo, pump), phoneFirst))
    }

    @Test
    fun `a snack on the phone stays its own meal wherever it falls beside the meal's two entries`() {
        for (minute in listOf(2L, 6L)) {
            val entries = listOf(photo, snack(minute), pump)
            for (order in listOf(entries, entries.reversed(), listOf(pump, photo, snack(minute)))) {
                assertEquals(90.0, carbs(order).sum(), "snack at minute $minute, order ${order.map { it.id }}")
            }
        }
        val meals = MealCounting.count(listOf(photo, snack(2), pump), both, later)
        assertEquals(listOf(listOf("p1", "c1"), listOf("p2")), meals.map { meal -> meal.entries.map { it.id } })
    }

    @Test
    fun `entries of one moment give the same meals in any order of the list`() {
        val entries = listOf(photo, snack(0), pump.copy(timeMillis = 0))
        val expected = MealCounting.count(entries, both, later)
        assertEquals(setOf(70.0, 20.0), expected.map { it.carbs }.toSet())
        assertEquals(listOf(listOf("p2"), listOf("p1", "c1")), expected.map { meal -> meal.entries.map { it.id } })
        assertEquals(expected, MealCounting.count(entries.reversed(), both, later))
        assertEquals(expected, MealCounting.count(listOf(entries[1], entries[2], entries[0]), both, later))
    }

    @Test
    fun `a pump entry near a lone phone snack is a guess the person can part in history`() {
        val guessed = MealCounting.count(listOf(snack(2), pump), both, later).single()
        assertEquals(70.0, guessed.carbs)
        assertEquals(MealMatch.NEAR, guessed.match)
        assertEquals(listOf(snack(2), pump), guessed.entries, "the snack is kept as an original")
        val parted = MealCorrections(separate = setOf(setOf(snack(2).key, pump.key)))
        assertEquals(listOf(20.0, 70.0), carbs(listOf(snack(2), pump), corrections = parted))
    }

    @Test
    fun `a source's own link joins a copy for certain, also far apart in time`() {
        val all = both.copy(also = both.also + MealSource.NIGHTSCOUT)
        val uploaded = MealEntry("n9", MealSource.NIGHTSCOUT, 40 * min, 70.0, account = "site", copyOf = pump.key)
        val meal = MealCounting.count(listOf(uploaded, pump), all, later).single()
        assertEquals(70.0, meal.carbs)
        assertEquals(MealMatch.LINKED, meal.match)
    }

    @Test
    fun `the person's word joins two entries nothing else joins, and parts two a source links`() {
        val far = pump.copy(timeMillis = 30 * min)
        val same = MealCorrections(same = setOf(setOf(photo.key, far.key)))
        assertEquals(MealMatch.PERSON, MealCounting.count(listOf(photo, far), both, later, same).single().match)
        val linked = photo.copy(copyOf = pump.key)
        val parted = MealCorrections(separate = setOf(setOf(photo.key, pump.key)))
        assertEquals(listOf(37.0, 70.0), carbs(listOf(linked, pump), corrections = parted))
    }

    @Test
    fun `entries more than a quarter of an hour apart are two meals, save a pump bolus after a phone meal (D50)`() =
        assertEquals(2, carbs(listOf(pump.copy(timeMillis = 0), photo.copy(timeMillis = 16 * min))).size)

    @Test
    fun `a source the profile leaves out is not read`() =
        assertEquals(listOf(37.0), carbs(listOf(photo, pump), MealProfile()))

    @Test
    fun `the same record handed over twice is one entry`() {
        assertEquals(listOf(70.0), carbs(listOf(pump, pump)))
        assertEquals(listOf(70.0), carbs(listOf(photo, pump, pump.copy())))
    }

    @Test
    fun `a record's latest revision stands, and a revision of zero takes it back`() {
        assertEquals(listOf(55.0), carbs(listOf(pump.copy(carbs = 55.0, revision = 2), pump.copy(revision = 1))))
        assertEquals(emptyList(), carbs(listOf(pump, pump.copy(carbs = 0.0, revision = 1))))
    }

    @Test
    fun `an amount that is no number is refused, and the revision before it stands`() {
        for (broken in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            assertEquals(listOf(37.0), carbs(listOf(photo, pump.copy(carbs = broken))), "$broken")
            assertEquals(listOf(70.0), carbs(listOf(pump, pump.copy(carbs = broken, revision = 1))), "$broken")
        }
        assertEquals(emptyList(), carbs(listOf(pump.copy(carbs = -5.0))))
    }

    @Test
    fun `the same id in another source or account is another record`() {
        val otherPump = pump.copy(account = "pump-b", timeMillis = 40 * min)
        assertEquals(listOf(70.0, 70.0), carbs(listOf(pump, otherPump)))

        // Nightscout reuses the pump's id "c1". Parting the photo from the pump's record says nothing of Nightscout's.
        val phoneAndSite = MealProfile(InsulinSetup.LOOP, MealSource.NIGHTSCOUT, setOf(MealSource.PHONE_PHOTO))
        val site = MealEntry("c1", MealSource.NIGHTSCOUT, 4 * min, 70.0, account = "site")
        val partedFromPump = MealCorrections(separate = setOf(setOf(photo.key, pump.key)))
        assertEquals(listOf(70.0), carbs(listOf(photo, site), phoneAndSite, corrections = partedFromPump))
        val partedFromSite = MealCorrections(separate = setOf(setOf(photo.key, site.key)))
        assertEquals(listOf(37.0, 70.0), carbs(listOf(photo, site), phoneAndSite, corrections = partedFromSite))
    }

    @Test
    fun `an entry timed ahead changes nothing until its time comes`() {
        val entries = listOf(photo, pump)
        for (now in listOf(0L, 4 * min - 1)) {
            val meal = MealCounting.count(entries, both, now).single()
            assertEquals(37.0, meal.carbs, "at $now")
            assertEquals(listOf(photo), meal.entries)
            assertEquals(MealMatch.SINGLE, meal.match)
        }
        assertEquals(37.0, MealCounting.onBoard(entries, both, 0))
        assertEquals(37.0 * (1 - (4 * min - 1) / (180.0 * min)), MealCounting.onBoard(entries, both, 4 * min - 1)!!, 1e-9)
        for (now in listOf(4 * min, 5 * min)) assertEquals(listOf(70.0), carbs(entries, now = now), "at $now")
        assertEquals(70.0 * (1 - 4.0 / 180), MealCounting.onBoard(entries, both, 4 * min)!!, 1e-9)
    }

    @Test
    fun `a revision timed ahead neither changes nor hides the record before its time`() {
        val first = MealEntry("p1", MealSource.PHONE_PHOTO, 0, 37.0)
        for ((amount, after) in listOf(49.0 to listOf(49.0), 0.0 to emptyList())) {
            val entries = listOf(first.copy(timeMillis = 4 * min, carbs = amount, revision = 1), first)
            for (order in listOf(entries, entries.reversed())) {
                assertEquals(listOf(37.0), carbs(order, now = 4 * min - 1), "correction to $amount, just before")
                assertEquals(after, carbs(order, now = 4 * min), "correction to $amount, at its time")
            }
        }
    }

    @Test
    fun `a record handed over with and without its link keeps the link, in any order`() {
        val all = both.copy(also = both.also + MealSource.NIGHTSCOUT)
        val bare = MealEntry("n9", MealSource.NIGHTSCOUT, 44 * min, 70.0, account = "site")
        val linked = bare.copy(copyOf = pump.key)
        val rows = listOf(pump, bare, linked)
        val orders = listOf(listOf(0, 1, 2), listOf(0, 2, 1), listOf(1, 0, 2), listOf(1, 2, 0), listOf(2, 0, 1), listOf(2, 1, 0))
        for (order in orders) {
            val meal = MealCounting.count(order.map { rows[it] }, all, later).single()
            assertEquals(70.0, meal.carbs, "$order")
            assertEquals(MealMatch.LINKED, meal.match, "$order")
        }
    }

    @Test
    fun `two different links on one record resolve to the same one in any order`() {
        val all = both.copy(also = both.also + MealSource.NIGHTSCOUT)
        val otherPump = pump.copy(id = "c2", timeMillis = 6 * min, carbs = 30.0)
        val site = MealEntry("n9", MealSource.NIGHTSCOUT, 44 * min, 70.0, account = "site")
        val rows = listOf(site.copy(copyOf = pump.key), site.copy(copyOf = otherPump.key), pump, otherPump)
        val expected = MealCounting.count(rows, all, later)
        assertEquals(listOf(listOf("c1", "n9"), listOf("c2")), expected.map { meal -> meal.entries.map { it.id } })
        assertEquals(expected, MealCounting.count(rows.reversed(), all, later))
        assertEquals(expected, MealCounting.count(listOf(rows[1], rows[3], rows[0], rows[2]), all, later))
    }

    @Test
    fun `nothing written yet gives no carbs on board`() =
        assertNull(MealCounting.onBoard(listOf(pump), both, 0))

    @Test
    fun `entries are gathered from the phone's log, a source's treatments and stored rows as the same records`() {
        assertEquals(MealSource.PHONE_PHOTO, MealGathering.phone(5, 37.0, fromPhoto = true).source)
        assertEquals(MealKey(MealSource.PHONE_MANUAL, "", "5"), MealGathering.phone(5, 20.0, fromPhoto = false).key)
        val live = MealGathering.source(MealSource.PUMP, "carelink:a", listOf(Treatment(4 * min, carbs = 70.0), Treatment(5 * min, insulin = 2.0)))
        assertEquals(listOf(MealEntry("240000", MealSource.PUMP, 4 * min, 70.0, "carelink:a")), live)
        val rows = listOf(
            ExportRow(4 * min, ExportRow.SOURCE_CARELINK, ExportRow.KIND_MEAL, carbsG = 70.0),
            ExportRow(40 * min, ExportRow.SOURCE_DEXCOM_CLARITY, ExportRow.KIND_MEAL, carbsG = 12.0),
            ExportRow(9 * min, ExportRow.SOURCE_DEXCOM_SHARE, ExportRow.KIND_GLUCOSE, glucoseMgdl = 110),
            ExportRow(9 * min, ExportRow.SOURCE_CARELINK, ExportRow.KIND_BOLUS, insulinU = 3.0),
        )
        val stored = MealGathering.stored(rows) { if (it == MealSource.PUMP) "carelink:a" else "clarity" }
        assertEquals(listOf(MealSource.PUMP, MealSource.SENSOR_CSV), stored.map { it.source })
        // The pump's meal read live and again from stored history is one record, counted once.
        val all = both.copy(also = both.also + MealSource.SENSOR_CSV)
        assertEquals(listOf(70.0, 12.0), carbs(live + stored + photo, all))
    }

    @Test
    fun `a profile and corrections come back from their text as they went in`() {
        val profile = MealProfile(InsulinSetup.LOOP, MealSource.NIGHTSCOUT, setOf(MealSource.PHONE_PHOTO, MealSource.SENSOR_CSV), CountingRule.MAIN_LOG)
        assertEquals(profile, MealFormat.decodeProfile(MealFormat.encode(profile)))
        assertEquals(MealProfile(main = MealSource.PUMP, also = emptySet()), MealFormat.decodeProfile(MealFormat.encode(MealProfile(main = MealSource.PUMP, also = emptySet()))))
        assertNull(MealFormat.decodeProfile(null))
        assertNull(MealFormat.decodeProfile("LOOP|NOWHERE||LARGER"))
        val site = MealKey(MealSource.NIGHTSCOUT, "nightscout:https://example.org:V1", "240000")
        val corrections = MealCorrections(separate = setOf(setOf(photo.key, pump.key)), same = setOf(setOf(photo.key, site)))
        assertEquals(corrections, MealFormat.decodeCorrections(MealFormat.encode(corrections)))
        assertEquals(MealCorrections(), MealFormat.decodeCorrections("nonsense\n\n"))
        assertEquals(MealCorrections(), MealFormat.decodeCorrections(null))
    }

    @Test
    fun `a meal of three places parted and joined again from any entry is one meal again, also after a reload`() {
        val all = both.copy(also = both.also + MealSource.NIGHTSCOUT)
        val site = MealEntry("n1", MealSource.NIGHTSCOUT, 0, 70.0, account = "site")
        val three = listOf(photo, pump.copy(timeMillis = 0), site)
        val keys = three.map { it.key }
        assertEquals(listOf(70.0), carbs(three, all))
        val unrelated = setOf(MealKey(MealSource.PHONE_PHOTO, "", "x"), MealKey(MealSource.PUMP, "pump-a", "y"))
        val before = MealCorrections(separate = setOf(unrelated), same = setOf(setOf(keys[0], keys[1])))
        val split = before.split(keys)
        assertEquals(177.0, carbs(three, all, corrections = split).sum())
        assertEquals(emptySet(), split.same, "a parting takes back an earlier 'same meal' among its entries")
        for (key in keys) {
            for (corrections in listOf(split, MealFormat.decodeCorrections(MealFormat.encode(split)))) {
                val undone = corrections.rejoined(key)
                assertEquals(listOf(70.0), carbs(three, all, corrections = undone), "undone from ${key.source}")
                assertEquals(setOf(unrelated), undone.separate, "another correction stays")
            }
        }
        assertEquals(split, MealFormat.decodeCorrections(MealFormat.encode(split)))
        assertEquals(before, before.split(listOf(keys[0])), "one entry is nothing to part")
    }

    @Test
    fun `stored meals of one account are never shown under another, nor written by a late read`() {
        val cache = StoredMealCache(maxAgeMs = 5 * min)
        val meal = listOf(MealEntry("1", MealSource.PUMP, 0, 72.0, "carelink:a"))
        assertEquals(true, cache.due("a", 0))
        assertEquals(false, cache.due("a", 1 * min), "one read at a time within the age")
        assertEquals(true, cache.put("a", meal))
        assertEquals(false, cache.put("a", meal), "nothing new, nothing to redraw")
        assertEquals(meal, cache.meals("a"))
        // The person switches to account B one minute later: nothing of A is shown, and a read starts at once.
        assertEquals(emptyList(), cache.meals("b"))
        assertEquals(true, cache.due("b", 1 * min))
        assertEquals(emptyList(), cache.meals("a"), "A's meals are gone, not kept for a switch back")
        // A read begun under A ends only now: it is refused.
        assertEquals(false, cache.put("a", meal))
        assertEquals(emptyList(), cache.meals("b"))
        assertEquals(true, cache.put("b", emptyList<MealEntry>() + MealEntry("2", MealSource.PUMP, 0, 10.0, "carelink:b")))
        assertEquals(true, cache.due("b", 7 * min))
    }

    @Test
    fun `an amount corrected or removed at its source does not come back from stored history`() {
        val site = MealProfile(InsulinSetup.LOOP, MealSource.NIGHTSCOUT, emptySet())
        fun at(minute: Long, grams: Double) = MealGathering.source(MealSource.NIGHTSCOUT, "site", listOf(Treatment(minute * min, carbs = grams)))
        // History kept the 70 g the site first gave; the site now says 37 g at the same time.
        val stored = at(4, 70.0) + at(-300, 55.0)
        val refreshed = mapOf(MealSource.NIGHTSCOUT to listOf(-120 * min..10 * min))
        assertEquals(listOf(55.0, 37.0), carbs(MealGathering.merged(at(4, 37.0), stored, refreshed), site))
        assertEquals(37.0 * (1 - 6.0 / 180), MealCounting.onBoard(MealGathering.merged(at(4, 37.0), stored, refreshed), site, 10 * min)!!, 1e-9)
        // Then the site removes the entry: nothing is left of it; the older row outside the interval stays.
        assertEquals(listOf(55.0), carbs(MealGathering.merged(emptyList(), stored, refreshed), site))
        assertNull(MealCounting.onBoard(MealGathering.merged(emptyList(), stored.take(1), refreshed), site, 10 * min))
        // A raised amount, and an imported file of a place with no live cache, are untouched by it.
        assertEquals(listOf(55.0, 90.0), carbs(MealGathering.merged(at(4, 90.0), stored, refreshed), site))
        val file = listOf(MealEntry("240000", MealSource.SENSOR_CSV, 4 * min, 12.0, "clarity"))
        assertEquals(file, MealGathering.merged(emptyList(), file, refreshed))
        // With no refresh known, stored history is all there is.
        assertEquals(listOf(55.0, 70.0), carbs(MealGathering.merged(emptyList(), stored, emptyMap()), site))
    }

    // A bolus given 30 to 60 minutes after a photographed meal, with the carbs still on board told to the pump
    // (Livia, 2026-12-26): the pump's entry is that meal's, not a second meal.
    private fun lateBolus(minute: Long, carbs: Double = 20.0) = MealEntry("c9", MealSource.PUMP, minute * min, carbs, account = "pump-a")

    @Test
    fun `a pump bolus up to two hours after a photographed meal is that meal's, counted once`() {
        for (minute in listOf(16L, 40L, 60L, 120L)) {
            val meal = MealCounting.count(listOf(photo, lateBolus(minute)), both, 3 * 60 * min).single()
            assertEquals(37.0, meal.carbs, "bolus at minute $minute: the photo's larger amount counts")
            assertEquals(MealMatch.NEAR, meal.match, "a guess the person can part in history")
            assertEquals(0L, meal.timeMillis, "the meal stays at the photo's time")
        }
    }

    @Test
    fun `a pump bolus after a meal typed in as a number joins it the same way`() {
        val typed = MealEntry("p3", MealSource.PHONE_MANUAL, 0, 45.0)
        assertEquals(listOf(45.0), carbs(listOf(typed, lateBolus(50)), now = 3 * 60 * min))
    }

    @Test
    fun `a late bolus with more carbs than the photo counts at the pump's amount, at the photo's time`() {
        val meal = MealCounting.count(listOf(photo, lateBolus(40, 50.0)), both, 3 * 60 * min).single()
        assertEquals(50.0, meal.carbs)
        assertEquals(0L, meal.timeMillis)
    }

    @Test
    fun `the late bolus window holds only for a pump entry after a phone entry`() {
        val now = 4 * 60 * min
        assertEquals(2, MealCounting.count(listOf(photo, lateBolus(121)), both, now).size, "past two hours: two meals")
        val pumpFirst = listOf(lateBolus(0), photo.copy(timeMillis = 40 * min))
        assertEquals(2, MealCounting.count(pumpFirst, both, now).size, "a pump entry before the photo keeps 15 minutes")
        val site = both.copy(also = setOf(MealSource.PHONE_PHOTO, MealSource.NIGHTSCOUT))
        val nightscout = MealEntry("n1", MealSource.NIGHTSCOUT, 40 * min, 20.0, account = "site")
        assertEquals(2, MealCounting.count(listOf(photo, nightscout), site, now).size, "other places keep 15 minutes")
    }

    @Test
    fun `carbs on board after a late bolus count the photographed meal alone`() {
        val now = 60 * min
        assertEquals(37.0 * (1 - 60.0 / 180), MealCounting.onBoard(listOf(photo, lateBolus(40)), both, now)!!, 1e-9)
    }

    @Test
    fun `a late bolus the person parted from the meal counts as food of its own`() {
        val parted = MealCorrections().split(listOf(photo.key, lateBolus(40).key))
        assertEquals(listOf(37.0, 20.0), carbs(listOf(photo, lateBolus(40)), now = 3 * 60 * min, corrections = parted))
    }
}
