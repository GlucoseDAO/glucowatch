package io.github.antonkulaga.glucowatch.phone

import android.content.*
import glucowatch.core.*
import glucowatch.core.link.LinkSource
import glucowatch.core.store.*
import kotlinx.coroutines.runBlocking
import java.io.File
import java.time.*

internal object StorageIntegrationCheck {
    private fun magic(input:java.io.InputStream)=input.use {stream->ByteArray(4).also {java.io.DataInputStream(stream).readFully(it)}.toString(Charsets.US_ASCII)}
    fun verify(target:Context)=runBlocking {
        val folder=File.createTempFile("track-integration-","",target.cacheDir).apply {delete();mkdirs()}
        val names=mutableSetOf<String>();val prefix="tracks-test-${java.util.UUID.randomUUID()}-"
        val isolated=object:ContextWrapper(target){
            override fun getApplicationContext():Context=this
            override fun getFilesDir()=folder
            override fun getSharedPreferences(name:String,mode:Int):android.content.SharedPreferences {names+=name;return super.getSharedPreferences(prefix+name,mode)}
        }
        var published:android.net.Uri?=null
        try {
            val settingsStore=PhoneSettingsStore(isolated)
            val settings=settingsStore.load().copy(source=LinkSource.SHARE,username="synthetic-tracks",password="",nightscoutUrl="",nightscoutToken="",carelinkAccount="",alsoFrom=emptySet(),automaticModel=false,predictorId=LinearTrendPredictor.ID)
            settingsStore.save(settings)
            val day=LocalDate.now().minusDays(1);val zone=ZoneId.systemDefault();val start=day.atTime(10,0).atZone(zone).toInstant().toEpochMilli()
            val rows=listOf(ExportRow(start,ExportRow.SOURCE_DEXCOM_SHARE,ExportRow.KIND_GLUCOSE,glucoseMgdl=110),
                ExportRow(start+300_000,ExportRow.SOURCE_DEXCOM_SHARE,ExportRow.KIND_GLUCOSE,glucoseMgdl=120),
                ExportRow(start,ExportRow.SOURCE_CARELINK,ExportRow.KIND_REPORTED_BASAL,basalRateUPerH=1.0),
                ExportRow(start+60_000,ExportRow.SOURCE_CARELINK,ExportRow.KIND_BOLUS,insulinU=1.5,bolusId="1",detail="first"),
                ExportRow(start+60_000,ExportRow.SOURCE_CARELINK,ExportRow.KIND_BOLUS,insulinU=2.0,bolusId="2",detail="second"))
            val history=ExerciseHistoryStore(isolated);val tracks=PhoneTracks(isolated)
            history.save(rows,settings);val sequence=tracks.store.refresh().sequence
            history.save(rows.reversed(),settings);check(tracks.store.refresh().sequence==sequence){"Identical reordered history added a commit"}
            val before=StoreTracks(tracks.store,tracks.store.refresh(),setOf(tracks.owner(settings))).read("glucose",start,start+600_000).rows
            android.os.SystemClock.sleep(5)
            history.save(listOf(rows.first().copy(glucoseMgdl=155)),settings)
            val corrected=HealthHistoryRepository(isolated).rows(start,start+600_000)
            check(corrected.filter {it.toReading()!=null}.size==2&&corrected.single {it.timeMillis==start&&it.toReading()!=null}.glucoseMgdl==155)
            check(corrected.filter {it.kind==ExportRow.KIND_BOLUS}.map {it.bolusId to it.detail}.toSet()==setOf("1" to "first","2" to "second")){"Same-time events lost their native identities"}
            val report=PhoneExport.empty(zone).withHistory(listOf(rows.first(),rows.first().copy(source=ExportRow.SOURCE_DEXCOM_CLARITY),
                rows[1].copy(source="nightscout"),ExportRow(start,"phone_log",ExportRow.KIND_BOLUS,insulinU=1.0)),emptyList())
            check(report.glucose.size==2&&report.glucoseSource.contains("Nightscout")&&report.pump.single().insulin==1.0){"Stored export lost its source or manual treatment context"}
            val after=StoreTracks(tracks.store,tracks.store.refresh(),setOf(tracks.owner(settings))).read("glucose",start,start+600_000).rows
            check(after.single {it.time==start+300_000}.arrived==before.single {it.time==start+300_000}.arrived){"Unchanged data lost its arrival time"}
            isolated.getSharedPreferences("cache",0).edit().clear().commit()
            check(HealthHistoryRepository(isolated).rows(start,start+600_000).any {it.glucoseMgdl==155})
            val now=System.currentTimeMillis()
            tracks.heartRecord("health_connect:synthetic","record",listOf(TrackRow(start,now,80.0,recordId="record:1")),listOf(Span(start,start+60_000)))
            val other=settings.copy(username="another-synthetic-profile");settingsStore.save(other)
            check(HealthHistoryRepository(isolated).rows(start,start+600_000).none {it.glucoseMgdl!=null})
            check(tracks.heartSamples(start,start+600_000).single().bpm==80)
            check(tracks.source(other,start,start+600_000).read("heartrate",start,start+600_000,asOf=start+60_000).rows.isEmpty())
            check(runCatching {history.save(rows,settings)}.isFailure){"A stale profile was allowed to write"}
            settingsStore.save(settings)
            val log=FoodLog(isolated);val meal=log.add(20.0,"synthetic",null,2.0,InsulinKind.BASAL)
            tracks.syncManual()
            check(StoreTracks(tracks.store,tracks.store.refresh(),setOf(PhoneTracks.BODY)).read("long_acting",meal.timeMillis,meal.timeMillis+1).rows.single().value==2.0)
            log.remove(meal.timeMillis);tracks.syncManual()
            check(StoreTracks(tracks.store,tracks.store.refresh(),setOf(PhoneTracks.BODY)).read("long_acting",meal.timeMillis,meal.timeMillis+1).rows.isEmpty())
            // Eaten at 10, entered at 13: kept once, at the time it was eaten, in the log, the store and the report.
            fun stored(at:Long)=StoreTracks(tracks.store,tracks.store.refresh(),setOf(PhoneTracks.BODY)).read("carbs",at,at+1).rows.map {it.value}
            val eaten=now-3*3_600_000L
            val dose=log.add(0.0,"",null,insulin=1.0,at=eaten);val late=log.add(42.0,"breakfast",null,label="Oats",answers="",at=eaten)
            check(dose.timeMillis==eaten&&late.timeMillis==eaten+1) {"A meal and a dose of one minute share an identity"}
            log.comment(late.timeMillis,"my comment");tracks.syncManual();check(stored(late.timeMillis)==listOf(42.0))
            val earlier=eaten-24*3_600_000L
            val moved=log.move(late.timeMillis,earlier)!!;tracks.syncManual()
            check(moved.timeMillis==earlier&&moved.carbs==42.0&&moved.note=="breakfast"&&moved.label=="Oats"&&moved.comment=="my comment") {"A moved meal lost what it had"}
            check(log.all().count {it.isMeal&&it.carbs==42.0}==1&&stored(late.timeMillis).isEmpty()&&stored(earlier)==listOf(42.0)) {"A moved meal is kept twice or not at all"}
            check(log.all().any {it.timeMillis==eaten&&it.insulin==1.0}) {"Moving a meal took the dose of the same minute along"}
            check(log.reportBody(earlier,earlier+1).meals.single().carbs==42.0&&log.reportBody(eaten,now).meals.isEmpty()) {"The report has a moved meal at its old time"}
            check(log.move(earlier,earlier)==moved&&log.move(earlier+5,now)==null)
            log.remove(earlier);log.remove(eaten);tracks.syncManual()
            val foodPrefs=isolated.getSharedPreferences("food",0)
            val oldTime=now-90*86_400_000L
            val photo=folder.resolve("food/old-meal.jpg").apply {parentFile!!.mkdirs();writeBytes(byteArrayOf(1,2,3))}
            val pendingPhoto=folder.resolve("food/pending-camera.jpg").apply {writeBytes(byteArrayOf(4,5,6))}
            val oldText=listOf(oldTime.toString(),"23.0",photo.name,"old; note, with punctuation","1.5","BOLUS","10.0","12.0","250.0","320.0","1")
                .joinToString(",") {android.net.Uri.encode(it)}
            check(foodPrefs.edit().putString("entries",oldText).commit())
            val old=log.all().single()
            check(old.fat==10.0&&old.protein==12.0&&old.mass==250.0&&old.kcal==320.0&&old.estimated)
            log.add(15.0,"new meal",null)
            tracks.syncManual()
            check(photo.isFile&&pendingPhoto.isFile&&log.all().any {it.timeMillis==oldTime}) {"An old meal or another camera photo expired during a new save"}
            val allText=foodPrefs.getString("entries","")!!
            foodPrefs.edit().remove("entries").commit() // Simulate a feature cache being lost or cleaned.
            tracks.syncManual()
            val durable=StoreTracks(tracks.store,tracks.store.refresh(),setOf(PhoneTracks.BODY))
            check(durable.read("energy",oldTime,oldTime+1).rows.single().value==320.0) {"Feature cleanup removed the durable meal"}
            check(durable.read("meal",oldTime,oldTime+1).rows.single().label==old.note)
            check(durable.read("meal_photo",oldTime,oldTime+1).rows.single().label==photo.name)
            foodPrefs.edit().putString("entries",allText).commit()
            log.remove(oldTime);tracks.syncManual()
            check(!photo.exists()&&pendingPhoto.isFile)
            check(StoreTracks(tracks.store,tracks.store.refresh(),setOf(PhoneTracks.BODY)).read("energy",oldTime,oldTime+1).rows.isEmpty())
            tracks.keepModelResult("synthetic-model",oldTime,values=listOf("number" to 12.0),details="[{\"name\":\"number\",\"unit\":\"g\",\"value\":12},{\"name\":\"missing\",\"unit\":\"g\",\"value\":null}]")
            tracks.keepModelResult("synthetic-online",oldTime+1,text="Synthetic saved answer")
            val models=StoreTracks(tracks.store,tracks.store.refresh(),setOf(PhoneTracks.BODY))
            check(models.read("model_result",oldTime,oldTime+1).rows.single().label!!.contains("\"value\":null"))
            check(models.read("model_answer",oldTime,oldTime+2).rows.single().label=="Synthetic saved answer")
            val archive=PhonePredictionArchive(isolated)
            val state=PhoneState(settings,listOf(GlucoseReading(start,155,Trend.Flat)),emptyList(),null,null,now)
            repeat(45){i->val at=now-3_000_000+i*60_000;archive.save(state,Prediction("Synthetic selected model",listOf(PredictedPoint(at+300_000,150.0))),at)}
            check(archive.load(limit=100).size==45){"Forecast storage is still capped at forty"}
            val newest=archive.load();check(newest.size==40&&archive.load(before=newest.first().savedAt).size==5)
            val oldest=archive.load(limit=100).first();check(archive.load(at=oldest.savedAt).single().modelRevision!=null)
            check(oldest.originAt==start)
            TrackImports(tracks.store).delete(tracks.owner(settings),"glucose",start,start+1)
            check(HealthHistoryRepository(isolated).rows(start,start+600_000).none {it.timeMillis==start&&it.toReading()!=null})
            history.save(rows,settings)
            check(HealthHistoryRepository(isolated).rows(start,start+600_000).none {it.timeMillis==start&&it.toReading()!=null}){"Legacy history resurrected a deletion"}
            val window=ExportWindow(LatestDevice.MINIMED_PUMP,day.minusDays(2),day.minusDays(2),day,day.minusDays(2))
            val stored=StoredExportPlan.build(corrected,window,zone)
            check(stored.missing.getValue(ExportPortal.CLARITY).all {it.end<day}){"Stored dates were scheduled for redownload"}
            val pending=HistoryExportStore(isolated);pending.begin(window,true,settings,now);pending.ranges(stored.missing)
            pending.record(ExportPortal.CLARITY,"Timestamp (YYYY-MM-DDThh:mm:ss),Glucose Value (mg/dL)\n${day.minusDays(1)}T10:00:00,110\n",HistoricalCsv.DateOrder.DAY_FIRST,0)
            check(pending.load(settings)?.ranges==stored.missing){"Missing-date requests were lost on resume"};pending.clear()
            val output=folder.resolve("export")
            val exported=tracks.store.readCommitted {generation->TrackExport(tracks.store).export(tracks.owners(settings),listOf("glucose","bolus","heartrate"),start,start+600_000,output.toPath(),generation)}
            check(exported.files.size>=3&&exported.files.all {file->magic(file.path.toFile().inputStream())=="PAR1"})
            val file=exported.files.first().path.toFile()
            published=ReportFiles.publishFile(isolated,"synthetic-track-test-${java.util.UUID.randomUUID()}.parquet","application/vnd.apache.parquet",file,ReportFiles.exports(TrackExportActivity.MIME))
            check(isolated.contentResolver.openInputStream(published!!)?.let(::magic)=="PAR1")
        } finally {
            published?.let {target.contentResolver.delete(it,null,null)}
            names.toList().forEach {isolated.getSharedPreferences(it,0).edit().clear().commit()}
            check(folder.canonicalFile.parentFile==target.cacheDir.canonicalFile);folder.deleteRecursively()
        }
    }
}
