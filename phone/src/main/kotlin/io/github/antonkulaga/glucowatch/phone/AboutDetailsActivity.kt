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
import glucowatch.core.link.LinkSource
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

open class AboutDetailsActivity:PhoneScreenActivity(PhoneDestination.ABOUT) {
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
    private var totals:TextView?=null
    private val panel by lazy {FolderPanel(this,scope,full=true,allow=::allowFolder,one=::pickOne) {count()}}
    private fun storage(){
        // The one place where the folder is allowed and files are imported by hand (Livia, D65).
        title("Your downloaded files",21f)
        body.addView(panel.view)
        panel.find()
        title("Your data on this phone",21f)
        text("Health history is stored on this phone. There is no GlucoWatch server or shared cloud database. Views use the same local health archive, kept separate for each source/account profile.")
        button("What takes space, and which files can go"){StorageScreen(this,scope).show()}
        title("Provider archive for this profile",21f)
        text(PhoneSettingsStore(this).load().sourceLabel,14f)
        totals=text("Counting saved records…");count()
        text("A date range does not imply complete coverage. A calendar marker records an activity; it does not establish that glucose or pump history was collected on that day.",14f)
        button("Browse stored history"){startActivity(Intent(this,TrackHistoryActivity::class.java))}
        button("Meals as counted"){startActivity(Intent(this,MealHistoryActivity::class.java))}
        button("Export stored tracks (Parquet)"){startActivity(Intent(this,TrackExportActivity::class.java))}
        title("Track archive",21f)
        val trackSection=WorkoutDisclosure(this,"Signals & sources","Counts from the committed track archive. Open to inspect each source.").also(body::addView)
        val trackCounts=text("Reading committed tracks…",parent=trackSection.body)
        scope.launch {
            panel.settled()
            try {
                val settings=PhoneSettingsStore(this@AboutDetailsActivity).load();val tracks=PhoneTracks(this@AboutDetailsActivity);val key=tracks.owner(settings)
                val inventory=withContext(Dispatchers.IO){tracks.inventory(settings)}
                check(tracks.owner(PhoneSettingsStore(this@AboutDetailsActivity).load())==key){"Source changed."}
                trackCounts.text=if(inventory.isEmpty())"No normalized tracks indexed yet. Older archives stay readable; opening a day or exporting a range indexes its saved files."else
                    inventory.joinToString("\n\n"){"${it.signal.replace('_',' ')} · ${if(it.body)"phone/body"else"this profile"}\n${it.source}\n${it.rows} stored rows · ${size(it.bytes)}"+(if(it.unavailable>0)" · ${it.unavailable} unavailable files"else"")}
            }catch(e:CancellationException){throw e}catch(e:Exception){trackCounts.text="Track inventory unavailable: ${e.message}"}
        }
        text("Track counts describe normalized observations. Provider/workout originals and older rich event archives are retained for fidelity and compatibility; their counts should not be added to the track counts.",14f)
        button("Load saved glucose / pump files") {scope.launch {try {SavedHealthArchive.recover(this@AboutDetailsActivity,ZoneId.systemDefault());render()}catch(_:CancellationException){}catch(e:Exception){message(e.message?:"Could not load saved history")}}}
        title("Private app storage",21f)
        text("Live cache: up to 14 days of fetched glucose and pump context. Actual coverage depends on the provider and successful collection.\n\nTrack archive: files/tracks/commits holds the publication order; segments holds immutable compressed Avro tracks and TsFile dense recordings when supplied. Staging is unfinished work, and quarantine holds damaged commit records. Track files are private and are read in timestamp order, not filename order.\n\nCompatibility history: exercise-history keeps rich provider records, and workouts/strava keeps verified originals and activity metadata. They remain readable alongside the track archive.\n\nHeart rate collected from Health Connect is retained under the phone/body owner. Steps are read from Health Connect only to draw Home's steps lane and are not retained. No sleep or raw pulse collector is enabled.\n\nAndroid Files cannot open private app storage. Uninstalling or clearing app data removes it; public Downloads files remain.",15f)
        button("Open Android app storage settings"){startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName")))}
        title("Folders on your phone",21f)
        text("Public originals and exports are under Download/GlucoPhone. Tap a folder to open it. Files retained from an older installation may need a folder grant or direct selection.",14f)
        listOf("Dexcom originals" to ReportFiles.raw(ExportPortal.CLARITY),"Medtronic originals" to ReportFiles.raw(ExportPortal.CARELINK),
            "Strava activities" to ReportFiles.STRAVA,"Unedited Strava downloads" to ReportFiles.STRAVA_UNEDITED,
            "PDF exports" to ReportFiles.exports("application/pdf"),"CSV exports" to ReportFiles.exports("text/csv"),"Parquet track exports" to ReportFiles.exports("application/zip")).forEach {(label,path)->
            button("$label\nDownload/$path"){openFolder(path)}
        }
        button("Refresh stored counts"){render()}
    }
    private fun count(){
        val totals=totals?:return
        loading?.cancel();loading=scope.launch {
            panel.settled()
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
    }
    @Suppress("DEPRECATION") private fun pickOne()=startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),ONE_FILE)
    private fun allowFolder(){
        AlertDialog.Builder(this).setTitle("Your GlucoPhone folder")
            .setMessage("Android opens Downloads/GlucoPhone/Raw. Tap \"Use this folder\" there, then \"Allow\". You do this once: the app finds Dexcom, Medtronic, Strava and the other folders in it by itself.")
            .setPositiveButton("Choose folder") {_,_->pickFolder()}.setNegativeButton("Cancel",null).show()
    }
    private fun pickFolder(){scope.launch {
        // The folders are made first, so that Android can open them.
        runCatching {withContext(Dispatchers.IO){ReportFiles.ensureLayout(this@AboutDetailsActivity)}}
        @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            .putExtra(DocumentsContract.EXTRA_INITIAL_URI,Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload%2FGlucoPhone%2FRaw")),FOLDER)
    }}
    @Deprecated("The platform result API is enough here")
    override fun onActivityResult(request:Int,result:Int,data:Intent?){
        super.onActivityResult(request,result,data)
        val uri=data?.data?.takeIf {result==RESULT_OK}?:return
        // The page is drawn again when it comes back to the front, right after this.
        if(request==FOLDER)try{ExportDownloadFolder(this).remember(uri,data.flags)?.let {why->
            AlertDialog.Builder(this).setMessage(why).setPositiveButton("Choose again"){_,_->pickFolder()}.setNegativeButton("Close",null).show()
        }}catch(e:Exception){message("Android did not keep the permission: ${e.message}")}
        if(request==ONE_FILE)scope.launch {
            try{val n=SavedHealthArchive.pick(this@AboutDetailsActivity,uri,ZoneId.systemDefault());if(n>0){message("The file was added.");render()}}
            catch(e:CancellationException){throw e}catch(e:Exception){message(e.message?:"The file could not be added.")}
        }
    }
    private companion object {const val FOLDER=1;const val ONE_FILE=2}
    private fun troubleshooting(){
        logs()
        val files=WorkoutDisclosure(this,"Which files can I delete?","Your data is in the app's own history. The downloaded files are where it came from.").also(body::addView)
        listOf("Dexcom, Medtronic and Strava files" to "You can delete a file once the app says ✓ In the history beside it. Your charts and reports stay the same. Tap the button below to see which files are ready.",
            "Files not marked ✓" to "Keep them. Something in them is not in the history yet, or the app could not check.",
            "Reports (PDF) and CSV exports" to "You can delete them at any time. The app can make them again.",
            "The app itself" to "Never uninstall it or tap Clear storage in Android's settings: that deletes the whole history. Clear cache is safe.",
            "A copy elsewhere" to "The history is only on this phone, and Android does not back it up. Before you delete files, keep a copy of them somewhere else.").forEach {(what,answer)->
            text(what,17f,parent=files.body).apply {setTextColor(Brand.TEXT);typeface=android.graphics.Typeface.DEFAULT_BOLD};text(answer,15f,parent=files.body)}
        files.body.addView(Button(this).apply {text="Show which files can go";Brand.style(this,false);setOnClickListener {StorageScreen(this@AboutDetailsActivity,scope).show()}})
        val explanation=WorkoutDisclosure(this,"How your data is managed","History stays on this phone. Storage and exports reuse the same tracks; gaps are unknown, not zero.").also(body::addView)
        text("History is kept on this phone as separate tracks: one signal from one source. Glucose and pump tracks belong to the selected account profile. Heart rate and workouts belong to this phone, so changing glucose source does not hide them. Dates are stored in UTC and displayed in your selected time zone.",parent=explanation.body)
        text("New sparse tracks use compressed Avro segments. High-rate sensor recordings use TsFile when a collector supplies them. A completed commit makes a set of files visible together; interrupted writes are not shown as history. Readings are ordered by their recorded time, with arrival time retained for late data and corrections. Re-importing the same input does not add the same data twice.",15f,explanation.body)
        text("Older health and workout files remain readable. Their original arrival time was not recorded, so history uses the event time as an approximation. Charts and reports combine the requested tracks when reading; they do not merge sources into a new permanent copy. A gap means unknown, not zero. A workout calendar mark does not establish that glucose or pump measurements exist for that day.",15f,explanation.body)
        text("Before opening a provider download, Export checks stored history for your selected dates and sources. Reuse those observations when available; collect only dates with no observations when needed. A day with observations can still have gaps: Refresh all selected source dates replaces incomplete source files. PDF and CSV remain available, with Parquet for track exports. Public originals and exports stay in the GlucoPhone download folders; internal history stays private.",15f,explanation.body)
        text("Heart rate is retained when the foreground Health Connect reader has permission. No background, steps, sleep or raw pulse collector has been enabled. Meals, doses and their photos are kept until you remove them, with all their numbers, notes and the estimate mark. Trials keep everything they send until you delete the trial. Saved forecast tracks retain their model revision and an archive-generation label; this does not restore an exact old set of model inputs.",15f,explanation.body)
        button("View stored data and folders"){startActivity(Intent(this,AboutDetailsActivity::class.java).putExtra("section","storage"))}
        val state=PhoneRepository(this).state();val manager=getSystemService(NotificationManager::class.java)
        val audio=getSystemService(AudioManager::class.java)
        val age=state.latest?.let {(System.currentTimeMillis()-it.timeMillis)/60_000}
        val rules=PredictiveAlarmPreferences(this)
        val runtime=getSharedPreferences("predictive-alarm-runtime",MODE_PRIVATE)
        title("Alarm status",21f)
        text("Current glucose warnings: ${if(AlertPreferences(this).load().enabled)"on"else"off"}\nPredictive alarms: ${if(rules.enabled)"on"else"off"}\n${rules.rules.count {it.enabled&&it.complete}} complete enabled prediction rules\nNotifications: ${if(manager.areNotificationsEnabled())"allowed"else"blocked"}\nDevice alarm volume: ${audio.getStreamVolume(AudioManager.STREAM_ALARM)} / ${audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)}\nDo Not Disturb: ${if(manager.currentInterruptionFilter==NotificationManager.INTERRUPTION_FILTER_ALL)"off"else"active; system policy applies"}\nLatest glucose: ${age?.let {"$it minutes ago"}?:"not available"}\nLast predictive evaluation: ${runtime.getString("status","No evaluation recorded yet.")}")
        val historyStatus=getSharedPreferences("history-ingestion",MODE_PRIVATE).getString("error",null)
        historyStatus?.let {text(it)}
        getSharedPreferences("track-health",MODE_PRIVATE).getString("error",null)?.let {text("Heart-rate storage: $it")}
        button("Open app notification settings"){startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))}
        button("Open current-warning channel settings"){startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName).putExtra(Settings.EXTRA_CHANNEL_ID,AlertNotifications.channelId(this)))}
        button("Open predictive alarm sound settings"){startActivity(Intent(this,AlarmCustomizationActivity::class.java))}
        button("Open battery / background settings"){runCatching {startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))}.onFailure {startActivity(Intent(Settings.ACTION_SETTINGS))}}
        title("If an alarm is quiet",21f)
        text("Check the alarm master switch, enable the desired pattern, and fill every required value and time window. Choose a model in Model. No model or an incomplete rule means no predictive trigger.\n\nNotifications must be allowed, including the relevant channel. Android channel settings and Do Not Disturb can silence alerts. Raise the device alarm volume and try the five-second sound/vibration preview. If a favorite tune was moved or its file access was removed, choose it again.\n\nDemo data and historical CSV imports never trigger live alerts. Stale glucose, missing model output, acknowledgement and snooze also suppress delivery. Background checks are inexact and Android battery restrictions may delay them. The status above records the latest reason.",15f)
        title("Missing curves or calendar values",21f)
        text("Strava activity files normally contain exercise measurements, not your complete CGM and pump history. Load the matching originals from GlucoPhone/Raw and confirm the same profile and time zone. Switching source/account keeps that profile's archive separate.\n\nA forecast comparison needs actual readings from its own dates; future readings cannot appear yet. Old unassigned forecast checks require profile confirmation before joining history. Missing measurements remain blank.\n\nSuccessful live collections now enter the shared archive. This cannot recover readings that expired before archiving was added; use saved provider CSVs or import the missing dates.",15f)
        button("View file locations and data coverage"){startActivity(Intent(this,AboutDetailsActivity::class.java).putExtra("section","storage"))}
        button("Refresh diagnostics"){render()}
    }
    /** Every log and the button that sends them, first on the page (Livia, 2026-12-25): the CareLink log, then the phone's and the watch's refreshes. */
    private fun logs(){
        title("Logs",21f)
        button("Share logs"){
            val share=try{PhoneFetchLog.shareIntent(this)}catch(e:java.io.IOException){message("Could not copy the logs to share: ${e.message}");return@button}
            if(share==null)message("There is no log to share yet.")else startActivity(share)
        }
        text("Sends every log below with the app you choose. They cover the last 7 days and stay on this phone until you share them.",14f)
        val settings=PhoneSettingsStore(this).load();val lines=PhoneFetchLog.carelinkLines(this)
        if(LinkSource.CARELINK in settings.extras+settings.source||lines.isNotEmpty()){
            title("Medtronic (CareLink)",18f)
            body.addView(Switch(this).apply {
                text="Record what CareLink sends";textSize=16f;setTextColor(Brand.TEXT);setPadding(0,dp(8),0,dp(8));minHeight=dp(48)
                isChecked=PhoneFetchLog.carelinkOn(this@AboutDetailsActivity)
                setOnCheckedChangeListener {_,on->PhoneFetchLog.setCarelinkOn(this@AboutDetailsActivity,on)}
            })
            text("Every basal, insulin and suspend entry CareLink sent, and what GlucoWatch did with it. It holds your doses and basal rates, but no name or login; a value of an unknown kind shows only as “(number)” or “(text)”. Switched off, it adds nothing more; what it has goes after a week.",14f)
            // The five-minute pulses would fill the preview; what sets or explains the basal comes first.
            val shown=lines.map {it.split(',')}.filter {it.size==5&&it[1]!="marker AUTO_BASAL_DELIVERY"&&it[1]!="marker INSULIN"&&it[1]!="marker types"}.takeLast(4).reversed()
            text(if(lines.isEmpty())"Nothing recorded yet. A line is written when the phone next fetches from CareLink."else "${lines.size} lines. The latest about basal:\n\n"+
                shown.joinToString("\n\n"){f->"${f[0].drop(5).dropLast(3)} · ${f[1]}\n${f[3]}${if(f[4].isEmpty())""else "\n→ ${f[4]}"}"},14f)
        }
        title("Refreshes",18f)
        text("The phone and a paired watch each write one line every time they fetch readings. Below are the stretches where no refresh ran or no fresh reading came.",14f)
        val phone=PhoneFetchLog.lines(PhoneFetchLog.phoneFile(this))
        text("This phone",16f)
        logSummary(phone,"Android","No line yet. The phone writes one each time it fetches from your source; demo data never fetches.")
        val prefs=getSharedPreferences("fetch_log",MODE_PRIVATE);val at=prefs.getLong("watch_at",0L)
        text(if(at>0)"Watch (${prefs.getString("watch_name","paired watch")}, last sent ${android.text.format.DateUtils.formatDateTime(this,at,android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_TIME or android.text.format.DateUtils.FORMAT_ABBREV_MONTH)})"else"Watch",16f)
        logSummary(PhoneFetchLog.lines(PhoneFetchLog.watchFile(this)),"Wear OS","Nothing from a watch yet. A paired watch with GlucoWatch 0.1.45 or later sends its log about once an hour, after it syncs with this phone. The watch also shows its own log: GlucoWatch → Settings → Connection check.")
    }
    private fun logSummary(lines:List<String>,system:String,empty:String){
        if(FetchLogText.body(lines).isEmpty()){text(empty,14f);return}
        val gaps=FetchLogText.gaps(lines,system=system)
        text(if(gaps.isEmpty())"No trouble in the kept days."else gaps.take(5).joinToString("\n\n"){(span,why)->"$span\n$why"}+(if(gaps.size>5)"\n\n…and ${gaps.size-5} more in the file."else""),14f)
        FetchLogText.drainPerHour(lines)?.let {(rate,hours)->text(String.format(Locale.US,"Battery: %.1f %% an hour off the charger, over %.0f h. That is the whole device, not GlucoWatch alone.",rate,hours),14f)}
        val last=FetchLogText.rows(lines).takeLast(3).reversed()
        text("Last refreshes:\n"+last.joinToString("\n"){r->"${r["time"].orEmpty().drop(5).dropLast(3)} · ${r["trigger"]} · ${r["result"]} · reading ${r["reading_age_min"].orEmpty().ifEmpty{"?"}} min old"},14f)
    }
    private fun openFolder(path:String){
        val uri=Uri.parse("content://com.android.externalstorage.documents/document/primary%3A"+Uri.encode("Download/$path"))
        runCatching {startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"vnd.android.document/directory").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))}
            .recoverCatching {startActivity(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(DocumentsContract.EXTRA_INITIAL_URI,uri))}
            .onFailure {message("Open Android Files → Downloads → $path.")}
    }
    private fun size(n:Long)=if(n<1_000_000)String.format(Locale.US,"%.1f KB",n/1000.0)else String.format(Locale.US,"%.2f MB",n/1_000_000.0)
    private fun title(value:String,size:Float=28f){text(value,size)}
    private fun text(value:String,size:Float=16f,parent:LinearLayout=body)=TextView(this).apply {text=value;textSize=size;setTextColor(if(size<16)Brand.MUTED else Brand.TEXT);setPadding(0,dp(8),0,dp(8));if(size>=21)setTypeface(null,android.graphics.Typeface.BOLD)}.also(parent::addView)
    private fun button(label:String,action:()->Unit){body.addView(Button(this).apply {text=label;Brand.style(this,false);setOnClickListener {action()}})}
    private fun message(value:String){AlertDialog.Builder(this).setMessage(value).setPositiveButton("Close",null).show()}
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
}
