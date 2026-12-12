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
}
