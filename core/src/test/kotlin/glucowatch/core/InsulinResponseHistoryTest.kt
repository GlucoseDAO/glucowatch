package glucowatch.core

import kotlin.test.*

/** Days of pump history with a temporary basal whose source gave no length (issue #51). */
class InsulinResponseHistoryTest {
    /** The record of these cases is unbroken; [FoodZonesTest] has those where it is not. */
    private val whole=listOf(Long.MIN_VALUE..Long.MAX_VALUE)
    private fun analyse(rows: List<ExportRow>,glucose: List<GlucoseReading>,now: Long=Long.MAX_VALUE)=InsulinResponse.analyse(rows,glucose,now,whole)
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
        // The pump's rate is known and 0 on each day: only the corrections act.
        val rates=(0 until count).map {ExportRow(start+it*day,ExportRow.SOURCE_CARELINK,ExportRow.KIND_REPORTED_BASAL,basalRateUPerH=0.0)}
        return rates+doses.map(::correction) to glucose
    }
    private fun daysWithPoints(rows: List<ExportRow>,glucose: List<GlucoseReading>)=
        analyse(rows,glucose).estimates.map {((it.time-start)/day).toInt()}.toSet()

    @Test fun temporaryBasalOfUnknownLengthDoesNotHideEveryLaterDay() {
        val (rows,glucose)=days(6)
        assertEquals((0..5).toSet(),daysWithPoints(rows,glucose))
        // Only the days it may have run in give no number (D58): how much insulin ran then is not known.
        val result=analyse(rows+temp(start+2*day+10*hour,null),glucose)
        assertEquals(setOf(0,1,4,5),result.estimates.map {((it.time-start)/day).toInt()}.toSet())
        assertEquals(setOf(2,3),result.windows.filter {it.reason==InsulinResponse.Reason.BASAL}.map {((it.time-start)/day).toInt()}.toSet())
    }

    @Test fun temporaryBasalOfUnknownLengthEndsAtACancel() {
        val (rows,glucose)=days(6)
        val running=rows+temp(start+2*day+10*hour,null)
        fun unknown(rows: List<ExportRow>)=analyse(rows,glucose).windows.filter {it.reason==InsulinResponse.Reason.BASAL}.map {((it.time-start)/day).toInt()}.toSet()
        assertEquals(setOf(2),unknown(running+temp(start+2*day+13*hour,0.0)))
    }
}
