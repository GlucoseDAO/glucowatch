package io.github.antonkulaga.glucowatch.phone

import android.app.*
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.provider.*
import android.widget.*
import glucowatch.alerts.*
import glucowatch.core.*
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

class AboutDetailsActivity:PhoneScreenActivity(PhoneDestination.ABOUT) {
    private val scope=MainScope();private var loading:Job?=null
    private lateinit var body:LinearLayout
    private val storage get()=intent.getStringExtra("section")=="storage"
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(10),dp(18),dp(24))}
        setContentView(ScrollView(this).apply {setBackgroundColor(Brand.BACKGROUND);addView(body)})
    }
    override fun onResume(){super.onResume();render()}
    override fun onDestroy(){scope.cancel();super.onDestroy()}
    private fun render(){
        loading?.cancel();body.removeAllViews()
        title(if(storage)"Files & storage"else"Troubleshooting")
        if(storage)storage()else troubleshooting()
    }
    private fun storage(){
        text("Health history is stored on this phone. There is no GlucoWatch server or shared cloud database. Views use the same local health archive, kept separate for each source/account profile.")
        title("Stored for this profile",21f)
        text(PhoneSettingsStore(this).load().sourceLabel,14f)
        val totals=text("Counting saved records…")
        loading=scope.launch {
            try {
                val inventory=withContext(Dispatchers.IO){
                    PhoneRepository(this@AboutDetailsActivity).archiveAvailable()
                    historyInventory(this@AboutDetailsActivity){message->runOnUiThread {totals.text=message}}
                }
                val stamp=DateTimeFormatter.ofPattern("d MMM yyyy HH:mm").withZone(ZoneId.systemDefault())
                totals.text="${inventory.glucose} glucose samples\n${inventory.boluses} bolus records\n${inventory.basalRates} basal rate / temporary-setting records\n${inventory.basalDoses} recorded basal doses\n${inventory.carbs} carb records\n${inventory.days} stored UTC days · ${size(inventory.bytes)} compressed health history\n"+
                    (inventory.first?.let {"Dates: ${stamp.format(Instant.ofEpochMilli(it))} → ${stamp.format(Instant.ofEpochMilli(inventory.last!!))}"}?:"No durable health history for this profile yet.")+"\n${inventory.workouts} saved activities (device archive)\n${inventory.forecastChecks} forecast checks for this profile"
            }catch(e:CancellationException){throw e}
            catch(e:Exception){totals.text="Inventory unavailable: ${e.message}"}
        }
        text("A date range does not imply complete coverage. A calendar marker records an activity; it does not establish that glucose or pump history was collected on that day.",14f)
        button("Load saved glucose / pump files") {scope.launch {try {SavedHealthArchive.recover(this@AboutDetailsActivity,ZoneId.systemDefault());render()}catch(_:CancellationException){}catch(e:Exception){message(e.message?:"Could not load saved history")}}}
        title("Private app storage",21f)
        text("Live cache: up to 14 days of fetched glucose and pump context. Actual coverage depends on the provider and successful collection.\n\nShared health archive: compressed daily glucose and pump records in app-private storage (exercise-history). Imported CSVs and future successful live collections populate it. It is not automatically trimmed at 14 days.\n\nActivities: native originals and compressed metadata in workouts/strava.\nForecast checks: up to ${PredictionChecks.MAX_CHECKS} saved model forecasts. They refer to the shared health archive for observations.\n\nAndroid Files cannot open private app storage. Uninstalling or clearing app data removes it; public Downloads files remain.",15f)
        button("Open Android app storage settings"){startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName")))}
        title("Folders on your phone",21f)
        text("Public originals and exports are under Download/GlucoPhone. Tap a folder to open it. Files retained from an older installation may need a folder grant or direct selection.",14f)
        listOf("Dexcom originals" to ReportFiles.raw(ExportPortal.CLARITY),"Medtronic originals" to ReportFiles.raw(ExportPortal.CARELINK),
            "Strava activities" to ReportFiles.STRAVA,"Unedited Strava downloads" to ReportFiles.STRAVA_UNEDITED,
            "PDF exports" to ReportFiles.exports("application/pdf"),"CSV exports" to ReportFiles.exports("text/csv")).forEach {(label,path)->
            button("$label\nDownload/$path"){openFolder(path)}
        }
        button("Refresh stored counts"){render()}
    }
    private fun troubleshooting(){
        val state=PhoneRepository(this).state();val manager=getSystemService(NotificationManager::class.java)
        val audio=getSystemService(AudioManager::class.java)
        val age=state.latest?.let {(System.currentTimeMillis()-it.timeMillis)/60_000}
        val rules=PredictiveAlarmPreferences(this)
        val runtime=getSharedPreferences("predictive-alarm-runtime",MODE_PRIVATE)
        title("Alarm status",21f)
        text("Current glucose warnings: ${if(AlertPreferences(this).load().enabled)"on"else"off"}\nPredictive alarms: ${if(rules.enabled)"on"else"off"}\n${rules.rules.count {it.enabled&&it.complete}} complete enabled prediction rules\nNotifications: ${if(manager.areNotificationsEnabled())"allowed"else"blocked"}\nDevice alarm volume: ${audio.getStreamVolume(AudioManager.STREAM_ALARM)} / ${audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)}\nDo Not Disturb: ${if(manager.currentInterruptionFilter==NotificationManager.INTERRUPTION_FILTER_ALL)"off"else"active; system policy applies"}\nLatest glucose: ${age?.let {"$it minutes ago"}?:"not available"}\nLast predictive evaluation: ${runtime.getString("status","No evaluation recorded yet.")}")
        val historyStatus=getSharedPreferences("history-ingestion",MODE_PRIVATE).getString("error",null)
        historyStatus?.let {text(it)}
        button("Open app notification settings"){startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))}
        button("Open current-warning channel settings"){AlertNotifications.channel(this);startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName).putExtra(Settings.EXTRA_CHANNEL_ID,AlertNotifications.CHANNEL))}
        button("Open predictive alarm sound settings"){startActivity(Intent(this,AlarmCustomizationActivity::class.java))}
        button("Open battery / background settings"){runCatching {startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))}.onFailure {startActivity(Intent(Settings.ACTION_SETTINGS))}}
        title("If an alarm is quiet",21f)
        text("Check the alarm master switch, enable the desired pattern, and fill every required value and time window. Choose a model in Model. No model or an incomplete rule means no predictive trigger.\n\nNotifications must be allowed, including the relevant channel. Android channel settings and Do Not Disturb can silence alerts. Raise the device alarm volume and try the five-second sound/vibration preview. If a favorite tune was moved or its file access was removed, choose it again.\n\nDemo data and historical CSV imports never trigger live alerts. Stale glucose, missing model output, acknowledgement and snooze also suppress delivery. Background checks are inexact and Android battery restrictions may delay them. The status above records the latest reason.",15f)
        title("Missing curves or calendar values",21f)
        text("Strava activity files normally contain exercise measurements, not your complete CGM and pump history. Load the matching originals from GlucoPhone/Raw and confirm the same profile and time zone. Switching source/account keeps that profile's archive separate.\n\nA forecast comparison needs actual readings from its own dates; future readings cannot appear yet. Old unassigned forecast checks require profile confirmation before joining history. Missing measurements remain blank.\n\nSuccessful live collections now enter the shared archive. This cannot recover readings that expired before archiving was added; use saved provider CSVs or import the missing dates.",15f)
        button("View file locations and data coverage"){startActivity(Intent(this,AboutDetailsActivity::class.java).putExtra("section","storage"))}
        button("Refresh diagnostics"){render()}
    }
    private fun openFolder(path:String){
        val uri=Uri.parse("content://com.android.externalstorage.documents/document/primary%3A"+Uri.encode("Download/$path"))
        runCatching {startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"vnd.android.document/directory").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))}
            .recoverCatching {startActivity(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(DocumentsContract.EXTRA_INITIAL_URI,uri))}
            .onFailure {message("Open Android Files → Downloads → $path.")}
    }
    private fun size(n:Long)=String.format(Locale.US,"%.2f MB",n/1_000_000.0)
    private fun title(value:String,size:Float=28f){text(value,size)}
    private fun text(value:String,size:Float=16f)=TextView(this).apply {text=value;textSize=size;setTextColor(if(size<16)Brand.MUTED else Brand.TEXT);setPadding(0,dp(8),0,dp(8));if(size>=21)setTypeface(null,android.graphics.Typeface.BOLD)}.also(body::addView)
    private fun button(label:String,action:()->Unit){body.addView(Button(this).apply {text=label;Brand.style(this,false);setOnClickListener {action()}})}
    private fun message(value:String){AlertDialog.Builder(this).setMessage(value).setPositiveButton("Close",null).show()}
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
}
