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
            result.putString("error", "${e.javaClass.simpleName}: ${e.message}")
            finish(Activity.RESULT_CANCELED, result)
        }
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
            check(historyFile.name.endsWith(".json.gz"))
            val backup=File(historyFile.path+".bak");check(historyFile.renameTo(backup))
            check(history.load(settings,start,start+600_000).size==2 && historyFile.exists() && !backup.exists())
            val data = WorkoutComparisonRepository(isolated).load(entry.id, date)
            check(data.comparison.during.mean == 120.0 && data.comparison.during.readings.size == 1)
            check(data.comparison.during.bolus == null && data.comparison.during.basal.units == null)
            val switched = settings.copy(source = glucowatch.core.link.LinkSource.SHARE, username = "different-synthetic-account")
            settingsStore.save(switched)
            check(history.load(switched, start, start + 600_000).isEmpty())
            check(WorkoutComparisonRepository(isolated).load(entry.id, date).comparison.during.readings.isEmpty())
        } finally {
            publicFiles.forEach { isolated.contentResolver.delete(it,null,null) }
            names.forEach { isolated.getSharedPreferences(it, 0).edit().clear().commit() }
            check(folder.parentFile == targetContext.cacheDir)
            folder.deleteRecursively()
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
