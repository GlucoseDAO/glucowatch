package io.github.antonkulaga.glucowatch.phone

import android.os.Bundle
import android.widget.*
import glucowatch.core.*
import java.time.*
import kotlin.math.*

/** Local visual fixture only. It never writes an account cache, public file or workout archive. */
class WorkoutUiPreviewActivity : PhoneScreenActivity(PhoneDestination.WORKOUTS) {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val zone=ZoneId.of("Europe/Bucharest")
        val day=LocalDate.of(2026,10,17)
        val start=day.atTime(10,30).atZone(zone).toInstant().toEpochMilli()
        val end=start+348*60_000L
        val samples=(0..2088).map { i->
            val t=i*10.0
            WorkoutSample(start+i*10_000L,if(i in 1200..1380)null else (145+18*sin(i/67.0)+8*sin(i/11.0)).roundToInt(),
                1.05,750+170*sin(i/320.0)+40*sin(i/78.0),t*1.05)
        }
        val workout=Workout("a".repeat(64),"Synthetic mountain run","Run",start,end,20880.0,20880.0,21924.0,1259.0,1256.0,samples)
        val glucose=(0..70).map { i->GlucoseReading(start+i*300_000L,(155+32*cos(i/15.0)+14*sin(i/7.0)).roundToInt(),Trend.None) }
        val rows=listOf(ExportRow(start-3_600_000,ExportRow.SOURCE_CARELINK,ExportRow.KIND_REPORTED_BASAL,basalRateUPerH=1.0),
            ExportRow(start+6_000_000,ExportRow.SOURCE_CARELINK,ExportRow.KIND_BOLUS,insulinU=1.25),
            ExportRow(end+3_600_000,ExportRow.SOURCE_CARELINK,ExportRow.KIND_OTHER,markerType="Synthetic boundary"))
        val c=ExerciseComparison.activity(workout,glucose,rows,zone,day,WorkoutZones.read(this),WorkoutZones.pace(this),asOf=end+3_600_000)
        val body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(24,16,24,24);setBackgroundColor(android.graphics.Color.WHITE)}
        body.addView(TextView(this).apply {text="Synthetic run · 10:30–16:18\nVisual test data";textSize=20f;setTextColor(ReportStyle.INK)})
        body.addView(WorkoutSummaryView(this,c.during,GlucoseUnit.MGDL))
        val label=TextView(this).apply {text="Tap to inspect · pinch to zoom";setTextColor(ReportStyle.GREY)}
        body.addView(label)
        body.addView(ExerciseChartView(this,workout,c.analysis,glucose,rows,start,end,GlucoseUnit.MGDL,zone){label.text=it})
        setContentView(ScrollView(this).apply {addView(body)})
        Thread {cacheDir.resolve("workout-ui-synthetic.pdf").writeBytes(WorkoutReportPdf.render(workout,glucose,rows,zone))}.start()
    }
}
