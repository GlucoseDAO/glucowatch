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
    fun `entries more than a quarter of an hour apart are two meals`() =
        assertEquals(2, carbs(listOf(photo, pump.copy(timeMillis = 16 * min))).size)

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
}
