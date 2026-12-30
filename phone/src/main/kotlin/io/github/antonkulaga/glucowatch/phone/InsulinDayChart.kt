package io.github.antonkulaga.glucowatch.phone

import android.graphics.*
import android.view.View
import glucowatch.core.*
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * The basal, ISF and ICR over the day (decision D52): what is set in the pump as a dashed step line, and around it what was
 * measured, as a line with a band ([DayLines]). The single measurements stand behind the lines. Several days lie over each other.
 */
internal class InsulinDayChart(context: android.content.Context,private val points: List<InsulinResponse.Estimate>,private val panels: List<Panel>,
    private val changes: List<BasalSpan>,private val from: Long,private val until: Long,private val zone: ZoneId): View(context) {
    /** [value] picks the single measurements to draw; null in the basal's panel. */
    class Panel(val name: String,val unit: String,val set: List<Double?>,val measured: List<DayLines.Band?>,val value: ((InsulinResponse.Estimate)->Double?)?,val none: String,
        /** The rule of thumb for the whole day ([InsulinRules]), a dotted line. */
        val rule: Double?=null) {
        /** Whether any part of the day has both a measured value and what was set. */
        val comparable=measured.indices.any { i->measured[i]!=null&&((if(value==null)measured[i]?.beside else set[i])?:0.0)>0 }
        val callout=(if(value==null)DayLines.biggestDelivered(measured) else DayLines.biggest(measured,set))?.text(set.size)
    }
    init { contentDescription=panels.joinToString(" ") { p->"${p.name} by time of day. "+(p.callout?.let {"Biggest difference: $it."}?:if(p.comparable)"No difference of 5 % or more from the set value." else "No comparable data.") } }
    private fun hour(t: Long)=Instant.ofEpochMilli(t).atZone(zone).toLocalTime().toSecondOfDay()/3600f
    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val d=resources.displayMetrics.density;val sp=resources.displayMetrics.scaledDensity
        fun words(color: Int,size: Float)=Paint(Paint.ANTI_ALIAS_FLAG).apply {this.color=color;textSize=size*sp}
        fun line(color: Int,width: Float)=Paint(Paint.ANTI_ALIAS_FLAG).apply {this.color=color;style=Paint.Style.STROKE;strokeWidth=width*d}
        val left=40*d;val right=width-10*d
        fun x(h: Float)=left+(right-left)*h/24
        panels.forEachIndexed { index,panel->
            val top=height*index/panels.size.toFloat()+20*d+28*sp;val bottom=height*(index+1)/panels.size.toFloat()-24*d
            val value=panel.value;val measured=panel.measured
            val these=if(value==null)emptyList() else points.filter {value(it)!=null}
            fun of(p: InsulinResponse.Estimate)=value!!(p)!!
            val spans=if(value==null)changes.filter {it.end>from&&it.start<until} else emptyList()
            val set=panel.set;val part=24f/set.size
            // The lines decide the scale. A few far-off estimates must not press them against the axis: they stand at the top edge, and are counted.
            val sorted=these.map(::of).sorted()
            val lines=(set.filterNotNull()+panel.measured.mapNotNull {it?.mid}+listOfNotNull(panel.rule,sorted.getOrNull(sorted.size*3/4))).maxOrNull()
            val all=(listOfNotNull(lines)+sorted+panel.measured.mapNotNull {it?.high}+spans.mapNotNull {it.delivered}).maxOrNull()
            val max=if(all==null||all<=0)1.0 else if(lines!=null&&lines>0&&all>lines*2)lines*1.6 else all*1.12
            fun y(v: Double)=bottom-(bottom-top)*(v/max).coerceAtMost(1.0).toFloat()
            c.drawText("${panel.name}, ${panel.unit}",left,top-10*d-15*sp,words(Brand.TEXT,14f).apply {typeface=Typeface.DEFAULT_BOLD})
            if(measured.all {it==null})c.drawText(panel.none,left,top-7*d,words(Brand.MUTED,12f))
            else panel.callout?.let {c.drawText(it,left,top-7*d,words(Brand.TEXT,12f))}
            sorted.count {it>max}.takeIf {it>0}?.let { n->
                val said="$n above, up to %.0f".format(Locale.US,sorted.last());val p=words(Brand.MUTED,11f);c.drawText(said,right-p.measureText(said),top-10*d-15*sp,p) }
            for(i in 0..2) {
                val at=max*i/2;c.drawLine(left,y(at),right,y(at),line(Brand.ROW,1f))
                if(all!=null)c.drawText((if(max<10)"%.1f" else "%.0f").format(Locale.US,at),2*d,y(at)+4*d,words(Brand.MUTED,11f))
            }
            for(h in 0..24 step 6) {
                val p=words(Brand.MUTED,11f);val label="%02d:00".format(h);val w=p.measureText(label)
                c.drawText(label,(x(h.toFloat())-w/2).coerceIn(0f,width-w),bottom+15*d,p)
            }
            c.save();c.clipRect(left,top-4*d,right+d,bottom+7*d)
            fun middle(i: Int)=x((i+.5f)*part)
            // Each run of known hours is one piece; a gap stays a gap.
            fun <T> runs(values: List<T?>,known: (T?)->Boolean={it!=null})=buildList<IntRange> { var i=0;while(i<values.size) { if(!known(values[i])) {i++;continue};val a=i;while(i<values.size&&known(values[i]))i++;add(a until i) } }
            val fill=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=Brand.TEXT;alpha=46}
            runs(measured).forEach { run->
                val path=Path();val edge=run.toList()
                fun a(i: Int)=if(edge.size==1||i==0)x(i*part) else middle(i)
                fun b(i: Int)=if(edge.size==1||i==measured.lastIndex)x((i+1)*part) else middle(i)
                edge.forEachIndexed { n,i->val py=y(measured[i]!!.high);if(n==0)path.moveTo(a(i),py);path.lineTo(b(i),py) }
                edge.reversed().forEach { i->val py=y(measured[i]!!.low);path.lineTo(b(i),py);if(i==edge.first())path.lineTo(a(i),py) }
                path.close();c.drawPath(path,fill)
            }
            // One window gives a point every five minutes: close ones of the same window are thinned, the last one stays.
            these.groupBy {it.windowStart}.values.forEach { window->
                val seen=mutableListOf<InsulinResponse.Estimate>()
                window.sortedByDescending {it.time}.forEach { p->if(seen.isEmpty()||(seen.last().time-p.time)/3_600_000f*(right-left)/24>=9*d)seen+=p }
                seen.forEach { p->
                    val px=x(hour(p.time));val py=y(of(p));val r=(if(p.basalChanged)4f else 2.5f)*d
                    val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=Brand.MUTED;if(p.provisional) {style=Paint.Style.STROKE;strokeWidth=1.1f*d}}
                    if(p.basalAboveU<.05&&p.basalBelowU<.05) {
                        c.drawCircle(px,py,2.5f*d,paint)
                    } else { val up=if(p.basalNetU>=0)-1 else 1
                        c.drawPath(Path().apply {moveTo(px,py+up*r);lineTo(px-r,py-up*r*.8f);lineTo(px+r,py-up*r*.8f);close()},paint) }
                }
            }
            // Each single change of the basal, at its own time and rate; of many days they would only cover each other.
            if(until-from<=3*InsulinAnalytics.DAY)spans.forEach { s->val rate=s.delivered?:return@forEach
                var a=maxOf(s.start,from);val b=minOf(s.end,until)
                while(a<b) {
                    val midnight=Instant.ofEpochMilli(a).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val stop=minOf(b,midnight)
                    c.drawLine(x(hour(a)),y(rate),x(if(stop==midnight)24f else hour(stop)),y(rate),line(Brand.MUTED,2f));a=stop
                }
            }
            panel.rule?.let { c.drawPath(Path().apply {moveTo(left,y(it));lineTo(right,y(it))},rule(d)) }
            runs(measured).forEach { run->
                val path=Path()
                run.forEach { i->val py=y(measured[i]!!.mid)
                    if(i==run.first)path.moveTo(if(i==0||run.first==run.last)x(i*part) else middle(i),py)
                    path.lineTo(if(i==measured.lastIndex||run.first==run.last)x((i+1)*part) else middle(i),py) }
                c.drawPath(path,line(Brand.TEXT,2.6f).apply {strokeJoin=Paint.Join.ROUND})
            }
            // Dashed and on top, so that it is seen also where both lines agree. The dark edge keeps them apart where they cross.
            runs(set).forEach { run->
                val path=Path()
                run.forEach { i->val py=y(set[i]!!);if(i==run.first)path.moveTo(x(i*part),py) else path.lineTo(x(i*part),py);path.lineTo(x((i+1)*part),py) }
                val dash=DashPathEffect(floatArrayOf(7*d,5*d),0f)
                c.drawPath(path,line(Brand.BACKGROUND,5f).apply {pathEffect=dash});c.drawPath(path,line(Brand.MUTED,2.6f).apply {pathEffect=dash})
            }
            c.restore()
            // Hours without a recorded setting are marked at the axis.
            val gap=words(Brand.MUTED,11f)
            runs(set) {it==null}.forEach { run->
                val a=x(run.first*part);val b=x((run.last+1)*part)
                c.drawLine(a+d,bottom,b-d,bottom,line(Brand.MUTED,2f).apply {pathEffect=DashPathEffect(floatArrayOf(1.5f*d,3*d),0f)})
                val said=listOf("no set value recorded","no set value","?").first {it=="?"||gap.measureText(it)<b-a-4*d}
                val w=gap.measureText(said);val at=(a+b-w)/2
                c.drawRect(at-2*d,bottom-4*d-11*sp,at+w+2*d,bottom-2*d,Paint().apply {color=Brand.BACKGROUND});c.drawText(said,at,bottom-4*d,gap)
            }
            // Of a length nobody knows, only the start is drawn: no bar, which would claim one.
            var before: BasalSpan?=null
            spans.filter {it.openEnd}.filter { s->(before?.let {it.end==s.start&&it.stopped==s.stopped}!=true).also {before=s} }.filter {it.start>=from}.forEach { s->
                val px=x(hour(s.start));val py=y(if(s.stopped)0.0 else s.scheduled?:0.0)
                c.drawLine(px,py-6*d,px,py+6*d,line(Brand.TEXT,2f));c.drawText("?",px+4*d,py-7*d,words(Brand.TEXT,13f))
            }
        }
    }
}

private fun rule(d: Float)=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=Brand.MUTED;style=Paint.Style.STROKE;strokeWidth=1.6f*d;strokeCap=Paint.Cap.ROUND;pathEffect=DashPathEffect(floatArrayOf(.1f*d,5*d),0f)}

/** The key above the graphs: each mark as it is drawn, with what it stands for (Livia, 2026-12-30: "so I don't wonder what the circle is"). */
internal fun insulinLegend(context: android.content.Context): android.widget.LinearLayout = android.widget.LinearLayout(context).apply {
    orientation=android.widget.LinearLayout.VERTICAL;val d=resources.displayMetrics.density
    fun key(said: String,draw: (Canvas,Float,Float,(Boolean)->Paint)->Unit) = addView(android.widget.LinearLayout(context).apply {
        gravity=android.view.Gravity.CENTER_VERTICAL;setPadding(0,(2*d).toInt(),0,(2*d).toInt())
        addView(object: View(context) {
            override fun onDraw(c: Canvas) { draw(c,width/2f,height/2f) {hollow->Paint(Paint.ANTI_ALIAS_FLAG).apply {color=Brand.MUTED;if(hollow) {style=Paint.Style.STROKE;strokeWidth=1.1f*d}}} }
        },android.widget.LinearLayout.LayoutParams((44*d).toInt(),(20*d).toInt()))
        addView(android.widget.TextView(context).apply {text=said;textSize=14f;setTextColor(Brand.TEXT);setPadding((10*d).toInt(),0,0,0)},android.widget.LinearLayout.LayoutParams(0,-2,1f))
    })
    fun line(color: Int,width: Float,dash: PathEffect?=null)=Paint(Paint.ANTI_ALIAS_FLAG).apply {this.color=color;style=Paint.Style.STROKE;strokeWidth=width*d;pathEffect=dash}
    fun Canvas.across(y: Float,p: Paint)=drawPath(Path().apply {moveTo(2*d,y);lineTo(42*d,y)},p)
    key("Set in the pump") {c,_,y,_->c.across(y,line(Brand.MUTED,2.6f,DashPathEffect(floatArrayOf(7*d,5*d),0f)))}
    key("From your data: the middle value of that hour, or the basal that ran on average") {c,_,y,_->c.across(y,line(Brand.TEXT,2.6f))}
    key("The middle half of your days, boluses or meals") {c,_,y,_->c.drawRect(2*d,y-7*d,42*d,y+7*d,Paint().apply {color=Brand.TEXT;alpha=46})}
    key("Rule of thumb from your total daily insulin") {c,_,y,_->c.across(y,rule(d))}
    key("Circle: one estimate, after one bolus or meal. Hollow: still changing") {c,x,y,paint->c.drawCircle(x-8*d,y,3.2f*d,paint(false));c.drawCircle(x+8*d,y,3.2f*d,paint(true))}
    key("The same, while the basal ran above ▲ or below ▼ the pump's pattern") {c,x,y,paint->
        for(up in listOf(-1,1)) {val at=x+up*8*d;val r=4.5f*d;c.drawPath(Path().apply {moveTo(at,y+up*r);lineTo(at-r,y-up*r*.8f);lineTo(at+r,y-up*r*.8f);close()},paint(false))} }
}
