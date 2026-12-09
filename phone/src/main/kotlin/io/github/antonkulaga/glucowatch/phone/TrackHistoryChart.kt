package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.*
import android.view.View
import glucowatch.core.store.*
import java.time.*
import java.time.format.DateTimeFormatter

/** Sparse chart only. Stored timestamps and gaps survive drawing; dense recordings use their own reader. */
internal class TrackHistoryChart(context:Context,private val rows:List<TrackRow>,private val signal:Signal,
    private val from:Long,private val until:Long):View(context){
    override fun onDraw(canvas:Canvas){
        val d=resources.displayMetrics.density;val left=48*d;val right=width-12*d;val top=16*d;val bottom=height-30*d
        fun paint(color:Int=Brand.TEXT)=Paint(Paint.ANTI_ALIAS_FLAG).apply {this.color=color;textSize=12*d}
        fun x(time:Long)=left+(right-left)*((time-from).toDouble()/(until-from)).toFloat()
        val values=rows.mapNotNull {it.value};val min=if(signal.shape==Shape.EVENT||values.isEmpty())0.0 else values.min()
        val max=maxOf(min+1,values.maxOrNull()?:1.0)
        fun y(value:Double)=bottom-(bottom-top)*((value-min)/(max-min)).toFloat()
        repeat(3){i->val value=min+(max-min)*i/2;val yy=y(value)
            canvas.drawLine(left,yy,right,yy,paint(0xff414141.toInt()));canvas.drawText("%.0f".format(value),2*d,yy+4*d,paint(Brand.MUTED))}
        val saved=canvas.save();canvas.clipRect(left,top,right,bottom)
        if(signal.shape==Shape.INTERVAL){
            rows.forEach {r->canvas.drawRect(x(r.time),top+20*d,x(r.end?:r.time+1),bottom,paint(Brand.MUTED).apply {alpha=100})}
        }else if(signal.shape==Shape.EVENT){
            rows.forEach {r->r.value?.let {canvas.drawRect(x(r.time)-2*d,y(it),x(r.time)+2*d,bottom,paint(Brand.TEXT))}}
        }else{
            // Thin the drawing with per-bucket extrema, keeping peaks and real observation times.
            val bucket=(rows.size/1500).coerceAtLeast(1)
            val shown=rows.chunked(bucket).flatMap {part->listOfNotNull(part.firstOrNull(),part.minByOrNull {it.value?:Double.POSITIVE_INFINITY},part.maxByOrNull {it.value?:Double.NEGATIVE_INFINITY},part.lastOrNull()).distinct().sortedBy {it.time}}
            val path=Path();var last:Long?=null
            shown.forEach {r->r.value?.let {v->if(last==null||r.time-last!!>10*60_000L)path.moveTo(x(r.time),y(v))else path.lineTo(x(r.time),y(v));last=r.time;canvas.drawCircle(x(r.time),y(v),1.5f*d,paint())}}
            canvas.drawPath(path,paint().apply {style=Paint.Style.STROKE;strokeWidth=1.5f*d})
        }
        canvas.restoreToCount(saved)
        val clock=DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
        repeat(3){i->val time=from+(until-from)*i/2;canvas.drawText(clock.format(Instant.ofEpochMilli(time)),x(time)-if(i==2)32*d else 0f,bottom+22*d,paint(Brand.MUTED))}
        if(rows.isEmpty())canvas.drawText("No observations",left+8*d,top+24*d,paint(Brand.MUTED))
    }
}
