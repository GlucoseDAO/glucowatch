package glucowatch.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class LoggedTreatmentsTest {
    private val min = 60_000L

    @Test
    fun `a meal logged only on the phone reaches the forecast`() {
        val source = listOf(Treatment(0, insulin = 2.0))
        val merged = LoggedTreatments.merge(source, listOf(Treatment(60 * min, carbs = 45.0)))
        assertEquals(listOf(0L, 60 * min), merged.map { it.timeMillis })
        assertEquals(45.0, merged.last().carbs)
    }

    @Test
    fun `a meal the source already has is not counted twice`() {
        val source = listOf(Treatment(60 * min, carbs = 40.0))
        val merged = LoggedTreatments.merge(source, listOf(Treatment(70 * min, carbs = 45.0)))
        assertSame(source, merged)
    }

    @Test
    fun `a meal logged far from the source's meal is its own`() {
        val source = listOf(Treatment(0, carbs = 40.0))
        assertEquals(2, LoggedTreatments.merge(source, listOf(Treatment(120 * min, carbs = 30.0))).size)
    }

    @Test
    fun `a logged meal with a dose keeps the part the source lacks`() {
        val source = listOf(Treatment(60 * min, insulin = 4.0))
        val merged = LoggedTreatments.merge(source, listOf(Treatment(62 * min, carbs = 50.0, insulin = 4.0)))
        assertEquals(2, merged.size)
        assertEquals(50.0, merged.last().carbs)
        assertEquals(0.0, merged.last().insulin)
    }

    @Test
    fun `basal from the source does not hide a logged bolus`() {
        val source = listOf(Treatment(60 * min, insulin = 0.1, insulinKind = InsulinKind.BASAL))
        assertEquals(3.0, LoggedTreatments.merge(source, listOf(Treatment(60 * min, insulin = 3.0))).last().insulin)
    }

    @Test
    fun `a photo with no carbs and no dose adds nothing`() {
        val source = emptyList<Treatment>()
        assertSame(source, LoggedTreatments.merge(source, listOf(Treatment(0))))
    }

    private val origin = 100 * min
    private val now = origin + 4 * min
    private fun carbsAt(log: ForecastLog, madeAt: Long = now) =
        ForecastAnnouncement.tensor(origin, 24, setOf("carbs", "bolus"), log.plan, madeAt).values

    @Test
    fun `a meal logged since the latest reading is announced to a model that takes announced meals`() {
        val log = LoggedTreatments.forForecast(listOf(Treatment(0, insulin = 2.0)),
            listOf(Treatment(origin + 2 * min, carbs = 60.0, insulin = 5.0), Treatment(50 * min, carbs = 20.0)), origin, now, true)
        assertEquals(listOf(ForecastAnnouncement(origin + 2 * min, origin + 2 * min, carbs = 60f)), log.plan)
        assertEquals(listOf(0L, 50 * min, origin), log.treatments.map { it.timeMillis })
        assertEquals(0.0, log.treatments.last().carbs) // never counted twice
        assertEquals(5.0, log.treatments.last().insulin) // a given dose is history, not a planned one
        val future = carbsAt(log)
        assertEquals(60f, future[3])
        assertEquals(0f, future[4 + 3])
        assertEquals(true, future[2].isNaN())
    }

    @Test
    fun `a replay made at the origin does not know a meal entered after it`() {
        val log = LoggedTreatments.forForecast(emptyList(), listOf(Treatment(origin + 2 * min, carbs = 60.0)), origin, now, true)
        assertEquals(true, carbsAt(log, madeAt = origin).all(Float::isNaN))
        assertEquals(60f, carbsAt(log)[3])
    }

    @Test
    fun `a model without announced meals gets that meal at the latest reading`() {
        val log = LoggedTreatments.forForecast(emptyList(), listOf(Treatment(origin + 2 * min, carbs = 60.0)), origin, origin + 3 * min, false)
        assertEquals(emptyList(), log.plan)
        assertEquals(listOf(Treatment(origin, carbs = 60.0)), log.treatments)
    }

    @Test
    fun `the source's copy arriving before the next reading keeps the meal, once`() {
        val logged = listOf(Treatment(origin + min, carbs = 60.0, insulin = 5.0))
        val source = listOf(Treatment(origin + min, carbs = 60.0, insulin = 5.0))
        val both = LoggedTreatments.forForecast(source, logged, origin, now, true)
        assertEquals(listOf(ForecastAnnouncement(origin + min, origin + min, carbs = 60f)), both.plan)
        assertEquals(listOf(Treatment(origin, insulin = 5.0)), both.treatments)
        val plain = LoggedTreatments.forForecast(source, logged, origin, now, false)
        assertEquals(emptyList(), plain.plan)
        assertEquals(listOf(Treatment(origin, carbs = 60.0, insulin = 5.0)), plain.treatments)
        // With the next reading the source's meal is history at its own time and nothing is announced.
        val next = LoggedTreatments.forForecast(source, logged, origin + 5 * min, origin + 6 * min, true)
        assertSame(source, next.treatments)
        assertEquals(emptyList(), next.plan)
    }

    @Test
    fun `a source entry timed after now hides no logged meal and is not announced`() {
        val ahead = Treatment(now + 2 * min, carbs = 60.0)
        val log = LoggedTreatments.forForecast(listOf(ahead), listOf(Treatment(origin + min, carbs = 60.0)), origin, now, true)
        assertEquals(listOf(ForecastAnnouncement(origin + min, origin + min, carbs = 60f)), log.plan)
        assertEquals(listOf(ahead), log.treatments)
    }

    @Test
    fun `basal and temp basal since the reading stay where they are`() {
        val source = listOf(Treatment(origin + min, insulin = 0.1, insulinKind = InsulinKind.BASAL),
            Treatment(origin + 2 * min, insulinKind = InsulinKind.BASAL, basalRate = 0.8, durationMinutes = 30.0))
        val log = LoggedTreatments.forForecast(source, emptyList(), origin, now, true)
        assertSame(source, log.treatments)
        assertEquals(emptyList(), log.plan)
    }

    @Test
    fun `a meal alone leaves no empty entry in the history, and one the source had before the reading is not announced`() {
        val source = listOf(Treatment(origin - 5 * min, carbs = 55.0))
        val same = LoggedTreatments.forForecast(source, listOf(Treatment(origin + min, carbs = 60.0)), origin, now, true)
        assertSame(source, same.treatments)
        assertEquals(emptyList(), same.plan)
        val alone = LoggedTreatments.forForecast(emptyList(), listOf(Treatment(origin + min, carbs = 60.0)), origin, now, true)
        assertEquals(emptyList(), alone.treatments)
        assertEquals(1, alone.plan.size)
    }

    @Test
    fun `entries at or before the reading, timed ahead, or with no reading are merged as before`() {
        val logged = listOf(Treatment(origin, carbs = 30.0), Treatment(now + min, carbs = 40.0))
        val log = LoggedTreatments.forForecast(emptyList(), logged, origin, now, true)
        assertEquals(logged, log.treatments)
        assertEquals(emptyList(), log.plan)
        assertEquals(logged, LoggedTreatments.forForecast(emptyList(), logged, null, now, true).treatments)
    }
}
