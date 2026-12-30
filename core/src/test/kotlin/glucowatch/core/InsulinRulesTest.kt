package glucowatch.core

import java.time.ZoneOffset
import kotlin.test.*

class InsulinRulesTest {
    private val start = 1_767_225_600_000L
    private val hour = 3_600_000L
    private fun row(at: Long, kind: String) = ExportRow(at, ExportRow.SOURCE_CARELINK, kind)
    private val rates = (0..3).map { row(start + it * 24 * hour, ExportRow.KIND_REPORTED_BASAL).copy(basalRateUPerH = 1.0) }
    private fun bolus(at: Long, u: Double?) = row(at, ExportRow.KIND_BOLUS).copy(insulinU = u, programmedFastU = u ?: 2.0)

    @Test fun wholeDaysOfBasalAndBolusesTogether() {
        val rule = InsulinRules.of(rates + bolus(start + 12 * hour, 6.0) + bolus(start + 36 * hour, 18.0), ZoneOffset.UTC, start, start + 50 * hour)!!
        assertEquals(2, rule.days); assertEquals(36.0, rule.dailyU, 1e-6)
        assertEquals(50.0, rule.isf, 1e-6); assertEquals(500 / 36.0, rule.icr, 1e-6)
    }

    @Test fun aDayWhoseInsulinIsNotAllKnownIsLeftOut() {
        val stop = row(start + 5 * hour, ExportRow.KIND_SUSPEND)
        val rule = InsulinRules.of(rates + stop + bolus(start + 36 * hour, 6.0), ZoneOffset.UTC, start, start + 50 * hour)!!
        assertEquals(1, rule.days); assertEquals(30.0, rule.dailyU, 1e-6)
        assertNull(InsulinRules.of(rates + stop, ZoneOffset.UTC, start, start + 30 * hour))
        assertNull(InsulinRules.of(emptyList(), ZoneOffset.UTC, start, start + 50 * hour))
    }
}
