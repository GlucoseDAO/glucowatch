package io.github.antonkulaga.glucowatch.phone

import android.content.*
import android.os.Bundle
import glucowatch.core.*
import glucowatch.core.link.LinkSource
import glucowatch.core.store.*
import java.time.*
import kotlin.math.*

/** Synthetic fixtures in a separate private folder/prefs. No account, public original or network is used. */
internal object StorageUiFixture {
    fun context(base:Context):Context {
        val root=base.cacheDir.resolve("storage-ui-fixture").apply {mkdirs()}
        return object:ContextWrapper(base){
            override fun getApplicationContext():Context=this
            override fun getFilesDir()=root.resolve("files").apply {mkdirs()}
            override fun getCacheDir()=root.resolve("cache").apply {mkdirs()}
            override fun getSharedPreferences(name:String,mode:Int)=base.getSharedPreferences("storage-ui-fixture-$name",mode)
        }
    }
    fun seed(context:Context,demo:Boolean=false){
        val settingsStore=PhoneSettingsStore(context)
        val settings=settingsStore.load().copy(source=if(demo)LinkSource.DEMO else LinkSource.SHARE,username="synthetic-storage",password="",nightscoutUrl="",nightscoutToken="",carelinkAccount="",alsoFrom=emptySet(),automaticModel=false,predictorId=LinearTrendPredictor.ID,unit=GlucoseUnit.MGDL)
        settingsStore.save(settings)
        val tracks=PhoneTracks(context);val zone=ZoneId.systemDefault();val now=System.currentTimeMillis()
        listOf(LocalDate.now().minusDays(1),LocalDate.now()).forEach {day->
            val from=day.atStartOfDay(zone).toInstant().toEpochMilli();val until=minOf(day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),now)
            val rows=buildList {
                var time=from;var i=0
                while(time<until){add(ExportRow(time,ExportRow.SOURCE_DEXCOM_SHARE,ExportRow.KIND_GLUCOSE,glucoseMgdl=(130+25*sin(i/12.0)).toInt()));time+=300_000;i++}
                add(ExportRow(from,ExportRow.SOURCE_CARELINK,ExportRow.KIND_REPORTED_BASAL,basalRateUPerH=.8))
                if(from+10*3_600_000L<until){add(ExportRow(from+10*3_600_000L,ExportRow.SOURCE_CARELINK,ExportRow.KIND_BOLUS,insulinU=1.5,bolusId="synthetic-$day"));add(ExportRow(from+10*3_600_000L,ExportRow.SOURCE_CARELINK,ExportRow.KIND_MEAL,carbsG=25.0))}
            }
            ExerciseHistoryStore(context).save(rows,settings)
            val samples=(0 until 120).map {TrackRow(from+it*60_000L,now,75.0+10*sin(it/10.0),recordId="$day:$it")}.filter {it.time<until}
            tracks.heartRecord("health_connect:synthetic","heart-$day",samples,listOf(Span(from,minOf(from+120*60_000,until))))
        }
        val start=LocalDate.now().minusDays(1).atTime(10,0).atZone(zone).toInstant().toEpochMilli()
        val native="Synthetic storage workout $start".toByteArray()
        val workout=Workout(Workout.digest(native),"Synthetic stored run","Run",start,start+90*60_000,null,null,5400.0,100.0,100.0,
            (0..90).map {WorkoutSample(start+it*60_000L,130+(15*sin(it/8.0)).toInt(),1.0,200.0+it,it*60.0)})
        WorkoutStore(context).import(StravaArchive.Recording(workout,native,"synthetic.strava"))
        context.getSharedPreferences("export-draft",0).edit().putString("start",LocalDate.now().minusDays(1).toString()).putString("end",LocalDate.now().minusDays(1).toString()).putInt("days",1).putString("content",ExportContent.SENSOR_AND_PUMP.name).putBoolean("incomplete",true).apply()
    }
}

class StorageUiPreviewActivity:TrackHistoryActivity(){
    override fun attachBaseContext(base:Context){super.attachBaseContext(StorageUiFixture.context(base))}
    override fun onCreate(state:Bundle?){StorageUiFixture.seed(this);super.onCreate(state)}
}
class StorageExportPreviewActivity:TrackExportActivity(){
    override fun attachBaseContext(base:Context){super.attachBaseContext(StorageUiFixture.context(base))}
    override fun onCreate(state:Bundle?){StorageUiFixture.seed(this);super.onCreate(state)}
}
class StorageAboutPreviewActivity:AboutDetailsActivity(){
    override fun attachBaseContext(base:Context){super.attachBaseContext(StorageUiFixture.context(base))}
    override fun onCreate(state:Bundle?){StorageUiFixture.seed(this);super.onCreate(state)}
}
class StorageExportFlowPreviewActivity:MainActivity(){
    override fun attachBaseContext(base:Context){super.attachBaseContext(StorageUiFixture.context(base))}
    override fun onCreate(savedInstanceState:Bundle?){StorageUiFixture.seed(this,demo=true);intent.putExtra("phoneDestination","EXPORT");super.onCreate(savedInstanceState)}
}
