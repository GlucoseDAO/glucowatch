package glucowatch.core

import java.time.ZoneOffset
import kotlin.test.*

/** Four weeks of pump history, as the phone's Insulin analysis reads it (issue #51). */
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

    @Test fun fourWeeksOfAnAutomaticPumpAreReadQuickly() {
        val random=kotlin.random.Random(7)
        val from=start;val until=start+30*day
        val glucose=(from until until step 300_000L).map {GlucoseReading(it,120+random.nextInt(80),Trend.None)}
        val rows=buildList {
            for(t in from until until step 25*60_000L)add(ExportRow(t,ExportRow.SOURCE_CARELINK,ExportRow.KIND_BOLUS,insulinU=.2+random.nextDouble(),automatic=true))
            for(t in from until until step 300_000L){
                add(ExportRow(t+1000,ExportRow.SOURCE_CARELINK,ExportRow.KIND_BASAL_DELIVERY,insulinU=.05,insulinKind=InsulinKind.BASAL.name))
                add(ExportRow(t+2000,ExportRow.SOURCE_CARELINK,ExportRow.KIND_REPORTED_BASAL,basalRateUPerH=.8))
            }
            for(d in 0 until 30)for(h in listOf(8,13,19))add(ExportRow(from+d*day+h*hour,ExportRow.SOURCE_CARELINK,ExportRow.KIND_MEAL,carbsG=50.0))
            for(d in 0 until 30 step 2)add(temp(from+d*day+21*hour,60.0))
        }
        InsulinResponse.analyse(rows,glucose,until)
        val began=System.nanoTime();val result=InsulinResponse.analyse(rows,glucose,until);val ms=(System.nanoTime()-began)/1_000_000
        println("HISTORY-TIMING rows=${rows.size} glucose=${glucose.size} estimates=${result.estimates.size} hash=${result.hashCode()} ms=$ms")
    }
}
