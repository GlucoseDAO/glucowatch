package io.github.antonkulaga.glucowatch.phone

import android.graphics.*
import glucowatch.core.*
import java.time.*
import java.time.format.DateTimeFormatter
import kotlin.math.*

/** Shared comparison drawing for list and detail. Gaps and single observed points remain visible. */
fun predictionComparison(check:PredictionCheck,readings:List<GlucoseReading>,width:Int,height:Int,cursorMillis:Long?=null,
    rows:List<ExportRow> = emptyList(),unit:GlucoseUnit=GlucoseUnit.MGDL,therapy:Boolean=false,now:Long=System.currentTimeMillis()):Bitmap {
    val bitmap=Bitmap.createBitmap(width.coerceAtLeast(1),height.coerceAtLeast(1),Bitmap.Config.ARGB_8888)
    val c=Canvas(bitmap);val scale=width/470f;c.scale(scale,scale)
    val h=height/scale;val left=60f;val right=389f;val top=25f;val bottom=h*(if(therapy).51f else .8f)
    val points=check.prediction.points.filter {it.mgdl.isFinite()}.sortedBy {it.timeMillis}
    if(points.isEmpty())return bitmap
    val from=check.originAt?:check.savedAt;val end=maxOf(from+1,points.last().timeMillis)
    val actual=readings.filter {it.timeMillis in from..minOf(now,end)}.sortedBy {it.timeMillis}
    val values=actual.map {it.mgdl.toDouble()}+points.map {it.mgdl}
    val low=floor(((values.minOrNull()?:70.0)-15)/10)*10;val high=maxOf(low+40,ceil(((values.maxOrNull()?:180.0)+15)/10)*10)
    fun x(t:Long)=left+(right-left)*(t-from).toFloat()/(end-from)
    fun y(v:Double)=bottom-(bottom-top)*((v-low)/(high-low)).toFloat()
    fun p(color:Int,size:Float=14f)=Paint(Paint.ANTI_ALIAS_FLAG).apply {this.color=color;textSize=size}
    fun label(xx:Float,yy:Float,s:String,color:Int=Brand.MUTED)=c.drawText(s,xx,yy,p(color))
    (0..3).forEach {i->val v=low+(high-low)*i/3;c.drawLine(left,y(v),right,y(v),p(0xff414141.toInt()));label(right+5,y(v)+4,unit.format(v))}
    label(right+5,top-12,unit.label)
    val carbs=rows.filter {it.timeMillis in from..minOf(now,end)&&it.carbsG!=null&&it.carbsG!!>0}
    val maxCarbs=carbs.maxOfOrNull {it.carbsG!!}?:1.0
    carbs.forEach {r->c.drawRect(x(r.timeMillis)-2,bottom-45f*(r.carbsG!!/maxCarbs).toFloat(),x(r.timeMillis)+2,bottom,p(Brand.CARBS).apply {alpha=150})}
    val path=Path()
    actual.forEachIndexed {i,r->if(i==0||r.timeMillis-actual[i-1].timeMillis>GlucoseHistory.GAP_MS)path.moveTo(x(r.timeMillis),y(r.mgdl.toDouble()))else path.lineTo(x(r.timeMillis),y(r.mgdl.toDouble()))}
    c.drawPath(path,p(Brand.TEXT).apply {style=Paint.Style.STROKE;strokeWidth=2f})
    actual.forEach {c.drawCircle(x(it.timeMillis),y(it.mgdl.toDouble()),2f,p(Brand.TEXT))}
    val forecast=Path();points.forEachIndexed {i,r->if(i==0||r.timeMillis-points[i-1].timeMillis>GlucoseHistory.GAP_MS)forecast.moveTo(x(r.timeMillis),y(r.mgdl))else forecast.lineTo(x(r.timeMillis),y(r.mgdl))}
    c.drawPath(forecast,p(Brand.FORECAST).apply {style=Paint.Style.STROKE;strokeWidth=2f;pathEffect=DashPathEffect(floatArrayOf(6f,4f),0f)})
    points.forEach {c.drawCircle(x(it.timeMillis),y(it.mgdl),2.6f,p(Brand.FORECAST).apply {style=Paint.Style.STROKE;strokeWidth=1.2f})}
    val clock=DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
    (0..2).forEach {i->val t=from+(end-from)*i/2;label(x(t)-(if(i==2)34f else 0f),bottom+23,clock.format(Instant.ofEpochMilli(t)))}
    if(actual.isEmpty())label(left+8,top+22,if(now<end)"Waiting for observed glucose"else"No matching glucose stored")
    if(therapy){
        val t=bottom+80f;val estimate=ReportBasalEstimate.build(rows,ZoneId.systemDefault(),from,minOf(end,now).coerceAtLeast(from+1))
        ReportInsulinPdf.draw(c,ZoneId.systemDefault(),from,end,t,(h-t-35).coerceAtLeast(30f),rows,estimate,right,fontScale=1.8f,dark=true,bolusBars=true,asOf=now)
    }
    cursorMillis?.coerceIn(from,end)?.let {t->c.drawLine(x(t),top,x(t),if(therapy)h-35 else bottom,p(Brand.MUTED).apply {strokeWidth=1f})}
    return bitmap
}
