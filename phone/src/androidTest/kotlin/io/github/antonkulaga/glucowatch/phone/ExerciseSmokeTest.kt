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
                result.putString("result", "Workout archive round-trip and duplicate reuse, historical-row deduplication, comparison join, source isolation and live invalidation passed. Synthetic test data isolated and cleared.")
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
                check(entry.id == recording.workout.id)
                val saved = store.load(entry.id)
                check(saved.samples == recording.workout.samples && saved.lengths == recording.workout.lengths)
                check(saved.startMillis == recording.workout.startMillis && saved.endMillis == recording.workout.endMillis)
                if (added) fresh++
                if (saved.samples.isNotEmpty()) detailed++
                ids += entry.id
            }
            check(ids.size == parsed.imported) { "Recording IDs collided." }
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
            val index = folder.resolve("workouts/strava/index.json")
            val legacy = org.json.JSONArray(index.readText())
            legacy.getJSONObject(0).remove("sport"); index.writeText(legacy.toString())
            check(store.catalog().single().sport == recording.workout.sport)
            check(store.entries().single().id == entry.id)
            val history = ExerciseHistoryStore(isolated)
            val rows = listOf(ExportRow.fromReading(GlucoseReading(start + 60_000, 120, Trend.None), "synthetic"))
            history.save(rows, settings); history.save(rows, settings)
            check(history.load(settings, start, start + 600_000).size == 1)
            val data = WorkoutComparisonRepository(isolated).load(entry.id, date)
            check(data.comparison.during.mean == 120.0 && data.comparison.during.readings.size == 1)
            check(data.comparison.during.bolus == null && data.comparison.during.basal.units == null)
            val switched = settings.copy(source = glucowatch.core.link.LinkSource.SHARE, username = "different-synthetic-account")
            settingsStore.save(switched)
            check(history.load(switched, start, start + 600_000).isEmpty())
            check(WorkoutComparisonRepository(isolated).load(entry.id, date).comparison.during.readings.isEmpty())
        } finally {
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
