package io.github.antonkulaga.glucowatch.phone

import android.app.Activity
import android.os.Bundle
import android.graphics.*
import android.view.View
import android.view.WindowInsets
import android.widget.*
import glucowatch.core.*
import kotlinx.coroutines.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Recomputes from this account's live caches, not the last imported report or pump settings. */
open class InsulinAnalysisActivity : PhoneScreenActivity(PhoneDestination.ANALYSIS) {
    /** [problem]: what the sources said when the refresh before this sample failed; the saved history is shown all the same. */
    protected data class Sample(val response: InsulinResponse.Result, val sensorTime: Long?, val source: String, val problem: String? = null,
        val rows: List<ExportRow> = emptyList(), val glucose: List<GlucoseReading> = emptyList(), val owner: String = "", val daily: List<InsulinDays.Day> = emptyList())
    /**
     * The last sample, with when it was made and whether the sources were still being read: a span tap redraws exactly that. Beside it the
     * pump settings from further back than the analysis reads: an imported CareLink file may be months old. Both only of the selected account.
     */
    private val view=OwnedView<Triple<Sample,Long,Boolean>,List<ExportRow>> {owner()}
    protected open fun owner(): String = HealthHistoryRepository(this).account()
    /** Whose history the page was last started for. */
    private var startedFor=""
    /**
     * The account can change while the page is on screen: a paired watch takes the CareLink sign-in over, for one. What is shown goes at
     * once and the new account's history is read, not at the next minute. The country of the sign-in, part of the owner, may stand only
     * in the CareLink store. Android calls this on the main thread.
     */
    private val watched by lazy {listOf("settings","carelink").map {applicationContext.getSharedPreferences(it,MODE_PRIVATE)}}
    private val changed=android.content.SharedPreferences.OnSharedPreferenceChangeListener {_,_->if(owner()!=startedFor)startUpdates()}
    private val scope=MainScope()
    private var updates: Job?=null
    private lateinit var body: LinearLayout
    private lateinit var status: TextView
    /**
     * How far back is shown, in whole days: a fortnight unless the person picks less, since a line over the day needs several days. The points are
     * always worked out from the same history (the longest span and a fortnight of context before it), since a point depends on settings, exercise and earlier
     * responses well before it; the span only chooses which of them are on screen, so a point is the same in every span.
     */
    private var days=14
    private val spans=listOf(1 to "24 h",3 to "3 days",7 to "7 days",14 to "14 days")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setBackgroundColor(Brand.BACKGROUND) }
        status=TextView(this).apply { setTextColor(Brand.MUTED); setPadding(24,12,24,12); text="Reading live sensor and pump history..." }
        root.addView(status)
        root.addView(Button(this).apply { text="Refresh response points"; Brand.style(this,true); setOnClickListener { startUpdates() } })
        days=state?.getInt("days",14)?.takeIf {d->spans.any {it.first==d}}?:14
        val choice=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; setPadding(16,0,16,0) }
        val buttons=spans.map { (span,label)->Button(this).apply {
            text=label; isAllCaps=false; contentDescription="Show the last $label"
            setOnClickListener { if(days!=span){ days=span; mark(); draw() } }
        }.also { choice.addView(it,LinearLayout.LayoutParams(0,-2,1f)) } }
        mark={ spans.forEachIndexed { i,(span,_)->Brand.style(buttons[i],span==days); buttons[i].isSelected=span==days } }
        mark()
        root.addView(choice)
        body=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(24,8,24,24) }
        root.addView(ScrollView(this).apply { addView(body) },LinearLayout.LayoutParams(-1,0,1f))
        root.setOnApplyWindowInsetsListener { view,insets ->
            if(android.os.Build.VERSION.SDK_INT>=30) { val b=insets.getInsets(WindowInsets.Type.systemBars());view.setPadding(b.left,b.top,b.right,b.bottom) }
            else { @Suppress("DEPRECATION") view.setPadding(insets.systemWindowInsetLeft,insets.systemWindowInsetTop,insets.systemWindowInsetRight,insets.systemWindowInsetBottom) };insets
        }
        setContentView(root)
    }
    private var mark:()->Unit={}
    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out);out.putInt("days",days) }
    override fun onStart() { super.onStart();watched.forEach {it.registerOnSharedPreferenceChangeListener(changed)};startUpdates() }
    override fun onStop() { watched.forEach {it.unregisterOnSharedPreferenceChangeListener(changed)};updates?.cancel();super.onStop() }
    override fun onDestroy() { scope.cancel();super.onDestroy() }
    private companion object { const val CONTEXT_DAYS=14 }
    private fun startUpdates() {
        updates?.cancel()
        startedFor=owner()
        // Before anything is read, and not in the coroutine: nothing of another account waits for a turn.
        status.text="Reading saved history..."
        clearOther()
        updates=scope.launch {
            // What the phone already keeps is shown at once; the sources are asked after it, not before.
            try { val now=System.currentTimeMillis();show(sample(now,refresh=false),now,reading=true) }
            catch(e: CancellationException) {throw e}
            catch(e: Exception) { status.text="Reading live sensor and pump history..." }
            fun lookUp()=launch {
                val (of,old)=try { olderSettings(System.currentTimeMillis()) } catch(e: CancellationException) {throw e} catch(e: Exception) {return@launch}
                if(view.side(of,old))draw()
            }
            // Again at each visit: a CareLink file may have been imported meanwhile.
            var looking=lookUp()
            while(isActive) {
                try { val now=System.currentTimeMillis(); val data=sample(now);show(data,now) }
                catch(e: CancellationException) {throw e}
                catch(e: Exception) { clearOther();status.text="Could not refresh response points: ${e.message}" }
                // The account changed while the page was open, or the lookup failed.
                if(view.lacksSide&&!looking.isActive)looking=lookUp()
                delay(60_000)
            }
        }
    }
    protected open suspend fun sample(now: Long, refresh: Boolean = true): Sample {
        val settings=PhoneSettingsStore(this).load();val owner=ExerciseHistoryStore(this).accountKey(settings)
        val problem=if(refresh)PhoneRepository(this).refresh(maxAgeMs=60_000).lastError?.takeIf {it.isNotBlank()&&settings.source!=glucowatch.core.link.LinkSource.DEMO} else null
        val today=LocalDate.now();val zone=ZoneId.systemDefault()
        // One bound for the rows and the workouts: the longest span that can be shown, and before its first point a
        // fortnight and 16 hours of context (a correction two weeks before a meal still sets that meal's point).
        val from=now-(spans.maxOf {it.first}+CONTEXT_DAYS)*InsulinAnalytics.DAY-16*3_600_000L
        val first=Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
        val window=ExportWindow(LatestDevice.MINIMED_PUMP,first,first,today,first,allowIncomplete=true)
        val shared=HealthHistoryRepository(this)
        val rows=shared.rows(from,now+1,ExportRow::forAnalysis)
        val glucose=shared.glucose(rows)
        val (response,daily)=withContext(Dispatchers.Default) {
            val annotated=WorkoutAnnotations.add(rows,WorkoutStore(this@InsulinAnalysisActivity).inWindow(window,zone))
            val record=DayCoverage.pumpRecord(annotated,StoredDays(this@InsulinAnalysisActivity).files(settings,ExportPortal.CARELINK))
            InsulinResponse.analyse(annotated,glucose,now,record).let {it to daily(annotated,it,now,record)}
        }
        check(owner()==owner) { "Source changed; refreshing the selected account." }
        return Sample(response,glucose.maxOfOrNull {it.timeMillis},"Saved history + available live cache",problem,rows,glucose,owner,daily)
    }
    protected fun daily(rows: List<ExportRow>,response: InsulinResponse.Result,now: Long,record: List<LongRange>): List<InsulinDays.Day> {
        val zone=ZoneId.systemDefault();val today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return InsulinDays.of(rows.filter {it.timeMillis<=now},response.estimates,zone,today.minusDays(spans.maxOf {it.first}.toLong()).atStartOfDay(zone).toInstant().toEpochMilli(),now,record)
    }
    /** The Bolus Wizard's recorded ISF and ICR of the last half year, with the account they are from. */
    protected open suspend fun olderSettings(now: Long): Pair<String,List<ExportRow>> =
        HealthHistoryRepository(this).wizardSettings(now-183*InsulinAnalytics.DAY,now+1)
    private fun show(data: Sample,now: Long,reading: Boolean=false) { if(view.main(data.owner,Triple(data,now,reading)))draw() else clearOther() }
    /** Takes what is on the page away when it is not the selected account's. */
    private fun clearOther() { if(view.now()==null) { body.removeAllViews();status.text="Reading saved history..." } }
    private fun draw() {
        val (main,older)=view.now()?:return clearOther()
        val (data,now,reading)=main;val settings=older.orEmpty()
        val zone=ZoneId.systemDefault()
        fun stamp(t: Long)=DateTimeFormatter.ofPattern("dd MMM HH:mm",Locale.ENGLISH).format(Instant.ofEpochMilli(t).atZone(zone))
        val age=data.sensorTime?.let {(now-it)/60_000}
        val span=spans.first {it.first==days}.second
        status.text=(when {
            reading -> "Saved history, last $span; reading the sensor and pump now... "
            data.problem!=null -> "Saved history, last $span. The sources could not be read at ${stamp(now)}: ${data.problem.lineSequence().first()} "
            else -> "Updated ${stamp(now)}, last $span. ${data.source}. "
        })+(data.sensorTime?.let {"Latest CGM ${stamp(it)} (${age} min ago)."}?:"No cached CGM.")+if(reading)"" else " Refreshes every minute while open."
        body.removeAllViews()
        fun text(s: String,size: Float=15f,muted: Boolean=false) {body.addView(TextView(this).apply {text=s;textSize=size;setTextColor(if(muted)Brand.MUTED else Brand.TEXT);setPadding(0,10,0,10)})}
        text("Observed insulin response",24f)
        text("Calculated from your sensor, all the insulin the pump gave (boluses and all basal) and logged food. The values set in the pump are not used: they stand beside the result, to compare.",muted=true)
        val since=now-days*InsulinAnalytics.DAY
        val all=data.response.estimates
        val points=all.filter {it.time in since..now}
        val known=(settings+data.rows).filter {it.timeMillis<=now}
        val set=mapOf(true to InsulinComparison.setByHour(known,zone,InsulinComparison.Parameter.ISF),false to InsulinComparison.setByHour(known,zone,InsulinComparison.Parameter.ICR))
        val rates=BasalDelivery.rates(data.rows)
        // Calendar days: the last whole ones of the span and today, which has no total yet.
        val from=Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(days.toLong())
        val daily=data.daily.filter {it.date>=from}
        val rule=InsulinDays.mean(daily) {it.isf}
        val few="Too few in the last $span for a line"
        val panels=listOf(
            InsulinDayChart.Panel("Basal delivered","U/h",DayLines.scheduled(rates,zone,now),DayLines.delivered(rates,data.response.basalChanges,zone,since,now),null,"No basal rate in this span"),
            InsulinDayChart.Panel("ISF estimated from corrections","mg/dL per U",set.getValue(true),DayLines.estimated(points,zone) {it.isf},{it.isf},few,rule?.value),
            InsulinDayChart.Panel("ICR from food zones","g per U",set.getValue(false),DayLines.estimated(points,zone) {it.icr},{it.icr},few))
        // The key stands above the graphs: a first look needs it. They are there without points too, for the set values and the basal.
        fun number(v: Double)="%.1f".format(Locale.US,v)
        fun days(n: Int)=if(n==1)"1 day" else "mean of $n days"
        val meals=InsulinDays.mean(daily) {it.icr}
        /** What the pump is set to, to compare: one value, or the lowest and highest over the day. */
        fun inPump(isf: Boolean,unit: String)=set.getValue(isf).filterNotNull().takeIf {it.isNotEmpty()}?.let { v->
            text("Set in your pump: ${number(v.min())}${if(v.max()-v.min()>.05)" to ${number(v.max())}" else ""} $unit",17f) }
        fun date(d: LocalDate)=DateTimeFormatter.ofPattern("d MMM",Locale.ENGLISH).format(d)
        text("These numbers: ${date(from)} to ${date(from.plusDays(days.toLong()))}, by calendar day. The graphs and lists: the last $span.",14f,true)
        text(rule?.let {"ISF ${number(it.value)} mg/dL/U"}?:"ISF: no whole day with an unbroken pump record",22f)
        inPump(true,"mg/dL/U")
        text("The ${InsulinDays.ISF_RULE} rule: ${InsulinDays.ISF_RULE} ÷ all insulin of the day, boluses and basal"+(rule?.let {", ${days(it.days)}."}?:".")+" The ${InsulinDays.ISF_RULE} is a common value for rapid insulin, not one measured on you.",14f,true)
        text(meals?.let {"ICR ${number(it.value)} g/U"}?:"ICR: no meal with all its insulin known",22f)
        inPump(false,"g/U")
        text("Food zones: a meal's carbs ÷ its bolus and all basal from 3 h before to 3 h after"+(meals?.let {", ${days(it.days)}, ${daily.sumOf {d->d.meals}} meals."}?:".")+" Between closer meals the time is split in half. The record does not say which meal a bolus was for: one within 30 minutes is taken for it. Food within 15 minutes that shares one bolus counts as one meal.",14f,true)
        InsulinDays.mean(daily) {it.carbsPerUnit}?.let {
            text("Carbs per unit of all insulin: ${number(it.value)} g/U",17f)
            text("All carbs of a day ÷ all its insulin, ${days(it.days)}. Right only on days with every meal logged.",14f,true) }
        body.addView(insulinLegend(this))
        body.addView(InsulinDayChart(this,points,panels,data.response.basalChanges,since,now,zone),LinearLayout.LayoutParams(-1,(660*resources.displayMetrics.density).toInt()))
        text("An ISF or ICR line needs ${DayLines.ENOUGH} boluses or meals in an hour and the ones beside it; each counts once. Up to 3 days, short grey bars are the single basal changes. A ? over a dotted axis: no set value recorded for these hours. A ? beside an upright mark: the basal changed there, and nobody knows for how long.",14f,true)
        if(set.values.all {hours->hours.all {it==null}})text("The set ISF and ICR are not in your data: GlucoWatch does not get them from CareLink's live connection. Import a CareLink CSV report to see them (Export, CareLink).",14f)
        else if(set.values.any {hours->hours.any {it==null}})text("The set ISF and ICR come from your Bolus Wizard entries. An hour in which you never used it has no set value.",14f,true)
        // A stop whose end nobody saw is said with its start: it is not in any sum.
        data.response.basalChanges.filter {it.stopped&&it.end>since&&it.start<now}.let { stops->
            stops.filterIndexed { i,s->s.openEnd&&stops.getOrNull(i-1)?.let {it.end==s.start&&it.openEnd}!=true }.map { s->
                // Seen for a while before the answers ended: said from its first moment.
                var i=stops.indexOf(s);while(i>0&&stops[i-1].end==stops[i].start)i--
                stops[i].start
            }.distinct().filter {it>=since}.takeLast(5).forEach {text("Pump stopped ${stamp(it)}, length unknown.",14f)}
            stops.filter {!it.openEnd&&it.scheduled==null}.takeLast(5).forEach {text("Pump stopped ${stamp(it.start)} to ${stamp(it.end)}, scheduled rate unknown.",14f)}
        }
        for(isf in listOf(true,false)) {
            val point=points.lastOrNull {if(isf)it.isf!=null else it.icr!=null}
            val name=if(isf)"Latest ISF from a correction" else "Latest meal's ICR";val unit=if(isf)"mg/dL/U" else "g/U"
            if(point==null)text("$name: no point in the last $span",19f)
            else {
                text("$name: %.1f %s".format(Locale.US,if(isf)point.isf else point.icr,unit),22f)
                text(if(isf)"Observed ${stamp(point.time)}; window ${stamp(point.windowStart)} to ${stamp(point.windowEnd)} (${point.minutes} min). "+
                    (if(point.provisional)"Provisional: response is still evolving." else "Model window complete; remains a conditional estimate.")
                    else "Meal at ${stamp(point.time)}, ${"%.0f".format(Locale.US,point.carbsG)} g; food zone ${stamp(point.windowStart)} to ${stamp(point.windowEnd)}.",muted=true)
                set.getValue(isf)[Instant.ofEpochMilli(point.time).atZone(zone).hour]?.let {text("Set in the pump for this hour: %.1f $unit".format(Locale.US,it))}
                text((if(isf)"Insulin acting in this window" else "Insulin delivered: bolus and basal")+": ${units(point.effectiveU)}, of it ${units(point.effectiveBasalU)} basal.",14f,true)
                basalNote(point)?.let {text(it)}
            }
        }
        if(points.isEmpty())text(all.lastOrNull()?.let {"No response point in the last $span; the latest is from ${stamp(it.time)}."+
                if(it.time>=now-spans.maxOf {s->s.first}*InsulinAnalytics.DAY&&days<spans.maxOf {s->s.first})" Pick more days above to see it." else ""}
            ?:data.response.noPointsReason?:"Waiting for observations.",muted=true)
        read(data,since,now,span).forEach {text(it,14f)}
        if(points.isNotEmpty()) {
            text("Day by day",18f)
            daily.filter {it.units!=null||it.icr!=null}.reversed().forEach { d->
                text(DateTimeFormatter.ofPattern("EEE d MMM",Locale.ENGLISH).format(d.date)+"  "+listOfNotNull(d.isf?.let {"ISF ${number(it)}"},
                    d.icr?.let {"ICR ${number(it)} (${d.meals} ${if(d.meals==1)"meal" else "meals"})"},d.units?.let {"${number(it)} U in all"}).joinToString(" · "),14f) }
            text("Latest value of each bolus or meal",18f)
            points.groupBy {it.windowStart to (it.isf!=null)}.values.map {it.last()}.sortedBy {it.time}.takeLast(12).reversed().forEach { p->text("${stamp(p.time)}  "+if(p.isf!=null)"ISF %.1f mg/dL/U".format(Locale.US,p.isf) else "ICR %.1f g/U".format(Locale.US,p.icr)+(basalNote(p)?.let {"\n$it"}?:""),14f) }
        }
        text("The ISF from corrections is a model's estimate, not a measurement. It uses corrections without food, from 90 minutes: another meal, exercise, an unconfirmed dose or a gap in the sensor readings leaves one out. A basal nobody knows the amount of, or a break in the pump's record, leaves out a correction, a food zone or a day. A known basal change is counted and shown.",muted=true)
        text("Assumptions: 6-hour triangular insulin action and complete food logs. All basal counts, also what covers the glucose your body makes itself, so these are other numbers than the ones set in a pump. This is retrospective analysis updated with incoming readings, not measured absorption or a dose recommendation. Recorded pump settings stay separate in exports.",muted=true)
    }
    private fun units(u: Double)="%.2f U".format(Locale.US,u)
    /** What the basal did in a point's window, with its size and direction; null when it kept to the pattern. */
    private fun basalNote(p: InsulinResponse.Estimate): String? {
        val parts=listOfNotNull(
            "▲ ${units(p.basalAboveU)} above".takeIf {p.basalAboveU>=.05},
            "▼ ${units(p.basalBelowU)} below".takeIf {p.basalBelowU>=.05})
        val size=if(parts.isEmpty())null else "Basal ${parts.joinToString(" and ")} the pump's pattern."
        return size
    }
    /** What was read in this span, and why doses and meals gave no point. */
    private fun read(data: Sample,since: Long,now: Long,span: String): List<String> {
        val rows=data.rows.filter {it.timeMillis in since..now}
        fun n(count: Int,one: String,many: String=one+"s")="$count ${if(count==1)one else many}"
        val doses=BolusLedger.records(rows).count {(it.insulinU?:0.0)>0}
        val out=mutableListOf("Read for the last $span: ${n(data.glucose.count {it.timeMillis in since..now},"sensor reading")}, ${n(doses,"bolus","boluses")}, "+
            "${n(ReportMeal.read(rows).size,"meal")}, ${n(data.response.basalChanges.count {it.end>since&&it.start<now},"basal change")}.")
        val windows=data.response.windows.filter {it.time in since..now}
        for(food in listOf(false,true)) {
            val these=windows.filter {it.food==food}
            if(these.isEmpty()) { out+=if(food)"No meal in this span, so no ICR." else "No bolus without food in this span, so no ISF.";continue }
            val left=these.mapNotNull {it.reason}.groupingBy {it}.eachCount().entries.sortedByDescending {it.value}
            if(left.isNotEmpty())out+=(if(food)"Meals" else "Boluses without food")+" that gave no point (${left.sumOf {it.value}} of ${these.size}): "+
                left.joinToString("; ") {"${it.value} × ${it.key.text}"}+"."
        }
        return out
    }
}
