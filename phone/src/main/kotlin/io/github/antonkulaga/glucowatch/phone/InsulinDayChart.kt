package io.github.antonkulaga.glucowatch.phone

import android.graphics.*
import android.view.View
import glucowatch.core.*
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * ISF, ICR and the basal by time of day (decision D52): what was measured beside what is set in the pump. A scatter, never
 * joined into a curve. Several days lie over each other, so the same hour can be compared.
 */
internal class InsulinDayChart(context: android.content.Context,private val points: List<InsulinResponse.Estimate>,private val setIsf: List<Double?>,
    private val setIcr: List<Double?>,private val rates: List<Pair<Long,Double>>,private val changes: List<BasalSpan>,
    private val from: Long,private val until: Long,private val zone: ZoneId): View(context) {
    init {
        val isf=points.count {it.isf!=null};val icr=points.count {it.icr!=null}
        contentDescription="Insulin sensitivity, carb ratio and basal by time of day: $isf ISF and $icr ICR points."
    }
    private fun hour(t: Long)=Instant.ofEpochMilli(t).atZone(zone).toLocalTime().toSecondOfDay()/3600f
    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val d=resources.displayMetrics.density;val sp=resources.displayMetrics.scaledDensity
        fun words(color: Int,size: Float)=Paint(Paint.ANTI_ALIAS_FLAG).apply {this.color=color;textSize=size*sp}
        fun line(color: Int,width: Float)=Paint(Paint.ANTI_ALIAS_FLAG).apply {this.color=color;style=Paint.Style.STROKE;strokeWidth=width*d}
        val left=40*d;val right=width-10*d
        fun x(h: Float)=left+(right-left)*h/24
        repeat(3) { panel->
            val top=height*panel/3f+26*d;val bottom=height*(panel+1)/3f-22*d
            val these=when(panel) {0->points.filter {it.isf!=null};1->points.filter {it.icr!=null};else->emptyList()}
            fun value(p: InsulinResponse.Estimate)=if(panel==0)p.isf!! else p.icr!!
            val set=if(panel==0)setIsf else setIcr
            val near=rates.filter {it.first in (from-InsulinAnalytics.DAY)..until};val spans=changes.filter {it.end>from&&it.start<until}
            val highest=if(panel<2)(these.map(::value)+set.filterNotNull()).maxOrNull() else
                (near.map {it.second}+spans.flatMap {listOfNotNull(it.scheduled,it.delivered)}).maxOrNull()
            // A few far-off estimates must not press all others against the axis: they stand at the top edge, and are counted.
            val sorted=these.map(::value).sorted()
            val common=maxOf(sorted.getOrNull((sorted.size*9)/10)?:0.0,(if(panel<2)set.filterNotNull().maxOrNull() else null)?:0.0)*1.5
            val cut=panel<2&&highest!=null&&common>0&&highest>common*1.3
            val max=if(cut)common else (highest?:0.0).let {if(it>0)it*1.15 else 1.0}
            fun y(v: Double)=bottom-(bottom-top)*(v/max).coerceAtMost(1.0).toFloat()
            c.drawText(listOf("ISF, mg/dL per U","ICR, g per U","Basal, U/h")[panel],left,top-9*d,words(Brand.TEXT,13f))
            if(cut)sorted.count {it>max}.let { n->val said="$n above, up to %.0f".format(Locale.US,highest);val p=words(Brand.MUTED,11f);c.drawText(said,right-p.measureText(said),top-9*d,p) }
            for(i in 0..2) {
                val at=max*i/2;c.drawLine(left,y(at),right,y(at),line(Brand.ROW,1f))
                if(highest!=null)c.drawText((if(max<10)"%.1f" else "%.0f").format(Locale.US,at),2*d,y(at)+4*d,words(Brand.MUTED,11f))
            }
            for(h in 0..24 step 6) {
                val p=words(Brand.MUTED,11f);val label="%02d:00".format(h);val w=p.measureText(label)
                c.drawText(label,(x(h.toFloat())-w/2).coerceIn(0f,width-w),bottom+15*d,p)
            }
            if(panel<2) {
                set.forEachIndexed { h,v->if(v!=null) {
                    c.drawLine(x(h.toFloat()),y(v),x(h+1f),y(v),line(Brand.MUTED,2f))
                    set.getOrNull(h+1)?.let {next->c.drawLine(x(h+1f),y(v),x(h+1f),y(next),line(Brand.MUTED,2f))}
                } }
                // One window gives a point every five minutes: close ones of the same window are thinned, the last one stays.
                these.groupBy {it.windowStart}.values.forEach { window->
                    val seen=mutableListOf<InsulinResponse.Estimate>()
                    window.sortedByDescending {it.time}.forEach { p->if(seen.isEmpty()||(seen.last().time-p.time)/3_600_000f*(right-left)/24>=9*d)seen+=p }
                    seen.forEach { p->
                        val px=x(hour(p.time));val py=y(value(p));val r=(if(p.basalChanged)5f else 3f)*d
                        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=Brand.TEXT;if(p.provisional) {style=Paint.Style.STROKE;strokeWidth=1.3f*d}}
                        if(p.basalAboveU<.05&&p.basalBelowU<.05) {
                            c.drawCircle(px,py,3*d,paint)
                            if(p.basalUnknown)c.drawText("?",px+4*d,py-3*d,words(Brand.TEXT,11f))
                        } else { val up=if(p.basalNetU>=0)-1 else 1
                            c.drawPath(Path().apply {moveTo(px,py+up*r);lineTo(px-r,py-up*r*.8f);lineTo(px+r,py-up*r*.8f);close()},paint) }
                    }
                }
                if(these.isEmpty())c.drawText("No measured point in this span",left+8*d,(top+bottom)/2-7*d,words(Brand.MUTED,13f))
            } else {
                fun step(start: Long,end: Long,rate: Double,paint: Paint) {
                    // Cut at midnight, where the day starts again at the left.
                    var a=maxOf(start,from);val b=minOf(end,until)
                    while(a<b) {
                        val midnight=Instant.ofEpochMilli(a).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                        val stop=minOf(b,midnight)
                        c.drawLine(x(hour(a)),y(rate),x(if(stop==midnight)24f else hour(stop)),y(rate),paint);a=stop
                    }
                }
                near.forEachIndexed { i,(at,rate)->
                    val end=minOf(near.getOrNull(i+1)?.first?:Long.MAX_VALUE,at+InsulinAnalytics.DAY)
                    step(at,end,rate,line(Brand.MUTED,2f))
                    near.getOrNull(i+1)?.takeIf {it.first==end&&it.first in from..until&&it.second!=rate}?.let {next->
                        c.drawLine(x(hour(end)),y(rate),x(hour(end)),y(next.second),line(Brand.MUTED,2f)) }
                }
                spans.forEach { s->s.delivered?.let {step(s.start,s.end,it,line(Brand.TEXT,4f))} }
                // Of a length nobody knows, only the start is drawn: no bar, which would claim one.
                var before: BasalSpan?=null
                val open=spans.filter {it.unknown}.filter { s->(before?.let {it.end==s.start&&it.stopped==s.stopped}!=true).also {before=s} }.filter {it.start>=from}
                open.forEach { s->
                    val px=x(hour(s.start));val py=y(if(s.stopped)0.0 else s.scheduled?:0.0)
                    c.drawLine(px,py-6*d,px,py+6*d,line(Brand.TEXT,2f));c.drawText("?",px+4*d,py-4*d,words(Brand.TEXT,13f))
                }
                if(open.isNotEmpty()) { val said="?: length unknown";val p=words(Brand.MUTED,11f);c.drawText(said,right-p.measureText(said),top-9*d,p) }
                if(highest==null)c.drawText("No basal rate in this span",left+8*d,(top+bottom)/2-7*d,words(Brand.MUTED,13f))
            }
        }
    }
}
