package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.graphics.*
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import glucowatch.core.*
import java.util.Locale

/** Responsive typography for the same summary values shown by the PDF. */
internal class WorkoutSummaryView(context: Context, p: ExerciseComparison.Period, unit: GlucoseUnit) : LinearLayout(context) {
    init {
        orientation = VERTICAL; setBackgroundColor(Color.WHITE)
        title("Glucose")
        val columns=LinearLayout(context).also(::addView)
        val mean=LinearLayout(context).apply { orientation=VERTICAL }.also { columns.addView(it,LayoutParams(0,-2,1f)) }
        text(mean,"Average glucose",13f,true)
        text(mean,p.mean?.let { unit.format(it) }?:"—",40f,true)
        text(mean,unit.label,13f)
        text(mean,"Standard deviation",13f,true)
        text(mean,p.sd?.let { "%.1f".format(Locale.US,unit.convert(it)) }?:"—",22f,true)
        val ranges=LinearLayout(context).apply { orientation=VERTICAL }.also { columns.addView(it,LayoutParams(0,-2,1.3f)) }
        text(ranges,"Time in range",13f,true)
        val bars=LinearLayout(context).also(ranges::addView)
        bars.addView(object:View(context){
            override fun onDraw(c:Canvas){
                val counts=listOf(p.ranges.veryHigh,p.ranges.high,p.ranges.inRange,p.ranges.low,p.ranges.veryLow)
                val colors=listOf(ReportStyle.ORANGE,ReportStyle.YELLOW,ReportStyle.GREEN,ReportStyle.LOW,ReportStyle.VERY_LOW)
                var y=0f;val total=counts.sum()
                if(total==0){c.drawColor(ReportStyle.GRID);return}
                counts.forEachIndexed { i,n->val h=height*n.toFloat()/total;c.drawRect(0f,y,width.toFloat(),y+h,Paint().apply { color=colors[i] });y+=h }
            }
        },LayoutParams(dp(20),dp(106)).apply { rightMargin=dp(8) })
        val labels=LinearLayout(context).apply {orientation=VERTICAL}.also(bars::addView)
        listOf("Very high" to p.ranges.veryHigh,"High" to p.ranges.high,"In range" to p.ranges.inRange,"Low" to p.ranges.low,"Very low" to p.ranges.veryLow).forEach { (label,count)->
            text(labels,"${p.ranges.percent(count)?.let { "%.1f%%".format(Locale.US,it) }?:"—"} $label",12f,label=="In range")
        }
        text(this,"${unit.format(70.0)}–${unit.format(180.0)} ${unit.label} · ${p.readings.size} observed readings",12f)
        title("Insulin")
        val insulin=LinearLayout(context).also(::addView)
        val doses=LinearLayout(context).apply { orientation=VERTICAL }.also {insulin.addView(it,LayoutParams(0,-2,1f))}
        text(doses,"Bolus · recorded",13f,true,ReportStyle.BOLUS);text(doses,units(p.bolus),19f,true)
        text(doses,if(p.recordedBasal!=null)"Basal · recorded"else"Basal · calculated",13f,true,ReportStyle.BASAL)
        text(doses,units(p.recordedBasal?:p.basal.units),19f,true)
        val total=LinearLayout(context).apply {orientation=VERTICAL}.also {insulin.addView(it,LayoutParams(0,-2,1f))}
        text(total,if(p.recordedBasal!=null)"Recorded total"else"Calculated total",13f,true);text(total,units(p.totalInsulin),25f,true)
        text(total,"Logged carbs",13f,true);text(total,p.carbs?.let { "%.0f g".format(Locale.US,it) }?:"—",19f,true)
        if(p.basal.units!=null&&!p.basal.complete&&p.recordedBasal==null)text(this,"Partial rate-time coverage",12f)
    }
    private fun title(value:String){text(this,value,18f,true);addView(View(context).apply {setBackgroundColor(ReportStyle.GRID)},LayoutParams(-1,dp(1)).apply {bottomMargin=dp(9);topMargin=dp(3)})}
    private fun text(parent:LinearLayout,value:String,size:Float,bold:Boolean=false,color:Int=ReportStyle.INK){ parent.addView(TextView(context).apply {
        text=value;textSize=size;setTextColor(color);if(bold)typeface=Typeface.DEFAULT_BOLD;setPadding(0,dp(2),dp(3),dp(2))
    })}
    private fun units(v:Double?)=v?.let {"%.2f U".format(Locale.US,it)}?:"—"
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
}
