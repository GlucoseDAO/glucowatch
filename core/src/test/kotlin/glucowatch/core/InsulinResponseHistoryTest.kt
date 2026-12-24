package glucowatch.core

import kotlin.test.*

/** Days of pump history with a temporary basal whose source gave no length (issue #51). */
class InsulinResponseHistoryTest {
    private val start=1_767_225_600_000L
    private val hour=3_600_000L
    private val day=24*hour
    private fun correction(at: Long)=ExportRow(at,ExportRow.SOURCE_CARELINK,ExportRow.KIND_BOLUS,insulinU=2.0)
    private fun temp(at: Long,minutes: Double?)=ExportRow(at,ExportRow.SOURCE_CARELINK,ExportRow.KIND_TEMP_BASAL,
        insulinKind=InsulinKind.BASAL.name,basalPercent=130.0,percentOfProfile=true,durationMin=minutes,markerType="TEMP_BASAL")
    /** One correction at noon of each day, and the glucose falling by 50 mg/dL per unit after it. */
    private fun days(count: Int): Pair<List<ExportRow>,List<GlucoseReading>> {
        val doses=(0 until count).map {start+it*day+12*hour}
        val glucose=(0L until count*day step 300_000L).map {t->
            val at=start+t;val since=(at-(start+t/day*day+12*hour))/60_000.0
            GlucoseReading(at,(250-100*InsulinResponse.effect(since)).toInt(),Trend.None)}
        return doses.map(::correction) to glucose
    }
    private fun daysWithPoints(rows: List<ExportRow>,glucose: List<GlucoseReading>)=
        InsulinResponse.analyse(rows,glucose).estimates.map {((it.time-start)/day).toInt()}.toSet()

    @Test fun temporaryBasalOfUnknownLengthDoesNotHideEveryLaterDay() {
        val (rows,glucose)=days(6)
        assertEquals((0..5).toSet(),daysWithPoints(rows,glucose))
        // Its own day and the one after stay out: a pump's temporary basal can run for 24 hours.
        assertEquals(setOf(0,1,4,5),daysWithPoints(rows+temp(start+2*day+10*hour,null),glucose))
    }

    @Test fun temporaryBasalOfUnknownLengthEndsAtACancelButNotAtASuspend() {
        val (rows,glucose)=days(6)
        val running=rows+temp(start+2*day+10*hour,null)
        assertEquals(setOf(0,1,3,4,5),daysWithPoints(running+temp(start+2*day+13*hour,0.0),glucose))
        val suspend=ExportRow(start+2*day+13*hour,ExportRow.SOURCE_CARELINK,ExportRow.KIND_SUSPEND)
        assertEquals(setOf(0,1,4,5),daysWithPoints(running+suspend,glucose))
    }
}
