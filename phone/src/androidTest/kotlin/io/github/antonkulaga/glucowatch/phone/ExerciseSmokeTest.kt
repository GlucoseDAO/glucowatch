package io.github.antonkulaga.glucowatch.phone

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import glucowatch.core.*
import java.io.File

/** Explicit local archive smoke test, no network and no added test framework dependency.
 * adb shell am instrument -w -e archive <private-file> <test-package>/.ExerciseSmokeTest
 */
class ExerciseSmokeTest : Instrumentation() {
    private lateinit var options: Bundle
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); options = arguments ?: Bundle(); start() }
    override fun onStart() {
        val result = Bundle()
        try {
            if (options.getString("mode") == "ppg-fixtures") {
                val folder = java.io.File(options.getString("folder") ?: error("Give folder, a pushed pulse model with its fixtures"))
                result.putString("result", "Pulse fixtures replayed within 0.01: " + PpgFixtureCheck.verify(folder))
                finish(Activity.RESULT_OK, result); return
            }
            if (options.getString("mode") == "solo-trials") {
                SoloTrialIntegrationCheck.verify(targetContext)
                result.putString("result", "Solo creation, both sensor tracks, local predictions/scoring, restart persistence, zero backend calls/outbox, source isolation and shared-trial compatibility passed. Synthetic state cleared.")
                finish(Activity.RESULT_OK, result); return
            }
            if (options.getString("mode") == "trial-rejoin") {
                TrialRejoinIntegrationCheck.verify(targetContext)
                result.putString("result", "Leave and Withdraw keep a plain save refused; a second start saves a new time; copies read before leaving neither save nor send, even as the same person; an unrelated trial joins. Passed.")
                finish(Activity.RESULT_OK, result); return
            }
            if (options.getString("mode") == "trial-no-glucose") {
                TrialNoGlucoseIntegrationCheck.verify(targetContext)
                result.putString("result", "With no glucose source heart rate alone is sent, ticked glucose pauses the trial, and a source connected later does not. Passed.")
                finish(Activity.RESULT_OK, result); return
            }
            if(options.getString("mode")=="track-storage"){
                StorageIntegrationCheck.verify(targetContext)
                result.putString("result","Committed health tracks, corrections, duplicate suppression, profile/body ownership, manual log retention, durable forecasts, export reuse/resume, tombstones and Parquet publication passed. Synthetic state cleared.")
                finish(Activity.RESULT_OK,result);return
            }
            if(options.getString("mode")=="predictive-live"){
                verifyPredictiveLive()
                result.putString("result","Complete saved rules, native notification fallback, duplicate suppression, acknowledgement, model/stale/demo/missing-rule blocks and channel mute preservation passed. Test state cleared.")
                finish(Activity.RESULT_OK,result);return
            }
            if (options.getString("mode") == "workout-viewer") {
                verifyWorkoutViewer()
                result.putString("result", "Native and re-encoded duplicate reuse, richer Strava recording replacement, lossless gzip and legacy/atomic recovery, public-folder reuse, history deduplication, comparison join and account isolation passed. Synthetic test data cleared.")
                finish(Activity.RESULT_OK, result)
                return
            }
            if (options.getString("mode") == "alarm-styles") {
                verifyAlarmStyles()
                result.putString("result", "Independent low/high styles, live default inheritance, retained own styles, shared audio references and existing repeat preference migration passed. Test preferences isolated and cleared.")
                finish(Activity.RESULT_OK, result)
                return
            }
            if (options.getString("mode") == "alerts") {
                verifyAlerts()
                result.putString("result", "Android background network job scheduling, notification posting, duplicate suppression, urgent escalation, demo suppression and historical staleness passed. Test preferences isolated; notifications cleared.")
                finish(Activity.RESULT_OK, result)
                return
            }
            val file = File(requireNotNull(options.getString("archive")) { "Supply an explicit archive path." })
            val store = WorkoutStore(targetContext)
            val ids = mutableSetOf<String>(); var fresh = 0; var detailed = 0
            val parsed = StravaArchive.read(file) { recording ->
                val (entry, added) = store.import(recording)
                check(entry.id == recording.workout.id || recording.workout.id in entry.aliases)
                val saved = store.load(entry.id)
                check(saved.startMillis == recording.workout.startMillis)
                if (added) {
                    check(saved.samples == recording.workout.samples && saved.lengths == recording.workout.lengths)
                    check(saved.endMillis == recording.workout.endMillis)
                }
                if (added) fresh++
                if (saved.samples.isNotEmpty()) detailed++
                ids += entry.id
            }
            check(ids.size <= parsed.imported && store.entries().map { it.id }.containsAll(ids)) { "Canonical activity count is inconsistent." }
            // Verify archive-level duplicate reuse, rather than checking only a digest function.
            StravaArchive.read(file) { check(!store.import(it).second) }
            val chosen = store.entries().firstOrNull { it.sport == "Run" && it.end > it.start } ?: store.entries().first()
            startActivitySync(Intent(targetContext, ExerciseActivity::class.java).putExtra("workoutId", chosen.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            result.putString("result", "Imported ${parsed.imported} activities ($fresh new, $detailed detailed); persisted observations round-trip; repeated ZIP reuses every recording; activity page opened.")
            finish(Activity.RESULT_OK, result)
        } catch (e: Throwable) {
            result.putString("error", "${e.javaClass.simpleName}: ${e.message} (${e.stackTrace.firstOrNull { it.className == javaClass.name }})")
            finish(Activity.RESULT_CANCELED, result)
        }
    }
    /** What cannot be read of a stored day is never lost or taken for an empty day. [at] is a time on a day without rows. */
    private fun verifyDamagedDays(context:android.content.Context,history:ExerciseHistoryStore,settings:PhoneSettings,at:Long) {
        val folder=HistoryDayFile.folder(context);val day=java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneOffset.UTC).toLocalDate()
        fun row(minute:Int)=glucowatch.core.ExportRow(at+minute*60_000L,"dexcom_clarity",glucowatch.core.ExportRow.KIND_GLUCOSE,glucoseMgdl=100+minute)
        fun read()=history.load(settings,at,at+600_000).toSet()
        val stored=setOf(row(1),row(2));history.save(stored.toList(),settings);check(read()==stored){"The day was not stored"}
        val avro=folder.listFiles()!!.single {it.name.endsWith("$day.avro")};val base=File(avro.path.removeSuffix(".avro")+".json");val gz=File(base.path+".gz")
        fun kept(from:File)=folder.listFiles()!!.filter {it.name.startsWith(from.name+".kept")}
        fun clear(from:File)=kept(from).forEach {check(it.delete()){"A kept file could not be removed"}}
        val good=avro.readBytes();val bad=good.copyOf().also {it[it.size-20]=(it[it.size-20].toInt() xor 4).toByte()}
        // An older version wrote a smaller text beside a damaged Avro day: neither replaces the other, and a save sets the damaged one aside.
        avro.writeBytes(bad);PrivateHistoryFile.write(base,ExportLog.encode(listOf(row(7))))
        repeat(2) {check(row(7) in read()){"The text beside a damaged day was not read"}}
        check(avro.readBytes().contentEquals(bad)&&PrivateHistoryFile.exists(base)){"A reading replaced a damaged day or dropped the text"}
        history.save(listOf(row(8)),settings)
        check(kept(avro).single().readBytes().contentEquals(bad)){"A save lost the damaged original"}
        check(read().containsAll(listOf(row(7),row(8)))){"A save lost readable rows"}
        check(!PrivateHistoryFile.exists(base)&&kept(gz).isEmpty()){"A text read whole was not moved"};clear(avro)
        // A damaged day with nothing readable is an error, never an empty day, and a save keeps what is new and the original.
        avro.writeBytes(ByteArray(40));check(runCatching {read()}.isFailure){"An unreadable day passed for an empty one"}
        check(runCatching {history.Days(settings).load(at,at+600_000)}.isFailure){"An unreadable day passed for an empty one in a report"}
        history.save(listOf(row(8)),settings);check(read()==setOf(row(8))){"The new row was not saved over an unreadable day"}
        check(kept(avro).single().length()==40L){"A save lost the unreadable original"};clear(avro)
        // A text with a field this version does not know, beside a good day: its row is read, and the original outlives a save.
        avro.writeBytes(good);val later=ExportLog.encode(listOf(row(9))).replace("}]",",\"later\":1}]");PrivateHistoryFile.write(base,later)
        repeat(2) {check(read()==stored+row(9)){"The row of a text with an unknown field was not read"}}
        check(avro.readBytes().contentEquals(good)&&PrivateHistoryFile.read(base)==later){"A reading changed a day it could not read whole"}
        history.save(listOf(row(8)),settings)
        check(glucowatch.core.CompressedText.decode(kept(gz).single().readBytes(),PrivateHistoryFile.MAX_BYTES)==later){"A save lost the text with an unknown field"}
        check(read()==stored+row(8)+row(9)){"A save lost rows of a text with an unknown field"};clear(gz)
        // The same reading in both, and only the text knows the trend: one reading, and the text stays as it was.
        avro.writeBytes(good);val trend=ExportLog.encode(listOf(row(1).copy(trend="Flat")));PrivateHistoryFile.write(base,trend)
        check(read()==stored){"One reading came twice"}
        check(glucowatch.core.CompressedText.decode(kept(gz).single().readBytes(),PrivateHistoryFile.MAX_BYTES)==trend){"The text with a trend was lost"};clear(gz)
        check(ExportDiagnostics.text(context).orEmpty().contains("history day incomplete")){"The log does not say that a day is incomplete"}
        check(folder.listFiles()!!.filter {day.toString() in it.name}.all {it.delete()}){"The test day could not be removed"}
    }
    private fun verifyWorkoutViewer() = kotlinx.coroutines.runBlocking {
        val folder = targetContext.cacheDir.resolve("workout-viewer-regression").apply { mkdirs() }
        val names = mutableSetOf<String>()
        val publicFiles = mutableSetOf<android.net.Uri>()
        val isolated = object : android.content.ContextWrapper(targetContext) {
            override fun getApplicationContext(): android.content.Context = this
            override fun getFilesDir() = folder
            override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
                names += name
                return super.getSharedPreferences("workout-viewer-test-$name", mode)
            }
        }
        try {
            val settingsStore = PhoneSettingsStore(isolated)
            val settings = settingsStore.load().copy(source = glucowatch.core.link.LinkSource.DEMO, username = "synthetic", password = "", carelinkAccount = "", alsoFrom = emptySet())
            settingsStore.save(settings)
            val date = java.time.LocalDate.of(2026, 11, 3)
            val zone = java.time.ZoneId.systemDefault()
            val start = date.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
            val bytes = """<gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk><name>Synthetic calendar run</name><trkseg><trkpt lat="45" lon="25"><time>${java.time.Instant.ofEpochMilli(start)}</time></trkpt><trkpt lat="45.001" lon="25.001"><time>${java.time.Instant.ofEpochMilli(start + 600_000)}</time></trkpt></trkseg></trk></gpx>""".toByteArray()
            val recording = StravaArchive.Recording(WorkoutRecording.read(bytes, "synthetic.gpx"), bytes, "synthetic.gpx")
            val store = WorkoutStore(isolated)
            val revision = WorkoutUpdates.changes.value
            val (entry, fresh) = store.import(recording)
            check(fresh && !store.import(recording).second && store.entries().size == 1)
            check(WorkoutUpdates.changes.value > revision)
            check(store.load(entry.id).samples == recording.workout.samples)
            check(store.import(recording.copy(workout=recording.workout.copy(sourceActivityId="9999999"))).first.sourceKey=="strava:9999999:$start")
            val metadata = folder.resolve("workouts/strava/${entry.id}.json")
            val compressed = File(metadata.path + ".gz")
            check(compressed.isFile && !metadata.exists())
            val decoded = CompressedText.decode(compressed.readBytes(), PrivateHistoryFile.MAX_BYTES)
            check(WorkoutJson.decode(decoded).samples == recording.workout.samples)
            metadata.writeText(decoded); check(compressed.delete())
            check(store.load(entry.id).samples == recording.workout.samples && compressed.isFile && !metadata.exists())
            val renamed = bytes.toString(Charsets.UTF_8).replace("Synthetic calendar run", "Another title").toByteArray()
            val reencoded = StravaArchive.Recording(WorkoutRecording.read(renamed,"renamed.gpx"),renamed,"renamed.gpx")
            check(!store.import(reencoded).second && store.entries().size == 1)
            check(store.load(reencoded.workout.id).id == entry.id)
            val laterBytes = bytes.toString(Charsets.UTF_8)
                .replace(java.time.Instant.ofEpochMilli(start).toString(),java.time.Instant.ofEpochMilli(start+3_600_000).toString())
                .replace(java.time.Instant.ofEpochMilli(start+600_000).toString(),java.time.Instant.ofEpochMilli(start+4_200_000).toString()).toByteArray()
            val detailed = WorkoutRecording.read(laterBytes,"1234567.gpx").copy(sourceActivityId="1234567")
            val summaryBytes = "Synthetic Strava summary".toByteArray()
            val onlySummary = detailed.copy(id=Workout.digest(summaryBytes),samples=emptyList())
            val (summaryEntry,_) = store.import(StravaArchive.Recording(onlySummary,summaryBytes,"1234567.strava"))
            val (richer,added) = store.import(StravaArchive.Recording(detailed,laterBytes,"1234567.gpx"))
            check(!added && richer.id == summaryEntry.id && store.entries().size == 2)
            check(store.load(detailed.id).samples == detailed.samples)
            val publicBytes=bytes.toString(Charsets.UTF_8).replace("Synthetic calendar run","Synthetic ${java.util.UUID.randomUUID()}").toByteArray()
            val raw=ReportFiles.archiveStravaOriginal(isolated,"synthetic-original.gpx",publicBytes).also(publicFiles::add)
            check(ReportFiles.archiveStravaOriginal(isolated,"another-name.gpx",publicBytes)==raw)
            val arranged=ReportFiles.publishRecording(isolated,"synthetic-arranged.gpx",publicBytes).also(publicFiles::add)
            check(ReportFiles.publishRecording(isolated,"another-arranged-name.gpx",publicBytes)==arranged)
            fun path(uri:android.net.Uri)=isolated.contentResolver.query(uri,arrayOf(android.provider.MediaStore.Downloads.RELATIVE_PATH),null,null,null)!!.use {it.moveToFirst();it.getString(0)}
            check(path(raw)=="Download/${ReportFiles.STRAVA_UNEDITED}/" && path(arranged)=="Download/${ReportFiles.STRAVA}/")
            val index = folder.resolve("workouts/strava/index.json")
            val legacy = org.json.JSONArray(index.readText())
            legacy.getJSONObject(0).remove("sport"); index.writeText(legacy.toString())
            check(store.catalog().single { it.id==entry.id }.sport == recording.workout.sport)
            check(store.entries().size == 2)
            val history = ExerciseHistoryStore(isolated)
            val rows = listOf(ExportRow.fromReading(GlucoseReading(start + 60_000, 120, Trend.None), "synthetic"))
            history.save(rows, settings); history.save(rows, settings)
            check(history.load(settings, start, start + 600_000).size == 1)
            fun stamp(t:Long)=java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").format(java.time.Instant.ofEpochMilli(t).atZone(zone))
            val csv="Timestamp (YYYY-MM-DDThh:mm:ss),Glucose Value (mg/dL),Note\n${stamp(start+60_000)},120,Synthetic ${java.util.UUID.randomUUID()}\n${stamp(start+86_400_000)},125,Synthetic\n"
            val csvUri=ReportFiles.archiveCsv(isolated,ExportPortal.CLARITY,csv.toByteArray()).also(publicFiles::add)
            isolated.contentResolver.update(csvUri,android.content.ContentValues().apply {put(android.provider.MediaStore.Downloads.DISPLAY_NAME,"regression-provider.csv")},null,null)
            check(ReportFiles.archiveCsv(isolated,ExportPortal.CLARITY,csv.toByteArray())==csvUri)
            check(SavedHealthArchive.importRaw(isolated,csv,settings,zone,HistoricalCsv.DateOrder.DAY_FIRST)==2)
            check(history.load(settings,start+86_400_000,start+86_460_000).single().glucoseMgdl==125)
            val utcDay=java.time.Instant.ofEpochMilli(start).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()
            val historyFile=folder.resolve("exercise-history").listFiles()!!.first { it.name.contains(utcDay) }
            check(historyFile.name.endsWith(".avro"))
            // A day an older version left as text is moved, and one that cannot be read whole stays beside what is read of it.
            val stored=history.load(settings,start,start+600_000);check(stored.size==2)
            val base=File(historyFile.path.removeSuffix(".avro")+".json");val dayName=base.name.removeSuffix(".json");val whole=HistoryDayFile(isolated,dayName).all()
            check(historyFile.delete());PrivateHistoryFile.write(base,ExportLog.encode(whole))
            check(history.load(settings,start,start+600_000)==stored && historyFile.isFile && !PrivateHistoryFile.exists(base))
            PrivateHistoryFile.write(base,ExportLog.encode(whole).dropLast(3))
            check(history.load(settings,start,start+600_000)==stored && PrivateHistoryFile.exists(base)){"A damaged text was dropped or took the place of the day"}
            check(File(base.path+".gz").delete())
            verifyDamagedDays(isolated,history,settings,start+3*86_400_000L)
            val data = WorkoutComparisonRepository(isolated).load(entry.id, date)
            check(data.comparison.during.mean == 120.0 && data.comparison.during.readings.size == 1)
            check(data.comparison.during.bolus == null && data.comparison.during.basal.units == null)
            val switched = settings.copy(source = glucowatch.core.link.LinkSource.SHARE, username = "different-synthetic-account")
            settingsStore.save(switched)
            check(history.load(switched, start, start + 600_000).isEmpty())
            check(WorkoutComparisonRepository(isolated).load(entry.id, date).comparison.during.readings.isEmpty())
            val cache=isolated.getSharedPreferences("cache",0)
            cache.edit().putString("account",switched.accountKey).putString(SourceSync.READINGS,CacheFormat.encodeReadings(listOf(GlucoseReading(start+60_000,155,Trend.Flat)))).commit()
            val repo=PhoneRepository(isolated)
            repo.archiveAvailable();repo.archiveAvailable()
            check(ExerciseHistoryStore(isolated).load(switched,start,start+600_000).count {it.glucoseMgdl==155}==1)
            cache.edit().clear().commit()
            check(repo.historyRows(start,start+600_000).single().glucoseMgdl==155)
            val saved=PredictionChecks.record(folder.resolve(PredictionChecks.FILE_NAME),Prediction("Original model",listOf(PredictedPoint(start+60_000,150.0))),start,
                ExerciseHistoryStore(isolated).accountKey(switched),GlucoseReading(start,150,Trend.Flat))!!
            check(HealthHistoryRepository(isolated).comparison(saved).glucose.single().mgdl==155)
            val now=System.currentTimeMillis();val future=now+3_600_000
            history.save(listOf(ExportRow.fromReading(GlucoseReading(future,99,Trend.Flat),"synthetic"),
                ExportRow(future,"synthetic",ExportRow.KIND_REPORTED_BASAL,basalRateUPerH=2.0)),switched)
            val pending=PredictionCheck(now,Prediction("Future comparison",listOf(PredictedPoint(future,100.0))),
                history.accountKey(switched),now,150)
            val pendingData=HealthHistoryRepository(isolated).comparison(pending)
            check(pendingData.rows.none {it.timeMillis>now}&&pendingData.glucose.none {it.timeMillis>now})
            settingsStore.save(settings)
            check(HealthHistoryRepository(isolated).comparison(saved).glucose.isEmpty())
        } finally {
            publicFiles.forEach { isolated.contentResolver.delete(it,null,null) }
            names.forEach { isolated.getSharedPreferences(it, 0).edit().clear().commit() }
            check(folder.parentFile == targetContext.cacheDir)
            folder.deleteRecursively()
        }
    }

    private fun verifyPredictiveLive(){
        val names=mutableSetOf<String>()
        val isolated=object:android.content.ContextWrapper(targetContext){
            override fun getApplicationContext():android.content.Context=this
            override fun getSharedPreferences(name:String,mode:Int):android.content.SharedPreferences {
                names+=name;return super.getSharedPreferences("predictive-live-test-$name",mode)
            }
            override fun startForegroundService(service:Intent):android.content.ComponentName? {throw IllegalStateException("Synthetic background restriction")}
        }
        val manager=isolated.getSystemService(android.app.NotificationManager::class.java)
        val existing=manager.notificationChannels.map {it.id}.toSet()
        val sounds=isolated.filesDir.resolve("alarm-audio");val previous=sounds.listFiles().orEmpty().map {it.name}.toSet()
        val prefs=glucowatch.alerts.PredictiveAlarmPreferences(isolated).prefs
        val runtime=isolated.getSharedPreferences("predictive-alarm-runtime",0)
        try {
            prefs.edit().clear().putBoolean("enabled",true).putBoolean("low",true).putBoolean("high",false).putBoolean("fall",false)
                .putString("lowThreshold","120").putString("lowLookAhead","15").commit()
            val delivery=glucowatch.alerts.AlarmDeliveryPreferences(isolated)
            // Android remembers mute policy even after channel deletion. Give each isolated
            // run a fresh style ID; this unused URI is never opened by the beep preset.
            delivery.save(glucowatch.alerts.AlarmDeliverySettings(sound=false,vibration=true,volume=67,beepEverySeconds=7,durationSeconds=5,
                customUri="content://synthetic-alarm-test/${java.util.UUID.randomUUID()}"))
            fun evaluate(selected:Boolean=true,demo:Boolean=false,age:Long=0,forecast:Boolean=true){
                val now=System.currentTimeMillis()
                glucowatch.alerts.PredictiveAlarmMonitor.evaluate(isolated,"synthetic",selected,demo,listOf(GlucoseReading(now-age,140,Trend.Flat)),
                    if(forecast)Prediction("Synthetic selected model",listOf(PredictedPoint(now+300_000,100.0)))else null,R.drawable.ic_launcher,MainActivity::class.java)
            }
            fun active()=manager.activeNotifications.any {it.id==glucowatch.alerts.PredictiveAlarmMonitor.ID}
            fun expect(condition:()->Boolean){
                val deadline=android.os.SystemClock.elapsedRealtime()+3000
                while(!condition()&&android.os.SystemClock.elapsedRealtime()<deadline)android.os.SystemClock.sleep(50)
                check(condition()){"Unexpected Android notification state: ${runtime.getString("status","")}"}
            }
            evaluate();expect {active()}
            val sent=runtime.getLong("sent",0);check(sent>0)
            check(runtime.getString("status","")!!.contains("restricted"))
            evaluate();check(runtime.getLong("sent",0)==sent)
            val action=Intent("ack").putExtra("episode",runtime.getString("episode",null)).putExtra("account",runtime.getString("account",null))
            glucowatch.alerts.PredictiveAlarmAction().onReceive(isolated,action)
            evaluate();check(runtime.getBoolean("ack",false));expect {!active()}
            prefs.edit().putBoolean("enabled",false).commit();evaluate()
            prefs.edit().putBoolean("enabled",true).commit();evaluate();expect {active()}
            val snooze=Intent("snooze").putExtra("episode",runtime.getString("episode",null)).putExtra("account",runtime.getString("account",null))
            glucowatch.alerts.PredictiveAlarmAction().onReceive(isolated,snooze)
            evaluate();expect {!active()};check(runtime.getLong("snooze",0)>System.currentTimeMillis())
            runtime.edit().putLong("snooze",System.currentTimeMillis()-1).commit();evaluate();expect {active()};check(!runtime.contains("snooze"))
            delivery.save(delivery.load().copy(repeatMinutes=1,reminderLimit=1))
            runtime.edit().putLong("sent",System.currentTimeMillis()-120_000).putInt("reminders",0).commit()
            evaluate();check(runtime.getInt("reminders",0)==1)
            val repeatSent=runtime.getLong("sent",0)
            runtime.edit().putLong("sent",repeatSent-120_000).commit();evaluate()
            check(runtime.getString("status","")!!.contains("limit reached"))
            evaluate(selected=false);expect {!active()}
            evaluate(demo=true);expect {!active()}
            evaluate(age=660_000);expect {!active()}
            evaluate(forecast=false);expect {!active()}
            prefs.edit().remove("lowThreshold").commit();evaluate();expect {!active()}
            val pattern=glucowatch.alerts.AlarmPattern.LOW
            val first=glucowatch.alerts.AlarmChannels.channel(isolated,pattern,delivery.load())
            // Simulate the OS/user muting a channel; a later app-style change must preserve it.
            manager.createNotificationChannel(android.app.NotificationChannel(first.id,first.name,android.app.NotificationManager.IMPORTANCE_NONE))
            val changed=glucowatch.alerts.AlarmChannels.channel(isolated,pattern,delivery.load().copy(volume=68))
            check(changed.importance==android.app.NotificationManager.IMPORTANCE_NONE)
            val audio=glucowatch.alerts.AlarmChannels.channel(isolated,glucowatch.alerts.AlarmPattern.HIGH,delivery.load().copy(sound=true,vibration=false,volume=3))
            val bytes=isolated.contentResolver.openInputStream(audio.sound!!)!!.use {it.readBytes()}
            check(bytes.take(4).toByteArray().toString(Charsets.US_ASCII)=="RIFF")
        }finally {
            manager.cancel(glucowatch.alerts.PredictiveAlarmMonitor.ID)
            manager.notificationChannels.filter {it.id !in existing}.forEach {manager.deleteNotificationChannel(it.id)}
            sounds.listFiles().orEmpty().filter {it.name !in previous}.forEach {it.delete()}
            names.toList().forEach {isolated.getSharedPreferences(it,0).edit().clear().commit()}
        }
    }

    private fun verifyAlarmStyles() {
        val isolated = object : android.content.ContextWrapper(targetContext) {
            override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("alarm-styles-test-$name", mode)
        }
        val prefs = isolated.getSharedPreferences("predictive-alarm-draft", 0)
        prefs.edit().clear().commit()
        try {
            val defaults = glucowatch.alerts.AlarmDeliveryPreferences(isolated)
            val low = glucowatch.alerts.AlarmDeliveryPreferences(isolated, glucowatch.alerts.AlarmPattern.LOW)
            val high = glucowatch.alerts.AlarmDeliveryPreferences(isolated, glucowatch.alerts.AlarmPattern.HIGH)
            val shared = "content://alarm-style-test/shared-audio"
            defaults.save(glucowatch.alerts.AlarmDeliverySettings(tone = glucowatch.alerts.AlarmSound.CHIME, customUri = shared))
            check(low.usesDefault && high.usesDefault && high.load().tone == glucowatch.alerts.AlarmSound.CHIME)
            low.useDefault(false)
            check(low.load().customUri == shared)
            low.save(low.load().copy(tone = glucowatch.alerts.AlarmSound.DOUBLE_BEEP, beepEverySeconds = 2))
            defaults.save(defaults.load().copy(tone = glucowatch.alerts.AlarmSound.BEEP, customUri = null))
            check(low.load().tone == glucowatch.alerts.AlarmSound.DOUBLE_BEEP && low.load().beepEverySeconds == 2)
            check(high.load().tone == glucowatch.alerts.AlarmSound.BEEP && defaults.load().beepEverySeconds == 5)
            check(defaults.hasAudioReference(shared)) { "Forgetting default audio must retain a custom pattern's grant" }
            low.useDefault(true)
            check(low.load().tone == glucowatch.alerts.AlarmSound.BEEP)
            low.useDefault(false)
            check(low.load().tone == glucowatch.alerts.AlarmSound.DOUBLE_BEEP)
            low.save(low.load().copy(customUri = null))
            check(!defaults.hasAudioReference(shared))
            prefs.edit().putString("repeat", "15.0").commit()
            check(defaults.load().repeatMinutes == 15 && low.load().repeatMinutes == 0)
        } finally { prefs.edit().clear().commit() }
    }

    private fun verifyAlerts() {
        // The app's actual warning settings and warning history remain untouched.
        val isolated = object : android.content.ContextWrapper(targetContext) {
            override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("smoke-test-$name", mode)
        }
        val preferences = glucowatch.alerts.AlertPreferences(isolated)
        preferences.prefs.edit().clear().commit()
        preferences.save(GlucoseAlertSettings(enabled = true))
        val manager = glucowatch.alerts.AlertNotifications.channel(isolated)
        fun active() = manager.activeNotifications.any { it.id == 31 }
        fun evaluate(value: Int, demo: Boolean = false, age: Long = 0) {
            glucowatch.alerts.AlertNotifications.evaluate(isolated, "synthetic-test-account", demo,
                listOf(GlucoseReading(System.currentTimeMillis() - age, value, Trend.None)), null,
                R.drawable.ic_launcher, GlucoseAlertsActivity::class.java)
        }
        fun expect(condition: () -> Boolean) {
            val deadline = android.os.SystemClock.elapsedRealtime() + 3000
            while (!condition() && android.os.SystemClock.elapsedRealtime() < deadline) android.os.SystemClock.sleep(50)
            check(condition()) { "Android notification state did not match the expected warning." }
        }
        try {
            // Android 14+ requires ACCESS_NETWORK_STATE even to schedule a network job.
            // Keep this job separate from real warning jobs and cancel it before it can run.
            val scheduler = targetContext.getSystemService(android.app.job.JobScheduler::class.java)
            val testJob = 31017
            try {
                val job = android.app.job.JobInfo.Builder(testJob, android.content.ComponentName(targetContext, PhoneAlertJob::class.java))
                    .setRequiredNetworkType(android.app.job.JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(60_000).build()
                check(scheduler.schedule(job) == android.app.job.JobScheduler.RESULT_SUCCESS)
                check(scheduler.getPendingJob(testJob) != null)
            } finally { scheduler.cancel(testJob) }
            check(glucowatch.alerts.AlertNotifications.available(isolated)) { "Grant POST_NOTIFICATIONS for this explicit emulator test." }
            evaluate(250); expect { active() }
            val first = preferences.prefs.getString("history", "[]")
            android.os.SystemClock.sleep(5); evaluate(251)
            check(preferences.prefs.getString("history", "[]") == first) { "Repeat interval was ignored." }
            android.os.SystemClock.sleep(5); evaluate(50)
            expect { manager.activeNotifications.any { it.id == 31 && it.notification.extras.getString(android.app.Notification.EXTRA_TITLE) == "Urgent low glucose" } }
            check(org.json.JSONArray(preferences.prefs.getString("history", "[]")).length() == 2)
            evaluate(50, demo = true); expect { !active() }
            evaluate(50, age = 11 * 60_000L); expect { !active() }
        } finally { manager.cancel(31); preferences.prefs.edit().clear().commit() }
    }
}
