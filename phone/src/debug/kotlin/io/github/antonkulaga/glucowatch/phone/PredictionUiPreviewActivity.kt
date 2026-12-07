package io.github.antonkulaga.glucowatch.phone

import android.os.Bundle
import android.widget.ScrollView
import glucowatch.core.*

/** Synthetic visual fixture: production comparison/slider, no account, network or history writes. */
class PredictionUiPreviewActivity:PhoneScreenActivity(PhoneDestination.ANALYSIS) {
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        val now=System.currentTimeMillis();val start=now-3_600_000L
        val forecast=Prediction("Synthetic selected model · revision A",(1..9).map {PredictedPoint(start+it*300_000L,145.0+it*3)})
        val saved=PredictionCheck(start+1000,forecast,"synthetic",start,145)
        val glucose=if(intent.getBooleanExtra("missing",false))emptyList()else(0..9).filter {it !in 3..5}.map {GlucoseReading(start+it*300_000L,150+it*2,Trend.Flat)}
        val rows=listOf(ExportRow(start-3_600_000,ExportRow.SOURCE_CARELINK,ExportRow.KIND_REPORTED_BASAL,basalRateUPerH=.9),
            ExportRow(start+600_000,ExportRow.SOURCE_CARELINK,ExportRow.KIND_MEAL,carbsG=25.0),
            ExportRow(start+900_000,ExportRow.SOURCE_CARELINK,ExportRow.KIND_BOLUS,insulinU=1.25),
            ExportRow(start+1_500_000,ExportRow.SOURCE_CARELINK,ExportRow.KIND_TEMP_BASAL,basalPercent=150.0,durationMin=15.0))
        val panel=PredictionComparisonPanel(this).apply {setPadding(24,12,24,24)}
        setContentView(ScrollView(this).apply {setBackgroundColor(Brand.BACKGROUND);addView(panel)})
        panel.bind(ForecastComparisonData(saved,rows,glucose,ForecastReviewer.review(saved,glucose,now),GlucoseUnit.MGDL,"synthetic"))
    }
}
