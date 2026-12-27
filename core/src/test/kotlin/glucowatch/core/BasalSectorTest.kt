package glucowatch.core

import kotlin.test.*

class BasalSectorTest {
    private val start = 1_767_225_600_000L
    private val min = 60_000L
    private fun temp(at: Long, minutes: Double, percent: Double? = null, rate: Double? = null) =
        Treatment(at, insulinKind = InsulinKind.BASAL, basalPercent = percent, basalRate = rate, durationMinutes = minutes, percentOfProfile = percent != null)

    @Test fun aSectorSaysTheDirectionTheSettingAndTheRealEnd() {
        val all = listOf(temp(start, 60.0, percent = 130.0), temp(start + 90 * min, 60.0, percent = 60.0), temp(start + 100 * min, 0.0),
            temp(start + 200 * min, 30.0, percent = 0.0), temp(start + 300 * min, 30.0, percent = 100.0)).basalSectors(emptyList())
        assertEquals(listOf("▲ 130 %", "▼ 60 %", "▼ 0 %", "100 %"), all.map { it.label })
        assertEquals(listOf(1, -1, -1, 0), all.map { it.change }); assertEquals(listOf(false, false, true, false), all.map { it.stopped })
        assertEquals(start + 100 * min, all[1].end, "a cancel ends the sector")
    }

    @Test fun aRateInUnitsHasADirectionOnlyBesideTheUsualRate() {
        val set = temp(start, 60.0, rate = 1.2)
        val alone = listOf(set).basalSectors(emptyList()).single()
        assertNull(alone.change); assertEquals("1.2 U/h", alone.label)
        val usual = Treatment(start - 10 * min, insulinKind = InsulinKind.BASAL, basalRate = 1.5)
        assertEquals(-1, listOf(usual, set).basalSectors(emptyList()).single().change)
        assertEquals(1, listOf(usual.copy(basalRate = .8), set).basalSectors(emptyList()).single().change)
    }
}
