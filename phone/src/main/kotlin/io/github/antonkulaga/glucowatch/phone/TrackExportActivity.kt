package io.github.antonkulaga.glucowatch.phone

import android.app.DatePickerDialog
import android.content.*
import android.os.Bundle
import android.widget.*
import glucowatch.core.store.*
import kotlinx.coroutines.*
import java.io.File
import java.time.*
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Local export only: the chosen range is indexed from saved files before Parquet is produced. */
open class TrackExportActivity:PhoneScreenActivity(PhoneDestination.EXPORT) {
    private val scope=MainScope();private var loading:Job?=null
    private lateinit var body:LinearLayout
    private lateinit var results:LinearLayout
    private var start=LocalDate.now().minusDays(7);private var end=LocalDate.now().minusDays(1)
    private val selected=linkedSetOf<String>()
    override fun onCreate(state:Bundle?){
        super.onCreate(state);body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(10),dp(18),dp(24))}
        setContentView(ScrollView(this).apply {setBackgroundColor(Brand.BACKGROUND);addView(body)})
    }
    override fun onStart(){super.onStart();render()}
    override fun onStop(){loading?.cancel();super.onStop()}
    override fun onDestroy(){scope.cancel();super.onDestroy()}
    private fun render(){
        loading?.cancel();body.removeAllViews()
        text("Export stored tracks",28f)
        text("Uses stored observations and existing provider/workout files. No provider download or network request is made. Select dates, check availability, then choose signals. The result is a ZIP containing Parquet files organized by signal; high-rate data is also organized by UTC day and source.",15f)
        button("From: $start"){date(start){start=it;render()}}
        button("Through: $end"){date(end){end=it;render()}}
        val status=text("Check the selected dates to see what is stored.")
        results=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        button("Check stored data"){
            if(start>end){status.text="Choose a start date before the end date.";return@button}
            loading?.cancel()
            results.removeAllViews()
            loading=scope.launch {
                try {
                    val settings=PhoneSettingsStore(this@TrackExportActivity).load();val tracks=PhoneTracks(this@TrackExportActivity);val key=tracks.owner(settings)
                    val zone=ZoneId.systemDefault();val from=start.atStartOfDay(zone).toInstant().toEpochMilli();val until=end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val inventory=withContext(Dispatchers.IO){
                        PhoneRepository(this@TrackExportActivity).archiveAvailable()
                        tracks.prepare(settings,from,until){message->ensureActive();runOnUiThread {status.text=message}}
                        tracks.inventory(settings).filter {it.from<until&&it.until>=from}
                    }
                    check(tracks.owner(PhoneSettingsStore(this@TrackExportActivity).load())==key){"Source changed; check the range again."}
                    status.text=if(inventory.isEmpty())"No stored tracks in this interval. Use Import to load matching originals; missing data is not zero."else
                        "${inventory.map {it.signal}.distinct().size} signals have stored segments in this interval. Observations may have gaps; known recording coverage and unavailable ranges are exported separately."
                    val options=LinearLayout(this@TrackExportActivity).apply {orientation=LinearLayout.VERTICAL}
                    val ids=inventory.map {it.signal}.distinct().sorted()
                    selected.retainAll(ids);if(selected.isEmpty())selected.addAll(ids)
                    ids.forEach {id->options.addView(CheckBox(this@TrackExportActivity).apply {text="${id.replace('_',' ')} · ${Signals[id].unit}";setTextColor(Brand.TEXT);isChecked=id in selected
                        setOnCheckedChangeListener {_,on->if(on)selected.add(id)else selected.remove(id)}
                    })};results.addView(options)
                    button("Save Parquet bundle",results){
                        if(selected.isEmpty()){status.text="Choose at least one stored signal.";return@button}
                        loading=scope.launch {write(tracks,settings,key,from,until,selected.toList(),status)}
                    }
                }catch(e:CancellationException){throw e}catch(e:Exception){status.text="Stored-data check failed: ${e.message}"}
            }
        }
        body.addView(results)
    }
    private suspend fun write(tracks:PhoneTracks,settings:PhoneSettings,key:String,from:Long,until:Long,signals:List<String>,status:TextView){
        val temp=withContext(Dispatchers.IO){File.createTempFile("track-export-","",cacheDir).apply {delete();mkdirs()}}
        try {
            status.text="Writing Parquet from stored observations…"
            val artifact=withContext(Dispatchers.IO){
                check(tracks.owner(PhoneSettingsStore(this@TrackExportActivity).load())==key){"Source changed."}
                val result=tracks.store.readCommitted {generation->TrackExport(tracks.store).export(tracks.owners(settings),signals,from,until,temp.resolve("tracks").toPath(),generation)}
                val archive=temp.resolve("tracks.zip")
                ZipOutputStream(archive.outputStream().buffered()).use {zip->
                    result.files.forEach {file->ensureActive();zip.putNextEntry(ZipEntry(temp.resolve("tracks").toPath().relativize(file.path).toString().replace('\\','/')));file.path.toFile().inputStream().use {it.copyTo(zip,65536)};zip.closeEntry()}
                    zip.putNextEntry(ZipEntry("README.txt"));zip.write(("GlucoPhone stored tracks\nRange: ${Instant.ofEpochMilli(from)} to ${Instant.ofEpochMilli(until)} (exclusive)\nSource times are UTC milliseconds. Missing values are null, not zero. Coverage and unavailable ranges are in .spans.parquet. Original provider/workout files are not included.\n").toByteArray(Charsets.UTF_8));zip.closeEntry()
                }
                check(tracks.owner(PhoneSettingsStore(this@TrackExportActivity).load())==key){"Source changed before publishing the export."}
                val zone=ZoneId.systemDefault()
                val name="GlucoPhone-tracks-${Instant.ofEpochMilli(from).atZone(zone).toLocalDate()}-${Instant.ofEpochMilli(until-1).atZone(zone).toLocalDate()}.zip"
                ensureActive()
                val uri=ReportFiles.publishFile(this@TrackExportActivity,name,MIME,archive,ReportFiles.exports(MIME)){
                    ensureActive();check(tracks.owner(PhoneSettingsStore(this@TrackExportActivity).load())==key){"Source changed during export."}
                }
                Triple(uri,result.rows,result.unavailable.size)
            }
            status.text="Saved ${artifact.second} observations to Download/GlucoPhone/Exports/Parquet."+if(artifact.third>0)" ${artifact.third} signals have unavailable ranges; inspect their spans files."else""
            button("Share Parquet bundle",results){
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(MIME).putExtra(Intent.EXTRA_STREAM,artifact.first)
                    .apply {clipData=ClipData.newRawUri("Stored track export",artifact.first);addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)},"Share stored track data"))
            }
        }catch(e:CancellationException){throw e}catch(e:Exception){status.text="Export failed: ${e.message}"}
        finally {withContext(NonCancellable+Dispatchers.IO){check(temp.parentFile?.canonicalFile==cacheDir.canonicalFile);temp.deleteRecursively()}}
    }
    private fun date(value:LocalDate,picked:(LocalDate)->Unit){DatePickerDialog(this,{_,y,m,d->picked(LocalDate.of(y,m+1,d))},value.year,value.monthValue-1,value.dayOfMonth).show()}
    private fun text(value:String,size:Float=16f)=TextView(this).apply {text=value;textSize=size;setTextColor(if(size<16)Brand.MUTED else Brand.TEXT);setPadding(0,dp(8),0,dp(8))}.also(body::addView)
    private fun button(value:String,parent:LinearLayout=body,action:()->Unit){parent.addView(Button(this).apply {text=value;Brand.style(this,false);setOnClickListener {action()}})}
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    companion object {const val MIME="application/vnd.glucophone.tracks+zip"}
}
