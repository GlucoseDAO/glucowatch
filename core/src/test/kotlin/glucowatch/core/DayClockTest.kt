package glucowatch.core

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class DayClockTest {
    /** gluco-astra, 2027-01-02: the heart rate of noon stood under 12:29 on the day the clocks went back. */
    @Test fun noonIsNoonOnEveryDay() {
        val zone = ZoneId.of("Europe/Berlin")
        for (day in listOf(LocalDate.of(2026, 10, 25), LocalDate.of(2026, 3, 29), LocalDate.of(2026, 12, 27))) {
            assertEquals(12.0, DayClock.hour(day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), zone), 1e-9, "$day")
            assertEquals(18.5, DayClock.hour(day.atTime(18, 30).atZone(zone).toInstant().toEpochMilli(), zone), 1e-9, "$day"); assertEquals(0.0, DayClock.hour(day.atStartOfDay(zone).toInstant().toEpochMilli(), zone), 1e-9)
        }
    }
}
