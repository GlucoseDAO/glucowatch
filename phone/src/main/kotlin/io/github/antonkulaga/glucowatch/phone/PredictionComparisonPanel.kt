package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.Bitmap
import android.view.MotionEvent
import android.widget.*
import glucowatch.core.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*

/** One slider/cursor drives both tracks and the written inspection; drawing never changes records. */
internal class PredictionComparisonPanel(context:Context):LinearLayout(context) {
    private val heading=caption(22f)
    private val status=caption(14f,true)
    private val image=ImageView(context).apply {contentDescription="Prediction comparison. Drag horizontally to inspect glucose, carbs and insulin.";isClickable=true}
    private val slider=SeekBar(context).apply {
        max=1000;contentDescription="Move through forecast time"
        thumbTintList=android.content.res.ColorStateList.valueOf(Brand.TEXT)
        progressTintList=android.content.res.ColorStateList.valueOf(Brand.MUTED)
    }
    private val section=WorkoutDisclosure(context,"Selected time & events","Tap the graph or move the slider to inspect recorded details.")
    private val detail=caption(16f)
    private val stamp=DateTimeFormatter.ofPattern("EEE d MMM yyyy HH:mm:ss").withZone(ZoneId.systemDefault())
    private var data:ForecastComparisonData?=null
    private var cursor:Long?=null
    private var bitmap:Bitmap?=null
    private var setting=false
    init {
        orientation=VERTICAL
        addView(heading);addView(status)
        addView(caption(14f,true).apply {text="Actual: white points/line · Saved forecast: grey dashes\nCarbs: green markers · Bolus: red · Basal: blue"})
        addView(image,LayoutParams(-1,dp(360)))
        addView(slider,LayoutParams(-1,dp(48)))
        section.body.addView(detail);addView(section)
        slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(s:SeekBar){section.setOpen(true)}
            override fun onStopTrackingTouch(s:SeekBar){}
            override fun onProgressChanged(s:SeekBar,v:Int,user:Boolean){if(!setting&&user)select(v/1000f)}
        })
        var downX=0f;var downY=0f
        image.setOnTouchListener {view,event->
            when(event.actionMasked){
                MotionEvent.ACTION_DOWN->{downX=event.x;downY=event.y;true}
                MotionEvent.ACTION_MOVE->{
                    if(abs(event.x-downX)>abs(event.y-downY)){
                        view.parent?.requestDisallowInterceptTouchEvent(true);select(((event.x/image.width*470-60)/329).coerceIn(0f,1f));section.setOpen(true)
                    };true
                }
                MotionEvent.ACTION_UP->{select(((event.x/image.width*470-60)/329).coerceIn(0f,1f));section.setOpen(true);view.performClick();true}
                else->true
            }
        }
        image.addOnLayoutChangeListener {_,l,_,r,_,oldL,_,oldR,_->if(r-l!=oldR-oldL)draw()}
    }
    fun bind(value:ForecastComparisonData){
        data=value
        val saved=value.check;val from=saved.originAt?:saved.savedAt;val end=saved.prediction.points.maxOf {it.timeMillis}
        heading.text=ForecastReviewer.title(saved.prediction.modelId)
        val count=value.glucose.count {it.timeMillis in from..minOf(end,System.currentTimeMillis())}
        status.text="Recorded ${stamp.format(Instant.ofEpochMilli(saved.savedAt))}\n${((end-from)/60_000).coerceAtLeast(0)} min forecast · ${value.review.status}\n$count observed glucose samples in this interval"
        saved.modelRevision?.let {status.append("\nModel revision: $it")}
        if(saved.originAt==null&&saved.prediction.modelId in setOf("onnx","Imported model"))status.append("\nThe exact imported model name was not recorded with this older forecast.")
        cursor=(cursor?:minOf(System.currentTimeMillis(),end)).coerceIn(from,end.coerceAtLeast(from))
        setting=true;slider.progress=(((cursor!!-from).toDouble()/(end-from).coerceAtLeast(1))*1000).roundToInt();setting=false
        draw()
    }
    private fun select(fraction:Float){
        val d=data?:return;val from=d.check.originAt?:d.check.savedAt;val end=d.check.prediction.points.maxOf {it.timeMillis}
        cursor=from+((end-from)*fraction).toLong()
        setting=true;slider.progress=(fraction*1000).roundToInt();setting=false;draw()
    }
    private fun draw(){
        val d=data?:return;val width=image.width.takeIf {it>0}?:return;val t=cursor?:return
        val next=predictionComparison(d.check,d.glucose,width,dp(360),t,d.rows,d.unit,therapy=true)
        image.setImageBitmap(next);bitmap?.recycle();bitmap=next
        val now=System.currentTimeMillis()
        val actual=if(t<=now)d.glucose.filter {it.timeMillis<=now}.minByOrNull {abs(it.timeMillis-t)}?.takeIf {abs(it.timeMillis-t)<=GlucoseHistory.SAMPLE_MS/2}else null
        val forecast=d.check.prediction.points.minByOrNull {abs(it.timeMillis-t)}?.takeIf {abs(it.timeMillis-t)<=GlucoseHistory.SAMPLE_MS/2}
        val from=d.check.originAt?:d.check.savedAt;val end=d.check.prediction.points.maxOf {it.timeMillis}
        val basal=ReportBasalEstimate.build(d.rows,ZoneId.systemDefault(),from,minOf(now,end).coerceAtLeast(from+1)).intervals.firstOrNull {t in it.start until it.end}
        val events=d.rows.filter {it.timeMillis<=now&&abs(it.timeMillis-t)<=150_000&&it.kind!=ExportRow.KIND_GLUCOSE}
            .filter {it.kind in setOf(ExportRow.KIND_BOLUS,ExportRow.KIND_BASAL_DELIVERY,ExportRow.KIND_MEAL,ExportRow.KIND_TEMP_BASAL,ExportRow.KIND_SUSPEND,ExportRow.KIND_REPORTED_BASAL)}
        fun n(v:Double)=String.format(Locale.US,"%.2f",v)
        val lines=mutableListOf("Time: ${stamp.format(Instant.ofEpochMilli(t))}",
            "Model recorded with forecast: ${ForecastReviewer.title(d.check.prediction.modelId)}",
            "Model revision: ${d.check.modelRevision?:"not recorded with this older forecast"}",
            "Archive commit at save: ${d.check.readSequence?:"not recorded"} (a label, not a replay snapshot)",
            "Forecast saved: ${stamp.format(Instant.ofEpochMilli(d.check.savedAt))}",
            forecast?.let {"Forecast at ${stamp.format(Instant.ofEpochMilli(it.timeMillis))}: ${d.unit.format(it.mgdl)} ${d.unit.label}"}?:"No forecast point within 2.5 minutes of this time.",
            actual?.let {"Observed at ${stamp.format(Instant.ofEpochMilli(it.timeMillis))}: ${d.unit.format(it.mgdl.toDouble())} ${d.unit.label}"}?:if(t>now)"Future time: observed glucose has not arrived."else"Observed glucose not stored near this time.")
        if(actual!=null&&forecast!=null)lines+="Forecast − observed: ${d.unit.formatDelta(forecast.mgdl-actual.mgdl)} ${d.unit.label}"
        lines+=if(basal!=null)"Basal setting: ${n(basal.programmedRate)} U/h (held setting; not a measured dose)"else"Basal setting unavailable at this time."
        lines+="Nearby recorded events (±2.5 min):"
        if(events.isEmpty())lines+="No recorded events near this time."
        events.forEach {r->
            val label=when(r.kind){ExportRow.KIND_BOLUS->"Bolus / injection";ExportRow.KIND_BASAL_DELIVERY->"Basal delivered";ExportRow.KIND_MEAL->"Carbs";ExportRow.KIND_TEMP_BASAL->"Temporary basal";ExportRow.KIND_SUSPEND->"Pump suspension / resume";else->"Basal setting"}
            val values=listOfNotNull(r.insulinU?.let {"${n(it)} U"},r.carbsG?.let {"${n(it)} g"},r.basalRateUPerH?.let {"${n(it)} U/h"},r.basalPercent?.let {"${n(it)}%"}).joinToString(" · ")
            lines+="${stamp.format(Instant.ofEpochMilli(r.timeMillis))}: $label $values · ${r.source}"
        }
        detail.text=lines.joinToString("\n\n")
    }
    private fun caption(size:Float,muted:Boolean=false)=TextView(context).apply {textSize=size;setTextColor(if(muted)Brand.MUTED else Brand.TEXT);setPadding(0,dp(5),0,dp(7))}
    private fun dp(n:Int)=(n*resources.displayMetrics.density).roundToInt()
}
