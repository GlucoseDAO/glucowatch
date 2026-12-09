package io.github.antonkulaga.glucowatch.phone

import android.app.DatePickerDialog
import android.os.Bundle
import android.widget.*
import glucowatch.core.store.*
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter

/** Reads the committed store and compatible older history, without requesting provider downloads. */
open class TrackHistoryActivity:PhoneScreenActivity(PhoneDestination.ABOUT) {
    private val scope=MainScope();private var loading:Job?=null
    private lateinit var body:LinearLayout
    private var day=LocalDate.now();private var signal:String?=null;private var source:String?=null
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(10),dp(18),dp(24))}
        setContentView(ScrollView(this).apply {setBackgroundColor(Brand.BACKGROUND);addView(body)})
    }
    override fun onStart(){super.onStart();load()}
    override fun onStop(){loading?.cancel();super.onStop()}
    override fun onDestroy(){scope.cancel();super.onDestroy()}
    private fun load(){
        loading?.cancel();body.removeAllViews()
        text("Stored history",28f)
        val zone=ZoneId.systemDefault();val from=day.atStartOfDay(zone).toInstant().toEpochMilli();val until=day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        button("‹ Previous day"){day=day.minusDays(1);load()}
        button("${day.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy"))} ▾"){
            DatePickerDialog(this,{_,y,m,d->day=LocalDate.of(y,m+1,d);load()},day.year,day.monthValue-1,day.dayOfMonth).apply {datePicker.maxDate=System.currentTimeMillis()}.show()
        }
        if(day<LocalDate.now())button("Next day ›"){day=day.plusDays(1);load()}
        text("Times shown in ${zone.id}. This page reads stored observations; opening it does not fetch from a provider.",14f)
        val status=text("Reading saved tracks…")
        loading=scope.launch {
            try {
                val settings=PhoneSettingsStore(this@TrackHistoryActivity).load();val tracks=PhoneTracks(this@TrackHistoryActivity);val key=tracks.owner(settings)
                val data=withContext(Dispatchers.IO){
                    tracks.prepare(settings,from,until){ensureActive()}
                    val reader=tracks.source(settings,from,until)
                    val available=tracks.inventory(settings).filter {it.from<until&&it.until>=from&&it.signal!="glucose_forecast"&&Signals[it.signal].dense==null}
                    Triple(reader,available,tracks.store.problems())
                }
                check(tracks.owner(PhoneSettingsStore(this@TrackHistoryActivity).load())==key){"Source changed. Reopen stored history."}
                val ids=data.second.map {it.signal}.distinct()
                if(ids.isEmpty()){status.text="No stored observations for this day. Import matching provider or activity files; a missing track is not a recorded zero.";return@launch}
                if(signal !in ids)signal=if("glucose" in ids)"glucose"else ids.first();val id=signal!!
                button("Signal: ${title(id)} ▾"){
                    android.app.AlertDialog.Builder(this@TrackHistoryActivity).setTitle("Stored signal").setItems(ids.map(::title).toTypedArray()){_,i->signal=ids[i];source=null;load()}.show()
                }
                val sources=data.second.filter {it.signal==id}.map {it.source}.distinct()
                if(source !in sources)source=sources.first();val selected=source!!
                button("Source: ${PhoneExport.sourceName(selected)} ▾"){
                    android.app.AlertDialog.Builder(this@TrackHistoryActivity).setTitle("Stored source").setItems(sources.map {PhoneExport.sourceName(it)}.toTypedArray()){_,i->source=sources[i];load()}.show()
                }
                val read=withContext(Dispatchers.IO){val now=System.currentTimeMillis();data.first.read(id,from,minOf(until,now+1),now,selected)}
                status.text="${title(id)} · ${Signals[id].unit}\n${read.rows.size} observations · ${if(data.second.first {it.signal==id&&it.source==selected}.body)"device/body track"else"selected profile"}\n"+
                    if(read.unavailable.isNotEmpty())"Some stored files are unavailable. Affected ranges stay unknown."else if(read.covered.isEmpty())"Recording coverage was not supplied; gaps remain unknown."else"${read.covered.size} recorded coverage intervals."
                if(data.third.isNotEmpty())text("Storage check: ${data.third.joinToString {it.what}}",14f)
                body.addView(TrackHistoryChart(this@TrackHistoryActivity,read.rows,Signals[id],from,until),LinearLayout.LayoutParams(-1,dp(230)))
                val detail=text("Move the time slider to inspect a stored observation.")
                val slider=SeekBar(this@TrackHistoryActivity).apply {max=1000;contentDescription="Stored history time slider";thumbTintList=android.content.res.ColorStateList.valueOf(Brand.TEXT);progressTintList=android.content.res.ColorStateList.valueOf(Brand.MUTED)}
                slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                    override fun onStartTrackingTouch(bar:SeekBar){};override fun onStopTrackingTouch(bar:SeekBar){}
                    override fun onProgressChanged(bar:SeekBar,value:Int,user:Boolean){
                        val at=from+(until-from)*value/1000;val nearest=read.rows.minByOrNull {kotlin.math.abs(it.time-at)}
                        val clock=DateTimeFormatter.ofPattern("d MMM HH:mm:ss").withZone(zone)
                        detail.text="Selected: ${clock.format(Instant.ofEpochMilli(at))}\n"+(nearest?.let {
                            "Nearest stored observation: ${clock.format(Instant.ofEpochMilli(it.time))}\n${it.value?.let {v->"$v ${Signals[id].unit}"}?:it.label.orEmpty()}\nArrived: ${clock.format(Instant.ofEpochMilli(it.arrived))}\nSource: $selected"
                        }?:"No observations stored.")
                    }
                });body.addView(slider)
                button("Refresh stored history"){load()}
            }catch(e:CancellationException){throw e}catch(e:Exception){status.text="History unavailable: ${e.message}"}
        }
    }
    private fun title(id:String)=id.replace('_',' ').replaceFirstChar {it.uppercase()}
    private fun text(value:String,size:Float=16f)=TextView(this).apply {text=value;textSize=size;setTextColor(if(size<16)Brand.MUTED else Brand.TEXT);setPadding(0,dp(7),0,dp(7))}.also(body::addView)
    private fun button(value:String,action:()->Unit){body.addView(Button(this).apply {text=value;Brand.style(this,false);setOnClickListener {action()}})}
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
}
