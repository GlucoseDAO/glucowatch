package io.github.antonkulaga.glucowatch.phone

import glucowatch.core.distinctEvents
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.health.connect.HealthPermissions
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import glucowatch.alerts.AlarmModel
import glucowatch.alerts.AlarmModelFix
import glucowatch.alerts.PredictiveAlarmsPanel
import glucowatch.core.ClarityNotes
import glucowatch.core.DayCoverage
import glucowatch.core.DayWords
import glucowatch.core.ExportCollection
import glucowatch.core.ExportContent
import glucowatch.core.ExportNames
import glucowatch.core.InsulinAnalytics
import glucowatch.core.MergedHealthExport
import glucowatch.core.WorkoutAnnotations
import glucowatch.core.ExportDates
import glucowatch.core.ExportRow
import glucowatch.core.ExportCsv
import glucowatch.core.HistoricalCsv
import glucowatch.core.food.MealAmounts.Nutrient
import glucowatch.core.food.MealName
import glucowatch.core.food.MealPoint
import glucowatch.core.food.MealRises
import glucowatch.core.ExportPortal
import glucowatch.core.ExportRequest
import glucowatch.core.ExportWindow
import glucowatch.core.GlucoseUnit
import glucowatch.core.ConnectionLights
import glucowatch.core.ConnectionStatus
import glucowatch.core.Light
import glucowatch.core.LatestDevice
import glucowatch.core.ReportBody
import glucowatch.core.NightscoutApi
import glucowatch.core.OnnxPredictor
import glucowatch.core.PredictionChecks
import glucowatch.core.Predictors
import glucowatch.core.HuggingFaceModel
import glucowatch.core.WorkoutReportRange
import glucowatch.core.DemoData
import glucowatch.core.HeartSample
import glucowatch.core.Region
import glucowatch.core.Treatment
import glucowatch.core.formatAge
import glucowatch.core.lastManualBolus
import glucowatch.core.basalNow
import glucowatch.core.lastBasal
import glucowatch.core.InsulinKind
import glucowatch.core.CareLinkToken
import glucowatch.core.ImportedConfiguration
import glucowatch.core.formatAmount
import glucowatch.core.lastDelta
import glucowatch.core.link.LinkSource
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The companion dashboard: today's glucose with the meals the user logged, the source, the
 * forecast model, and the paired watches. Views are built in code, as in the watch app, so the
 * phone app stays free of layout inflation and extra libraries.
 */
open class MainActivity : Activity() {
    private val scope = MainScope()
    private var foregroundRefresh: Job? = null
    private val store by lazy { PhoneSettingsStore(this) }
    private val historyStore by lazy { HistoryExportStore(this) }
    private val workoutStore by lazy { WorkoutStore(this) }
    private val exportDownloadFolder by lazy { ExportDownloadFolder(this) }
    private var folderWatch: Job? = null
    private val repository by lazy { PhoneRepository(this) }
    private val watches by lazy { PairedWatches(this) }
    private val modelStore by lazy { PhoneModelStore(this).also { it.confirmLarge = ::askLargeModel } }

    /**
     * Asks, from an import's own thread, whether a large model should be imported; no answer within ten minutes, a
     * closed dialog and a closed screen all mean no, which leaves the model in use as it was. [known] false: the
     * source stated no size, and [bytes] is only what was read when the model passed the threshold.
     */
    private fun askLargeModel(bytes: Long, known: Boolean): Boolean {
        val answer = java.util.concurrent.CompletableFuture<Boolean>()
        runOnUiThread {
            if (isFinishing || isDestroyed) { answer.complete(false); return@runOnUiThread }
            android.app.AlertDialog.Builder(this)
                .setTitle("Large model")
                .setMessage(LargeModelQuestion.size(bytes, known) + " It may be slow and use a lot of the phone's memory. Import anyway?")
                .setPositiveButton("Import") { _, _ -> answer.complete(true) }
                .setNegativeButton("Cancel") { _, _ -> answer.complete(false) }
                .setOnCancelListener { answer.complete(false) }
                .show()
        }
        return runCatching { answer.get(10, java.util.concurrent.TimeUnit.MINUTES) }.getOrDefault(false)
    }
    private val heartSource by lazy { HeartRateSource(this) }
    private val stepsSource by lazy { StepsSource(this) }
    /** The person changed the source in Connect themselves; only then is "Demo data" their choice (D23). */
    private var sourceTouched = false
    private var fillingSource = false
    private val foodLog by lazy { FoodLog(this) }
    private val mealStore by lazy { MealStore(this) }
    private val anyModels by lazy { AnyModelStore(this) }

    private lateinit var value: TextView
    private lateinit var valueUnit: TextView
    private lateinit var trendArrow: TextView
    private lateinit var statusPill: TextView
    private lateinit var age: TextView
    private lateinit var sourceLine: TextView
    private lateinit var chart: GlucoseChartView
    private lateinit var chartUnit: TextView
    private lateinit var rangeValue: TextView
    private lateinit var changeValue: TextView
    private lateinit var changeNote: TextView
    private lateinit var forecastValue: TextView
    /** The summary row under the reading (D37): insulin and carbs on board, where the basal row used to be. */
    private lateinit var iobValue: TextView
    private lateinit var cobValue: TextView
    private lateinit var cobNote: TextView
    private lateinit var summary: LinearLayout
    private lateinit var summaryColumns: List<Pair<View, () -> Boolean>>
    /** The side menu beside the chart (D37): Food, Insulin and Edit, opened by Log or a swipe up on the range row. */
    private lateinit var sideMenu: LinearLayout
    private lateinit var sideFood: View
    private lateinit var sideInsulin: View
    private val homeChoices by lazy { HomeChoices(this) }
    /** Customize's Heart rate switch while it waits for access: the choice is saved only once access is given. */
    private var heartSwitch: android.widget.Switch? = null
    private var heartOnPending = false
    /** Edit Home's Steps switch, and whether it waits for Health Connect's answer. */
    private var stepsSwitch: android.widget.Switch? = null
    private var stepsOnPending = false
    private lateinit var forecastNote: TextView
    private lateinit var mealSummary: TextView
    private lateinit var logList: LogListView
    /** The phone's log and the list's rows as last drawn, so that dragging the chart does not read them from storage at every step. */
    private var logEntries = emptyList<FoodEntry>()
    private var logRows = emptyList<LogRow>()
    private lateinit var heartState: TextView
    private lateinit var heartLabel: TextView
    private lateinit var heartValue: TextView
    private lateinit var heartIcon: ImageView
    private lateinit var nowChip: TextView
    private lateinit var periodRow: LinearLayout
    private lateinit var insulinLine: TextView
    private lateinit var modelStatus: TextView
    private lateinit var modelForecastNote: TextView
    private lateinit var modelInput: EditText
    private lateinit var modelToken: EditText
    private lateinit var otherModelToken: EditText
    private lateinit var modelMenu: LinearLayout
    private var modelPage = "menu"
    private var modelInstalling = false
    private var modelImport: Job? = null
    private var modelLookup: Job? = null
    private var configurationImport: Job? = null
    private lateinit var configUrl: EditText
    private lateinit var configStatus: TextView
    private lateinit var modelFiles: LinearLayout
    private lateinit var ownFiles: LinearLayout
    private lateinit var importCard: LinearLayout
    private lateinit var catalogPanel: LinearLayout
    private lateinit var ownPanel: LinearLayout
    private lateinit var removeButton: Button
    private lateinit var sections: List<LinearLayout>
    private lateinit var navigationBar: PhoneNavigationBar
    private lateinit var mainBack: ImageButton
    private var currentSection = 0
    private var connectPage = "menu"
    private var analysisPage = "menu"
    private lateinit var connectMenu: LinearLayout
    private lateinit var sensorLamp: TextView
    private lateinit var pumpLamp: TextView
    private lateinit var watchLamp: TextView
    private lateinit var connectSensor: LinearLayout
    private lateinit var connectPump: LinearLayout
    private lateinit var scroller: ScrollView
    private lateinit var alarmsPanel: PredictiveAlarmsPanel
    private lateinit var source: RadioGroup
    private lateinit var username: EditText
    private lateinit var password: EditText
    private lateinit var region: RadioGroup
    private lateinit var nightscoutUrl: EditText
    private lateinit var nightscoutToken: EditText
    private lateinit var nightscoutApi: RadioGroup
    private lateinit var unit: RadioGroup
    private lateinit var latestDevice: RadioGroup
    private lateinit var deviceSince: EditText
    private lateinit var predictor: RadioGroup
    private lateinit var forecastLength: RadioGroup
    private lateinit var modelProgress: android.widget.ProgressBar
    private lateinit var modelProgressText: TextView
    private lateinit var result: TextView
    private lateinit var shareFields: List<View>
    private lateinit var dexcomNotifications: CheckBox
    private lateinit var notificationFields: List<View>
    private lateinit var notificationAccess: Button
    private lateinit var nightscoutFields: List<View>
    private lateinit var nocturneLink: EditText
    private lateinit var nocturneToken: EditText
    private lateinit var nocturneFields: List<View>

    /** The source chosen in Connect; Nocturne is a Nightscout site. */
    private fun pickedSource(): LinkSource = selected(source).let { if (it == NOCTURNE) LinkSource.NIGHTSCOUT else LinkSource.valueOf(it) }
    private lateinit var carelinkFields: List<View>
    private lateinit var carelinkStatus: TextView
    private lateinit var carelinkCountry: EditText
    private lateinit var carelinkUsername: EditText
    private lateinit var carelinkPassword: EditText
    private val therapySources = linkedMapOf<LinkSource, CheckBox>()
    private lateinit var watchList: LinearLayout
    private lateinit var pairButton: Button
    private lateinit var pairingText: TextView
    private lateinit var pairingCode: TextView
    private lateinit var pairingButtons: View
    private lateinit var confirmPairButton: Button

    /** What to do once the user allows Nearby devices. */
    private var afterBluetooth: (() -> Unit)? = null

    /** Where the camera app is writing the meal photo being taken, if any. */
    private var pendingPhoto: File? = null
    /**
     * A photo is being added to a meal open in its editor (taken, picked, or waiting on the camera permission). Kept
     * with the screen's state: the editor does not survive a rebuild, and the photo must then not start another meal.
     */
    private var addingToOpenMeal = false

    /** The file waiting for the system save dialog, and the sentence to show once it is written. */
    private var pendingExport: File? = null
    /** The place a person chose, while the file is being copied there. */
    private var copyingTo: android.net.Uri? = null
    private var choosingPlace = false
    private var pendingExportNote: String = ""
    private data class HistoryExport(val window: ExportWindow, val pdf: Boolean, val settings: PhoneSettings,
        var dexcom: List<ExportRow>? = null, var carelink: List<ExportRow>? = null,
        val startedAt: Long = System.currentTimeMillis(), val includeActivities: Boolean = false, val eventWorkoutIds: List<String> = emptyList(), val csv: Boolean = true,
        /** Whether days are downloaded first; null asks, once the stored days are known. */
        val download: Boolean? = null, val refreshAll: Boolean = false) {
        val formatLabel get() = if (pdf && csv) "PDF and CSV files" else if (pdf) "PDF report" else "CSV"
        var collection = ExportCollection(window.content, LatestDevice.MINIMED_PUMP, window)
        var storageChecked=false
        var downloadsChosen=false
        /** Whether anything asked for is stored. The rows themselves are read when the files are made, never held while a download page is open. */
        var hasStored=false
        /** Ended because the account changed: said once. */
        var stopped=false
        val downloaded=mutableSetOf<ExportPortal>()
        /** What became of the person's Dexcom notes, for the finished report. */
        var notes=""
        var missing: Map<ExportPortal, List<ExportDates>> = emptyMap()
        /** Every day of the sensor is stored: Clarity is then read for changed notes alone, and can be left out. */
        var sensorStored=false
    }
    private var historyExport: HistoryExport? = null
    private var restoringHistory = false
    private var queuedWorkoutReport: Intent? = null
    private var queuedHistoryUri: android.net.Uri? = null
    private var queuedFromSite = false
    /** Debug builds only, for a test: the login to save while the files are written, before the writing fails. */
    private var failWriting: String? = null
    /** A portal's CSV that came back to a rebuilt app before its export was restored: imported then, not downloaded again. */
    private var queuedPortalFile: File? = null
    private var queuedStoredDexcom = false
    private var historyInputPlan: HistoryExport? = null
    private var historyPortalSource: String? = null
    private var historyStatus: TextView? = null
    private var historyPage: ReportProgress? = null
    private val historyDialog get() = historyPage?.dialog
    private val storedDays by lazy { StoredDays(this) }
    private var historyWriting = false
    private val historyLookups = mutableMapOf<String, Job>()
    private val historyTempFiles = mutableSetOf<File>()

    /** Last night's HRV or resting heart rate under the glucose; absent until a night has data. */

    /** Heart rate for the chart's track and the current value: Health Connect, or demo data. */
    private var heartSamples: List<HeartSample> = emptyList()
    private var heartRead: Job? = null
    private var heartReadAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getString("pendingPhoto")?.let { pendingPhoto = FoodLog(this).newPhotoFile().resolveSibling(it) }
        addingToOpenMeal = savedInstanceState?.getBoolean("addingToOpenMeal") == true
        restorePendingSave(savedInstanceState)
        io.github.antonkulaga.glucowatch.extras.PhoneExtras.start(this)
        if (BuildConfig.DEBUG && intent.getBooleanExtra("importCareLink", false)) {
            // adb writes to this debug app's private files through stdin; tokens never enter an Intent or BuildConfig.
            val file = filesDir.resolve("carelink-import.json")
            val token = file.takeIf { it.isFile }?.readText()?.let(CareLinkToken::decode)
            if (token?.subject != null) {
                PhoneCareLinkStore(this).save(token)
                store.save(store.load().copy(carelinkAccount = token.subject!!))
                file.delete()
            }
        }
        // Screenshot automation chooses a source without putting credentials in adb arguments.
        if (BuildConfig.DEBUG) {
            // A debug run may choose Nocturne with its link (the screenshot scripts); it is a Nightscout site.
            if (intent.getStringExtra("source").equals(NOCTURNE, ignoreCase = true)) intent.getStringExtra("nocturneUrl")?.let { link ->
                runCatching { glucowatch.core.NocturneLink.parse(link) }.getOrNull()?.let { site ->
                    repository.clearCache()
                    store.save(store.load().copy(source = LinkSource.NIGHTSCOUT, nocturne = true, nightscoutUrl = site.url,
                        nightscoutToken = site.token.orEmpty(), nightscoutApi = NightscoutApi.V1))
                }
            }
            intent.getStringExtra("source")?.takeUnless { it.equals(NOCTURNE, ignoreCase = true) }?.let { name ->
                runCatching { LinkSource.valueOf(name.uppercase()) }.getOrNull()?.let { chosen ->
                    val previous = store.load()
                    // DEMO is also a fresh install's placeholder: choosing it is a change when it was not chosen yet (D23).
                    if (previous.source != chosen || chosen == LinkSource.DEMO && !previous.demoChosen) {
                        repository.clearCache()
                        store.save(previous.copy(source = chosen, demoChosen = chosen == LinkSource.DEMO || previous.demoChosen))
                    }
                }
            }
            if (intent.hasExtra("dexcomNotifications")) {
                val old = store.load()
                val enabled = intent.getBooleanExtra("dexcomNotifications", old.dexcomNotifications)
                if (old.dexcomNotifications != enabled) {
                    repository.clearCache()
                    store.save(old.copy(dexcomNotifications = enabled))
                }
            }
            intent.getStringExtra("also")?.let { names ->
                store.save(store.load().copy(alsoFrom = names.split(',')
                    .mapNotNull { runCatching { LinkSource.valueOf(it.uppercase()) }.getOrNull() }.toSet()))
            }
        }
        // Development: a meal photo placed in the app's files by a test script opens the meal dialog on it.
        if (BuildConfig.DEBUG) intent.getStringExtra("debugFoodModels")?.let { names -> store.save(store.load().copy(foodModel = names)) }
        // A debug build takes the food key from .env; a check of the phone-only path starts without one.
        if (BuildConfig.DEBUG && intent.getBooleanExtra("debugNoFoodKey", false)) store.save(store.load().copy(foodKey = ""))
        // Development: meals logged in the past, as `label|minutes ago|carbs` joined with `;`, so a check can read a rise that has already happened.
        if (BuildConfig.DEBUG) intent.getStringExtra("debugMeals")?.let { spec ->
            intent.removeExtra("debugMeals")
            spec.split(';').mapNotNull { it.split('|').takeIf { parts -> parts.size == 3 } }.forEach { (label, ago, carbs) ->
                foodLog.add(carbs.toDouble(), "", null, estimated = true, label = label, at = System.currentTimeMillis() - ago.toLong() * 60_000L)
            }
        }
        if (BuildConfig.DEBUG) intent.getStringExtra("debugMealPhoto")?.let { name ->
            val placed = filesDir.resolve(name).takeIf { it.isFile && it.parentFile == filesDir }
            val photo = placed?.let { from -> foodLog.newPhotoFile().also { from.copyTo(it, overwrite = true) } }
            if (photo != null) window.decorView.post { mealDialog(photo, null) }
        }
        // Development: synthetic nights for the morning card, placed in the app's files by a test script (no watch on an emulator).
        if (BuildConfig.DEBUG) intent.getStringExtra("debugNights")?.let { name ->
            filesDir.resolve(name).takeIf { it.isFile && it.parentFile == filesDir }?.let { file ->
                runCatching { MorningData.debugSeed(this, file) }.onFailure { android.util.Log.w("GlucoPhone", "Debug nights failed", it) }
            }
        }
        // Development: a Samsung Health export zip placed in the app's files by a test script, imported as the button would.
        if (BuildConfig.DEBUG) intent.getStringExtra("importSamsung")?.let { name ->
            intent.removeExtra("importSamsung")
            filesDir.resolve(name).takeIf { it.isFile && it.parentFile == filesDir }?.let { file ->
                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { SamsungHealthImport.run(this@MainActivity, file, { false }) {} }
                        .onSuccess { android.util.Log.i("GlucoPhone", "Debug Samsung import: " + SamsungHealthImport.message(it).replace('\n', ' ')) }
                        .onFailure { android.util.Log.w("GlucoPhone", "Debug Samsung import failed", it) }
                }
            }
        }
        if (BuildConfig.DEBUG && intent.getBooleanExtra("importDebugModel", false)) {
            runCatching { modelStore.importDebugBundle() }.onSuccess {
                store.save(store.load().copy(predictorId = OnnxPredictor.ID))
            }.onFailure { android.util.Log.w("GlucoPhone", "Debug model import failed", it) }
        }
        val s = store.load()

        val today = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val connect = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val model = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val watch = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val alarms = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val workouts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(WorkoutHomePanel(this@MainActivity)) }
        val analysis = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val exports = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val about = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // Home is the glucose screen (D37: My view removed).
        sections = listOf(today, connect, model, watch, alarms, workouts, analysis, exports, about)

        buildToday(today)
        val refresh = Button(this).apply { text = "Refresh now"; Brand.style(this, false); setOnClickListener { scope.launch { render(repository.refresh()) } } }
        today.addView(refresh, 0)
        buildAnalysis(analysis)
        buildExportHub(exports)
        buildAbout(about)
        buildConnect(connect, s)
        buildModel(model, s)
        buildWatch(watch)
        alarmsPanel = PredictiveAlarmsPanel(this, ::alarmModel,
            { startActivity(Intent(this, GlucoseAlertsActivity::class.java)) },
            { pattern -> startActivity(Intent(this, AlarmCustomizationActivity::class.java)
                .putExtra(glucowatch.alerts.AlarmDeliveryActivity.EXTRA_PATTERN, pattern?.key)) }, "phone", onChanged = {
                PhoneAlertReceiver.schedule(this)
                scope.launch(Dispatchers.IO) { PhoneAlerts.evaluate(this@MainActivity, repository.state()) }
            })
        alarms.addView(alarmsPanel)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(10), dp(16))
            sections.forEach(::addView)
        }
        scroller = ScrollView(this).apply {
            addView(column)
            isVerticalScrollBarEnabled = false
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(header())
            addView(scroller, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(bottomNavigation())
            // Android 15 and later draw behind the status and navigation bars; keep the content clear of them.
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                    view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                insets
            }
        }
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            android.window.OnBackInvokedCallback { if (!navigateUp()) finish() },
        )
        showSection(PhoneDestination.from(intent)?.takeIf { it != PhoneDestination.TRIALS && it != PhoneDestination.ANY_MODEL }?.section ?: savedInstanceState?.takeIf { it.containsKey("section") }?.getInt("section") ?: homeSection())
        if (savedInstanceState == null) PhoneDestination.from(intent)?.takeIf { it == PhoneDestination.TRIALS || it == PhoneDestination.ANY_MODEL }?.let {
            // Development: a test script's extras for the Any model screen travel on with it.
            if (BuildConfig.DEBUG && it == PhoneDestination.ANY_MODEL && intent.hasExtra("anyAuto"))
                startActivity(Intent(this, AnyModelActivity::class.java).putExtras(intent))
            else PhoneDestination.open(this, it)
        }
        updateModelStatus()

        source.setOnCheckedChangeListener { _, checkedId ->
            // Changing the selected radio during import can briefly leave none checked.
            // That is not a request to save the first option (Demo) over the imported site.
            if (fillingSource || checkedId == View.NO_ID) return@setOnCheckedChangeListener
            sourceTouched = true
            updateVisibility()
            if (selected(source) == LinkSource.DEMO.name) saveAndTest()
        }
        updateVisibility()
        updateWatches()
        PairingWindow.listener = {
            updatePairing()
            // A watch's version report arrives through the same call: the open list shows it without a restart.
            updateWatches()
            updateLamps()
            // Pairing ran out with no watch paired: nothing left to listen for.
            if (!PairingWindow.isOpen && PairingWindow.pending == null) LinkService.update(this)
        }
        updatePairing()

        render(repository.state())
        if (intent.action == CsvImportActivity.ACTION_IMPORT) {
            queuedHistoryUri = intent.data; queuedFromSite = BuildConfig.DEBUG && intent.getBooleanExtra(CsvImportActivity.FROM_SITE, false)
            setIntent(Intent(intent).setAction(Intent.ACTION_MAIN).setData(null))
        }
        ReportMaker.saved?.let(::showSaved)
        restoreHistoryExport()
        if (intent.action == WorkoutImportActivity.ACTION_REPORT) {
            queuedWorkoutReport = Intent(intent)
            setIntent(Intent(intent).setAction(Intent.ACTION_MAIN))
        }
        refreshHeartRate()
        scope.launch {
            try { withContext(Dispatchers.IO) {
                ReportFiles.ensureLayout(this@MainActivity)
                ReportFiles.migrateLegacy(this@MainActivity)
            } } catch(e: CancellationException) {throw e}
            catch(e: Exception) { exportError("Could not prepare Downloads/GlucoPhone: ${e.message}") }
        }
        // Ask for Nearby devices only once a watch is paired; pairing asks too.
        if (watches.all().isNotEmpty()) withBluetooth { LinkService.update(this) }
    }

    override fun onNewIntent(next: Intent) {
        super.onNewIntent(next)
        if (BuildConfig.DEBUG && intent.getBooleanExtra("exportPortalPreview", false)) {
            next.putExtra("exportPortalPreview", true).putExtra("externalFixture", intent.getBooleanExtra("externalFixture", false))
                .putExtra("fixtureBase", intent.getStringExtra("fixtureBase"))
        }
        setIntent(next)
        // Development: a check script stops the one-tap model setup while the screen cannot be read (its bar moves).
        if (BuildConfig.DEBUG && next.getBooleanExtra("debugStopDefault", false)) { modelStore.stopDefault(); refreshDefaultCards() }
        PhoneDestination.from(next)?.let {
            when (it) {
                PhoneDestination.CONNECT -> showConnectPage("menu")
                PhoneDestination.TRIALS, PhoneDestination.ANY_MODEL -> PhoneDestination.open(this, it)
                else -> showSection(it.section)
            }
        }
        if (next.action == WorkoutImportActivity.ACTION_REPORT) {
            beginWorkoutReport(next)
            setIntent(Intent(next).setAction(Intent.ACTION_MAIN))
        }
        if (BuildConfig.DEBUG) next.getStringExtra("failWriting")?.let { failWriting = it }
        // For a test: another login is saved while a report window is open, as a paired watch can do.
        // At once is before the window is back on the screen; "switchLater" is while it stands there.
        if (BuildConfig.DEBUG) for ((extra, wait) in listOf("switchNow" to 0L, "switchLater" to next.getLongExtra("switchWait", 3_000L))) next.getStringExtra(extra)?.let { name ->
            fun switch() { val now = store.load(); store.save(if (name.startsWith("site=")) now.copy(nightscoutUrl = name.removePrefix("site=")) else now.copy(carelinkUsername = name)); ExportDiagnostics.event(this, "login_switched") }
            if (wait == 0L) switch() else scope.launch { delay(wait); switch() }
        }
        if (next.action == CsvImportActivity.ACTION_IMPORT) {
            queuedHistoryUri = next.data; queuedFromSite = BuildConfig.DEBUG && next.getBooleanExtra(CsvImportActivity.FROM_SITE, false)
            setIntent(Intent(next).setAction(Intent.ACTION_MAIN).setData(null))
            if (historyExport == null) restoreHistoryExport() else consumeSharedHistoryCsv()
        }
    }

    private val portalPreview get() = BuildConfig.DEBUG && intent.getBooleanExtra("exportPortalPreview", false)

    private fun restoreHistoryExport() {
        // A file still waits for its place: the export is over but for that, and is not made a second time.
        if (restoringHistory || historyExport != null || pendingExport != null) return
        restoringHistory = true
        scope.launch {
            try {
                val settings = store.load()
                val restored = withContext(Dispatchers.IO) {
                    historyStore.load(settings)?.let { saved ->
                        ExportDiagnostics.event(this@MainActivity, "restoring_export", stage = "${saved.files.values.sumOf { it.size }} downloads")
                        val zone = java.time.ZoneId.systemDefault()
                        // Every accepted download is in the stored data: reading it a second time here took the memory the rest needs, and
                        // on Livia's phone 225 of 256 MB were in use after a restart (2026-12-30). A preview stores nothing, so it is read.
                        val rows = saved.files.mapValues { (portal, files) ->
                            if (!portalPreview) emptyList()
                            else files.flatMap { file -> HistoricalCsv.parse(file.file.readText(), portal.source, zone, file.order).filter { saved.window.contains(it.timeMillis, zone) } }
                                .distinctEvents().sortedBy { it.timeMillis }
                        }
                        saved to rows
                    }
                }
                if (BuildConfig.DEBUG) intent.getStringExtra("restoreSwitch")?.let { name ->
                    // For a test of the moment below: the read is held, and another login is saved meanwhile. The same login only holds it.
                    delay(8_000); store.save(store.load().copy(carelinkUsername = name)); ExportDiagnostics.event(this@MainActivity, "restore_held")
                }
                if (restored != null && historyExport == null && !isFinishing && !sameSources(store.load(), settings)) {
                    // Another account was selected while the saved export was read: nothing of it is shown or goes on.
                    ExportDiagnostics.event(this@MainActivity, "restore_dropped_sources_changed"); historyStore.clear()
                } else if (restored != null && historyExport == null && !isFinishing) {
                    beginHistoryExport(restored.first.window, restored.first.pdf, restored.second, resumeOnly = true, startedAt = restored.first.createdAt,
                        includeActivities = restored.first.includeActivities, eventWorkoutIds = restored.first.eventWorkoutIds, csv = restored.first.csv, restoredChunks = restored.first.files.mapValues { (_, files) -> files.map { it.index } },restoredRanges=restored.first.ranges, owner = settings)
                    historyExport?.notes = restored.first.notes
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { ExportDiagnostics.event(this@MainActivity, "restore_failed", error = e); historyStore.clear() }
            catch (e: OutOfMemoryError) { ExportDiagnostics.event(this@MainActivity, "restore_failed_downloads_kept", error = e) }
            finally {
                restoringHistory = false
                if (isActive) {
                    queuedWorkoutReport?.let { id -> queuedWorkoutReport = null; beginWorkoutReport(id) }
                    val portalFile = queuedPortalFile; queuedPortalFile = null
                    val leaveDexcom = queuedStoredDexcom; queuedStoredDexcom = false
                    if (portalFile != null && historyExport != null) importPortalFile(portalFile)
                    else if (portalFile != null) portalFile.delete()
                    else if (queuedHistoryUri != null) consumeSharedHistoryCsv()
                    else if (leaveDexcom && historyExport != null) useStoredDexcom(historyExport!!)
                    else if (historyExport != null) continueHistoryDownload()
                }
            }
        }
    }

    private fun consumeSharedHistoryCsv() {
        val uri = queuedHistoryUri ?: return
        queuedHistoryUri = null
        if (historyExport == null) { exportError("Start an export before opening or sharing a portal CSV."); return }
        historyInputPlan = null; historyPortalSource = null
        val fromSite = queuedFromSite; queuedFromSite = false
        importHistoryCsv({ contentResolver.openInputStream(uri)?.use { readExportBytes(it).toString(Charsets.UTF_8) }
            ?: error("Could not open CSV") }, fromSite)
    }

    private fun openDownloads() {
        val folder = android.net.Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload%2FGlucoPhone")
        runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(folder, "vnd.android.document/directory")) }
            .recoverCatching { startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)) }
            .onFailure { exportError("No file manager can open Downloads on this device.") }
    }

    // ---------------------------------------------------------------- chrome

    private fun header() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(6), dp(10), dp(6))
        mainBack = PhoneChrome.back(this@MainActivity) { if (!navigateUp()) finish() }
        addView(mainBack, LinearLayout.LayoutParams(dp(48), dp(48)))
        addView(ImageView(this@MainActivity).apply { setImageResource(R.drawable.ic_launcher) }, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(10) })
        addView(TextView(this@MainActivity).apply {
            text = getString(R.string.app_name); textSize = 24f; setTextColor(Brand.TEXT); typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    /** A menu card with a status lamp under its description; returns the lamp for [showLamp]. */
    private fun lampChoice(parent: LinearLayout, title: String, description: String, action: () -> Unit): TextView {
        val lamp = TextView(this).apply { textSize = 14f; setTextColor(Brand.TEXT); setPadding(0, dp(8), 0, 0) }
        parent.addView(card().apply {
            addView(cardTitle("$title  ›")); addView(hint(description)); addView(lamp)
            isClickable = true; isFocusable = true; contentDescription = title; setOnClickListener { action() }
        })
        return lamp
    }

    private fun showLamp(lamp: TextView, status: ConnectionStatus) {
        val (color, word) = when (status.light) {
            Light.GREEN -> Brand.GREEN to "Connected"
            Light.YELLOW -> Brand.YELLOW to "Check"
            Light.RED -> Brand.RED to "Not working"
            Light.OFF -> Brand.MUTED to "Not set up"
        }
        lamp.text = android.text.SpannableStringBuilder().apply {
            append("●  ", android.text.style.ForegroundColorSpan(color), android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            append(status.text)
        }
        // The colour alone says nothing to a screen reader or to colour-blind eyes.
        lamp.contentDescription = "$word. ${status.text}"
    }

    private fun updateLamps(state: PhoneState = repository.state()) {
        if (!::sensorLamp.isInitialized) return
        showLamp(sensorLamp, repository.sensorStatus(state))
        showLamp(pumpLamp, repository.pumpStatus(state))
        showLamp(watchLamp, ConnectionLights.watch(
            paired = watches.all().size,
            pairing = PairingWindow.isOpen || PairingWindow.pending != null,
            problem = LinkService.problem
                ?: "Allow Nearby devices for GlucoPhone in the phone's app permissions.".takeIf { !LinkService.hasPermission(this) },
            lastSyncMillis = watches.lastSync(),
            now = System.currentTimeMillis(),
        ))
        if (::foodLamp.isInitialized) showLamp(foodLamp, foodStatus())
    }

    private lateinit var foodLamp: TextView
    private var foodTest: Job? = null
    private var foodTyping: Job? = null
    private lateinit var connectFood: LinearLayout
    private val foodChecks by lazy { getSharedPreferences("food-service-check", MODE_PRIVATE) }

    /** What was last tested is remembered by a fingerprint of address, key and model, never the key itself. */
    private fun foodFingerprint(service: glucowatch.core.food.FoodService) =
        glucowatch.core.link.LinkCrypto.sha256("${service.url}\n${service.key}\n${service.model}".toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }

    private fun foodStatus(): ConnectionStatus {
        val service = store.load().foodService
        val print = foodFingerprint(service)
        return when {
            // A food model on this phone estimates without any key.
            !service.ready -> (glucowatch.core.food.FoodChoice.default(foodChoices(), anyModels.foodChoice)?.removePrefix("phone:")?.let(anyModels::foodModel) ?: anyModels.foodModelNamed())
                ?.let { ConnectionStatus(Light.GREEN, "Meals are estimated on this phone, by ${it.first}.") }
                ?: ConnectionStatus(Light.OFF, "No model on this phone and no key: meal photos stay on this phone, without estimates.")
            foodChecks.getString("ok", null) == print -> ConnectionStatus(Light.GREEN, "${service.host} takes the key.")
            foodChecks.getString("failed", null) == print -> ConnectionStatus(Light.RED, "⚠ " + foodChecks.getString("problem", "The key was refused").orEmpty())
            else -> ConnectionStatus(Light.YELLOW, "Key saved, being tested…")
        }
    }

    private fun rememberFoodCheck(service: glucowatch.core.food.FoodService, problem: String?) {
        val print = foodFingerprint(service)
        foodChecks.edit().apply {
            if (problem == null) putString("ok", print).remove("failed").remove("problem")
            else putString("failed", print).putString("problem", problem).remove("ok")
        }.apply()
        updateLamps()
    }

    private fun menuChoice(parent: LinearLayout, title: String, description: String, action: () -> Unit) {
        parent.addView(card().apply {
            addView(cardTitle("$title  ›")); addView(hint(description))
            isClickable = true; isFocusable = true; contentDescription = title; setOnClickListener { action() }
        })
    }
    private fun buildAnalysis(parent: LinearLayout, predictions: Boolean = false) {
        parent.removeAllViews(); analysisPage = if (predictions) "predictions" else "menu"
        parent.addView(sectionTitle(if (predictions) "Analysis › Predictions" else "Analysis"))
        if (predictions) {
            menuChoice(parent, "Check prediction", "Compare the selected model's forecast with observed glucose.") { checkPrediction() }
            menuChoice(parent, "Prediction history", "Saved forecasts and their results.") { startActivity(Intent(this, PredictionHistoryActivity::class.java)) }
        } else {
            menuChoice(parent, "Predictions", "Check forecasts and browse prediction history.") { buildAnalysis(parent, true); scroller.scrollTo(0, 0) }
            menuChoice(parent, "Insulin analysis", "Recorded insulin and retrospective response analysis.") { showInsulinAnalysis() }
            // The night card lives here, not on Home (the maintainers, 2026-12-16: "Your shit goes to analysis tab NOT to main home tab").
            menuChoice(parent, "Last night's heart", "Heart rate variability or resting heart rate during your sleep, against your usual.") { showNight() }
        }
    }
    private fun buildExportHub(parent: LinearLayout) {
        parent.addView(sectionTitle("Export"))
        menuChoice(parent, "Glucose & pump data", "Choose dates and generate PDF reports, CSV data or both.") { exportData() }
        menuChoice(parent, "Stored tracks (Parquet)", "Check local history and export selected signals without downloading them again.") {startActivity(Intent(this,TrackExportActivity::class.java))}
        menuChoice(parent, "Exercise exports", "Generate reports from your saved activities.") { startActivity(Intent(this, WorkoutImportActivity::class.java).putExtra("section", "exports")) }
        menuChoice(parent, "Saved downloads", "Open the existing GlucoPhone folder structure.") { openDownloads() }
    }
    private fun buildAbout(parent: LinearLayout) {
        parent.addView(sectionTitle("About GlucoPhone"))
        parent.addView(hint("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"))
        // The full build (D17) says what it adds; the F-Droid build has no extras and shows nothing more.
        val extras = io.github.antonkulaga.glucowatch.extras.PhoneExtras.all
        parent.addView(hint(if (extras.isEmpty()) "Free build: only free software, as F-Droid builds it."
            else "Full build: " + extras.joinToString(", ") { it.label } + ". It replaces the free build of the same version, keeping your data."))
        io.github.antonkulaga.glucowatch.extras.PhoneExtras.all.forEach { extra -> extra.aboutEntries(this).forEach { e -> menuChoice(parent, e.title, e.line) { e.open(this) } } }
        parent.addView(hint("GlucoPhone combines your chosen glucose and pump sources and links to GlucoWatch over paired Bluetooth. Credentials and models stay in private app storage. Imported history stays on this phone, with originals and exports also saved in the GlucoPhone download folders. This is not a medical device; keep using your CGM's official alerts."))
        menuChoice(parent, "Privacy & heart-rate access", "How heart-rate and other health data are used, stored and controlled.") { startActivity(Intent(this, HealthPrivacyActivity::class.java)) }
        menuChoice(parent, "Files & storage", "Open saved folders; see glucose, insulin and activity counts, dates and storage usage.") { startActivity(Intent(this, AboutDetailsActivity::class.java).putExtra("section","storage")) }
        menuChoice(parent, "Troubleshooting", "The logs to share, alarm readiness, notification permissions, background updates and missing history.") { startActivity(Intent(this, AboutDetailsActivity::class.java).putExtra("section","troubleshooting")) }
    }
    private fun sectionTitle(title: String) = TextView(this).apply { text = title; textSize = 30f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT); setPadding(0, dp(10), 0, dp(16)) }

    /** Asks Health Connect for HRV and resting heart rate only here, when the person opens the night screen. */
    private fun showNight() {
        val night = NightHealthSource(this)
        if (Build.VERSION.SDK_INT >= 34 && !store.load().demo && night.supported() && !(night.hrvPermitted() && night.restingPermitted())
            && !getSharedPreferences("track-health", MODE_PRIVATE).getBoolean("nightAsked", false)) {
            getSharedPreferences("track-health", MODE_PRIVATE).edit().putBoolean("nightAsked", true).apply()
            requestPermissions(NightHealthSource.NIGHT_PERMISSIONS, REQUEST_NIGHT)
            return
        }
        startActivity(Intent(this, MorningDetailActivity::class.java))
    }

    private fun showInsulinAnalysis() {
        startActivity(Intent(this, InsulinAnalysisActivity::class.java))
    }

    private fun exportData() {
        if (historyExport != null || restoringHistory) { exportError("Finish or cancel the current export first."); return }
        val today = ExportNames.lastCompletedDay(LocalDate.now())
        ReportScreen(this, scope, today, pickDate = { from, picked -> pickDate(from, maximum = today, onPicked = picked) }) { choice ->
            // The start of a device no longer cuts the dates: the calendar has shown what each day holds, and the report says what is missing.
            beginHistoryExport(ExportWindow(LatestDevice.MINIMED_PUMP, choice.dates.start, choice.dates.start, choice.dates.end, choice.dates.start, choice.content, allowIncomplete = true),
                choice.pdf, includeActivities = choice.activities, csv = choice.csv, download = choice.download, refreshAll = choice.refreshAll)
        }.show()
    }

    private fun beginWorkoutReport(request: Intent) {
        if (historyExport != null || restoringHistory) { exportError("Finish or cancel the current export before generating a workout report."); return }
        scope.launch {
            try {
                val ids = (request.getStringArrayListExtra("workoutIds") ?: listOfNotNull(request.getStringExtra("workoutId"))).distinct()
                require(ids.size in 1..50 && ids.all { it.matches(Regex("[0-9a-f]{64}")) }) { "Select 1 to 50 saved activities." }
                val workouts = withContext(Dispatchers.IO) { ids.map(workoutStore::load) }
                val range = WorkoutReportRange.covering(workouts, java.time.ZoneId.systemDefault())
                val start = request.getStringExtra("reportStart")?.let(LocalDate::parse) ?: range.first
                val end = request.getStringExtra("reportEnd")?.let(LocalDate::parse) ?: range.last
                range.validate(start, end)
                require(end <= ExportNames.lastCompletedDay(LocalDate.now())) { "CareLink exports completed days only. Import today’s FIT now and generate its combined report tomorrow." }
                val window = ExportWindow(LatestDevice.MINIMED_PUMP, start, start, end, start,
                    ExportContent.SENSOR_AND_PUMP, allowIncomplete = true)
                val pdf = request.getBooleanExtra("exportPdf", true)
                val csv = request.getBooleanExtra("exportCsv", true)
                require(pdf || csv) { "Choose PDF, CSV or both." }
                beginHistoryExport(window, pdf, includeActivities = true, eventWorkoutIds = ids, csv = csv)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { exportError(e.message ?: "Could not open selected activities.") }
        }
    }

    private fun beginHistoryExport(window: ExportWindow, pdf: Boolean,
                                   restored: Map<ExportPortal, List<ExportRow>>? = null, resumeOnly: Boolean = false, startedAt: Long = System.currentTimeMillis(),
                                   includeActivities: Boolean = false, eventWorkoutIds: List<String> = emptyList(), csv: Boolean = true, restoredChunks: Map<ExportPortal, List<Int>> = emptyMap(),
                                   restoredRanges:Map<ExportPortal,List<ExportDates>>?=null, download: Boolean? = null, refreshAll: Boolean = false, owner: PhoneSettings = store.load()) {
        if (window.end > ExportNames.lastCompletedDay(LocalDate.now())) {
            historyStore.clear()
            exportError("Choose completed days for this export. CareLink cannot export today; the latest date is ${ExportNames.lastCompletedDay(LocalDate.now())}.")
            return
        }
        require(pdf || csv)
        if (historyExport != null) return
        // A killed process cannot run its normal cleanup. A new export owns no previous portal downloads.
        cacheDir.listFiles()?.filter { it.isFile && ExportPortalActivity.validFileName(it.name) && it != queuedPortalFile }?.forEach { it.delete() }
        val plan = HistoryExport(window, pdf, owner, startedAt = startedAt, includeActivities = includeActivities, eventWorkoutIds = eventWorkoutIds, csv = csv, download = download, refreshAll = refreshAll)
        if(restoredRanges!=null){plan.collection=ExportCollection(window.content,LatestDevice.MINIMED_PUMP,window,restoredRanges);plan.downloadsChosen=true}
        restored?.forEach { (portal, rows) ->
            if (portal == ExportPortal.CARELINK) plan.carelink = rows else plan.dexcom = rows
            plan.downloaded+=portal
            restoredChunks[portal].orEmpty().ifEmpty { listOf(0) }.forEach { plan.collection.accept(portal, it) }
        }
        if (restored == null) historyStore.begin(window, pdf, plan.settings, plan.startedAt, includeActivities, eventWorkoutIds, csv)
        historyExport = plan
        ExportDiagnostics.event(this, if (resumeOnly) "export_restored" else "export_begun")
        val page = ReportProgress(this)
        historyPage = page; historyStatus = page.status
        page.status.text = "Looking at the stored days…"
        val d = page.dialog
        d.setOnDismissListener {
            historyLookups.values.toList().forEach { it.cancel() }; historyLookups.clear()
            stopExportDownloadWatch()
            historyStore.clear()
            historyExport = null; historyStatus = null; historyPage = null
            historyInputPlan = null; historyPortalSource = null
            historyTempFiles.forEach { it.delete() }; historyTempFiles.clear()
        }
        d.show(); renderHistory()
        scope.launch {
            val ask = try { ReportPerson(this@MainActivity).unsure(plan.settings) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { ExportDiagnostics.event(this@MainActivity, "stored_data_unreadable", error = e); true }
            // The files were asked for on a screen Android has closed since: this one waits for them, and nothing begins again.
            if (historyExport === plan && ReportMaker.holds(historyStore.session)) finishHistoryExport(useCache = true)
            else if (historyExport === plan) { if (ask) askWhoseReport(plan) else checkStoredHistory(plan) }
        }
    }

    /**
     * Another CareLink name than the one whose pump data is here: the same patient, or somebody whose data must not be mixed in. Asked before
     * anything stored is read, so it holds for a report from stored data and for one that goes on after a restart too.
     */
    private fun askWhoseReport(plan: HistoryExport) {
        historyStatus?.text = "Waiting for your answer: whose CareLink login is this?"
        AlertDialog.Builder(this).setTitle("Is this the same person?")
            .setMessage("Your CareLink login is now ${plan.settings.carelinkUsername}. The pump data on this phone came with another login, or before one was saved.\n\nReports on this phone are for one person.")
            .setPositiveButton("Same person") { _, _ -> if (historyExport === plan) { ReportPerson(this).confirm(plan.settings); scope.launch { checkStoredHistory(plan) } } }
            .setNegativeButton("Another person") { _, _ ->
                if (historyExport === plan) historyDialog?.dismiss()
                exportError("No report was made. For another person, first change the sensor and pump connections in Connect to theirs, or put the earlier CareLink login back.")
            }.setCancelable(false).show()
    }

    /** Where the report stands: a step for each site, one for the files, and only the buttons that lead on from here. */
    private fun renderHistory() {
        val plan = historyExport ?: return
        val page = historyPage ?: return
        val next = plan.collection.next.takeIf { plan.downloadsChosen }
        val steps = if (!plan.downloadsChosen) emptyList() else plan.collection.portals.filter { plan.collection.ranges[it].orEmpty().isNotEmpty() }.map { portal ->
            val dates = DayWords.ranges(plan.collection.ranges.getValue(portal)); val pump = portal == ExportPortal.CARELINK
            val count = plan.collection.count(portal); val got = plan.collection.collected(portal)
            when {
                plan.collection.contains(portal) -> ReportProgress.Step(if (pump) "Pump, from CareLink" else "Sensor, from Clarity", "$dates downloaded and added to your stored data. Anything you already had is not added twice.", ReportProgress.State.DONE)
                else -> ReportProgress.Step(if (pump) "Pump, from CareLink" else "Sensor, from Clarity", "$dates." + (if (count > 1) " File ${got + 1} of $count: ${plan.collection.target(portal)?.let { DayWords.range(it) }}." else "") +
                    if (portal == next) "" else " This page opens by itself when the pump is done.", if (portal == next) ReportProgress.State.NOW else ReportProgress.State.WAITING)
            }
        }
        val skipped = if (plan.notes == DEXCOM_SKIPPED) listOf(ReportProgress.Step("Sensor, from Clarity", "Skipped: the report uses the data on this phone.", ReportProgress.State.DONE)) else emptyList()
        val files = ReportProgress.Step(if (plan.pdf && plan.csv) "PDF and CSV" else if (plan.pdf) "PDF" else "CSV",
            "Made from your stored data, ${DayWords.range(ExportDates(plan.window.start, plan.window.end))}.", if (steps.isEmpty() || next == null) ReportProgress.State.NOW else ReportProgress.State.WAITING)
        val stored = plan.hasStored || plan.downloaded.isNotEmpty()
        val busy = historyWriting || historyInputPlan != null || historyLookups.values.any { it.isActive }
        fun make() { scope.launch { finishHistoryExport(useCache = true) } }
        val buttons = buildList<Triple<String, Boolean, () -> Unit>> {
            if (historyWriting) return@buildList
            if (plan.storageChecked && !busy) when {
                !plan.downloadsChosen -> if (plan.download == null) {
                    if (plan.missing.values.any { it.isNotEmpty() }) add(Triple("Download missing days", true) { chooseHistoryDownloads(plan) })
                    if (stored) add(Triple("Use stored data", plan.missing.values.all { it.isEmpty() }, ::make))
                } else if (stored) add(Triple("Make report", true, ::make))
                next != null -> {
                    add(Triple("Continue to ${if (next == ExportPortal.CARELINK) "CareLink" else "Clarity"}", true) { continueHistoryDownload() })
                    if (stored) add(Triple("Make the report without it", false, ::make))
                }
                else -> add(Triple("Make report", true, ::make))
            }
            add(Triple("Cancel", false) { cancelHistory() })
        }
        page.show(steps + skipped + files, buttons)
    }

    /** What was downloaded is stored already, so a report started again goes on at the site that is still missing. */
    private fun cancelHistory() {
        val plan = historyExport
        val kept = plan?.downloaded.orEmpty()
        historyDialog?.dismiss()
        if (kept.isNotEmpty()) exportError("Stopped. What came from ${kept.joinToString(" and ") { if (it == ExportPortal.CARELINK) "CareLink" else "Clarity" }} is kept in your stored data and is not downloaded again.")
    }

    /** The stored rows of an export, one day at a time, each as the files show it. */
    private inner class ExportDays(private val content:glucowatch.core.ExportContent,private val zone:java.time.ZoneId,private val days:HealthHistoryRepository.Days,
        private val extra:List<ExportRow>,private val gone:Set<String>,private val checked:LocalDate) {
        val placed get()=days.placed
        suspend fun rows(day:LocalDate):List<ExportRow> = withContext(Dispatchers.Default) {
            val rows=days.read(day.atStartOfDay(zone).toInstant().toEpochMilli(),day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),extra)
            // A note Clarity no longer has stays in the report, and says so.
            val told=if(gone.isEmpty())rows else rows.map {if(ClarityNotes.isNote(it)&&ClarityNotes.key(it) in gone)ClarityNotes.marked(it,checked)else it}
            val (pump,rest)=told.partition {it.source==ExportRow.SOURCE_CARELINK}
            (glucowatch.core.ExportLog.withoutCachedTwins(pump)+rest).filter(content::includes).sortedBy {it.timeMillis}
        }
    }

    /** What the report is worked out from: every dose, reading and setting of the days, without the pump's status rows ([glucowatch.core.ReportRows]). */
    private suspend fun storedExportTables(window:ExportWindow,extra:List<ExportRow>,onDay:(Int,Int)->Unit):Pair<PhoneExport,ExportDays> {
        val zone=java.time.ZoneId.systemDefault()
        val from=window.start.atStartOfDay(zone).toInstant().toEpochMilli()
        val until=window.end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val settings=store.load();val gone=storedDays.gone(settings);val checked=storedDays.checkedOn(ExportPortal.CLARITY,window.start,window.end,zone)?:LocalDate.now(zone)
        val days=ExportDays(window.content,zone,HealthHistoryRepository(this).days(from,until),extra,gone,checked)
        val kept=glucowatch.core.ReportRows(zone);val all=window.start.until(window.end,java.time.temporal.ChronoUnit.DAYS).toInt()+1
        repeat(all) {i->onDay(i+1,all);val day=days.rows(window.start.plusDays(i.toLong()));withContext(Dispatchers.Default){kept.add(day)}}
        return withContext(Dispatchers.Default) {
            val (pump,rest)=kept.rows.partition {it.source==ExportRow.SOURCE_CARELINK}
            PhoneExport.empty(zone).withHistory(rest,pump).within(window).select(window.content).copy(leftOut=kept.leftOut,kinds=kept.told(),placed=days.placed.filter {it.day in window.start..window.end},pumpTimes=if(window.content.pump)kept.pumpTimes else LongArray(0))
        } to days
    }

    private suspend fun checkStoredHistory(plan:HistoryExport){
        try {
            // What Livia calls a complete day decides what is fetched (D56), not whether a day has any row at all. Only times are read here:
            // every stored row held while a page was open (258,000 in Livia's month) is why Android ended the app behind it.
            val days=storedDays.load(plan.window.start,plan.window.end,plan.dexcom.orEmpty()+plan.carelink.orEmpty())
            if(!validPlan(plan)){stopChanged(plan);return}
            plan.hasStored=days.any {!it.empty(plan.window.content)};plan.storageChecked=true
            ExportDiagnostics.event(this,"stored_data_checked",stage="${days.count {it.missing(plan.window.content).isEmpty()}} of ${days.size} days complete")
            plan.missing=DayCoverage.toDownload(days,plan.window.content,storedDays.given(plan.settings,days),notes=plan.download==true)
            plan.sensorStored=DayCoverage.sensorWhole(days)
            historyStatus?.text=if(plan.downloadsChosen)"" else DayWords.made(days,plan.window.content)
            when {
                plan.downloadsChosen->{watchExportDownloadFolder(plan);continueHistoryDownload()}
                plan.download==true->chooseHistoryDownloads(plan,all=plan.refreshAll)
                plan.download==false->{finishHistoryExport(useCache=true)}
            }
            renderHistory()
        }catch(e:CancellationException){throw e}
        catch(e:Exception){ExportDiagnostics.event(this,"stored_data_unreadable",error=e);if(!validPlan(plan))stopChanged(plan) else historyStatus?.text="Could not read stored history: ${e.message}"}
        catch(e:OutOfMemoryError){ExportDiagnostics.event(this,"stored_data_unreadable",error=e);if(!validPlan(plan))stopChanged(plan) else historyStatus?.text="This phone ran out of memory for so many days. Your downloads are kept. Cancel and export fewer days."}
    }

    private fun chooseHistoryDownloads(plan:HistoryExport,all:Boolean=false){
        if(!validPlan(plan)){stopChanged(plan);return}
        if(!plan.storageChecked||historyInputPlan!=null)return
        if(!plan.downloadsChosen){
            val every=ExportCollection(plan.window.content,LatestDevice.MINIMED_PUMP,plan.window).ranges
            val ranges=if(all)every.mapValues {(portal,dates)->if(portal in DayCoverage.asked(plan.window.content))dates else emptyList()} else plan.missing
            plan.collection=ExportCollection(plan.window.content,LatestDevice.MINIMED_PUMP,plan.window,ranges)
            historyStore.ranges(ranges);plan.downloadsChosen=true
        }
        watchExportDownloadFolder(plan);continueHistoryDownload()
    }

    private fun watchExportDownloadFolder(plan: HistoryExport) {
        stopExportDownloadWatch()
        // A restored export may already have every CSV. Starting and immediately
        // stopping a foreground service can leave Android's startup timeout armed.
        if (plan.collection.ready || exportDownloadFolder.tree() == null) return
        ExportDiagnostics.event(this, "folder_watch_started")
        runCatching { ExportDownloadService.start(this, ExportDownloadService.FOLDER) }.onFailure {
            historyStatus?.text = "Keep GlucoPhone open or share the downloaded CSV if Android stops collection."
        }
        folderWatch = scope.launch {
            try {
                val observed = mutableMapOf<String, Long>()
                val handled = mutableSetOf<String>()
                while (isActive && validPlan(plan) && !plan.collection.ready) {
                    try {
                        val files = withContext(Dispatchers.IO) { exportDownloadFolder.csvFiles(plan.startedAt) }
                        val live = files.map { it.fingerprint }.toSet()
                        observed.keys.retainAll(live)
                        for (file in files) {
                            if (historyLookups.values.any { it.isActive } || queuedHistoryUri != null) break
                            if (file.fingerprint in handled) continue
                            val firstSeen = observed.getOrPut(file.fingerprint) { android.os.SystemClock.elapsedRealtime() }
                            if (android.os.SystemClock.elapsedRealtime() - firstSeen < 500) continue
                            // A stalled transfer can contain valid CSV rows. Require Android's
                            // indexed size/mtime before reading, as well as stable document metadata.
                            if (!withContext(Dispatchers.IO) { exportDownloadFolder.indexed(file) }) continue
                            ExportDiagnostics.event(this@MainActivity, "folder_candidate", bytes = file.size, fileKey = file.fingerprint)
                            var stage = "read"
                            val portal = try { withContext(Dispatchers.IO) {
                                val text = exportDownloadFolder.read(file)
                                stage = "source"
                                val source = HistoricalCsv.source(text)
                                val portal = ExportPortal.entries.single { it.source == source }
                                require(portal in plan.collection.portals)
                                stage = "parse"
                                val order = if (portal == ExportPortal.CARELINK)
                                    HistoricalCsv.inferDateOrder(text, plan.window.start, plan.window.end)
                                        ?: historyStore.learnedOrder(plan.settings) ?: HistoricalCsv.DateOrder.DAY_FIRST
                                    else HistoricalCsv.DateOrder.DAY_FIRST
                                val zone = java.time.ZoneId.systemDefault()
                                val rows = HistoricalCsv.parse(text, source, zone, order).filter { plan.window.contains(it.timeMillis, zone) }
                                val required = if (portal == ExportPortal.CARELINK) ExportContent.PUMP else ExportContent.SENSOR
                                stage = "selected_events"
                                require(rows.any(required::includes)) { "No selected events in the shared CSV." }
                                stage = "file_changed"
                                require(exportDownloadFolder.csvFiles(plan.startedAt).any { it.fingerprint == file.fingerprint } &&
                                    exportDownloadFolder.indexed(file))
                                portal
                            } } catch (e: CancellationException) { throw e }
                            catch (e: Exception) {
                                ExportDiagnostics.event(this@MainActivity, "folder_rejected", bytes = file.size,
                                    fileKey = file.fingerprint, stage = stage, error = e)
                                handled += file.fingerprint; continue
                            }
                            handled += file.fingerprint
                            if (!validPlan(plan) || plan.collection.contains(portal)) continue
                            queuedHistoryUri = file.uri
                            ExportDiagnostics.event(this@MainActivity, "folder_import_launch", portal, file.size, file.fingerprint)
                            try {
                                startActivity(Intent(this@MainActivity, MainActivity::class.java)
                                    .setAction(CsvImportActivity.ACTION_IMPORT).setData(file.uri)
                                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                            } catch (e: Exception) {
                                queuedHistoryUri = null
                                handled.remove(file.fingerprint)
                                throw e
                            }
                            break
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        ExportDiagnostics.event(this@MainActivity, "folder_watch_error", error = e)
                        // A growing file or a revoked folder can be retried; never mark a source complete.
                    }
                    delay(500)
                }
            } finally {
                if (folderWatch === kotlin.coroutines.coroutineContext[Job]) ExportDownloadService.stop(this@MainActivity, ExportDownloadService.FOLDER)
            }
        }
    }

    private fun stopExportDownloadWatch() {
        folderWatch?.cancel(); folderWatch = null
        ExportDownloadService.stop(this, ExportDownloadService.FOLDER)
    }

    private fun nextHistoryPortal(): ExportPortal? {
        val plan = historyExport ?: return null
        return plan.collection.next
    }

    private fun continueHistoryDownload() {
        if (historyWriting || historyInputPlan != null || historyLookups.values.any { it.isActive }) return
        val plan = historyExport ?: return
        if(!plan.storageChecked||!plan.downloadsChosen)return
        if (!validPlan(plan)) { stopChanged(plan); return }
        val portal = nextHistoryPortal()
        if (portal == null) {
            stopExportDownloadWatch()
            if (historyStore.making) {
                ExportDiagnostics.event(this, "last_try_was_cut_short_waiting_for_a_tap")
                historyStore.making = false
                historyStatus?.text = "All downloads are here, but the app was closed while it made the ${plan.formatLabel}. Tap Make report to try again, or cancel and choose fewer days."
                renderHistory()
                return
            }
            historyStatus?.text = "Downloads ready. Creating the ${plan.formatLabel}…"
            scope.launch { finishHistoryExport(useCache = false) }
            return
        }
        historyInputPlan = plan; historyPortalSource = portal.source
        ExportDiagnostics.event(this, "portal_open", portal)
        val target = plan.collection.target(portal) ?: ExportDates(plan.window.start, plan.window.end)
        val number = (plan.collection.pending(portal) ?: 0) + 1
        historyStatus?.text = "Waiting for the file from ${portal.label}, ${DayWords.range(target)}."
        renderHistory()
        val portalIntent = Intent(this, ExportPortalActivity::class.java)
            .putExtra("portal", portal.name).putExtra("country", plan.settings.carelinkCountry)
            .putExtra("region", plan.settings.region.name).putExtra("start", target.start.toString())
            .putExtra("end", target.end.toString()).putExtra("downloadNumber", number).putExtra("downloadCount", plan.collection.count(portal))
            .putExtra(ExportPortalActivity.EXTRA_STORED, plan.sensorStored)
        if (BuildConfig.DEBUG && intent.getBooleanExtra("exportPortalPreview", false))
            portalIntent.setClassName(this, "$packageName.ExportPortalPreviewActivity")
        if (BuildConfig.DEBUG && intent.getBooleanExtra("externalFixture", false)) {
            portalIntent.putExtra("externalFixture", true).putExtra("fixtureBase", intent.getStringExtra("fixtureBase"))
        }
        startActivityForResult(portalIntent, REQUEST_HISTORY_PORTAL + portal.ordinal * 100)
    }

    /** Dexcom's page was left with "Use the data I have": the export goes on with its next step, the pump's page if that is still due. */
    private fun useStoredDexcom(plan: HistoryExport) {
        if (!validPlan(plan)) { stopChanged(plan); return }
        plan.collection = plan.collection.without(ExportPortal.CLARITY); plan.notes = DEXCOM_SKIPPED
        // Kept with the export, so that the page is not opened again should Android close the app now.
        runCatching { historyStore.ranges(plan.collection.ranges, plan.notes) }.onFailure { ExportDiagnostics.event(this, "dexcom_skip_not_kept", error = it) }
        ExportDiagnostics.event(this, "dexcom_download_skipped", ExportPortal.CLARITY)
        renderHistory(); continueHistoryDownload()
    }

    private fun validPlan(plan: HistoryExport): Boolean = historyExport === plan && sameSources(store.load(), plan.settings)

    /** An export whose account changed on the way ends here and says so: its window would wait for nothing. */
    private fun stopChanged(plan: HistoryExport) {
        if (historyExport !== plan || plan.stopped) return
        plan.stopped = true
        ExportDiagnostics.event(this, "stopped_sources_changed")
        historyDialog?.dismiss()
        exportError("The connected accounts changed, so this report was stopped. Start a new one.")
    }

    private fun sameSources(current: PhoneSettings, before: PhoneSettings): Boolean =
        current.configurationKey == before.configurationKey &&
                current.region == before.region && current.username == before.username &&
                current.keyOf(LinkSource.CARELINK) == before.keyOf(LinkSource.CARELINK) &&
                current.carelinkCountry == before.carelinkCountry &&
                current.reportPerson == before.reportPerson

    private fun importPortalFile(file: File) {
        historyTempFiles += file
        importHistoryCsv({ file.inputStream().use { readExportBytes(it).toString(Charsets.UTF_8) } }, fromSite = true) { file.delete(); historyTempFiles -= file }
    }

    private fun readExportBytes(stream: java.io.InputStream): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = stream.read(buffer); if (n < 0) break
            require(output.size() + n <= HistoricalCsv.MAX_BYTES) { "CSV exceeds 20 MB" }
            output.write(buffer, 0, n)
        }
        return output.toByteArray()
    }

    /** [fromSite]: the site's own page inside the app has just given it. A file shared or picked may be old: it is added, and never says what the site has now. */
    private fun importHistoryCsv(read: () -> String, fromSite: Boolean = false, cleanup: () -> Unit = {}) {
        val plan = historyExport ?: run { cleanup(); return }
        if (historyLookups.values.any { it.isActive }) { cleanup(); return }
        historyStatus?.text = "Checking downloaded CSV…"
        ExportDiagnostics.event(this, "import_started")
        historyLookups["import"] = scope.launch {
            try {
                val text = withContext(Dispatchers.IO) { read() }
                val source = withContext(Dispatchers.IO) { HistoricalCsv.source(text) }
                val portal = ExportPortal.entries.single { it.source == source }
                require(portal in plan.collection.portals) { "This source is not selected for export." }
                if (plan.collection.contains(portal)) {
                    historyStatus?.text = "${portal.label} is already imported. Continuing with the remaining source."
                    cleanup()
                    historyLookups.remove("import")
                    continueHistoryDownload()
                    return@launch
                }
                val inferred = withContext(Dispatchers.IO) {
                    if (portal == ExportPortal.CARELINK) HistoricalCsv.inspectDateOrder(text, plan.window.start, plan.window.end)
                    else HistoricalCsv.DateOrderInference(HistoricalCsv.DateOrder.DAY_FIRST, false)
                }
                val learned = historyStore.learnedOrder(plan.settings)
                val order = if (inferred.remember) inferred.order ?: learned else learned ?: inferred.order
                if (order == null) {
                    historyLookups.remove("import")
                    AlertDialog.Builder(this@MainActivity).setTitle("Confirm this account's date format once")
                        .setMessage("Every date in this CSV fits both formats, even within the selected interval. Choose once; the format will be remembered for this account. A longer export containing a day after the 12th can identify it automatically.")
                        .setPositiveButton("Day / month") { _, _ -> acceptHistoryCsv(plan, portal, text, HistoricalCsv.DateOrder.DAY_FIRST, cleanup, fromSite) }
                        .setNegativeButton("Month / day") { _, _ -> acceptHistoryCsv(plan, portal, text, HistoricalCsv.DateOrder.MONTH_FIRST, cleanup, fromSite) }
                        .setNeutralButton("Cancel") { _, _ -> cleanup() }.setOnCancelListener { cleanup() }.show()
                } else {
                    historyLookups.remove("import")
                    acceptHistoryCsv(plan, portal, text, order, cleanup, fromSite, inferred.remember)
                }
            } catch (e: CancellationException) { cleanup(); throw e }
            catch (e: Exception) {
                ExportDiagnostics.event(this@MainActivity, "import_failed", error = e)
                cleanup(); if (!validPlan(plan)) stopChanged(plan) else historyStatus?.text = e.message ?: "CSV import failed"
                window.decorView.post { renderHistory() }
            }
            catch (e: OutOfMemoryError) {
                ExportDiagnostics.event(this@MainActivity, "import_failed", error = e)
                cleanup(); if (!validPlan(plan)) stopChanged(plan) else historyStatus?.text = "This phone ran out of memory reading the CSV. Export fewer days."
                window.decorView.post { renderHistory() }
            }
        }
    }

    private fun acceptHistoryCsv(plan: HistoryExport, portal: ExportPortal, text: String,
                                 order: HistoricalCsv.DateOrder, cleanup: () -> Unit, fromSite: Boolean, rememberOrder: Boolean = true) {
        historyLookups["import"] = scope.launch {
            var accepted = false
            try {
                val zone = java.time.ZoneId.systemDefault()
                val all = withContext(Dispatchers.IO) { HistoricalCsv.parse(text, portal.source, zone, order) }
                val rows = all.filter { plan.window.contains(it.timeMillis, zone) }
                if (!validPlan(plan)) { stopChanged(plan); return@launch }
                require(rows.isNotEmpty()) { "This CSV has no events in ${plan.window.start} to ${plan.window.end}. Download the selected dates." }
                val required = if (portal == ExportPortal.CARELINK) ExportContent.PUMP else ExportContent.SENSOR
                require(rows.any(required::includes)) { "This CSV has no ${required.label.lowercase()} events in the selected interval. Download the correct data export." }
                // Each file of a portal has dates of its own, so the same file again has nothing for the next one and is refused here.
                val index = plan.collection.validate(portal, rows, emptyList(), zone)
                withContext(Dispatchers.IO) {
                    ReportFiles.archiveCsv(this@MainActivity, portal, text.toByteArray(Charsets.UTF_8), synthetic = portalPreview, order = order)
                    // Stored first, then counted as downloaded: an export that goes on after a restart reads it from the stored data.
                    if (!portalPreview) {
                        val notes = if (portal == ExportPortal.CLARITY) storedDays.compareNotes(plan.settings, all) else null
                        ExerciseHistoryStore(this@MainActivity).save(all, plan.settings)
                        storedDays.added(plan.settings, portal, all); if (fromSite) storedDays.downloaded(plan.settings, portal, all, notes)
                        if (portal == ExportPortal.CARELINK) ReportPerson(this@MainActivity).confirm(plan.settings)
                        HistoryImports.added()
                        notes?.let { plan.notes = ClarityNotes.words(it, fromSite) }
                    }
                    historyStore.record(portal, text, order, index, plan.notes)
                }
                if (!validPlan(plan)) { stopChanged(plan); return@launch }
                if (portal == ExportPortal.CARELINK && rememberOrder) historyStore.learn(plan.settings, order)
                if (portalPreview) {
                    val previous = if (portal == ExportPortal.CARELINK) plan.carelink.orEmpty() else plan.dexcom.orEmpty()
                    val merged = (previous + rows).distinctEvents().sortedBy { it.timeMillis }
                    if (portal == ExportPortal.CARELINK) plan.carelink = merged else plan.dexcom = merged
                }
                plan.downloaded+=portal
                plan.collection.accept(portal, index)
                ExportDiagnostics.event(this@MainActivity, "import_accepted", portal)
                historyStatus?.text = "${portal.label} ready: ${rows.size} events. Times use ${zone.id}."
                accepted = true
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                ExportDiagnostics.event(this@MainActivity, "import_rejected", portal, error = e)
                if (!validPlan(plan)) stopChanged(plan) else historyStatus?.text = e.message ?: "CSV import failed"
            }
            catch (e: OutOfMemoryError) {
                ExportDiagnostics.event(this@MainActivity, "import_failed", portal, error = e)
                if (!validPlan(plan)) stopChanged(plan) else historyStatus?.text = "This phone ran out of memory reading the CSV. Export fewer days."
            }
            finally {
                cleanup()
                historyLookups.remove("import")
                if (accepted) { if (validPlan(plan)) continueHistoryDownload() else stopChanged(plan) }
                renderHistory()
            }
        }
    }

    /** What is being done now and how far the whole report is, from 0 to 1. */
    private fun progress(words: String, share: Float) { if (historyWriting) historyPage?.progress(words, share) }

    private suspend fun finishHistoryExport(useCache: Boolean) {
        if (historyWriting || historyInputPlan != null) return
        if (historyLookups.values.any { it.isActive }) {
            historyStatus?.text = "Wait for the current download or import to finish."
            return
        }
        val plan = historyExport ?: return
        if (!validPlan(plan)) { stopChanged(plan); return }
        if (!useCache && !plan.collection.ready) {
            historyStatus?.text = "Download the selected sources before exporting."
            return
        }
        val session = historyStore.session ?: return
        historyWriting = true
        historyDialog?.setCancelable(false); renderHistory()
        var closing = false; var made = false
        try {
            historyStatus?.text = "Preparing the ${plan.formatLabel}…"
            if (ReportMaker.holds(session)) ExportDiagnostics.event(this, "report_went_on_without_its_screen")
            val files = ReportMaker.make(session, ::progress) { makeHistoryFiles(plan, useCache) }.getOrThrow()
            if (files == null) { ReportMaker.fetched(session); if (!validPlan(plan)) stopChanged(plan) else historyStatus?.text = "Downloads kept. Tap Make report to try again."; return }
            // The accounts were the same when the files went to Downloads, and a file that is there is told.
            if (files.saved.isEmpty() && !validPlan(plan)) { ReportMaker.fetched(session); stopChanged(plan); return }
            made = true
            pendingArtifacts.clear(); savedArtifacts.clear(); customSavedUris.clear()
            savedArtifacts.addAll(files.saved); pendingArtifacts.addAll(files.refused); pendingExportNote = files.note
            saveNextArtifact()
            ReportMaker.fetched(session)
        } catch (e: CancellationException) { closing = true; ExportDiagnostics.event(this, "screen_closed_report_goes_on"); throw e }
        // Too little memory is no Exception: uncaught, it closed the app with nothing said.
        catch (e: Throwable) {
            if (e !is Exception && e !is OutOfMemoryError) throw e
            ReportMaker.fetched(session)
            if (validPlan(plan)) {
                historyStatus?.text = "Export failed. Downloads kept; tap Make report to try again."
                val why = when (e) {
                    is OutOfMemoryError -> "This phone ran out of memory for so many days. Try fewer days."
                    // Written in this app for the person: which source is missing, or that the source changed.
                    is IllegalArgumentException, is IllegalStateException -> e.message ?: e.javaClass.simpleName
                    else -> e.javaClass.simpleName
                }
                exportError("Could not create the ${plan.formatLabel}. $why\n\nYour downloaded data is kept. About → Troubleshooting → Share logs sends the export log.")
            }
        } finally {
            historyWriting = false; historyPage?.noProgress()
            // The window could not be closed while the files were made, so every way out opens it again or ends it.
            if (made || validPlan(plan)) {
                historyDialog?.setCancelable(true)
                renderHistory()
            } else if (!closing) stopChanged(plan)
        }
    }

    /** What is in Downloads already, and what Downloads refused: for those the screen asks for a place. */
    private class MadeFiles(val saved: List<Pair<android.net.Uri, ExportArtifact>>, val refused: List<ExportArtifact>, val note: String)

    /**
     * The files of [plan], or null when its accounts changed. Runs in [ReportMaker], so this screen may be closed before it ends: nothing here
     * shows anything but through [ReportMaker.tell].
     */
    private suspend fun makeHistoryFiles(plan: HistoryExport, useCache: Boolean): MadeFiles? {
        historyStore.making = true
        runCatching { ExportDownloadService.start(applicationContext, ExportDownloadService.REPORT) }
        try {
            ExportDiagnostics.event(this, "reading_stored_data", stage = "${plan.window.start.until(plan.window.end, java.time.temporal.ChronoUnit.DAYS) + 1} days, " +
                "${plan.window.content.label.lowercase()}, ${listOfNotNull("PDF".takeIf { plan.pdf }, "CSV".takeIf { plan.csv }).joinToString(" and ")}, ${if (useCache) "stored data" else "downloads"}")
            val readingShare = if (plan.csv) .5f else .7f
            val (tables, days) = storedExportTables(plan.window,plan.dexcom.orEmpty()+plan.carelink.orEmpty()) { i, n ->
                ReportMaker.tell("Reading your data, day $i of $n…", readingShare * (i - 1) / n)
            }
            val activities = withContext(Dispatchers.IO) {
                if (plan.eventWorkoutIds.isNotEmpty()) plan.eventWorkoutIds.map(workoutStore::load)
                else if (plan.includeActivities) workoutStore.inWindow(plan.window, tables.zone) else emptyList()
            }
            if (!validPlan(plan)) return null
            ExportDiagnostics.event(this, "checking_rows", stage = "${tables.rows.size + tables.leftOut.values.sum()} rows, ${tables.leftOut.values.sum()} left out of the calculations: ${tables.kinds}; ${activities.size} workouts with ${activities.sumOf { it.samples.size }} samples")
            require(tables.rows.isNotEmpty()) { "No selected events in this interval." }
            require(plan.window.content != ExportContent.SENSOR_AND_PUMP || plan.window.allowIncomplete ||
                (tables.dexcomRows.any(ExportContent.SENSOR::includes) && tables.carelinkRows.any(ExportContent.PUMP::includes))) {
                "Both sensor and pump data are required. Collect the missing source before exporting."
            }
            // The same workouts, unless some were chosen: every second of them is in memory, and once is enough.
            val knownActivities = if(!plan.includeActivities) emptyList() else if(plan.eventWorkoutIds.isEmpty()) activities else withContext(Dispatchers.IO) { workoutStore.inWindow(plan.window,tables.zone) }
            val contextRows=WorkoutAnnotations.context(tables.rows,knownActivities,activities)
            val coverage = DayWords.made(storedDays.load(plan.window.start, plan.window.end), plan.window.content) + (if (plan.notes.isEmpty()) "" else "\n${plan.notes}") +
                (if (plan.includeActivities || activities.isNotEmpty()) "\nWorkouts from Strava and other imports: ${activities.size}." else "") +
                glucowatch.core.FileClock.words(tables.placed).joinToString("") { "\n" + it.replaceFirstChar(Char::uppercase) }
            if (!plan.window.allowIncomplete && !isDestroyed && tables.hasGaps(plan.window)) {
                ExportDiagnostics.event(this, "coverage_incomplete")
                val approved = suspendCancellableCoroutine<Boolean> { continuation ->
                    val dialog = AlertDialog.Builder(this).setTitle("Incomplete coverage")
                        .setMessage("$coverage\nSome days have no selected data. Export the available rows?")
                        .setPositiveButton("Export available data") { _, _ -> if (continuation.isActive) continuation.resume(true) }
                        .setNegativeButton("Back") { _, _ -> if (continuation.isActive) continuation.resume(false) }
                        .setOnCancelListener { if (continuation.isActive) continuation.resume(false) }.show()
                    continuation.invokeOnCancellation { dialog.dismiss() }
                }
                if (!approved) return null
            }
            ReportMaker.tell("Working out the insulin numbers…", readingShare)
            val prefix = if (BuildConfig.DEBUG && intent.getBooleanExtra("exportPortalPreview", false)) "synthetic-" else ""
            val baseName = prefix + ExportNames.report(plan.window.start, plan.window.end, plan.window.content, activities.size)
            var stepsWords = ""
            val body = withContext(Dispatchers.IO) { ReportBody.of(plan.window.content) { FoodLog(this@MainActivity).reportBody(plan.window.start.atStartOfDay(tables.zone).toInstant().toEpochMilli(),
                plan.window.end.plusDays(1).atStartOfDay(tables.zone).toInstant().toEpochMilli()) } }.let { held ->
                // A report is made whether or not the steps can be read, and says when they were not.
                if (!plan.csv || !ReportBody.belongsIn(plan.window.content)) held else held.copy(body = held.body + try {
                    stepsSource.report(plan.window.start.atStartOfDay(tables.zone).toInstant().toEpochMilli(), plan.window.end.plusDays(1).atStartOfDay(tables.zone).toInstant().toEpochMilli()).also { stepsWords = it.words }.rows
                } catch (e: CancellationException) { throw e } catch (e: Exception) { ExportDiagnostics.event(this, "steps_unread", error = e); stepsWords = "Steps could not be read."; emptyList() })
            }
            val others = if (plan.csv) listOf(glucowatch.core.BodyRows.words(body.heart, body.body), stepsWords).filter { it.isNotEmpty() }.joinToString("\n") else ""
            ExportDiagnostics.event(this, "insulin_analysis")
            val record = DayCoverage.pumpRecord(contextRows, storedDays.files(plan.settings, ExportPortal.CARELINK), tables.pumpTimes)
            withContext(Dispatchers.Default) {
                val analysisRows=WorkoutAnnotations.add(contextRows,activities)
                val analysisTime=plan.window.end.plusDays(1).atStartOfDay(tables.zone).toInstant().toEpochMilli()
                InsulinAnalysisStore(this@MainActivity).save(analysisRows,tables.glucose,tables.zone,analysisTime,plan.settings,record)
            }
            if (plan.pdf) ReportMaker.tell("Drawing the PDF…", readingShare + .05f)
            val artifacts = withContext(Dispatchers.Default) {
                // On disk, not in memory: a long export is tens of megabytes.
                val folder = exportOut.apply { deleteRecursively(); mkdirs() }
                buildList {
                    if (plan.pdf) {
                        ExportDiagnostics.event(this@MainActivity, "drawing_pdf")
                        val file = folder.resolve("report.pdf")
                        if (plan.eventWorkoutIds.isNotEmpty()) file.writeBytes(WorkoutReportPdf.render(activities, tables.glucose, contextRows, tables.zone, plan.window.start, plan.window.end, WorkoutZones.read(this@MainActivity), WorkoutZones.pace(this@MainActivity), record))
                        else file.outputStream().buffered().use { ReportPdf.write(it, tables.report(plan.window).copy(events=contextRows,pumpRecord=record), workouts = activities, zoneBoundaries = WorkoutZones.read(this@MainActivity), paceBoundaries = WorkoutZones.pace(this@MainActivity), body = body) { i, n ->
                            val first = readingShare + .05f; val last = if (plan.csv) .7f else 1f
                            runOnUiThread { ReportMaker.tell("Drawing the PDF, day $i of $n…", first + (last - first) * (i - 1) / n) }
                        } }
                        add(ExportArtifact("$baseName.pdf", "application/pdf", file))
                    }
                    if (plan.csv) {
                        ExportDiagnostics.event(this@MainActivity, "writing_csv")
                        val from = plan.window.start.atStartOfDay(tables.zone).toInstant().toEpochMilli()
                        val until = plan.window.end.plusDays(1).atStartOfDay(tables.zone).toInstant().toEpochMilli()
                        add(ExportArtifact("$baseName.csv", "text/csv", folder.resolve("report.csv").also { file ->
                            val sheet = glucowatch.core.ReportCsv(tables.zone, plan.window.start, plan.window.end, body, WorkoutAnnotations.context(emptyList(), knownActivities, activities),
                                activities, MergedHealthExport.estimates(contextRows, tables.glucose, activities, from, until, record))
                            sheet.write(file, { i, n -> runOnUiThread { ReportMaker.tell("Writing the CSV, day $i of $n…", .7f + .3f * (i - 1) / n) } }) { days.rows(it) }
                        }))
                    }
                }
            }
            if (BuildConfig.DEBUG) failWriting?.let { name ->
                // For a test: another login is saved while the files are written, and the writing fails. The same login only fails.
                failWriting = null; store.save(store.load().copy(carelinkUsername = name)); ExportDiagnostics.event(this, "write_failed_for_test"); throw java.io.IOException("Invented failure")
            }
            if (!validPlan(plan)) return null
            val (saved, refused) = publish(artifacts)
            return MadeFiles(saved, refused, listOf(coverage, others).filter { it.isNotEmpty() }.joinToString("\n"))
        } catch (e: CancellationException) { throw e }
        // Written here: the screen that asked may be gone.
        catch (e: Exception) { ExportDiagnostics.event(this, "failed", error = e); throw e }
        catch (e: OutOfMemoryError) { ExportDiagnostics.event(this, "failed", error = e); throw e }
        finally { historyStore.making = false; ExportDownloadService.stop(applicationContext, ExportDownloadService.REPORT) }
    }

    private data class ExportArtifact(val name: String, val mime: String, val file: File)
    private val pendingArtifacts = java.util.ArrayDeque<ExportArtifact>()
    private val savedArtifacts = mutableListOf<Pair<android.net.Uri, ExportArtifact>>()
    private val customSavedUris = mutableSetOf<android.net.Uri>()

    /** Made files on their way to Downloads. Not the cache: Android may empty that while a person chooses a place. */
    private val exportOut get() = filesDir.resolve("export-out")

    /** What is saved and what still waits, for a screen Android rebuilds while the save dialog is open. */
    private fun keepPendingSave(out: Bundle) {
        if (pendingExport == null) return
        out.putStringArrayList("exportWaiting", ArrayList(pendingArtifacts.flatMap { listOf(it.name, it.mime, it.file.name) }))
        out.putStringArrayList("exportSaved", ArrayList(savedArtifacts.flatMap { (uri, it) -> listOf(it.name, it.mime, it.file.name, uri.toString(), (uri in customSavedUris).toString()) }))
        out.putString("exportNote", pendingExportNote)
        out.putString("exportCopying", copyingTo?.toString()); out.putBoolean("exportChoosing", choosingPlace)
    }
    private fun restorePendingSave(state: Bundle?) {
        val waiting = state?.getStringArrayList("exportWaiting").orEmpty().chunked(3).map { (name, mime, file) -> ExportArtifact(name, mime, exportOut.resolve(file)) }
        val copying = state?.getString("exportCopying")?.let(android.net.Uri::parse)
        // The file under way is deleted only once it is copied, perhaps after this state was written; told already, nothing is left to do.
        val told = copying != null && waiting.size == 1 && !waiting.first().file.isFile && ReportMaker.saved != null
        if (waiting.isEmpty() || told || waiting.drop(if (copying == null) 0 else 1).any { !it.file.isFile }) {
            // A report that is being made without its screen writes there, or its files wait there for this one, or one is being copied from there.
            if (!ReportMaker.holdsAny && !PlacedCopy.busy) exportOut.deleteRecursively()
            return
        }
        pendingArtifacts.addAll(waiting); pendingExport = waiting.first().file; pendingExportNote = state?.getString("exportNote").orEmpty()
        state?.getStringArrayList("exportSaved").orEmpty().chunked(5).forEach { (name, mime, file, uri, chosen) ->
            val at = android.net.Uri.parse(uri); savedArtifacts += at to ExportArtifact(name, mime, exportOut.resolve(file)); if (chosen.toBoolean()) customSavedUris += at
        }
        copyingTo = copying; choosingPlace = state?.getBoolean("exportChoosing") == true
        // With the save dialog open, its answer comes to this screen. Otherwise nothing else would bring the file back.
        if (copying != null) finishCopy(copying, waiting.first().file)
        else if (!choosingPlace) window.decorView.post { if (!isDestroyed) offerSaveAgain("File not saved") }
    }
    /** Waits for the copy to [uri], begun by this screen or by an earlier one, and goes on with the next file. */
    private fun finishCopy(uri: android.net.Uri, file: File) {
        historyWriting = true
        scope.launch {
            try {
                val failed = if (file.isFile) PlacedCopy.result(uri).exceptionOrNull() else null
                if (failed != null) {
                    ExportDiagnostics.event(this@MainActivity, "save_failed", error = failed)
                    // Nothing half written stays behind under the export's name. Only here: after a good copy, whatever fails next must not touch it.
                    withContext(Dispatchers.IO) { runCatching { android.provider.DocumentsContract.deleteDocument(contentResolver, uri) } }
                    copyingTo = null
                    offerSaveAgain("Could not save the file")
                    return@launch
                }
                withContext(Dispatchers.IO) { file.delete() }
                val artifact = pendingArtifacts.removeFirst()
                copyingTo = null; pendingExport = null
                customSavedUris += uri
                savedArtifacts += uri to artifact
                saveNextArtifact()
            }
            finally { historyWriting = false }
        }
    }
    private fun askWhereToSave(artifact: ExportArtifact) {
        pendingExport = artifact.file; choosingPlace = true
        historyStatus?.text = "Choose where to save ${artifact.name}. Remaining formats are saved next."
        try {
            // Development: the save dialog does not open the given time.
            if (BuildConfig.DEBUG && ++PlacedCopy.asked == intent.getIntExtra("debugPickerFails", 0)) error("test")
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = artifact.mime; putExtra(Intent.EXTRA_TITLE, artifact.name)
            }, REQUEST_EXPORT)
        } catch (e: RuntimeException) {
            choosingPlace = false
            ExportDiagnostics.event(this, "save_dialog_failed", error = e)
            offerSaveAgain("The save dialog did not open")
        }
    }
    /** One file has no place yet: only that one is offered again, never the whole export. */
    private fun offerSaveAgain(what: String) {
        val artifact = pendingArtifacts.firstOrNull() ?: return
        pendingExport = artifact.file
        val done = savedArtifacts.joinToString("") { (_, it) -> "\n${it.name} is saved." }
        AlertDialog.Builder(this).setTitle(what).setMessage("${artifact.name} is ready but has no place yet.$done").setCancelable(false)
            .setPositiveButton("Choose a place") { _, _ -> askWhereToSave(artifact) }
            .setNegativeButton("Do not save") { _, _ ->
                pendingExport = null; pendingArtifacts.clear(); savedArtifacts.clear(); customSavedUris.clear(); pendingExportNote = ""; exportOut.deleteRecursively()
                if (historyDialog == null) historyStore.clear() else historyStatus?.text = "Not saved. Downloads kept; tap Make report to save again."
            }.show()
    }

    /** Puts each file into Downloads once, as part of the making: a screen built anew meanwhile neither copies one again nor loses its address. */
    private suspend fun publish(artifacts: List<ExportArtifact>): Pair<List<Pair<android.net.Uri, ExportArtifact>>, List<ExportArtifact>> {
        val saved = mutableListOf<Pair<android.net.Uri, ExportArtifact>>(); val refused = mutableListOf<ExportArtifact>()
        for (artifact in artifacts) {
            ExportDiagnostics.event(this, "saving_${if (artifact.mime == "application/pdf") "pdf" else "csv"}", bytes = artifact.file.length())
            try { withContext(Dispatchers.IO) {
                // Development: a test sends the CSV to the save dialog, as a phone whose Downloads refuses it would.
                if (BuildConfig.DEBUG && (artifact.mime == "text/csv" && intent.getBooleanExtra("debugSaveDialog", false) || intent.getBooleanExtra("debugSaveDialogBoth", false))) error("test")
                saved += ReportFiles.publishFile(this@MainActivity, artifact.name, artifact.mime, artifact.file, ReportFiles.exports(artifact.mime)) to artifact
                artifact.file.delete()
                // Development: time for a test to close the screen between a file's saving and the word of it.
                if (BuildConfig.DEBUG && intent.getBooleanExtra("debugSavePause", false)) delay(20_000)
            } } catch (error: CancellationException) { throw error }
            catch (e: Exception) { ExportDiagnostics.event(this, "downloads_refused_asking_where_to_save", error = e); refused += artifact }
        }
        return saved to refused
    }

    /** Asks for a place for the next file that has none, or tells what is saved. */
    private fun saveNextArtifact() {
        pendingArtifacts.firstOrNull()?.let { askWhereToSave(it); return }
        ExportDiagnostics.event(this, "saved")
        // After a restart no export window is open to end the session as it closes.
        historyDialog?.dismiss() ?: historyStore.clear()
        exportOut.deleteRecursively()
        val files = savedArtifacts.sortedBy { (_, it) -> it.mime }
        val message = pendingExportNote + "\n\n" + files.joinToString("\n") { (uri, artifact) ->
            val name = ReportFiles.name(this, uri) ?: artifact.name
            if (uri in customSavedUris) "Selected location: $name"
            else "Downloads/${ReportFiles.exports(artifact.mime)}/$name"
        }
        showSaved(ReportMaker.Saved(message, files.map { (uri, artifact) -> uri to artifact.mime }))
        savedArtifacts.clear(); customSavedUris.clear(); pendingExportNote = ""
    }
    /** Until the person closes it: a report may be ready while another app is in front, and Android may build this screen anew before it is seen. */
    private fun showSaved(saved: ReportMaker.Saved) {
        ReportMaker.saved = saved
        ReportProgress(this).apply {
            heading.text = "Report saved"; status.text = saved.message
            show(emptyList(), saved.files.mapIndexed { i, (uri, mime) -> Triple("Open ${if (mime == "application/pdf") "PDF" else "CSV"}", i == 0) { openExport(uri, mime) } } + Triple("Done", false) { dialog.dismiss() })
            dialog.setOnDismissListener { if (!isDestroyed && !isChangingConfigurations && ReportMaker.saved === saved) ReportMaker.saved = null }
            dialog.show()
        }
    }
    private fun openExport(uri: android.net.Uri, mime: String) {
        if (mime == "application/pdf") {
            startActivity(Intent(this, PdfViewerActivity::class.java).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } else runCatching {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure { openDownloads() }
    }
    private fun exportError(message: String) {
        AlertDialog.Builder(this).setTitle("Export").setMessage(message).setPositiveButton("Close", null).show()
    }

    private fun pickDate(initial: LocalDate, minimum: LocalDate? = null,
                         maximum: LocalDate = LocalDate.now(), onPicked: (LocalDate) -> Unit) {
        val today = LocalDate.now()
        val day = if (initial.isAfter(today)) today else initial
        DatePickerDialog(this, android.R.style.Theme_Material_Dialog_Alert, { _, year, month, dayOfMonth ->
            onPicked(LocalDate.of(year, month + 1, dayOfMonth))
        }, day.year, day.monthValue - 1, day.dayOfMonth).apply {
            val cal = java.util.Calendar.getInstance()
            cal.set(maximum.year, maximum.monthValue - 1, maximum.dayOfMonth, 23, 59, 59)
            datePicker.maxDate = cal.timeInMillis
            minimum?.let {
                cal.set(it.year, it.monthValue - 1, it.dayOfMonth, 0, 0, 0)
                datePicker.minDate = cal.timeInMillis
            }
            show()
        }
    }

    /** A date, then a time of that day, starting from [initial]. Leaving either one picks nothing, and the same minute again keeps [initial]. */
    private fun pickDateTime(initial: Long, onPicked: (Long) -> Unit) {
        val zone = java.time.ZoneId.systemDefault()
        val from = java.time.Instant.ofEpochMilli(initial).atZone(zone)
        pickDate(from.toLocalDate()) { date ->
            TimePickerDialog(this, android.R.style.Theme_Material_Dialog_Alert, { _, hour, minute ->
                val same = date == from.toLocalDate() && hour == from.hour && minute == from.minute
                onPicked(if (same) initial else date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli())
            }, from.hour, from.minute, android.text.format.DateFormat.is24HourFormat(this)).show()
        }
    }

    /** "Today 10:00", "Yesterday 19:30", or the day and date with the time. */
    private fun mealTimeText(at: Long): String {
        val day = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val time = android.text.format.DateFormat.getTimeFormat(this).format(Date(at))
        val name = when (day) {
            LocalDate.now() -> "Today"
            LocalDate.now().minusDays(1) -> "Yesterday"
            else -> SimpleDateFormat(if (day.year == LocalDate.now().year) "EEE d MMM" else "d MMM yyyy", Locale.getDefault()).format(Date(at))
        }
        return "$name $time"
    }

    private fun carelinkNote(exported: PhoneExport): String = when {
        !exported.hasCareLink -> "CareLink is not selected in Connect. The file has column headers only."
        exported.carelinkRows.isEmpty() -> "No CareLink data is cached yet. The file has column headers only."
        else -> "${exported.carelinkRows.size} CareLink rows. Times are UTC and this phone's time zone. A basal rate is a setting, not a dose."
    }

    private fun combinedNote(exported: PhoneExport): String = buildString {
        append("${exported.carelinkRows.size} CareLink rows, ${exported.dexcomRows.size} Dexcom rows.")
        if (!exported.hasCareLink) append(" CareLink is not selected.")
        if (!exported.hasDexcom) append(" Dexcom is not the glucose source.")
    }

    private data class ExportChoice(val name: String, val type: String, val bytes: ByteArray, val note: String)

    private fun bottomNavigation(): View = PhoneNavigationBar(this, PhoneDestination.HOME) { destination ->
        when (destination) {
            PhoneDestination.CONNECT -> showConnectPage("menu")
            PhoneDestination.TRIALS, PhoneDestination.ANY_MODEL -> PhoneDestination.open(this, destination)
            else -> { openAtTop(destination.section); showSection(destination.section) }
        }
    }.also { navigationBar = it }

    /**
     * A tab in the bottom bar always opens at its first page. It used to reopen the page last seen inside it, so a
     * tester could not find Analysis → Insulin analysis behind the Predictions page she had left open (2026-12-11).
     */
    private fun openAtTop(section: Int) {
        when (section) {
            2 -> if (modelPage != "menu" && !modelInstalling) showModelMenu()
            6 -> if (analysisPage != "menu") buildAnalysis(sections[6])
        }
    }

    private fun showSection(index: Int) {
        val target = index.takeIf { it in sections.indices } ?: 0
        if (target != 1 && currentSection == 1 && connectPage in setOf("sensor", "pump")) saveConnectionOnLeaving()
        currentSection = target
        // A report or an import on another page may have added history: Home shows it at once, not only with the next reading.
        if (target == 0 && ::chart.isInitialized) fillChartFromHistory(repository.state())
        if (target == 4) alarmsPanel.refresh()
        sections.forEachIndexed { i, section -> section.visibility = if (i == target) View.VISIBLE else View.GONE }
        navigationBar.select(PhoneDestination.forSection(target))
        mainBack.visibility = if (target == homeSection()) View.GONE else View.VISIBLE
        scroller.scrollTo(0, 0)
    }
    private fun showConnectPage(page: String) {
        // D21: what was typed on the sensor or pump page is saved and tested on leaving it, not by a button.
        if (page != connectPage && connectPage in setOf("sensor", "pump")) saveConnectionOnLeaving()
        connectPage = page
        if (page == "menu") updateLamps()
        connectMenu.visibility = if (page == "menu") View.VISIBLE else View.GONE
        connectSensor.visibility = if (page == "sensor") View.VISIBLE else View.GONE
        connectPump.visibility = if (page == "pump") View.VISIBLE else View.GONE
        if (::connectFood.isInitialized) connectFood.visibility = if (page == "food") View.VISIBLE else View.GONE
        // GlucoseDao's food models are asked for when their list is opened, never before.
        if (page == "food") refreshHubFoods()
        showSection(1)
    }
    private fun navigateUp(): Boolean {
        if (navigateModelBack()) return true
        if (currentSection == 3 || currentSection == 1 && connectPage != "menu") { showConnectPage("menu"); return true }
        if (currentSection == 6 && analysisPage != "menu") { buildAnalysis(sections[6]); scroller.scrollTo(0, 0); return true }
        if (currentSection != homeSection()) { showSection(homeSection()); return true }
        return false
    }
    /** Home is section 0. */
    private fun homeSection() = PhoneDestination.HOME.section

    override fun onSaveInstanceState(out: Bundle) {
        out.putInt("section", currentSection)
        // The camera app is in front while a meal photo is taken, and Android may rebuild this screen meanwhile (the
        // phone turned, or short of memory). Without this the photo came back to a screen that had forgotten it, and
        // nothing happened after OK (Livia, 0.1.35).
        pendingPhoto?.let { out.putString("pendingPhoto", it.name) }
        out.putBoolean("addingToOpenMeal", addingToOpenMeal)
        keepPendingSave(out)
        super.onSaveInstanceState(out)
    }

    private fun alarmModel(): AlarmModel {
        val settings = store.load()
        val id = settings.predictorId.takeIf { selected ->
            Predictors.all.any { it.id == selected } || selected == OnnxPredictor.ID && modelStore.available
        }
        val name = when (id) {
            // The phone always has a model chosen: only an imported one can be missing (issue 59).
            null -> "The imported model is not on this phone"
            OnnxPredictor.ID -> modelStore.origin?.substringBefore(" ·")?.takeIf { '/' in it }
                ?.let(HuggingFaceModel::choiceLabel) ?: "Imported model"
            else -> Predictors.all.first { it.id == id }.displayName
        }
        val fix = if (id != null) null else AlarmModelFix(
            "These alarms need a forecast. Import the model again, or choose another one.", "Open Model",
        ) { showSection(PhoneDestination.MODEL.section) }
        return AlarmModel(id, name, settings.unit, fix)
    }

    // ---------------------------------------------------------------- today

    private fun buildToday(today: LinearLayout) {
        value = TextView(this).apply { textSize = 56f; setTextColor(Brand.GREEN); typeface = Typeface.DEFAULT_BOLD }
        valueUnit = TextView(this).apply { textSize = 14f; setTextColor(Brand.MUTED); setPadding(dp(6), 0, dp(10), dp(11)) }
        trendArrow = TextView(this).apply { textSize = 28f; setTextColor(Brand.GREEN); setPadding(0, 0, dp(10), dp(7)) }
        statusPill = TextView(this).apply {
            textSize = 11f; typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.08f
            setPadding(dp(9), dp(4), dp(9), dp(4))
        }
        age = TextView(this).apply { textSize = 13f; setTextColor(Brand.MUTED); gravity = Gravity.END }
        heartIcon = icon(R.drawable.ic_heart, Brand.HEART, 18)
        heartValue = TextView(this).apply {
            textSize = 20f; setTextColor(Brand.TEXT); typeface = Typeface.DEFAULT_BOLD; setPadding(dp(5), 0, 0, 0)
        }
        sourceLine = hint("")

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(this@MainActivity).apply {
                gravity = Gravity.BOTTOM
                addView(value); addView(valueUnit); addView(trendArrow)
                addView(statusPill, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(11) })
                // The current heart rate is always shown, next to the reading's age; the track is extra.
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.END
                    addView(age)
                    addView(LinearLayout(this@MainActivity).apply {
                        gravity = Gravity.CENTER_VERTICAL or Gravity.END
                        setPadding(0, dp(3), 0, 0)
                        addView(heartIcon, LinearLayout.LayoutParams(dp(18), dp(18)))
                        addView(heartValue)
                        contentDescription = "Heart rate"
                        setOnClickListener { connectHeartRate() }
                    })
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { bottomMargin = dp(9); leftMargin = dp(6) })
            })
            addView(sourceLine)
        }

        chart = GlucoseChartView(this).apply {
            photoLoader = ::loadPhoto
            onMealTapped = ::showMeal
            onWindowChanged = { live, hours -> onChartMoved(live, hours) }
        }
        nowChip = TextView(this).apply {
            text = "Now ›"; textSize = 12f; setTextColor(Brand.TEXT); typeface = Typeface.DEFAULT_BOLD
            background = rounded(Brand.ROW, 12)
            setPadding(dp(11), dp(5), dp(11), dp(5))
            visibility = View.GONE
            setOnClickListener { chart.goLive() }
        }
        insulinLine = hint("").apply { setPadding(0, dp(2), 0, 0) }
        chartUnit = TextView(this).apply { textSize = 12f; setTextColor(Brand.MUTED); gravity = Gravity.END }
        val chartHeader = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
            addView(cardTitle("Glucose history"), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(nowChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(10) })
            addView(chartUnit)
        }

        rangeValue = metricValue()
        changeValue = metricValue()
        changeNote = hint("").apply { textSize = 10f; gravity = Gravity.CENTER }
        forecastValue = metricValue()
        forecastNote = hint("").apply { textSize = 10f; gravity = Gravity.CENTER }
        iobValue = metricValue()
        cobValue = metricValue()
        cobNote = TextView(this).apply { textSize = 11f; setTextColor(Brand.MUTED); gravity = Gravity.CENTER; visibility = View.GONE }
        // D37: what Livia keeps from the old rows, under the reading: insulin and carbs on board and the forecast.
        summary = LinearLayout(this).apply { setPadding(0, dp(6), 0, dp(10)) }
        summaryColumns = listOf(
            metricColumn("Insulin on board", iobValue) to { homeChoices.insulinOnBoard },
            metricColumn("Carbs on board", cobValue, cobNote) to { homeChoices.carbsOnBoard },
            metricColumn("Forecast", forecastValue, forecastNote).apply {
                // A tap moves the number to the next horizon: +30, +60, +120 min, the end.
                setOnClickListener { cycleForecastReadout() }
            } to { homeChoices.forecast },
        )
        // The shortcuts are one row under the chart, always there (D39): Food, Insulin, Edit. Until 0.1.36 they were a
        // menu beside the chart that had to be opened first, with two more rows lower down that did the same.
        sideMenu = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = rounded(Brand.ROW, 18)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)).apply { topMargin = dp(8) }
        }
        fun side(drawable: Int, text: String, said: String, action: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; isClickable = true; isFocusable = true
            contentDescription = said
            // Narrow enough for a 320 dp phone at 150 % text: 'Insulin' with its icon is the widest of the three.
            addView(icon(drawable, Brand.TEXT, 20))
            addView(TextView(this@MainActivity).apply { this.text = text; textSize = 16f; setTextColor(Brand.TEXT); maxLines = 1; setPadding(dp(6), 0, 0, 0) })
            setOnClickListener { action() }
        }
        sideFood = side(R.drawable.ic_camera, "Food", "Log a meal: photo or image") { logMeal() }
        sideInsulin = side(R.drawable.ic_plus, "Insulin", "Log insulin") { askInsulin() }
        listOf(sideFood to 1f, sideInsulin to 1.25f, side(R.drawable.ic_more, "Edit", "Edit Home") { openCustomizeHome() } to 0.9f)
            .forEach { (view, weight) -> sideMenu.addView(view, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight)) }
        val metrics = LinearLayout(this).apply {
            setPadding(0, dp(10), 0, dp(14))
            addView(metricColumn("Time in range", rangeValue))
            addView(divider())
            addView(metricColumn("30 min change", changeValue, changeNote))
        }

        mealSummary = hint("")
        heartLabel = TextView(this).apply { textSize = 16f; setTextColor(Brand.TEXT) }
        heartState = TextView(this).apply { textSize = 14f; setTextColor(Brand.RED); gravity = Gravity.END }
        val heartRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Brand.ROW, 14)
            setPadding(dp(14), dp(13), dp(14), dp(13))
            isClickable = true
            addView(icon(R.drawable.ic_heart, Brand.RED, 20), LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(8) })
            addView(icon(R.drawable.ic_plus, Brand.RED, 14), LinearLayout.LayoutParams(dp(14), dp(14)).apply { rightMargin = dp(12) })
            addView(heartLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(heartState)
            addView(icon(R.drawable.ic_chevron, Brand.MUTED, 13), LinearLayout.LayoutParams(dp(13), dp(13)).apply { leftMargin = dp(8) })
            setOnClickListener { toggleHeartTrack() }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
        }
        logList = LogListView(this).apply {
            onTapped = ::openLogged
            onScrolledByHand = ::followList
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
        }

        val offer = defaultCard(today = true)
        val disclaimer = hint("For information only. ${getString(R.string.app_name)} is not a medical device; keep using your CGM's official alerts.")
        // The list stands right under the chart and its shortcuts, so that both are on the screen when one moves the other (D46).
        val logTitle = cardTitle("Meals and insulin").apply { setPadding(0, dp(12), 0, 0) }
        listOf(hero, summary, chartHeader, chart, periodPicker(), sideMenu, insulinLine, logTitle, mealSummary, logList,
            metrics, offer, heartRow, disclaimer)
            .forEach(today::addView)
    }

    private fun periodPicker(): View {
        periodRow = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(2), 0, 0) }
        PERIODS.forEach { hours ->
            periodRow.addView(TextView(this).apply {
                text = "${hours}h"; tag = hours; gravity = Gravity.CENTER; textSize = 13f
                setOnClickListener { chart.hours = hours.toDouble() }
            }, LinearLayout.LayoutParams(0, dp(36), 1f))
        }
        highlightPeriod(chart.hours)
        applyHomeChoices()
        return periodRow
    }

    /** Home as Customize Home says: the steps lane, the summary's fields, the side menu's shortcuts (D37). */
    private fun applyHomeChoices() {
        chart.showSteps = homeChoices.steps
        summary.removeAllViews()
        summaryColumns.filter { (_, on) -> on() }.forEachIndexed { i, (column, _) ->
            (column.parent as? android.view.ViewGroup)?.removeView(column)
            if (i > 0) summary.addView(divider())
            summary.addView(column)
        }
        summary.visibility = if (summary.childCount == 0) View.GONE else View.VISIBLE
        sideFood.visibility = if (homeChoices.logFood) View.VISIBLE else View.GONE
        sideInsulin.visibility = if (homeChoices.logInsulin) View.VISIBLE else View.GONE
    }

    private fun setHeartTrack(on: Boolean) {
        store.save(store.load().copy(heartTrack = on))
        chart.showHeart = on
        updateHeartRow()
    }

    /**
     * Customize's Heart rate switch: off needs no access; on is saved at once where access is not needed or given,
     * else only after the person grants it, and the switch goes back off when they refuse (gluco-astra on d45154d).
     */
    private fun chooseHeartTrack(want: Boolean) {
        if (want == store.load().heartTrack && !heartOnPending) return
        if (!want) { heartOnPending = false; setHeartTrack(false); return }
        val demo = store.load().source == LinkSource.DEMO
        when {
            demo || heartSource.supported() && heartSource.permitted() -> { setHeartTrack(true); refreshHeartRate() }
            heartSource.supported() && Build.VERSION.SDK_INT >= 34 -> {
                heartOnPending = true
                requestPermissions(arrayOf(HealthPermissions.READ_HEART_RATE), REQUEST_HEART)
            }
            else -> { heartSwitch?.isChecked = false; connectHeartRate() }
        }
    }

    /** Steps can show: demo data has its own, an older Android has only saved steps, otherwise Health Connect allows it. */
    private fun stepsReadable() = store.load().demo || !stepsSource.supported() || stepsSource.permitted()

    /** Edit Home's Steps switch: on asks Health Connect for steps where that is still missing, and goes back off on a refusal. */
    private fun chooseSteps(want: Boolean) {
        if (!want) { stepsOnPending = false; homeChoices.steps = false; return }
        if (stepsReadable() || Build.VERSION.SDK_INT < 34) { homeChoices.steps = true; refreshSteps(); return }
        stepsOnPending = true
        requestPermissions(arrayOf(HealthPermissions.READ_STEPS), REQUEST_STEPS)
    }

    /** Customize Home: what appears with the glucose. */
    private fun openCustomizeHome() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(8)) }
        fun section(title: String) = box.addView(TextView(this).apply { text = title; textSize = 13f; setTextColor(Brand.MUTED); setPadding(0, dp(14), 0, dp(4)) })
        fun toggle(title: String, note: String?, on: Boolean, set: (Boolean) -> Unit) = android.widget.Switch(this).apply {
            text = if (note == null) title else "$title\n$note"; textSize = 16f; setTextColor(Brand.TEXT); isChecked = on
            setPadding(0, dp(8), 0, dp(8))
            setOnCheckedChangeListener { _, checked -> set(checked); applyHomeChoices() }
        }.also(box::addView)
        box.addView(TextView(this).apply { text = "Glucose stays visible. Choose what appears with it."; textSize = 14f; setTextColor(Brand.MUTED) })
        section("Charts")
        heartSwitch = toggle("Heart rate", null, store.load().heartTrack) { want -> chooseHeartTrack(want) }
        stepsSwitch = toggle("Steps", "Each bar covers 15 minutes · " + when {
            store.load().demo -> "demo data"
            stepsSource.supported() -> "read from Health Connect"
            else -> "Health Connect steps need Android 14 or later"
        }, homeChoices.steps && stepsReadable()) { want -> chooseSteps(want) }
        section("Glucose summary")
        toggle("Insulin on board", null, homeChoices.insulinOnBoard) { homeChoices.insulinOnBoard = it }
        toggle("Carbs on board", null, homeChoices.carbsOnBoard) { homeChoices.carbsOnBoard = it }
        toggle("Forecast", null, homeChoices.forecast) { homeChoices.forecast = it }
        section("Shortcuts under the chart")
        toggle("Log food", null, homeChoices.logFood) { homeChoices.logFood = it }
        toggle("Log insulin", null, homeChoices.logInsulin) { homeChoices.logInsulin = it }
        section("Outside the app")
        toggle("Glucose on the lock screen", "A quiet notification. Anyone holding the phone can read it.", LockScreenGlucose.enabled(this)) { on ->
            if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_LOCK_SCREEN)
            LockScreenGlucose.setEnabled(this, on)
        }
        AlertDialog.Builder(this).setTitle("Customize Home").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Done", null).show()
    }

    /** Lights the period nearest the chart's window, which pinching moves between the presets. */
    private fun highlightPeriod(hours: Double) {
        val nearest = PERIODS.minByOrNull { kotlin.math.abs(it - hours) }
        for (i in 0 until periodRow.childCount) {
            val child = periodRow.getChildAt(i) as TextView
            val on = child.tag == nearest && kotlin.math.abs(hours - nearest!!) < 0.5
            child.setTextColor(if (on) Brand.TEXT else Brand.MUTED)
            child.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    private fun onChartMoved(live: Boolean, hours: Double) {
        nowChip.visibility = if (live) View.GONE else View.VISIBLE
        highlightPeriod(hours)
        // Moved by the list, the list keeps the place the person scrolled it to.
        updateLogList(moved = !followingList)
    }

    /** True while the chart moves because the person scrolled the list (D46, both ways). */
    private var followingList = false

    private fun followList(at: Long?) {
        if (at == null && chart.live) return
        followingList = true
        try { chart.showAt(at) } finally { followingList = false }
    }

    // ---------------------------------------------------------------- meals

    /** A meal starts from a new photo, an image already on the phone, or no picture at all. */
    private fun logMeal() {
        extraPhotoEnded() // a new meal owes nothing to an earlier, unfinished request for a photo
        // Without a key (and no food model on this phone) a photo gets no estimate: say so before the camera
        // opens, not after the photo is taken.
        if (!store.load().foodService.ready && anyModels.foodModel() == null) {
            AlertDialog.Builder(this)
                .setTitle("No food estimates yet")
                .setMessage("Estimating a meal from its photo needs a food model on this phone (GlucoseDao's are one download, and the photo stays here), " +
                    "or a key for an online service (OpenRouter or your own). You can still log the meal and its photo and type the carbohydrates yourself.")
                .setPositiveButton("Set up estimates") { _, _ -> showConnectPage("food") }
                .setNegativeButton("Log without estimates") { _, _ -> chooseMeal() }
                .setNeutralButton("Cancel", null)
                .show()
            return
        }
        chooseMeal()
    }

    private fun chooseMeal() {
        AlertDialog.Builder(this)
            .setTitle("Log a meal")
            .setItems(arrayOf("Take a photo", "Choose an image", "Without a picture")) { _, which ->
                when (which) {
                    0 -> takeMealPhoto()
                    1 -> chooseMealImage()
                    else -> askCarbs(null)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** The system's photo picker where there is one (it needs no permission), else any app that offers images. */
    private fun chooseMealImage() {
        val picker = Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
        val pick = if (picker.resolveActivity(packageManager) != null) picker
            else Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        @Suppress("DEPRECATION")
        runCatching { startActivityForResult(pick, REQUEST_MEAL_IMAGE) }.onFailure { mealPhotoReady(null) }
    }

    /** Copies the chosen image into the meal photos, so the meal keeps it after the picker's grant ends. */
    private fun mealImageChosen(uri: android.net.Uri) {
        val photo = foodLog.newPhotoFile()
        scope.launch {
            val copied = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)!!.use { input ->
                        photo.outputStream().use { output ->
                            val chunk = ByteArray(64 * 1024); var total = 0L
                            while (true) {
                                val count = input.read(chunk); if (count < 0) break
                                total += count
                                require(total <= 40L * 1024 * 1024) { "The image is too large" }
                                output.write(chunk, 0, count)
                            }
                        }
                    }
                    // Only a picture the phone can open is kept.
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(photo.path, bounds)
                    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Not an image" }
                }.isSuccess
            }
            if (copied) mealPhotoReady(photo) else { photo.delete(); extraPhotoEnded(); android.widget.Toast.makeText(this@MainActivity, "That image could not be opened", android.widget.Toast.LENGTH_LONG).show() }
        }
    }

    private fun takeMealPhoto() {
        // The app declares CAMERA for camera models, and Android then requires it for the camera app's photo too.
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.CAMERA), REQUEST_CAMERA_PHOTO); return
        }
        val photo = foodLog.newPhotoFile()
        // A meal is photographed with the rear camera, inside the app (the owner, 2026-12-15); the camera app otherwise.
        if (PhotoCaptureActivity.available(this)) {
            pendingPhoto = photo
            @Suppress("DEPRECATION") startActivityForResult(PhotoCaptureActivity.intent(this, photo, "rear", "Photo of your meal"), REQUEST_FOOD_PHOTO)
            return
        }
        val capture = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        val uri = runCatching { FileProvider.getUriForFile(this, "$packageName.photos", photo) }.getOrNull()
        if (uri == null) {
            // The photo file could not be prepared: carbs alone are still useful.
            mealPhotoReady(null)
            return
        }
        capture.putExtra(MediaStore.EXTRA_OUTPUT, uri)
        capture.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        pendingPhoto = photo
        // Started without asking first whether a camera app exists: Android hides apps from that question on some
        // phones, and the meal then silently opened without the camera. No camera app at all says so.
        @Suppress("DEPRECATION")
        runCatching { startActivityForResult(capture, REQUEST_FOOD_PHOTO) }.onFailure {
            pendingPhoto = null
            android.widget.Toast.makeText(this, "No camera app answered. The meal can be logged without a photo.", android.widget.Toast.LENGTH_LONG).show()
            mealPhotoReady(null)
        }
    }

    /** Asks for what goes with a new meal, and only then keeps the photo. */
    private fun askCarbs(photo: File?) = mealDialog(photo, null)

    /** While a meal dialog waits for one more photo, the next photo taken or chosen goes to it and opens no dialog. */
    private var mealPhotoSink: ((File) -> Unit)? = null

    private fun mealPhotoReady(photo: File?) {
        if (lostOpenMeal()) { photo?.delete(); return }
        val sink = mealPhotoSink
        if (sink == null) askCarbs(photo) else if (photo != null) sink(photo) else extraPhotoEnded()
    }

    /**
     * True, with a dialog that says so, when a photo was on its way to a meal whose editor the phone has closed
     * meanwhile: that photo, from the camera or the picker, starts no second meal.
     */
    /** A request for one more photo ended without one (cancelled, failed, unreadable): the editor, if open, stays as it is. */
    private fun extraPhotoEnded() { mealPhotoSink = null; addingToOpenMeal = false }

    private fun lostOpenMeal(tell: Boolean = true): Boolean {
        if (!addingToOpenMeal || mealPhotoSink != null) return false
        addingToOpenMeal = false
        if (tell) AlertDialog.Builder(this).setTitle("Photo not added")
            .setMessage("The phone closed the meal you were editing while you were away from it, so this photo was not added and what you had typed was not saved. Open the meal again and add the photo.")
            .setPositiveButton("OK", null).show()
        return true
    }

    /** The main button of the moment is a white pill, the other an outline (the v3 mockup). */
    private fun pill(button: Button, primary: Boolean) {
        button.isAllCaps = false; button.stateListAnimator = null; button.backgroundTintList = null
        button.textSize = if (primary) 17f else 15f
        button.setTypeface(null, if (primary) Typeface.BOLD else Typeface.NORMAL)
        button.setTextColor(if (primary) Brand.BACKGROUND else Brand.TEXT)
        button.minHeight = dp(if (primary) 52 else 44); button.minimumHeight = button.minHeight
        val shape = GradientDrawable().apply {
            cornerRadius = dp(26).toFloat()
            if (primary) setColor(Brand.TEXT) else { setColor(android.graphics.Color.TRANSPARENT); setStroke(dp(1), Brand.MUTED) }
        }
        button.background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x40808080), shape, shape)
    }

    /**
     * Several food models on one meal, on a screen of their own (RM28). Before anything is sent it names what
     * each model gets and where that goes; nothing leaves the phone until the person taps the button under those
     * lines. Each answer then stands with a tick, the average of the ticked ones under them, and Use average
     * hands that average to the meal dialog. [onAnswers] gets every answer as it stands, ticked or not, so the
     * meal keeps them all; [onUse] gets the comparison whose average the person took.
     */
    private fun compareFood(
        sources: List<glucowatch.core.food.FoodSource>, phoneFoods: List<Pair<String, AnyPhoneModel>>, service: glucowatch.core.food.FoodService,
        pictures: List<File>, hint: String, ownMass: Double?, kept: glucowatch.core.food.FoodComparison?,
        onAnswers: (glucowatch.core.food.FoodComparison) -> Unit, onUse: (glucowatch.core.food.FoodComparison) -> Unit,
    ) {
        // The kept answers are read at the person's own weight for the meal, or as they stand when the weight in
        // its field is not theirs: the same weight the meal dialog scales by when the average is used.
        var comparison = kept?.at(ownMass)
        if (comparison != null && comparison != kept) onAnswers(comparison!!)
        var running: Job? = null
        // Ask again goes through the lines that say what each model gets, as the first asking did: the
        // models, the photos and the note may all differ from those of the kept answers.
        var again = false
        var answered = 0
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(18), dp(22), dp(18)) }
        val screen = android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar)
        screen.setContentView(ScrollView(this).apply { setBackgroundColor(Brand.BACKGROUND); fitsSystemWindows = true; isFillViewport = true; addView(body) })
        val canAsk = pictures.isNotEmpty() && sources.isNotEmpty()
        val words = hint.isNotBlank()
        val count = if (canAsk) sources.size else comparison?.answers?.size ?: 0
        fun line(text: String, size: Float = 14f, color: Int = Brand.MUTED) = TextView(this).apply { this.text = text; textSize = size; setTextColor(color); setPadding(0, dp(6), 0, dp(6)) }
        fun spaced(top: Int = 10) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }
        lateinit var show: () -> Unit
        fun ask() {
            val answers = arrayOfNulls<glucowatch.core.food.FoodAnswer>(sources.size)
            fun arrived() {
                answered = answers.count { it != null }
                if (answered < sources.size) { show(); return }
                // Asking again changes the answers, not whose the meal's weight is.
                comparison = (comparison ?: glucowatch.core.food.FoodComparison(emptyList(), ownMass)).asked(answers.filterNotNull())
                running = null
                onAnswers(comparison!!)
                show()
            }
            answered = 0
            running = scope.launch {
                show()
                val jpegs = withContext(Dispatchers.IO) { pictures.mapNotNull(foodLog::jpegForEstimate) }
                // The online models are asked side by side; the models on this phone one after another, so two graphs never share its memory.
                sources.forEachIndexed { index, source ->
                    if (!source.onPhone) launch {
                        answers[index] = withContext(Dispatchers.IO) {
                            runCatching {
                                if (jpegs.isEmpty()) throw glucowatch.core.food.FoodEstimateFailure("The photo could not be read")
                                glucowatch.core.food.FoodAnswer.of(source, glucowatch.core.food.FoodEstimator(service.copy(model = source.model)).estimate(jpegs, hint))
                            }.getOrElse { glucowatch.core.food.FoodAnswer.failed(source, it.message.orEmpty()) }
                        }
                        arrived()
                    }
                }
                launch {
                    sources.forEachIndexed { index, source ->
                        if (!source.onPhone) return@forEachIndexed
                        val model = glucowatch.core.food.FoodSource.phonePlace(sources, index)?.let(phoneFoods::getOrNull)?.takeIf { it.first == source.name }?.second
                        answers[index] = try {
                            val values = requireNotNull(model) { "The model is no longer on this phone" }.run(ImageDecoder.createSource(pictures.first())).associate { it.name to it.value?.toDouble() }
                            fun amount(name: String, most: Double) = values[name]?.takeIf { it in 0.0..most }
                            val carbs = amount("carbs_g", 1000.0)
                            glucowatch.core.food.FoodAnswer(source, carbs, amount("fat_g", 1000.0), amount("protein_g", 1000.0), amount("mass_g", 5000.0),
                                values["kcal"]?.takeIf { it >= 0.0 }, failure = if (carbs == null) "gave no carbohydrates" else "", counted = carbs != null)
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { glucowatch.core.food.FoodAnswer.failed(source, e.message.orEmpty()) }
                        arrived()
                    }
                }
            }
        }
        show = {
            body.removeAllViews()
            val now = comparison
            body.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = "← Back"; textSize = 16f; setTextColor(Brand.TEXT); tag = "compareBack"; isClickable = true; isFocusable = true
                    contentDescription = "Back to the meal"; setPadding(0, dp(10), dp(16), dp(10)); setOnClickListener { screen.dismiss() }
                })
                addView(TextView(this@MainActivity).apply {
                    text = "${if (pictures.size > 1) "Same ${pictures.size} photos" else "Same photo"}, $count models"; textSize = 14f; setTextColor(Brand.MUTED); gravity = Gravity.END
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            })
            when {
                running != null -> {
                    body.addView(line("Asking $count models…", 22f, Brand.TEXT))
                    // Words and no moving bar: the screen stays readable to a screen reader and to the life test while it waits.
                    body.addView(line("$answered of $count answered", 16f, Brand.TEXT).apply { tag = "compareProgress" })
                    body.addView(line("A model on this phone takes a few seconds, an online one up to a minute."))
                }
                now == null || again -> {
                    body.addView(line(if (again) "Ask ${sources.size} models again" else "Compare $count models", 22f, Brand.TEXT))
                    body.addView(line("Each model estimates this meal on its own. This is what each one gets:"))
                    sources.forEach { body.addView(line(it.route(pictures.size, words), 15f, Brand.TEXT)) }
                    body.addView(Button(this).apply { text = "Ask ${sources.size} models"; tag = "askModels"; pill(this, true); setOnClickListener { again = false; ask() } }, spaced(14))
                    if (again) body.addView(Button(this).apply { text = "Keep the answers as they are"; pill(this, false); setOnClickListener { again = false; show() } }, spaced())
                    body.addView(line("Nothing is sent before you tap the button. The number in the meal stays as it is until you choose an average."))
                }
                else -> {
                    body.addView(line("Which estimates count?", 22f, Brand.TEXT))
                    now.answers.forEachIndexed { index, answer ->
                        body.addView(LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6))
                            val value = now.carbs(answer)
                            addView(CheckBox(this@MainActivity).apply {
                                text = answer.source.title; textSize = 16f; setTextColor(if (answer.usable) Brand.TEXT else Brand.MUTED)
                                buttonTintList = android.content.res.ColorStateList.valueOf(if (answer.usable) Brand.GREEN else Brand.MUTED)
                                isChecked = answer.counted; isEnabled = answer.usable; minHeight = dp(48)
                                contentDescription = "${answer.source.title}, ${value?.let { glucowatch.core.food.FoodComparison.grams(it) } ?: answer.failure}"
                                setOnCheckedChangeListener { _, on -> comparison = now.tick(index, on); onAnswers(comparison!!); body.post { show() } }
                            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                            addView(TextView(this@MainActivity).apply {
                                text = value?.let { glucowatch.core.food.FoodComparison.grams(it) + if (now.scaled(answer)) "\nscaled" else "" } ?: "no answer"
                                textSize = if (value == null) 13f else 17f; gravity = Gravity.END
                                setTextColor(if (value == null) Brand.MUTED else Brand.TEXT); setTypeface(null, if (value == null) Typeface.NORMAL else Typeface.BOLD)
                            })
                        })
                        if (!answer.usable) body.addView(line("⚠ ${answer.failure}", 13f))
                        body.addView(View(this).apply { setBackgroundColor(Brand.ROW) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
                    }
                    val average = now.carbs
                    body.addView(LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12)); tag = "foodAverage"
                        background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor((Brand.GREEN and 0x00FFFFFF) or 0x40000000) }
                        addView(TextView(this@MainActivity).apply { text = now.title; textSize = 17f; setTextColor(Brand.TEXT) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                        addView(TextView(this@MainActivity).apply {
                            text = average?.let { glucowatch.core.food.FoodComparison.grams(it) }.orEmpty(); textSize = 19f; setTextColor(Brand.TEXT); setTypeface(null, Typeface.BOLD)
                        })
                    }, spaced(14))
                    body.addView(Button(this).apply {
                        text = if (now.counted.size == 1) "Use this estimate" else "Use average"; tag = "useAverage"; pill(this, true)
                        isEnabled = average != null; alpha = if (average != null) 1f else 0.5f
                        setOnClickListener { val used = now.taken(); comparison = used; onUse(used); screen.dismiss() }
                    }, spaced(14))
                    if (canAsk) body.addView(Button(this).apply { text = "Ask again"; tag = "askAgain"; pill(this, false); setOnClickListener { again = true; show() } }, spaced())
                    body.addView(line("Your own number stays until you tap ${if (now.counted.size == 1) "Use this estimate" else "Use average"}. " +
                        "${if (now.answers.size == 1) "The answer is" else "All ${now.answers.size} answers are"} kept with the meal.").apply { setPadding(0, dp(12), 0, 0) })
                }
            }
        }
        screen.setOnDismissListener { running?.cancel() }
        show()
        screen.show()
    }

    /**
     * The meal dialog (RM28), for a new meal or for one being corrected. Before an estimate: the photo, a note
     * and Estimate carbs. After it: the carbohydrates with the model's range, and Save meal. Weight, fat, protein,
     * the values per 100 g and the choice of model stand behind one link. Estimate fills editable fields from a
     * food model on this phone or from the configured service. A service gets the photos and the note only after
     * the person agrees, and the meal is kept only when they tap Save meal.
     */
    private fun mealDialog(photo: File?, existing: FoodEntry?) {
        val LATE = "An estimate came back for the meal as it was before you changed it, and was not used. Estimate again for the meal as it is now."
        fun number(hint: String, value: Double?) = EditText(this).apply {
            this.hint = hint; isSingleLine = true
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            value?.let { setText(formatAmount(it, 1).removeSuffix(".0").removeSuffix(",0")) }
        }
        val grams = number("needed", existing?.takeIf { it.isMeal }?.carbs)
        val fat = number("optional", existing?.fat)
        val protein = number("optional", existing?.protein)
        val mass = number("optional", existing?.mass)
        // A filled field shows no hint, so each number keeps its name beside it: four bare numbers in a
        // column cannot be told apart.
        // Beside the carbohydrates: how far apart the readings of the photo were ("read as 60–102").
        // With very large letters a row has no room to spare: the end is not kept free, and the long word is the short one everybody uses.
        val largeText = resources.configuration.fontScale >= 1.5f
        val spread = TextView(this).apply { textSize = 13f; setTextColor(Brand.MUTED); setPadding(dp(8), 0, 0, 0); tag = "carbRange"; minWidth = if (largeText) 0 else dp(74) }
        fun named(name: String, field: EditText, extra: View? = null) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@MainActivity).apply { text = name; textSize = 15f; setTextColor(Brand.TEXT) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.5f))
            addView(field, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(this@MainActivity).apply { text = "g"; textSize = 15f; setTextColor(Brand.MUTED); setPadding(dp(6), 0, 0, 0) })
            // Every row keeps the same room at its end, so the number fields line up whether or not a range stands there.
            addView(extra ?: View(this@MainActivity), LinearLayout.LayoutParams(if (extra == null) (if (largeText) 0 else dp(74)) else LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        // Who estimates: a food model on this phone when there is one, else the online service. With both, the
        // person chooses behind the link.
        val service = store.load().foodService
        val onlineName = service.model.substringAfterLast('/').substringBefore(':')
        // Which line of "Estimates from" reads this meal (FoodChoice.key), and the phone's model when it is one.
        var chosen: String? = null
        var localFood: Pair<String, AnyPhoneModel>? = null
        fun choose(key: String?) {
            chosen = key
            localFood = key?.takeIf { it.startsWith("phone:") }?.let { anyModels.foodModel(it.removePrefix("phone:")) }
        }
        choose(glucowatch.core.food.FoodChoice.default(foodChoices(), anyModels.foodChoice))
        fun online() = chosen == glucowatch.core.food.FoodChoice.ONLINE && service.ready
        // Every model that can read this meal: the food models on this phone, then the online ones.
        var phoneFoods = anyModels.foodModelsNamed()
        fun sources() = phoneFoods.map { glucowatch.core.food.FoodSource(it.first) } +
            (if (service.ready) store.load().foodModels.map { glucowatch.core.food.FoodSource.online(service.host, it) } else emptyList())
        // What several models answered about this meal: kept with it whether or not their average was taken.
        var answers = glucowatch.core.food.FoodComparison.decode(existing?.answers.orEmpty())
        val note = EditText(this).apply { maxLines = 3; setText(existing?.note.orEmpty()); tag = "mealNote" }
        // Under the word Note: who reads it. A model on the phone takes the photo and nothing else.
        val noteReader = TextView(this).apply { textSize = 13f; setTextColor(Brand.MUTED); tag = "noteReader" }
        val status = TextView(this).apply { textSize = 13f; setTextColor(Brand.MUTED); setPadding(0, dp(6), 0, dp(2)); tag = "mealStatus" }
        // Under Save meal: which models made the meal's number, when an average was taken.
        val averaged = TextView(this).apply { textSize = 13f; setTextColor(Brand.MUTED); setPadding(0, dp(8), 0, 0); tag = "mealAverage" }
        var estimated = existing?.estimated ?: false
        // What the model called the meal. It stands beside the photo, apart from the person's note.
        var label = existing?.label.orEmpty()
        // An estimate was made while this dialog was open, and whether something it read changed since.
        var fresh = false
        var stale = false
        // The weight in its field is the person's own, not a model's reading.
        // A reopened meal whose weight is the one its taken average gave was never typed (FoodComparison.ownWeight).
        var massTyped = existing?.mass != null && (answers?.ownWeight(existing.mass) ?: true)
        // Counts every edit of what a model reads or of a number, so an answer that comes back after one is not
        // written over it: a request remembers the count it was asked at.
        var revision = 0
        fun changed(what: String) {
            revision++
            if (!fresh || stale) return
            stale = true
            spread.text = "from before"
            status.text = "This estimate is from before you changed $what. Estimate again, or save it as it is."
        }
        // Issue #40: the amounts are kept per gram of the meal (MealAmounts, in core), so a corrected weight
        // carries every amount with it, typed or estimated, and a value per 100 g from a label gives the total.
        val meal = glucowatch.core.food.MealAmounts()
        meal.set(existing?.mass, existing?.takeIf { it.isMeal }?.carbs, existing?.fat, existing?.protein, existing?.kcal)
        val totals = linkedMapOf(Nutrient.CARBS to grams, Nutrient.FAT to fat, Nutrient.PROTEIN to protein)
        val per100 = totals.mapValues { (nutrient, _) -> number("optional", null).apply { tag = "per100${nutrient.name.lowercase()}" } }
        fun read(field: EditText) = field.text.toString().replace(',', '.').toDoubleOrNull()
        var writing = false
        // A field is rewritten only when its number differs from the kept one by more than it shows.
        fun shownAs(value: Double, whole: Boolean) = formatAmount(value, if (whole && value >= 10) 0 else 1)
        fun put(field: EditText, value: Double?, whole: Boolean) {
            val shown = read(field)
            if (value == null) { if (field.text.isNotEmpty()) field.setText(""); return }
            if (shown != null && Math.abs(shown - value) < 0.05) return
            field.setText(shownAs(value, whole))
        }
        fun show(except: EditText?, weight: Boolean = false) {
            writing = true
            totals.forEach { (nutrient, field) -> if (field !== except) put(field, meal.total(nutrient), whole = true) }
            per100.forEach { (nutrient, field) -> if (field !== except) put(field, meal.per100(nutrient), whole = false) }
            if (weight && mass !== except) put(mass, meal.mass, whole = true)
            writing = false
        }
        fun watch(field: EditText, typed: (Double?) -> Unit) = field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) { if (!writing && field.hasFocus()) { revision++; typed(read(field)); show(field) } }
        })
        totals.forEach { (nutrient, field) -> watch(field) { meal.typeTotal(nutrient, it) } }
        per100.forEach { (nutrient, field) -> watch(field) { meal.typePer100(nutrient, it) } }
        // A weight written in the note ("about 300 g") follows the weight, from what both were when its editing began.
        var basisMass: Double? = null
        var basisNote = ""
        mass.setOnFocusChangeListener { _, focused ->
            if (focused) { basisMass = read(mass); basisNote = note.text.toString() }
            // A total typed before any weight is tied to the weight only once the weight is whole.
            else { meal.settle(); show(null) }
        }
        watch(mass) { typedMass ->
            meal.typeMass(typedMass)
            massTyped = typedMass != null && typedMass > 0
            val oldMass = basisMass?.takeIf { it > 0 }
            val newMass = typedMass?.takeIf { it > 0 }
            if (oldMass != null && newMass != null && basisNote.isNotEmpty()) {
                val oldWords = formatAmount(oldMass, 0)
                writing = true
                note.setText(basisNote.replace(Regex("(?<![0-9.,])${Regex.escape(oldWords)}(\\s?g\\b)"), "${formatAmount(newMass, 0)}$1"))
                writing = false
            }
            // The kept answers follow the weight: an average taken at another weight is no longer this meal's number.
            answers = answers?.at(newMass)
            averaged.text = answers?.takeIf { it.used }?.words().orEmpty()
            averaged.visibility = if (averaged.text.isEmpty()) View.GONE else View.VISIBLE
            changed("the weight")
        }
        note.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            // Only an online model read the note, so only its estimate grows old with it.
            // An average that online models made grows old with it too, whichever model is chosen now.
            override fun afterTextChanged(s: android.text.Editable?) {
                if (writing) return
                val averageRead = answers?.takeIf { it.used }?.counted?.any { !it.source.onPhone } == true
                if (online() || averageRead) changed("the note") else revision++
            }
        })
        show(null)

        // The photos: the meal's own, any kept with it earlier, and those added in this dialog.
        val first = photo ?: existing?.photo?.let(foodLog::photoFile)
        val keptMore = existing?.morePhotos.orEmpty().mapNotNull(foodLog::photoFile)
        val added = mutableListOf<File>()
        fun pictures() = listOfNotNull(first) + keptMore + added
        fun canEstimate() = pictures().isNotEmpty() && (localFood != null || online())
        var saved = false
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(14))
        }
        val dialog = AlertDialog.Builder(this).setView(ScrollView(this).apply { addView(body) }).create()
        val estimate = Button(this).apply { tag = "estimateMeal" }
        val save = Button(this).apply { text = "Save meal"; tag = "saveMeal" }
        val summary = TextView(this).apply { textSize = 14f; setTextColor(Brand.MUTED); maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END; tag = "mealLabel" }
        val photoRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, dp(4)) }
        val summaryBelow = android.widget.FrameLayout(this)
        val carbsRow = named(if (largeText) "Carbs" else "Carbohydrates", grams, spread)
        val carbsTop = android.widget.FrameLayout(this)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // Several models: one small link to their own screen, only with two or more, or with answers kept earlier.
        val compare = TextView(this).apply {
            textSize = 14f; setTextColor(Brand.TEXT); tag = "compareMeals"; isClickable = true; isFocusable = true
            paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG; setPadding(0, dp(12), 0, dp(4)); minHeight = dp(44); gravity = Gravity.CENTER_VERTICAL
        }
        fun arrange() {
            // "Before": a new meal with a photo a model can read, and no estimate yet. The estimate is the main
            // button then, and the carbohydrates can still be typed under it without one more tap.
            val before = existing == null && !fresh && canEstimate()
            (carbsRow.parent as? android.view.ViewGroup)?.removeView(carbsRow)
            actions.removeAllViews()
            estimate.text = if (before) "Estimate carbs" else "Estimate again"
            estimate.visibility = if (canEstimate()) View.VISIBLE else View.GONE
            pill(estimate, before); pill(save, !before)
            grams.hint = if (before) "or type" else "needed"
            grams.textSize = if (fresh) 22f else 18f
            grams.setTypeface(null, if (fresh) Typeface.BOLD else Typeface.NORMAL)
            fun spaced() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
            if (before) { actions.addView(estimate, spaced()); actions.addView(carbsRow, spaced()); actions.addView(save, spaced()) }
            else { carbsTop.addView(carbsRow); actions.addView(save, spaced()); actions.addView(estimate, spaced()) }
            noteReader.text = if (online()) "in your reports, and read by $onlineName: “only half”, “sweet sauce”" else "in your reports"
            val sources = sources()
            val several = sources.size >= 2 && pictures().isNotEmpty()
            val keptAnswers = answers
            averaged.text = keptAnswers?.takeIf { it.used }?.words().orEmpty()
            averaged.visibility = if (averaged.text.isEmpty()) View.GONE else View.VISIBLE
            compare.text = when {
                keptAnswers != null -> "See the ${if (keptAnswers.answers.size == 1) "model's answer" else "${keptAnswers.answers.size} models' answers"} ▸"
                else -> "Compare ${sources.size} models ▸"
            }
            compare.visibility = if (several || keptAnswers != null) View.VISIBLE else View.GONE
            actions.addView(averaged); actions.addView(compare)
        }
        fun small(file: File): android.graphics.Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 800) sample *= 2
            return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        }
        fun showPhotos() {
            (summary.parent as? android.view.ViewGroup)?.removeView(summary)
            photoRow.removeAllViews()
            val all = pictures()
            val single = all.size == 1
            val height = dp(if (single) 100 else 76)
            all.forEach { file ->
                val bitmap = small(file) ?: return@forEach
                photoRow.addView(ImageView(this).apply {
                    setImageBitmap(bitmap); scaleType = ImageView.ScaleType.CENTER_CROP
                    if (file in added) {
                        contentDescription = "A photo you added. Tap to take it away"
                        setOnClickListener { added.remove(file); file.delete(); showPhotos(); arrange(); changed("the photos") }
                    } else contentDescription = "The photo of this meal"
                }, LinearLayout.LayoutParams(dp(if (single) 124 else 76), height).apply { marginEnd = dp(8) })
            }
            // More photos only for a model that takes several: the online one.
            if (all.isNotEmpty() && online() && all.size < glucowatch.core.food.FoodEstimator.MAX_PHOTOS) {
                photoRow.addView(TextView(this).apply {
                    // One line at any text size: at twice the size the words broke in the middle.
                    text = "+ photo"; textSize = 13f; setTextColor(Brand.TEXT); gravity = Gravity.CENTER; tag = "addMealPhoto"
                    maxLines = 1; minWidth = dp(60); setPadding(dp(8), 0, dp(8), 0)
                    contentDescription = "Add another photo of this meal"; isClickable = true; isFocusable = true
                    background = GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setColor(android.graphics.Color.TRANSPARENT); setStroke(dp(1), Brand.MUTED, dp(4).toFloat(), dp(3).toFloat()) }
                    setOnClickListener {
                        addingToOpenMeal = true
                        mealPhotoSink = { file -> mealPhotoSink = null; addingToOpenMeal = false; added += file; showPhotos(); arrange(); changed("the photos") }
                        AlertDialog.Builder(this@MainActivity).setTitle("Another photo of this meal")
                            .setItems(arrayOf("Take a photo", "Choose an image")) { _, which -> if (which == 0) takeMealPhoto() else chooseMealImage() }
                            .setNegativeButton("Cancel") { _, _ -> mealPhotoSink = null; addingToOpenMeal = false }
                            .setOnCancelListener { mealPhotoSink = null; addingToOpenMeal = false }
                            .show()
                    }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, height).apply { marginEnd = dp(8) })
            }
            summary.text = label
            summary.visibility = if (label.isEmpty()) View.GONE else View.VISIBLE
            if (single) photoRow.addView(summary, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) else summaryBelow.addView(summary)
            photoRow.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        }

        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = when { existing != null -> "Correct this meal"; else -> "Log a meal" }; textSize = 20f; setTextColor(Brand.TEXT)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(this@MainActivity).apply {
                text = "Cancel"; textSize = 14f; setTextColor(Brand.MUTED); tag = "cancelMeal"; isClickable = true; isFocusable = true
                setPadding(dp(12), dp(10), 0, dp(10)); setOnClickListener { dialog.cancel() }
            })
        })
        // When it was eaten: now, or a date and a time the person picks (Livia, 2026-12-29: "you have only two choices").
        // A saved meal has a time already, so it shows that one alone, and a tap changes it.
        var eatenAt: Long? = null
        val eatenNow = Button(this).apply { text = "Now"; tag = "eatenNow" }
        val eatenDate = Button(this).apply { tag = "eatenDate" }
        fun showEaten() {
            val at = eatenAt ?: existing?.timeMillis
            eatenDate.text = at?.let(::mealTimeText) ?: "Select date"
            eatenDate.contentDescription = if (at == null) "Select the date and time it was eaten" else "Eaten ${mealTimeText(at)}. Change the date and time"
            eatenNow.contentDescription = if (at == null) "Eaten now, selected" else "Eaten now"
            pill(eatenNow, at == null); pill(eatenDate, at != null)
            listOf(eatenNow, eatenDate).forEach { it.textSize = 15f; it.minHeight = dp(48); it.minimumHeight = dp(48); it.setPadding(dp(10), 0, dp(10), 0) }
        }
        eatenNow.setOnClickListener { eatenAt = null; status.text = ""; showEaten() }
        eatenDate.setOnClickListener {
            pickDateTime(eatenAt ?: existing?.timeMillis ?: System.currentTimeMillis()) { picked ->
                if (!glucowatch.core.food.MealTime.possible(picked, System.currentTimeMillis())) status.text = "That time has not come yet. Choose an earlier one."
                else { eatenAt = picked; status.text = ""; showEaten() }
            }
        }
        showEaten()
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, dp(10))
            addView(TextView(this@MainActivity).apply { text = "Eaten"; textSize = 15f; setTextColor(Brand.TEXT); setPadding(0, 0, dp(12), 0) })
            if (existing == null) addView(eatenNow, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
            addView(eatenDate, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f))
        })
        body.addView(photoRow); body.addView(summaryBelow); body.addView(carbsTop)
        body.addView(TextView(this).apply { text = "Note"; textSize = 15f; setTextColor(Brand.TEXT); setPadding(0, dp(10), 0, 0) })
        body.addView(noteReader); body.addView(note); body.addView(status); body.addView(actions)

        // Behind one link: the weight, fat and protein, the values per 100 g of a label, and which model estimates.
        val more = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; tag = "mealMore"
            visibility = if (existing?.fat != null || existing?.protein != null || existing?.mass != null) View.VISIBLE else View.GONE
        }
        val moreWords = "Add weight, fat, protein or another model"
        body.addView(TextView(this).apply {
            fun words() { val open = more.visibility == View.VISIBLE; text = "$moreWords ${if (open) "▾" else "▸"}"; contentDescription = if (open) "Hide weight, fat and protein" else moreWords }
            textSize = 14f; setTextColor(Brand.MUTED); tag = "mealMoreLink"; paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
            setPadding(0, dp(14), 0, dp(10)); isClickable = true; isFocusable = true
            words()
            setOnClickListener {
                more.visibility = if (more.visibility == View.VISIBLE) View.GONE else View.VISIBLE; words()
                if (more.visibility == View.VISIBLE) refreshHubFoods()
            }
        })
        body.addView(more)
        more.addView(named("Weight of the meal", mass))
        more.addView(named("Fat", fat))
        more.addView(named("Protein", protein))
        // Values per 100 g, as a label prints them: folded away until asked for, so the quick way stays as short.
        val labelRows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE; tag = "per100"
            // "100 g" stays on one line: at large text the "g" stood alone on a line of its own.
            addView(named("Carbohydrates per 100 g", per100.getValue(Nutrient.CARBS)))
            addView(named("Fat per 100 g", per100.getValue(Nutrient.FAT)))
            addView(named("Protein per 100 g", per100.getValue(Nutrient.PROTEIN)))
        }
        more.addView(TextView(this).apply {
            text = "Per 100 g, from a label ▾"; textSize = 14f; setTextColor(Brand.MUTED); tag = "per100Link"
            setPadding(0, dp(10), 0, dp(10)); isClickable = true; isFocusable = true
            contentDescription = "Show the values per 100 grams"
            setOnClickListener {
                val open = labelRows.visibility != View.VISIBLE
                labelRows.visibility = if (open) View.VISIBLE else View.GONE
                text = if (open) "Per 100 g, from a label ▴" else "Per 100 g, from a label ▾"
                contentDescription = if (open) "Hide the values per 100 grams" else "Show the values per 100 grams"
            }
        })
        more.addView(labelRows)
        // Which model estimates: the ones on this phone, the online service, and GlucoseDao's food models that a
        // tap downloads here, with no trip to another screen (RM28).
        more.addView(TextView(this).apply { text = "Estimates from"; textSize = 15f; setTextColor(Brand.TEXT); setPadding(0, dp(8), 0, 0) })
        more.addView(foodModelList({ chosen }) { key ->
            anyModels.foodChoice = key
            phoneFoods = anyModels.foodModelsNamed()
            choose(key); showPhotos(); arrange(); changed("the model")
        })
        // A meal is read by food models only: it logs carbohydrates. Photo models of other kinds (face age, expression)
        // run in Any model, where a face model opens the front camera; this line says where they are.
        more.addView(TextView(this).apply {
            text = "Face age, expression and other photo models: Any model ›"; textSize = 14f; setTextColor(Brand.MUTED); tag = "otherPhotoModels"
            setPadding(0, dp(6), 0, dp(6)); isClickable = true; isFocusable = true
            setOnClickListener { startActivity(Intent(this@MainActivity, AnyModelActivity::class.java)) }
        })
        // The list is asked for when it is opened: a meal dialog that only logs a meal asks huggingface.co nothing.
        if (more.visibility == View.VISIBLE) refreshHubFoods()

        fun busy(on: Boolean) { estimate.isEnabled = !on; estimate.alpha = if (on) 0.5f else 1f }
        // The model's numbers go into the fields at once, for the person to correct. A weight the person typed
        // stays: the model's amounts are scaled from the weight it saw to theirs. Returns that weight when it did.
        fun take(modelMass: Double?, carbs: Double?, fatG: Double?, proteinG: Double?, kcal: Double?): Double? {
            val own = read(mass)?.takeIf { massTyped && it > 0 }
            // Only what the model gave is scaled; a total it left out stays as it stands (MealAmounts.estimate).
            val scaled = meal.estimate(modelMass, carbs, fatG, proteinG, kcal, own)
            show(null, weight = true)
            return own?.takeIf { scaled }
        }
        fun estimateShown(name: String?, range: String, caveat: String, scaledTo: Double?, averagedNow: Boolean = false) {
            fresh = true; stale = false; estimated = true
            // One model's estimate replaces the average: the meal's weight is no longer the one the average gave.
            if (!averagedNow) answers = answers?.copy(used = false, given = null)
            name?.trim()?.takeIf { it.isNotEmpty() }?.let { label = it.take(80) }
            spread.text = range
            status.text = listOfNotNull(caveat.trim().takeIf { it.isNotEmpty() },
                scaledTo?.let { "Scaled to your ${formatAmount(it, 0)} g." }).joinToString(" ")
            showPhotos(); arrange()
        }
        compare.setOnClickListener {
            val ownMass = read(mass)?.takeIf { massTyped && it > 0 }
            val hint = note.text.toString().trim()
            val sources = sources()
            compareFood(if (sources.size >= 2) sources else emptyList(), phoneFoods, service, pictures(), hint, ownMass, answers,
                onAnswers = { answers = it; arrange() },
                onUse = { used ->
                    // An estimate asked for before this choice must not write over it when it comes back.
                    revision++
                    answers = used
                    take(used.mass, used.carbs, used.fat, used.protein, used.kcal)
                    estimateShown(used.label, if (used.counted.size > 1) "average of ${used.counted.size}" else "", "⚠ Photo estimate.", null, averagedNow = true)
                })
        }
        fun run(service: glucowatch.core.food.FoodService) {
            busy(true)
            status.text = "Estimating from the photo… a few seconds."
            // The person's words about the meal go to the model with the photos. A weight they typed stays on the
            // phone: the answer is scaled to it here, so what is sent is what the question named.
            val hint = note.text.toString().trim()
            val files = pictures()
            val asked = revision
            scope.launch {
                // The same photos are read twice, side by side: the two answers together show how far to trust them.
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val jpegs = files.mapNotNull(foodLog::jpegForEstimate).ifEmpty { throw glucowatch.core.food.FoodEstimateFailure("The photo could not be read") }
                        val estimator = glucowatch.core.food.FoodEstimator(service)
                        val both = kotlinx.coroutines.coroutineScope { List(2) { async { runCatching { estimator.estimate(jpegs, hint) } } }.map { it.await() } }
                        both.mapNotNull { it.getOrNull() }.ifEmpty { throw both.first().exceptionOrNull()!! }
                    }
                }
                busy(false)
                if (revision != asked) { status.text = LATE; return@launch }
                val readings = result.getOrNull()?.let { glucowatch.core.food.FoodReadings(it) }
                if (readings == null) { status.text = "⚠ ${result.exceptionOrNull()?.message ?: "No estimate came"}"; return@launch }
                val best = readings.fullest
                if (!readings.sawFood) { status.text = "The model saw no food on this photo. ${best?.note.orEmpty()}".trim(); return@launch }
                val scaledTo = take(readings.mass?.middle, readings.carbs?.middle, readings.fat?.middle, readings.protein?.middle, readings.kcal?.middle)
                estimateShown(best?.summary, readings.carbs?.takeIf { it.low.toLong() != it.high.toLong() }?.let { "read as ${it.low.toLong()}–${it.high.toLong()}" }.orEmpty(),
                    "⚠ Photo estimate. " + best?.note?.take(120).orEmpty(), scaledTo)
            }
        }
        estimate.setOnClickListener {
            val local = localFood?.second
            val picture = pictures().firstOrNull()
            if (local != null && picture != null) {
                busy(true)
                status.text = "Estimating on this phone…"
                val asked = revision
                scope.launch {
                    try {
                        val values = local.run(ImageDecoder.createSource(picture)).associate { it.name to it.value?.toDouble() }
                        if (revision != asked) { status.text = LATE; return@launch }
                        fun amount(name: String, most: Double) = values[name]?.takeIf { it in 0.0..most }
                        val nutrition = listOf(amount("carbs_g", 1000.0), amount("fat_g", 1000.0), amount("protein_g", 1000.0), amount("mass_g", 5000.0))
                        val energy = values["kcal"]?.takeIf { it >= 0.0 }
                        if (nutrition.all { it == null } && energy == null) {
                            status.text = "⚠ No usable values"
                            return@launch
                        }
                        val scaledTo = take(nutrition[3], nutrition[0], nutrition[1], nutrition[2], energy)
                        estimateShown(null, "", "⚠ Photo estimate, made on this phone.", scaledTo)
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { status.text = "⚠ ${e.message ?: "No estimate came"}" }
                    finally { busy(false) }
                }
                return@setOnClickListener
            }
            // The agreement names what is sent. One given for a photo alone does not cover the note.
            val words = note.text.toString().isNotBlank()
            val agreed = store.load().foodAgreedHost
            val count = pictures().size
            val what = (if (count > 1) "These $count photos" else "This photo") + (if (words) " and your note" else "")
            when {
                !service.ready -> status.text = "Put a key for the food service in first: Connect → Food photos."
                agreed == "${service.host} +note" || (!words && agreed == service.host) -> run(service)
                else -> AlertDialog.Builder(this)
                    .setTitle("Send ${what.replaceFirstChar { it.lowercase() }} to ${service.host}?")
                    .setMessage("$what ${if (count > 1 || words) "go" else "goes"} to ${service.host} (model ${service.model}). Nothing else is sent.")
                    .setPositiveButton("Send") { _, _ ->
                        store.save(store.load().copy(foodAgreedHost = if (words || agreed == "${service.host} +note") "${service.host} +note" else service.host))
                        run(service)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
        save.setOnClickListener {
            fun read(field: EditText, most: Double): Double? = field.text.toString().trim().replace(',', '.').takeIf { it.isNotEmpty() }
                ?.let { it.toDoubleOrNull()?.takeIf { v -> v.isFinite() && v >= 0 && v <= most } ?: Double.NaN }
            // A field shows a rounded number ("11" for 10.8 from a label, "10.3" for a saved 10.325). Where it
            // still shows the kept amount, by the same rule that leaves a field unwritten, the kept amount is
            // saved, so a later weight scales from 10.8 and not from 11, and a Save without edits changes nothing.
            fun kept(nutrient: Nutrient, field: EditText): Double? {
                val exact = meal.total(nutrient)
                val shown = read(field, 1000.0)
                return if (exact != null && exact <= 1000.0 && shown != null && !shown.isNaN() &&
                    (Math.abs(shown - exact) < 0.05 || field.text.toString().trim() == shownAs(exact, true))) exact else shown
            }
            val carbs = kept(Nutrient.CARBS, grams)
            // A weight of nothing is no weight.
            val others = listOf(kept(Nutrient.FAT, fat), kept(Nutrient.PROTEIN, protein), read(mass, 5000.0)?.takeIf { it != 0.0 })
            if (carbs == null || carbs.isNaN() || others.any { it != null && it.isNaN() }) {
                // The dialog stays open, with the photo and what was typed.
                status.text = "Enter the carbohydrates as a number of grams, up to 1000. Fat, protein and weight are optional numbers."
                return@setOnClickListener
            }
            if (existing != null) {
                foodLog.update(existing.copy(carbs = carbs, note = note.text.toString(), fat = others[0], protein = others[1], mass = others[2],
                kcal = meal.total(Nutrient.KCAL), estimated = estimated, label = label, answers = answers?.encode().orEmpty()), added.toList())
                eatenAt?.let { foodLog.move(existing.timeMillis, it) }
            } else foodLog.add(carbs, note.text.toString(), photo, fat = others[0], protein = others[1], mass = others[2], kcal = meal.total(Nutrient.KCAL),
                estimated = estimated, more = added.toList(), label = label, answers = answers?.encode().orEmpty(), at = eatenAt ?: System.currentTimeMillis())
            saved = true
            dialog.dismiss()
            render(repository.state())
        }
        dialog.setOnDismissListener {
            revision++
            mealPhotoSink = null; addingToOpenMeal = false
            // A meal that was not saved keeps no photo: the new one, and any added here.
            if (!saved) { if (existing == null) photo?.delete(); added.forEach { it.delete() } }
        }
        showPhotos(); arrange()
        dialog.show()
        if (BuildConfig.DEBUG && intent.getBooleanExtra("debugMealEstimate", false) && first != null) {
            intent.removeExtra("debugMealEstimate")
            store.save(store.load().copy(foodAgreedHost = "${store.load().foodService.host} +note"))
            estimate.performClick()
        }
    }

    /** What is known of one meal, in one line each, for the list and for the meal's own page. */
    private fun mealLines(entry: FoodEntry): List<String> = listOfNotNull(
        entry.carbs.takeIf { it > 0 || entry.isMeal }?.let { "Carbohydrates ${formatAmount(it, 0)} g" },
        entry.fat?.let { "Fat ${formatAmount(it, 0)} g" },
        entry.protein?.let { "Protein ${formatAmount(it, 0)} g" },
        entry.mass?.let { "Weight ${formatAmount(it, 0)} g" },
        entry.kcal?.let { "Energy ${formatAmount(it, 0)} kcal" },
    )

    /**
     * One meal, opened from its picture, icon or name on the chart (RM28): the photo, what it was and its
     * carbohydrates, what glucose did after it, the last meals of the same name, and a comment the person keeps for
     * themselves. The comment is not the note: the note may be read by a food model, the comment never is.
     */
    private fun showMeal(shown: FoodEntry) {
        var entry = foodLog.all().firstOrNull { it.timeMillis == shown.timeMillis } ?: shown
        val clock = SimpleDateFormat("EEE HH:mm", Locale.getDefault())
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), 0) }
        entry.photo?.let(::loadPhoto)?.let { bitmap ->
            body.addView(ImageView(this).apply { setImageBitmap(bitmap); adjustViewBounds = true; contentDescription = "The photo of this meal" },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(160)))
        }
        body.addView(TextView(this).apply {
            text = listOfNotNull(entry.label.takeIf { it.isNotEmpty() }, "${formatAmount(entry.carbs, 0)} g carbs").joinToString(" · ")
            textSize = 19f; setTextColor(Brand.TEXT); setPadding(0, dp(10), 0, 0); tag = "mealHeadline"
        })
        val rise = hint("Reading the glucose after this meal…").apply { textSize = 15f; tag = "mealRise" }
        val similar = hint("").apply { textSize = 15f; tag = "mealSimilar"; visibility = View.GONE }
        body.addView(rise); body.addView(similar)
        body.addView(label("How did it go?"))
        body.addView(hint("A comment for yourself. No model reads it.").apply { setPadding(0, 0, 0, 0) })
        val comment = EditText(this).apply { maxLines = 3; setText(entry.comment); tag = "mealComment"; contentDescription = "Your comment on this meal"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        val commentSaved = hint("").apply { visibility = View.GONE }
        val saveComment = Button(this).apply { text = "Save comment"; Brand.style(this, true); visibility = View.GONE }
        // A changed comment is kept by its button, and also when the page is left by Close or Correct: nothing typed is lost.
        fun keep(): Boolean {
            if (comment.text.toString().trim() == entry.comment) return false
            entry = foodLog.comment(entry.timeMillis, comment.text.toString()) ?: return false
            return true
        }
        saveComment.setOnClickListener {
            if (keep()) { commentSaved.text = if (entry.comment.isEmpty()) "Comment removed." else "Comment saved."; commentSaved.visibility = View.VISIBLE }
            saveComment.visibility = View.GONE
        }
        comment.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                saveComment.visibility = if (comment.text.toString().trim() == entry.comment) View.GONE else View.VISIBLE
                commentSaved.visibility = View.GONE
            }
        })
        body.addView(comment); body.addView(saveComment); body.addView(commentSaved)
        val lines = mealLines(entry).drop(1) +
            listOfNotNull(entry.insulin.takeIf { it > 0 }?.let { "${if (entry.insulinKind == InsulinKind.BASAL) "Basal" else "Bolus"} ${formatAmount(it, 1)} U" },
                entry.note.takeIf { it.isNotEmpty() }?.let { "Note: $it" },
                "⚠ Photo estimate".takeIf { entry.estimated })
        if (lines.isNotEmpty()) body.addView(TextView(this).apply { text = lines.joinToString("\n"); textSize = 14f; setTextColor(Brand.MUTED); setPadding(0, dp(12), 0, 0); setLineSpacing(dp(3).toFloat(), 1f) })
        // Correct and Remove stand at the page's foot, inside what scrolls: as dialog buttons the third of them
        // fell off the screen at twice the text size.
        val correct = Button(this).apply { text = "Correct"; Brand.style(this, false) }
        val remove = Button(this).apply { text = "Remove"; Brand.style(this, false) }
        body.addView(LinearLayout(this).apply {
            setPadding(0, dp(12), 0, 0)
            addView(correct, weight()); addView(remove, weight().apply { marginStart = dp(8) })
        })
        val page = AlertDialog.Builder(this)
            .setTitle("Meal, ${clock.format(Date(entry.timeMillis))}")
            .setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton("Close") { _, _ -> keep() }
            .show()
        correct.setOnClickListener { keep(); page.dismiss(); mealDialog(null, entry) }
        remove.setOnClickListener {
            AlertDialog.Builder(this).setTitle("Remove this meal?")
                .setPositiveButton("Remove") { _, _ -> foodLog.remove(entry.timeMillis); page.dismiss(); render(repository.state()) }
                .setNegativeButton("Keep", null).show()
        }
        scope.launch {
            val told = runCatching { mealAfterwards(entry) }.getOrElse { "The glucose after this meal could not be read (${it.javaClass.simpleName})." to null }
            rise.text = told.first
            told.second?.let { similar.text = it; similar.visibility = View.VISIBLE }
        }
    }

    /**
     * What to say of the glucose after [entry], and of the last meals of the same name: the rules are
     * [MealRises] and [MealName] in core. Readings come from the day the screen holds together with the history
     * kept on this phone. What ends a meal's watch is everything eaten after it: the meals logged here and the
     * carbohydrates the glucose source or the history carries. The meal log is one for every source, so the
     * line names the source whose glucose it was read from.
     */
    private suspend fun mealAfterwards(entry: FoodEntry): Pair<String, String?> {
        val state = repository.state()
        val meals = foodLog.all().filter { it.isMeal }
        val logged = meals.filter { it.carbs > 0 }.map { it.timeMillis }
        val fromSource = state.treatments.filter { it.carbs > 0 }.map { it.timeMillis }
        val now = System.currentTimeMillis()
        suspend fun riseOf(time: Long): MealRises.Result {
            val from = time - MealRises.START_BEFORE
            val until = time + MealRises.BACK_WINDOW
            val held = state.readings.filter { it.timeMillis in from..until }.map { MealPoint(it.timeMillis, it.mgdl.toDouble()) }
            // The history is read whatever the screen holds: a few held readings from before the meal do not
            // stand for the hours after it, and a pump's or Nightscout's meals of an older day are only there.
            val rows = repository.placedRows(from, until + 1)
            val kept = rows.filter { it.kind == glucowatch.core.ExportRow.KIND_GLUCOSE }.mapNotNull { row -> row.glucoseMgdl?.let { MealPoint(row.timeMillis, it.toDouble()) } }
            val carried = fromSource + rows.filter { it.kind == glucowatch.core.ExportRow.KIND_MEAL && (it.carbsG ?: 0.0) > 0 }.map { it.timeMillis }
            return MealRises.of(time, (held + kept).distinctBy { it.timeMillis }, MealRises.otherMeals(time, logged, carried), now)
        }
        val result = riseOf(entry.timeMillis)
        val own = MealRises.words(result, state.settings.unit) +
            if (result.rise != null) " Glucose from ${state.settings.label(state.settings.source)}." else ""
        // The last three of the same name whose rise is known to its end; a meal still being watched is not one.
        val rises = mutableListOf<Double>()
        for (time in MealName.similar(entry.label, entry.timeMillis, meals.map { it.timeMillis to it.label }, most = 12)) {
            riseOf(time).rise?.takeIf { it.whole }?.let { rises += it.riseMgdl }
            if (rises.size == 3) break
        }
        return own to MealRises.similarWords(MealName.short(entry.label), rises, state.settings.unit)
    }

    /** Insulin the user gave, for a source such as Dexcom Share that carries glucose only. */
    private fun askInsulin() {
        val kind = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            addView(RadioButton(this@MainActivity).apply { id = View.generateViewId(); text = "Bolus" })
            addView(RadioButton(this@MainActivity).apply { id = View.generateViewId(); text = "Basal" })
            check(getChildAt(0).id)
        }
        val units = EditText(this).apply {
            hint = "Insulin in units"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val note = EditText(this).apply { hint = "Note (optional)"; isSingleLine = true }
        AlertDialog.Builder(this)
            .setTitle("Log insulin")
            .setView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(22), dp(8), dp(22), 0)
                addView(kind); addView(units); addView(note)
            })
            .setPositiveButton("Save") { _, _ ->
                val dose = units.text.toString().trim().replace(',', '.').toDoubleOrNull()
                if (dose == null || !dose.isFinite() || dose <= 0 || dose > 100) {
                    android.widget.Toast.makeText(this, "Enter the insulin as a number of units, up to 100.", android.widget.Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                foodLog.add(carbs = 0.0, note = note.text.toString(), photo = null, insulin = dose,
                    insulinKind = if (kind.checkedRadioButtonId == kind.getChildAt(1).id) InsulinKind.BASAL else InsulinKind.BOLUS)
                render(repository.state())
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** A tap on the list: a meal opens with its photo and numbers, to be corrected or removed; a dose of insulin is only removed; what a source reported stays as it is. */
    private fun openLogged(row: LogRow) {
        val entry = row.logged ?: return android.widget.Toast.makeText(this, "This came from ${row.what.substringAfterLast(" · ")}. Change it there.", android.widget.Toast.LENGTH_SHORT).show()
        if (entry.isMeal) return showMeal(entry)
        val dose = "${if (entry.insulinKind == InsulinKind.BASAL) "Basal" else "Bolus"} ${formatAmount(entry.insulin, 2)} U"
        AlertDialog.Builder(this)
            .setTitle("Remove ${SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(entry.timeMillis))}  ·  $dose?")
            .setPositiveButton("Remove") { _, _ ->
                foodLog.remove(entry.timeMillis)
                render(repository.state())
            }
            .setNegativeButton("Keep", null)
            .show()
    }

    private fun loadPhoto(name: String) = foodLog.photoFile(name)?.let { BitmapFactory.decodeFile(it.path) }

    // ---------------------------------------------------------------- connect, model, watch

    private fun buildConnect(connect: LinearLayout, s: PhoneSettings) {
        connect.addView(sectionTitle("Connect"))
        connectMenu = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also(connect::addView)
        connectSensor = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }.also(connect::addView)
        connectPump = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }.also(connect::addView)
        sensorLamp = lampChoice(connectMenu, "Sensor", "Choose and configure the glucose source.") { showConnectPage("sensor") }
        pumpLamp = lampChoice(connectMenu, "Pump", "Insulin sources, pump sign-in and device dates.") { showConnectPage("pump") }
        watchLamp = lampChoice(connectMenu, "Watch", "Pair, sync and manage communication with GlucoWatch.") { showSection(3) }
        foodLamp = lampChoice(connectMenu, "Food photos", "Meal estimates from a photo: a model on this phone, or a key for an online service.") { showConnectPage("food") }
        menuChoice(connectMenu, "Meal profile", "Where you write down carbs, and how a meal written in two places is counted.") { startActivity(Intent(this, MealProfileActivity::class.java)) }
        connectFood = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }.also(connect::addView)
        connectFood.addView(foodCard(s))
        // A fresh install has no source: nothing is ticked, so tapping "Demo data" is a real choice (D23).
        // Nocturne is listed after Nightscout as a choice of its own; underneath it is a Nightscout site.
        source = radios(LinkSource.entries.flatMap { of ->
            val entry = of.name to if (of == LinkSource.SHARE) "Dexcom" else PhoneSettings(source = of).sourceLabel
            if (of == LinkSource.NIGHTSCOUT) listOf(entry, NOCTURNE to "Nocturne") else listOf(entry)
        }, if (!s.connected) "" else if (s.source == LinkSource.NIGHTSCOUT && s.nocturne) NOCTURNE else s.source.name)
        dexcomNotifications = CheckBox(this).apply {
            text = "Use G6 notifications instead of Dexcom Share"
            setTextColor(Brand.TEXT)
            buttonTintList = android.content.res.ColorStateList.valueOf(Brand.TEXT)
            isChecked = s.dexcomNotifications
            setOnCheckedChangeListener { _, _ -> updateVisibility() }
        }
        notificationAccess = Button(this).apply {
            Brand.style(this, false)
            setOnClickListener {
                startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }
        notificationFields = listOf(
            hint("Reads the official G6 app's ongoing Quick Glance notification on this phone. Enable Quick Glance in G6, allow notification access below, then come back: the phone saves and tests on leaving this page. No Dexcom login or internet is needed for glucose. New readings can take five minutes to arrive."),
            hint("Android grants access to notifications from all apps; GlucoPhone only processes G6. It stores glucose locally and shares it with your paired watch. Choose Phone app as the watch's source. History starts here; notification times may differ from sensor times."),
            notificationAccess,
        )
        username = field("Dexcom username / email", s.username, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        password = field("Password", s.password, InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val showPassword = passwordToggle(password, "Show password")
        region = radios(Region.entries.map { it.name to it.label }, s.region.name)
        nightscoutUrl = field("https://your-site.example", s.nightscoutUrl, InputType.TYPE_TEXT_VARIATION_URI)
        nightscoutToken = field("optional", s.nightscoutToken, InputType.TYPE_TEXT_VARIATION_PASSWORD)
        nightscoutApi = radios(NightscoutApi.entries.map { it.name to it.label }, s.nightscoutApi.name)
        carelinkStatus = hint("")
        carelinkCountry = field("Two-letter country, e.g. DE", PhoneCareLinkStore(this).load()?.country ?: s.carelinkCountry, InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
        carelinkUsername = field("CareLink Personal username", s.carelinkUsername, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        carelinkPassword = field("password", s.carelinkPassword, InputType.TYPE_TEXT_VARIATION_PASSWORD)
        // Never in the screen's saved state, which Android keeps outside the settings.
        carelinkPassword.isSaveEnabled = false
        PhoneSettings.THERAPY_SOURCES.forEach { of ->
            therapySources[of] = CheckBox(this).apply {
                text = s.label(of); setTextColor(Brand.TEXT); isChecked = of in s.alsoFrom
                buttonTintList = android.content.res.ColorStateList.valueOf(Brand.TEXT)
                setOnCheckedChangeListener { _, _ -> if (::carelinkFields.isInitialized) updateVisibility() }
            }
        }
        unit = radios(GlucoseUnit.entries.map { it.name to it.label }, s.unit.name)
        latestDevice = radios(LatestDevice.entries.map { it.name to it.label }, s.latestDevice?.name.orEmpty())
        deviceSince = field("yyyy-MM-dd", s.latestDeviceSince?.toString().orEmpty(), 0)
        result = TextView(this).apply { textSize = 14f; setTextColor(Brand.TEXT); setPadding(0, dp(10), 0, 0) }

        shareFields = listOf(label("Account"), username, password, showPassword, label("Region"), region,
            hint("Share must be on in the Dexcom app, with at least one follower."))
        nocturneLink = field("Share link or your Nocturne address", if (s.nocturne) s.nightscoutUrl else "", InputType.TYPE_TEXT_VARIATION_URI)
        nocturneToken = field("optional", if (s.nocturne) s.nightscoutToken else "", InputType.TYPE_TEXT_VARIATION_PASSWORD)
        nocturneFields = listOf(
            label("Nocturne"), nocturneLink,
            hint("Paste a share link (…share.nocturne…), which anyone may read, or your own Nocturne address. " +
                "The link that creates a Nocturne account holds no glucose: open it in a browser first."),
            label("Access token, for your own address"), nocturneToken,
            hint("Not needed for a share link. A token with the readable role is safest."),
        )
        nightscoutFields = listOf(
            label("Nightscout address"), nightscoutUrl,
            label("Token or API secret"), nightscoutToken, hint("A token with the readable role is safer. v3 needs a token."),
            label("API"), nightscoutApi,
        )
        carelinkFields = listOf(
            label("CareLink account"), carelinkStatus, label("CareLink account country"), carelinkCountry,
            Button(this).apply {
                text = "Sign in to CareLink"; Brand.style(this, true)
                setOnClickListener {
                    startActivity(Intent(this@MainActivity, CareLinkSignInActivity::class.java)
                        .putExtra("country", carelinkCountry.text.toString().trim().uppercase()))
                }
            },
            hint(
                if (BuildConfig.DEBUG && BuildConfig.DEV_CARELINK_PASSWORD.isNotEmpty())
                    "This debug build fills the CareLink username and password on Medtronic's page. Solve the captcha there. The country selects the account's regional login server."
                else
                    "For this connection you type your CareLink login on Medtronic's own page. The country selects your account's regional login server. Sign in with a care partner account linked to the patient. To share the combined chart, choose Phone app on the watch.",
            ),
        )
        configUrl = field("https://your-site.example/config.yaml", "", InputType.TYPE_TEXT_VARIATION_URI)
        configUrl.isSaveEnabled = false
        configStatus = hint("")
        connectMenu.addView(card().apply {
            addView(cardTitle("Import configuration"))
            addView(hint("Set up sources and prediction from a .env or YAML file. A model address downloads and selects its ONNX model automatically. Omitted settings keep their current values."))
            addView(Button(this@MainActivity).apply {
                text = "Upload .env / YAML"; Brand.style(this, true)
                setOnClickListener {
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                    }, REQUEST_CONFIG)
                }
            })
            addView(label("Configuration URL")); addView(configUrl)
            addView(Button(this@MainActivity).apply {
                text = "Import from URL"; Brand.style(this, false)
                setOnClickListener {
                    val address = configUrl.text.toString()
                    importConfiguration { PhoneConfigurationImport(this@MainActivity).url(address) }
                }
            })
            addView(configStatus)
        })
        connectSensor.addView(card().apply {
            addView(cardTitle("Glucose source"))
            addView(hint("Choose a source. Your login stays in private app storage."))
            addView(source)
            addView(dexcomNotifications)
            notificationFields.forEach(::addView)
            shareFields.forEach(::addView)
            nightscoutFields.forEach(::addView)
            nocturneFields.forEach(::addView)
            addView(label("Units")); addView(unit)
            addView(Button(this@MainActivity).apply { text = "Test again"; Brand.style(this, false); setOnClickListener { saveAndTest(force = true) } })
        })
        connectPump.addView(card().apply {
            addView(cardTitle("Pump connection"))
            addView(label("Additional insulin sources"))
            addView(hint("For example: Dexcom for glucose, CareLink for pump insulin. Basal, bolus and carbs appear on the same timeline."))
            therapySources.values.forEach(::addView)
            carelinkFields.forEach(::addView)
            addView(label("CareLink login for reports (optional)")); addView(carelinkUsername); addView(carelinkPassword)
            addView(passwordToggle(carelinkPassword, "Show CareLink password"))
            addView(hint("The login of CareLink Personal, the patient's own account. It is filled in on CareLink's sign-in when you download a report; you still solve the captcha and press Sign in. It stays in this phone's private storage and is never sent to the watch. It is saved when you leave this page. Empty both to remove it. Reports on this phone are for one person: after a change of the name you are asked whether it is still the same one."))
            addView(label("Latest device"))
            addView(hint("Combined exports start on this day unless you allow incomplete data. Sensor-only or pump-only exports can use earlier dates."))
            addView(latestDevice)
            addView(label("Device start date")); addView(deviceSince)
            addView(Button(this@MainActivity).apply { text = "Test again"; Brand.style(this, false); setOnClickListener { saveAndTest(force = true) } })
            addView(Button(this@MainActivity).apply { text = "Shared Nightscout connection settings"; Brand.style(this, false); setOnClickListener { showConnectPage("sensor") } })
        })
        connect.addView(result)
    }

    private fun buildModel(model: LinearLayout, s: PhoneSettings) {
        predictor = radios(Predictors.all.map { it.id to glucowatch.core.ForecastReviewer.chartName(it.displayName) } +
            (OnnxPredictor.ID to "Imported ONNX"), s.predictorId)
        val lengths = glucowatch.core.ForecastLength.choices
        forecastLength = radios(lengths.map { it.toString() to glucowatch.core.ForecastLength.label(it) },
            (s.forecastMinutes.takeIf { it in lengths } ?: glucowatch.core.ForecastLength.MODEL).toString())
        modelInput = field("owner/model or Hugging Face link", s.modelAddress, InputType.TYPE_TEXT_VARIATION_URI)
        modelToken = field("Optional access token", s.huggingFaceToken, InputType.TYPE_TEXT_VARIATION_PASSWORD)
        otherModelToken = field("Optional access token", s.otherModelToken, InputType.TYPE_TEXT_VARIATION_PASSWORD)
        listOf(modelToken, otherModelToken).forEach {
            it.textSize = 16f; it.typeface = Typeface.DEFAULT
            it.isSaveEnabled = false
            it.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        modelFiles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ownFiles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        modelStatus = hint("")
        modelForecastNote = hint("")
        modelProgressText = hint("").apply { visibility = View.GONE }
        modelProgress = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(Brand.TEXT)
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Brand.TEXT)
        }
        model.addView(defaultCard(today = false))
        model.addView(card().apply {
            addView(cardTitle("Glucose prediction"))
            addView(hint("Choose a built-in forecast (Linear trend is a simple straight line) or an imported ONNX model. Paired watches can use this forecast by selecting Phone app model."))
            addView(predictor)
            addView(label("Forecast length"))
            addView(forecastLength)
            addView(modelForecastNote)
        })
        modelMenu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(actionRow(R.drawable.ic_model, "GlucoseDao organization", Brand.TEXT) { showCatalog() })
            addView(actionRow(R.drawable.ic_model, "Import another model", Brand.TEXT) { showOwn() })
        }
        catalogPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(label("GlucoseDao access token (optional)"))
            addView(modelToken)
            addView(hint("Uses your existing HF token. Leave blank for public models. Change it, then refresh the list."))
            addView(Button(this@MainActivity).apply {
                text = "Refresh models"; Brand.style(this, false)
                setOnClickListener { listGlucoseDao() }
            })
            addView(modelFiles)
        }
        ownPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(label("Model address")); addView(modelInput)
            addView(label("Repository access token (optional)")); addView(otherModelToken)
            addView(hint("Separate from your GlucoseDao token. Leave blank for public repositories. Tokens stay in private phone storage and are sent only to huggingface.co."))
            addView(Button(this@MainActivity).apply {
                text = "Find ONNX model"; Brand.style(this, true); setOnClickListener { findModels() }
            })
            addView(ownFiles)
            addView(Button(this@MainActivity).apply {
                text = "Import downloaded ONNX file"; Brand.style(this, false); setOnClickListener { chooseModelFile() }
            })
            addView(hint("Repository downloads also import the model and its metadata/scalers. Local imports need no token."))
        }
        importCard = card().apply {
            addView(cardTitle("Imported ONNX"))
            addView(modelMenu); addView(catalogPanel); addView(ownPanel)
            addView(modelStatus)
            addView(modelProgressText); addView(modelProgress)
            removeButton = Button(this@MainActivity).apply {
                text = "Remove imported model"; Brand.style(this, false); setOnClickListener { removeModel() }
            }
            addView(removeButton)
        }
        model.addView(importCard)
        menuChoice(model, "Food estimates from a photo", "Its key is set under Connect → Food photos.") { showConnectPage("food") }
        predictor.setOnCheckedChangeListener { _, _ -> saveModelChoice() }
        // A tap on the one already checked is a pick too: it ends the automatic model setup, which would replace it.
        for (i in 0 until predictor.childCount) predictor.getChildAt(i).let { radio ->
            if (radio.tag != OnnxPredictor.ID) radio.setOnClickListener {
                if (store.load().automaticModel) modelStore.choosing { store.save(store.load().copy(automaticModel = false)) }
            }
        }
        forecastLength.setOnCheckedChangeListener { _, _ ->
            store.save(store.load().copy(forecastMinutes = selected(forecastLength).toInt()))
            render(repository.state())
        }
        importCard.visibility = if (s.predictorId == OnnxPredictor.ID) View.VISIBLE else View.GONE
        ModelImportProgress.listener = { progress -> runOnUiThread {
            showModelProgress(progress)
            if (progress == null) defaultSetupEnded()
            refreshDefaultCards()
        } }
        showModelProgress(ModelImportProgress.current)
        refreshDefaultCards()
    }

    // ---------------------------------------------------------------- our own model, in one tap

    /** One offer of our own forecast model: Today and the Model tab each show one, driven together. */
    private class DefaultCard(val root: View, val about: TextView, val status: TextView, val bar: android.widget.ProgressBar,
        val action: Button, val later: Button?)

    private val defaultCards = mutableListOf<DefaultCard>()
    private val defaultName = HuggingFaceModel.DEFAULT_GLUCOSE_DAO_NAME
    private val defaultSize = "${(HuggingFaceModel.DEFAULT_GLUCOSE_DAO_BYTES + 524_288) / 1_048_576} MB"

    /**
     * "Use our forecast model": one tap downloads KronLSTM, checks it and makes it the forecast. Shown while the
     * forecast is Linear trend or no model is on the phone; on [today] it can be put aside.
     */
    private fun defaultCard(today: Boolean): View {
        val about = hint("")
        val status = hint("")
        val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(Brand.TEXT)
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Brand.TEXT)
        }
        val action = Button(this).apply {
            Brand.style(this, true)
            setOnClickListener {
                if (modelStore.defaultRunning) modelStore.stopDefault()
                else if (!modelInstalling) { modelLookup?.cancel(); modelStore.startDefault() }
                refreshDefaultCards()
            }
        }
        val later = if (today) Button(this).apply {
            text = "Not now"; Brand.style(this, false)
            setOnClickListener { modelStore.defaultOfferLater = true; refreshDefaultCards() }
        } else null
        val root = card().apply {
            addView(cardTitle("Use our forecast model"))
            addView(about)
            addView(status); addView(bar)
            addView(LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(action, weight())
                later?.let { addView(it) }
            })
            (layoutParams as LinearLayout.LayoutParams).topMargin = if (today) dp(4) else 0
        }
        defaultCards += DefaultCard(root, about, status, bar, action, later)
        return root
    }

    /** Whether our model is offered: the forecast is a built-in one, or the chosen imported model is missing. */
    private fun defaultOffered(): Boolean {
        if (modelStore.defaultRunning) return true
        val selected = store.load().predictorId
        return when {
            selected == OnnxPredictor.ID && modelStore.available -> false
            // Another model is on the phone and the person went back to the line: theirs to choose on the Model tab.
            modelStore.available && !modelStore.defaultInstalled -> false
            else -> true
        }
    }

    private fun refreshDefaultCards() {
        val offered = defaultOffered()
        val running = modelStore.defaultRunning
        val staged = modelStore.defaultStagedBytes
        val megabytes = glucowatch.core.ModelProgress::megabytes
        // What draws the forecast until then: the chosen built-in one, or Koopman while a chosen model is missing.
        val meanwhile = Predictors.byId(store.load().predictorId).let {
            if (it.id == glucowatch.core.LinearTrendPredictor.ID) "Linear trend, a simple straight line" else it.displayName
        }
        defaultCards.forEach { card ->
            card.about.text = "$defaultName ($defaultSize) is GlucoseDao's glucose forecast. It runs on this phone. " +
                "Until it is set up, the forecast is $meanwhile."
            card.root.visibility = if (offered && (running || card.later == null || !modelStore.defaultOfferLater)) View.VISIBLE else View.GONE
            card.bar.visibility = if (running) View.VISIBLE else View.GONE
            card.later?.visibility = if (running) View.GONE else View.VISIBLE
            card.action.text = when {
                running -> "Cancel"
                modelStore.defaultInstalled -> "Use $defaultName"
                modelStore.defaultSetupProblem != null -> "Try again"
                staged >= HuggingFaceModel.DEFAULT_GLUCOSE_DAO_BYTES -> "Check and use"
                staged > 0 -> "Resume download"
                else -> "Download and use"
            }
            // While it runs, the line under the text is the progress report's (showModelProgress).
            if (!running) {
                card.status.text = modelStore.defaultSetupProblem ?: when {
                    modelStore.defaultInstalled -> "It is already on this phone."
                    staged >= HuggingFaceModel.DEFAULT_GLUCOSE_DAO_BYTES -> "Downloaded. Its check on this phone was stopped."
                    staged > 0 -> "Stopped at ${megabytes(staged)} of ${megabytes(HuggingFaceModel.DEFAULT_GLUCOSE_DAO_BYTES)} MB. It goes on from there."
                    else -> ""
                }
                card.status.visibility = if (card.status.text.isEmpty()) View.GONE else View.VISIBLE
            } else card.status.visibility = View.VISIBLE
        }
    }

    /** A setup ended, in any way: the screen follows what it left chosen. */
    private fun defaultSetupEnded() {
        val settings = store.load()
        if (settings.predictorId == OnnxPredictor.ID && modelStore.available && selected(predictor) != OnnxPredictor.ID) {
            checkRadio(predictor, OnnxPredictor.ID)
            updateModelStatus()
        }
        render(repository.state())
    }

    /** The texts and bars that show a model's progress now: the offer's while our own model is set up. */
    private fun progressTargets(): List<Pair<TextView, android.widget.ProgressBar>> =
        if (modelStore.defaultRunning) defaultCards.map { it.status to it.bar } else listOf(modelProgressText to modelProgress)

    /** A bar that moves while a model file comes down, and sweeps while its size is unknown or it is checked. */
    private fun showModelProgress(progress: glucowatch.core.ModelProgress?) {
        val own = !modelStore.defaultRunning
        val shown = if (progress == null || !own) View.GONE else View.VISIBLE
        modelProgress.visibility = shown; modelProgressText.visibility = shown
        if (progress?.stage != glucowatch.core.ModelProgress.Stage.CHECKING) { checkingTicker?.cancel(); checkingTicker = null }
        if (progress == null) return
        if (progress.stage == glucowatch.core.ModelProgress.Stage.CHECKING) {
            // Loading and test-running a graph gives no count to show, and on a phone it can take minutes. The bar
            // is an estimate paced by the model's size: it slows as it goes and never passes 99 % until it is done.
            if (checkingTicker?.isActive != true) {
                val began = System.currentTimeMillis()
                val pace = 60_000.0 + 3_000.0 * (progress.bytes / 1_048_576.0)
                checkingTicker = scope.launch {
                    while (true) {
                        val spent = System.currentTimeMillis() - began
                        val share = 0.99 * (1 - kotlin.math.exp(-spent / pace))
                        progressTargets().forEach { (text, bar) ->
                            bar.isIndeterminate = false
                            bar.progress = (share * 1000).toInt()
                            text.text = "${progress.label}: ${(share * 100).toInt()} % (an estimate), " +
                                "${spent / 60_000} min ${spent / 1000 % 60} s so far. This can take a few minutes; " +
                                "the other tabs work meanwhile."
                        }
                        delay(1_000)
                    }
                }
            }
            return
        }
        val fraction = progress.fraction
        progressTargets().forEach { (text, bar) ->
            text.text = progress.label
            bar.isIndeterminate = fraction == null
            if (fraction != null) bar.progress = (fraction * 1000).toInt()
        }
    }

    private var checkingTicker: Job? = null

    // ---------------------------------------------------------------- GlucoseDao's food models (RM28)

    /** GlucoseDao's food models as the Hub listed them last; asked again at most once an hour. */
    private var hubFoods: List<glucowatch.core.food.HubFoodModel>? = null
    private var hubFoodsAt = 0L
    private var hubFoodProblem = ""
    private var hubFoodLookup: Job? = null
    /** The one food model coming down, what its line says, and how far it is (0 to 1, or null). */
    private var foodDownload: Job? = null
    private var foodDownloadRepo = ""
    private var foodDownloadWords = ""
    private var foodDownloadShare: Float? = null
    /** The repository whose download failed last, and why. */
    private var foodDownloadProblem: Pair<String, String>? = null
    /** Every "Estimates from" list on screen: each is drawn again when the list or a download moves. */
    private val foodLists = mutableSetOf<() -> Unit>()

    /** The lines of "Estimates from" as they stand now. */
    private fun foodChoices(): List<glucowatch.core.food.FoodChoice> {
        val service = store.load().foodService
        val known = hubFoods ?: anyModels.hubFoodKept().also { hubFoods = it }
        return glucowatch.core.food.FoodChoice.rows(anyModels.foodOnPhone(), known,
            if (service.ready) glucowatch.core.food.FoodSource.online(service.host, service.model) else null)
    }

    private fun refreshHubFoods() {
        if (hubFoodLookup?.isActive == true || (hubFoodsAt != 0L && System.currentTimeMillis() - hubFoodsAt < 3_600_000)) return
        hubFoodLookup = scope.launch {
            try {
                hubFoods = anyModels.hubFood(); hubFoodsAt = System.currentTimeMillis(); hubFoodProblem = ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { hubFoodProblem = "GlucoseDao's food models could not be listed: ${e.message ?: "no answer from huggingface.co"}" }
            // The lookup is over before the lists are drawn, so none of them still says it is looking.
            hubFoodLookup = null
            foodLists.toList().forEach { it() }
        }
        foodLists.toList().forEach { it() }
    }

    /** One published food model, downloaded and checked; the lists on screen follow it line by line. */
    private fun downloadFood(repo: String) {
        if (foodDownload?.isActive == true) return
        foodDownloadRepo = repo; foodDownloadWords = "Starting…"; foodDownloadShare = null; foodDownloadProblem = null
        fun redraw() = foodLists.toList().forEach { it() }
        foodDownload = scope.launch {
            var last = 0L
            try {
                anyModels.addFromHub(repo) { progress ->
                    // The line moves every second and a half: often enough to see it is alive, seldom enough that the
                    // screen stands still in between, for a screen reader and for the life test.
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (progress.stage == glucowatch.core.ModelProgress.Stage.DOWNLOADING && progress.bytes != progress.total && now - last < 1_500) return@addFromHub
                    last = now
                    runOnUiThread {
                        if (foodDownloadRepo != repo) return@runOnUiThread
                        foodDownloadWords = when (progress.stage) {
                            glucowatch.core.ModelProgress.Stage.LISTING -> "Looking the model up…"
                            glucowatch.core.ModelProgress.Stage.CHECKING -> "Checking it on this phone…"
                            glucowatch.core.ModelProgress.Stage.DOWNLOADING -> if (progress.part == "anymodel.json") "Reading its description…" else
                                "Downloading: ${glucowatch.core.ModelProgress.megabytes(progress.bytes)}" + (progress.total?.takeIf { it > 0 }?.let { " of ${glucowatch.core.ModelProgress.megabytes(it)} MB" } ?: " MB")
                        }
                        foodDownloadShare = if (progress.part == "anymodel.json") null else progress.fraction
                        redraw()
                    }
                }
            } catch (e: CancellationException) {
                foodDownloadRepo = ""; redraw(); throw e
            } catch (e: Throwable) {
                foodDownloadProblem = repo to (e.message ?: "The download failed")
            }
            foodDownloadRepo = ""
            redraw()
        }
        redraw()
    }

    /**
     * "Estimates from": the food models on this phone and the online service, one of them ticked, then
     * GlucoseDao's models that are not on the phone, each with its size; a tap downloads one, its line shows
     * how far it is, and once checked it is ticked. [chosen] says which line is ticked; [pick] is told a new one.
     */
    private fun foodModelList(chosen: (List<glucowatch.core.food.FoodChoice>) -> String?, pick: (String) -> Unit): LinearLayout {
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "foodModels" }
        // The model this list asked for: ticked here when it arrives, wherever else it is also shown.
        var awaited = ""
        fun line(words: String, color: Int = Brand.MUTED, size: Float = 13f) = TextView(this).apply { text = words; textSize = size; setTextColor(color); setPadding(0, dp(4), 0, dp(4)) }
        lateinit var draw: () -> Unit
        draw = {
            var rows = foodChoices()
            rows.firstOrNull { it.state == glucowatch.core.food.FoodChoice.State.PHONE && it.repo.isNotEmpty() && it.repo == awaited }?.let { arrived ->
                awaited = ""
                pick(arrived.key)
                rows = foodChoices()
            }
            val ticked = chosen(rows)
            list.removeAllViews()
            rows.filter { it.usable }.forEach { row ->
                list.addView(RadioButton(this).apply {
                    text = "${row.name} · ${row.detail}"; setTextColor(Brand.TEXT); textSize = 15f; isChecked = row.key == ticked; minHeight = dp(44)
                    setOnClickListener { if (row.key != ticked) pick(row.key); draw() }
                })
            }
            val published = rows.filter { !it.usable }
            if (published.isNotEmpty()) list.addView(line("From GlucoseDao, to run on this phone:").apply { setPadding(0, dp(10), 0, dp(2)) })
            published.forEach { row ->
                val coming = foodDownloadRepo == row.repo
                val failed = foodDownloadProblem?.takeIf { it.first == row.repo }?.second
                val can = row.state == glucowatch.core.food.FoodChoice.State.DOWNLOAD
                list.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)); minimumHeight = dp(48)
                    background = rounded(Brand.ROW, 12)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                    addView(TextView(this@MainActivity).apply { text = if (can) "↓ ${row.name}" else row.name; textSize = 15f; setTextColor(if (can) Brand.TEXT else Brand.MUTED) })
                    when {
                        coming -> {
                            addView(line(foodDownloadWords, Brand.TEXT))
                            // A bar of two plain views: it stands still between two reports, so the screen can be read by a script.
                            val share = foodDownloadShare
                            if (share != null) addView(LinearLayout(this@MainActivity).apply {
                                addView(View(this@MainActivity).apply { setBackgroundColor(Brand.TEXT) }, LinearLayout.LayoutParams(0, dp(4), share.coerceIn(0.001f, 1f)))
                                addView(View(this@MainActivity).apply { setBackgroundColor(Brand.MUTED); alpha = 0.35f }, LinearLayout.LayoutParams(0, dp(4), (1f - share).coerceIn(0.001f, 1f)))
                                contentDescription = "${(share * 100).toInt()} percent downloaded"
                            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(2); bottomMargin = dp(4) })
                            addView(line("Tap to stop"))
                        }
                        failed != null -> addView(line("⚠ $failed Tap to try again.", Brand.TEXT))
                        else -> addView(line(row.detail))
                    }
                    if (can) {
                        isClickable = true; isFocusable = true
                        contentDescription = if (coming) "${row.name}: $foodDownloadWords. Tap to stop" else "${row.name}, ${row.detail}"
                        setOnClickListener {
                            if (coming) { awaited = ""; foodDownload?.cancel() }
                            else if (foodDownload?.isActive == true) android.widget.Toast.makeText(this@MainActivity, "One download at a time: the other model is still coming.", android.widget.Toast.LENGTH_SHORT).show()
                            else { awaited = row.repo; downloadFood(row.repo) }
                        }
                    }
                })
            }
            when {
                rows.isEmpty() && hubFoodLookup?.isActive == true -> list.addView(line("Looking for GlucoseDao's food models…"))
                rows.isEmpty() && hubFoodProblem.isEmpty() -> list.addView(line("No food model yet."))
            }
            if (published.isEmpty() && hubFoodProblem.isNotEmpty()) list.addView(line("⚠ $hubFoodProblem"))
        }
        list.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { foodLists += draw; draw() }
            override fun onViewDetachedFromWindow(v: View) { foodLists -= draw }
        })
        draw()
        return list
    }

    /**
     * Where a meal photo may be sent for an estimate of its carbohydrates, fat and weight. Off until a key is
     * in: with none, the meal dialog's button only points here.
     */
    private fun foodCard(s: PhoneSettings): View {
        val url = field("Service address", s.foodUrl, InputType.TYPE_TEXT_VARIATION_URI)
        val key = field("Key", s.foodKey, InputType.TYPE_TEXT_VARIATION_PASSWORD).apply {
            textSize = 16f; typeface = Typeface.DEFAULT; isSaveEnabled = false; importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        val name = field("Model", s.foodModel, InputType.TYPE_TEXT_VARIATION_URI)
        val saved = hint(if (s.foodKey.isBlank()) "No key yet: meal photos stay on this phone." else "A key is set. A photo is sent only when you tap Estimate on a meal. Changes are saved and tested as you type.")
        return card().apply {
            addView(cardTitle("Food estimates from a photo"))
            addView(hint("A model fills in a meal's carbohydrates, fat and weight from its photo, for you to correct. " +
                "It can run on this phone, or at an online service with a key."))
            addView(label("Estimates from"))
            addView(hint("A model on this phone reads one photo, and the photo stays here. Tap one of GlucoseDao's to download it; the one ticked estimates your meals."))
            addView(foodModelList({ rows -> glucowatch.core.food.FoodChoice.default(rows, anyModels.foodChoice) }) { key -> anyModels.foodChoice = key; updateLamps() })
            addView(label("Online service"))
            addView(hint("A photo goes to the service below only when you tap Estimate on a meal, and the service can read your note and several photos."))
            addView(hint("To turn it on you need a key: a long password that lets the app use the service on your account. " +
                "At openrouter.ai, make an account, add a little credit and create a key, then paste it here. One estimate costs a small fraction of a cent, charged to that account."))
            addView(label("Key")); addView(key)
            addView(label("Advanced: service address. OpenRouter, your own server running open-source models (Ollama, llama.cpp, vLLM), or any service with the same chat format")); addView(url)
            addView(label("Advanced: model (must take pictures). Several, separated by commas, can be compared on a meal; the first estimates")); addView(name)
            // Saved and tested on its own a moment after the typing stops; the lamp on Connect says the result.
            fun saveFood(quietly: Boolean) {
                val address = url.text.toString().trim().ifBlank { glucowatch.core.food.FoodService.DEFAULT_URL }
                if (!address.startsWith("https://") && !address.startsWith("http://")) { saved.text = "The address starts with https://"; return }
                store.save(store.load().copy(foodUrl = address, foodKey = key.text.toString().trim(),
                    foodModel = name.text.toString().trim().trim(',').trim().ifBlank { glucowatch.core.food.FoodService.DEFAULT_MODEL }))
                val now = store.load().foodService
                // The online line of every "Estimates from" list follows the key.
                foodLists.toList().forEach { it() }
                if (now.key.isBlank()) { saved.text = "No key: meal photos stay on this phone, without estimates."; updateLamps(); return }
                saved.text = "Checking the key…"
                foodTest?.cancel()
                foodTest = scope.launch {
                    val problem = withContext(Dispatchers.IO) { runCatching { glucowatch.core.food.FoodEstimator(now).check() }.getOrElse { it.message ?: "The test failed" } }
                    rememberFoodCheck(now, problem)
                    saved.text = if (problem == null) "${now.host} takes the key; estimates come from ${now.model}." else "⚠ $problem"
                    if (problem != null) android.widget.Toast.makeText(this@MainActivity, "Food photos: $problem", android.widget.Toast.LENGTH_LONG).show()
                    else if (!quietly) android.widget.Toast.makeText(this@MainActivity, "${now.host} takes the key", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            val watcher = object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) {
                    foodTyping?.cancel()
                    foodTyping = scope.launch { delay(1_500); saveFood(quietly = true) }
                }
            }
            listOf(key, url, name).forEach { it.addTextChangedListener(watcher) }
            addView(Button(this@MainActivity).apply {
                text = "Test again"; tag = "testFood"; Brand.style(this, false)
                setOnClickListener { foodTyping?.cancel(); saveFood(quietly = false) }
            })
            addView(saved)
            addView(hint("The default is OpenRouter (openrouter.ai), where you make a key, with a small open model. The key stays in this phone's private storage."))
        }
    }

    private fun buildWatch(watch: LinearLayout) {
        watchList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pairButton = Button(this).apply { text = "Pair a watch"; Brand.style(this, true); setOnClickListener { startPairing() } }
        pairingText = TextView(this).apply { textSize = 14f; setTextColor(Brand.TEXT); setPadding(0, dp(8), 0, 0) }
        pairingCode = TextView(this).apply {
            textSize = 34f; gravity = Gravity.CENTER; setTextColor(Brand.TEXT); typeface = Typeface.DEFAULT_BOLD
        }
        confirmPairButton = Button(this).apply { text = "Codes match"; Brand.style(this, true); setOnClickListener { confirmPairing() } }
        pairingButtons = LinearLayout(this).apply {
            addView(confirmPairButton, weight())
            addView(Button(this@MainActivity).apply {
                text = "Cancel"; Brand.style(this, false)
                setOnClickListener { PairingWindow.close(); LinkService.update(this@MainActivity) }
            }, weight())
        }
        watch.addView(card().apply {
            addView(cardTitle("Paired watches"))
            addView(hint("Start pairing here or on your watch. The first device waits while you start the other; then confirm the matching code on both."))
            addView(watchList); addView(pairButton); addView(pairingText); addView(pairingCode); addView(pairingButtons)
        })
    }

    // ---------------------------------------------------------------- model import

    private fun showModelMenu() {
        if (modelInstalling) return
        saveModelSettings()
        modelLookup?.cancel()
        modelPage = "menu"
        modelMenu.visibility = View.VISIBLE
        catalogPanel.visibility = View.GONE
        ownPanel.visibility = View.GONE
        updateModelStatus()
    }

    private fun showCatalog() {
        if (modelInstalling) return
        modelPage = "catalog"
        modelMenu.visibility = View.GONE
        catalogPanel.visibility = View.VISIBLE
        ownPanel.visibility = View.GONE
        listGlucoseDao()
    }

    private fun showOwn() {
        if (modelInstalling) return
        modelLookup?.cancel()
        modelPage = "own"
        modelMenu.visibility = View.GONE
        catalogPanel.visibility = View.GONE
        ownPanel.visibility = View.VISIBLE
        modelStatus.text = modelStore.origin?.let { "Current model: $it" }.orEmpty()
    }

    private fun navigateModelBack(): Boolean {
        if (modelInstalling) return true
        if (sections[2].visibility != View.VISIBLE || modelPage == "menu") return false
        showModelMenu()
        return true
    }

    @Deprecated("Legacy dispatch for Android 10-12; Android 13+ uses OnBackInvokedDispatcher")
    @android.annotation.SuppressLint("GestureBackNavigation") // Modern callback is registered in onCreate.
    override fun onBackPressed() {
        if (!navigateUp()) super.onBackPressed()
    }

    private fun findModels() {
        if (modelInstalling) return
        val settings = saveModelSettings()
        val typed = settings.modelAddress
        ownFiles.removeAllViews()
        if (typed.isBlank()) {
            modelStatus.text = "Enter a model address first."
            return
        }
        modelStatus.text = "Looking up $typed…"
        modelLookup?.cancel()
        modelLookup = scope.launch {
            try {
                if (HuggingFaceModel.isSearch(typed)) {
                    val models = modelStore.searchHuggingFace(typed, settings.otherModelToken)
                    if (!isActive) return@launch
                    ownFiles.removeAllViews()
                    modelStatus.text = if (models.isEmpty()) "No matching models. Try another name or enter owner/model."
                        else "Choose a repository to find its ONNX files."
                    models.forEach { model ->
                        ownFiles.addView(actionRow(R.drawable.ic_model, model.repo, Brand.TEXT) { findRepo(model.repo, ownFiles) })
                    }
                } else {
                    val listing = modelStore.listHuggingFace(typed, settings.otherModelToken)
                    if (isActive) showFiles(ownFiles, listing)
                }
            } catch (error: Exception) {
                if (isActive) {
                    modelStatus.text = error.message ?: "Could not find that model"
                }
            }
        }
    }

    private fun listGlucoseDao() {
        if (modelInstalling) return
        val settings = saveModelSettings()
        val known = HuggingFaceModel.glucoseDaoChoices()
        showGlucoseDao(known)
        modelStatus.text = "With an access token, KronLSTM R.80 is the default. Tap another model to choose it."
        modelLookup?.cancel()
        modelLookup = scope.launch {
            try {
                val installedDefault = modelStore.ensureDefault()
                if (installedDefault || (modelStore.available && store.load().predictorId == OnnxPredictor.ID)) {
                    checkRadio(predictor, store.load().predictorId)
                    updateModelStatus()
                    render(repository.state())
                } else modelStore.defaultProblem?.let { modelStatus.text = it }
                val live = modelStore.listOrganization("GlucoseDao", settings.huggingFaceToken)
                if (!isActive || live.isEmpty()) return@launch
                showGlucoseDao(known + live.filter { it.repo !in known.map { model -> model.repo }.toSet() })
            } catch (error: Exception) {
                if (isActive && known.isEmpty()) modelStatus.text = error.message ?: "Could not list GlucoseDao models"
            }
        }
    }

    private fun showGlucoseDao(models: List<HuggingFaceModel>) {
        modelFiles.removeAllViews()
        val counts = models.groupingBy { HuggingFaceModel.choiceLabel(it.repo) }.eachCount()
        models.forEach { model ->
            val label = HuggingFaceModel.choiceLabel(model.repo)
            val shown = if (counts[label] == 1) label else model.repo.substringAfter('/')
            modelFiles.addView(actionRow(R.drawable.ic_model, shown, Brand.TEXT) { findRepo(model.repo, modelFiles) })
        }
    }

    private fun findRepo(repo: String, target: LinearLayout) {
        if (target === ownFiles) modelInput.setText(repo)
        val settings = saveModelSettings()
        target.removeAllViews()
        modelStatus.text = "Looking up ${HuggingFaceModel.choiceLabel(repo)}…"
        modelLookup?.cancel()
        modelLookup = scope.launch {
            try {
                val listing = modelStore.listHuggingFace(repo, if (target === modelFiles) settings.huggingFaceToken else settings.otherModelToken)
                if (isActive) showFiles(target, listing)
            } catch (error: Exception) {
                if (isActive) {
                    modelStatus.text = error.message ?: "Could not find that model"
                }
            }
        }
    }

    private fun saveModelSettings(): PhoneSettings = store.load().copy(
        modelAddress = modelInput.text.toString().trim(),
        huggingFaceToken = modelToken.text.toString().trim(),
        otherModelToken = otherModelToken.text.toString().trim(),
    ).also(store::save)

    private fun showFiles(target: LinearLayout, listing: PhoneModelStore.Listing) {
        target.removeAllViews()
        modelStatus.text = "${HuggingFaceModel.choiceLabel(listing.model.repo)}: ${listing.files.size} .onnx file" +
            (if (listing.files.size == 1) "" else "s") + ". Tap one to import it."
        listing.files.take(MAX_LISTED_FILES).forEach { file ->
            target.addView(actionRow(R.drawable.ic_model, "Download & import $file", Brand.TEXT) {
                modelStatus.text = "Downloading and checking $file. Checking can take a few minutes on a phone."
                target.removeAllViews()
                val settings = saveModelSettings()
                modelImport = scope.launch { installModel { modelStore.importHuggingFace(listing.model, file, if (target === modelFiles) settings.huggingFaceToken else settings.otherModelToken) } }
            })
        }
    }

    private fun chooseModelFile() {
        if (modelInstalling) return
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/octet-stream", "application/onnx", "*/*"))
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_MODEL)
    }

    private suspend fun installModel(action: suspend () -> String) {
        if (modelInstalling) return
        // Off while the person's own import runs, so the default's setup does not start beside it.
        val automatic = store.load().automaticModel
        // The person's own import: a setup of our model still running is stopped by it.
        modelStore.choosing { store.save(store.load().copy(automaticModel = false)) }
        modelInstalling = true
        refreshDefaultCards()
        val outcome = try {
            runCatching { action() }.onFailure { if (it is CancellationException) throw it }
        } finally { modelInstalling = false }
        // A Cancel on the size question changed nothing, so a token added later still sets the default up.
        if (automatic && outcome.exceptionOrNull() is ImportDeclined) store.save(store.load().copy(automaticModel = true))
        removeButton.visibility = if (modelStore.available) View.VISIBLE else View.GONE
        if (outcome.isSuccess) {
            for (i in 0 until predictor.childCount) {
                val radio = predictor.getChildAt(i) as RadioButton
                if (radio.tag == OnnxPredictor.ID) radio.isChecked = true
            }
            store.save(store.load().copy(predictorId = OnnxPredictor.ID, automaticModel = false))
            render(repository.state())
        }
        refreshDefaultCards()
        modelStatus.text = outcome.fold(
            onSuccess = { "Ready: $it" },
            onFailure = { if (it is ImportDeclined) it.message.orEmpty() else "Could not use this model: ${it.message ?: it.javaClass.simpleName}" },
        )
    }

    private fun saveModelChoice() {
        val selected = selected(predictor)
        val imported = selected == OnnxPredictor.ID
        // Unchanged when the screen only follows a setup that just chose it; a pick by the person outdates one running.
        if (store.load().predictorId != selected)
            modelStore.choosing { store.save(store.load().copy(predictorId = selected, automaticModel = imported && !modelStore.available)) }
        val opening = imported && importCard.visibility != View.VISIBLE
        importCard.visibility = if (imported) View.VISIBLE else View.GONE
        if (!imported) { modelLookup?.cancel(); modelImport?.cancel() }
        if (opening) showModelMenu()
        refreshDefaultCards()
        render(repository.state())
    }

    private fun updateModelStatus() {
        modelStatus.text = modelStore.origin?.let { "Imported from $it" }
            ?: modelStore.defaultProblem ?: "No ONNX model imported. With a GlucoseDao access token, KronLSTM R.80 is the default."
        removeButton.visibility = if (modelStore.available) View.VISIBLE else View.GONE
    }

    private fun removeModel() {
        modelStore.choosing { modelStore.remove() }
        checkRadio(predictor, glucowatch.core.ForecastStart.BUILT_IN)
        modelStore.choosing { store.save(store.load().copy(predictorId = glucowatch.core.ForecastStart.BUILT_IN, automaticModel = false)) }
        modelFiles.removeAllViews()
        ownFiles.removeAllViews()
        updateModelStatus()
        refreshDefaultCards()
        render(repository.state())
    }

    // ---------------------------------------------------------------- lifecycle and results

    override fun onResume() {
        super.onResume()
        // The account may have changed while another screen was in front. A report being written checks this itself.
        // Files already made are that account's own and are still saved.
        historyExport?.let { if (!historyWriting && pendingArtifacts.isEmpty() && !validPlan(it)) stopChanged(it) }
    }

    override fun onStart() {
        super.onStart()
        alarmsPanel.refresh()
        PhoneAlertReceiver.schedule(this)
        updateVisibility()
        // Back on Home after leaving the app: the cursor is on now again, so the readout is the latest.
        DexcomNotificationService.rebind(this)
        foregroundRefresh = scope.launch {
            // The whole of Home is drawn again, and its forecast made again, only when what it shows changed or the
            // minute did (the reading's age is in minutes). Until 0.1.35 both ran on every pass, every five seconds
            // with G6 notifications as the source. The lamps are cheap and stay prompt.
            var shown: Pair<PhoneState, Long>? = null
            while (isActive) {
                val state = repository.refresh(maxAgeMs = 60_000)
                val minute = System.currentTimeMillis() / 60_000
                if (shown?.first != state || shown?.second != minute) {
                    // Back on Home, and each minute on it: heart rate and steps were read only once, when the app opened.
                    if (shown?.second != minute) tickHeart()
                    render(state)
                    shown = state to minute
                } else updateLamps(state)
                delay(if (store.load().usesDexcomNotifications) 5_000 else 60_000)
            }
        }
    }

    override fun onStop() {
        foregroundRefresh?.cancel()
        foregroundRefresh = null
        super.onStop()
    }

    override fun onDestroy() {
        historyDialog?.setOnDismissListener(null)
        stopExportDownloadWatch()
        PairingWindow.listener = null
        ModelImportProgress.listener = null
        scope.cancel()
        historyTempFiles.forEach { it.delete() }; historyTempFiles.clear()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Heart rate and steps ask for HRV and resting heart rate in the same dialog: that was the once.
        if (requestCode == REQUEST_HEART || requestCode == REQUEST_STEPS || requestCode == REQUEST_NIGHT) {
            getSharedPreferences("track-health", MODE_PRIVATE).edit().putBoolean("nightAsked", true).apply()
        }
        // Asked from Analysis › Last night's heart: the screen opens whatever the answer, and says what it has.
        if (requestCode == REQUEST_NIGHT) { startActivity(Intent(this, MorningDetailActivity::class.java)); return }
        if (requestCode == REQUEST_LOCK_SCREEN) { LockScreenGlucose.setEnabled(this, LockScreenGlucose.enabled(this)); return }
        if (requestCode == REQUEST_HEART) {
            if (heartOnPending) {
                heartOnPending = false
                if (heartSource.permitted()) setHeartTrack(true) else heartSwitch?.isChecked = false
            }
            refreshHeartRate(); return
        }
        if (requestCode == REQUEST_STEPS) {
            if (stepsOnPending) {
                stepsOnPending = false
                if (stepsSource.permitted()) { homeChoices.steps = true; applyHomeChoices() } else stepsSwitch?.isChecked = false
            }
            refreshSteps(); return
        }
        if (requestCode == REQUEST_CAMERA_PHOTO) {
            // Allowed: take the photo now. Refused: carbs alone are still useful.
            // A meal's editor that is still open stays as it is on a refusal; one the phone closed meanwhile is said so.
            val granted = grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (lostOpenMeal()) return
            if (granted) takeMealPhoto() else if (mealPhotoSink == null) askCarbs(null) else extraPhotoEnded()
            return
        }
        if (requestCode != REQUEST_BLUETOOTH) return
        val action = afterBluetooth
        afterBluetooth = null
        if (LinkService.hasPermission(this)) action?.invoke()
        else {
            val message = "Allow Nearby devices for GlucoPhone in the phone's app permissions, then tap Pair a watch again."
            result.text = "⚠ $message"
            pairingText.text = message
            pairingText.visibility = View.VISIBLE
        }
    }

    @Deprecated("The platform result API is enough for these two one-off imports")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_WORKOUT -> if (resultCode == RESULT_OK) data?.let(::beginWorkoutReport)
            REQUEST_HISTORY_PORTAL, REQUEST_HISTORY_PORTAL + 100 -> {
                val expectedPortal = ExportPortal.entries[(requestCode - REQUEST_HISTORY_PORTAL) / 100]
                val stored = resultCode == ExportPortalActivity.RESULT_STORED && expectedPortal == ExportPortal.CLARITY
                if (historyPortalSource != expectedPortal.source && resultCode != RESULT_OK && !stored) return
                val plan = historyInputPlan
                historyInputPlan = null; historyPortalSource = null
                if (stored) {
                    if (plan == null && restoringHistory) queuedStoredDexcom = true else (plan ?: historyExport)?.let(::useStoredDexcom)
                    return
                }
                if (resultCode != RESULT_OK) {
                    historyStatus?.text = "${expectedPortal.label} was closed before its file came."
                    renderHistory(); return
                }
                val name = data?.getStringExtra("csvFile")?.takeIf(ExportPortalActivity::validFileName) ?: return
                val file = cacheDir.resolve(name)
                // Android closed the app while the portal was open: the export is being restored, and this file is its.
                if (plan == null && restoringHistory && file.isFile) {
                    ExportDiagnostics.event(this, "download_kept_for_the_restored_export", expectedPortal, file.length()); queuedPortalFile = file; return
                }
                if (plan == null || !validPlan(plan)) { ExportDiagnostics.event(this, "download_dropped_no_export", expectedPortal); file.delete(); return }
                if (file.isFile) importPortalFile(file)
            }
            REQUEST_CONFIG -> {
                val uri = data?.data?.takeIf { resultCode == RESULT_OK } ?: return
                importConfiguration { PhoneConfigurationImport(this@MainActivity).file(uri) }
            }
            REQUEST_MODEL -> {
                val uri = data?.data?.takeIf { resultCode == RESULT_OK } ?: return
                modelStatus.text = "Checking the model. This can take a few minutes on a phone; the other tabs work meanwhile."
                val target = if (ownPanel.visibility == View.VISIBLE) ownFiles else modelFiles
                target.removeAllViews()
                modelImport = scope.launch { installModel { modelStore.importFile(uri) } }
            }
            REQUEST_MEAL_IMAGE -> {
                val uri = data?.data?.takeIf { resultCode == RESULT_OK }
                if (uri == null) { lostOpenMeal(tell = false); extraPhotoEnded() } else if (!lostOpenMeal()) mealImageChosen(uri)
            }
            REQUEST_FOOD_PHOTO -> {
                val photo = pendingPhoto
                pendingPhoto = null
                val readable = resultCode == RESULT_OK && photo != null && photo.isFile && android.graphics.BitmapFactory.Options().let {
                    it.inJustDecodeBounds = true; android.graphics.BitmapFactory.decodeFile(photo.path, it); it.outWidth > 0 && it.outHeight > 0 }
                val problem = data?.getStringExtra(PhotoCaptureActivity.EXTRA_PROBLEM)
                when {
                    // The camera screen could not take one: said, and the meal goes on without a photo.
                    resultCode != RESULT_OK && problem != null -> {
                        photo?.delete()
                        android.widget.Toast.makeText(this, "$problem. The meal can be logged without a photo.", android.widget.Toast.LENGTH_LONG).show()
                        mealPhotoReady(null)
                    }
                    // The meal being edited is gone with the rebuilt screen: nothing is said for a cancelled camera.
                    resultCode != RESULT_OK -> { lostOpenMeal(tell = false); extraPhotoEnded(); photo?.delete() }
                    readable -> mealPhotoReady(photo!!)
                    // A photo was taken and did not arrive: say so, and the meal can still be logged without it.
                    resultCode == RESULT_OK -> {
                        photo?.delete()
                        android.widget.Toast.makeText(this, "The photo did not arrive. You can add it in the meal.", android.widget.Toast.LENGTH_LONG).show()
                        mealPhotoReady(null)
                    }
                }
            }
            REQUEST_EXPORT -> {
                val file = pendingExport; choosingPlace = false
                val uri = data?.data?.takeIf { resultCode == RESULT_OK }
                if (file == null || uri == null) {
                    pendingExport = null
                    ExportDiagnostics.event(this, "save_cancelled")
                    offerSaveAgain("File not saved")
                    return
                }
                copyingTo = uri
                // Development: time for a test to close the screen during the copy.
                val pause = BuildConfig.DEBUG && intent.getBooleanExtra("debugCopyPause", false)
                PlacedCopy.begin(applicationContext.contentResolver, file, uri, if (pause) 20_000 else 0)
                finishCopy(uri, file)
            }
        }
    }

    /** The hero's heart: asks for access when it is missing, otherwise explains where it comes from. */
    private fun connectHeartRate() {
        when {
            store.load().source == LinkSource.DEMO -> startActivity(Intent(this, HealthPrivacyActivity::class.java))
            !heartSource.supported() -> AlertDialog.Builder(this)
                .setTitle("Heart rate")
                .setMessage("Health Connect heart rate is available on Android 14 and later.")
                .setPositiveButton("Close", null).show()
            !heartSource.permitted() -> if (Build.VERSION.SDK_INT >= 34)
                requestPermissions(arrayOf(HealthPermissions.READ_HEART_RATE), REQUEST_HEART)
            else -> startActivity(Intent(this, HealthPrivacyActivity::class.java))
        }
    }

    /** Adds or removes the heart-rate track on the chart; asks for access first if it is missing. */
    private fun toggleHeartTrack() {
        val demo = store.load().source == LinkSource.DEMO
        if (!demo && heartSource.supported() && !heartSource.permitted()) {
            connectHeartRate()
            return
        }
        val settings = store.load()
        store.save(settings.copy(heartTrack = !settings.heartTrack))
        chart.showHeart = !settings.heartTrack
        updateHeartRow()
    }

    private fun updateHeartRow() {
        val on = store.load().heartTrack
        heartLabel.text = if (on) "Heart rate track" else "Add heart rate track"
        heartState.text = if (on) "On" else "Off"
        heartState.setTextColor(if (on) Brand.TEXT else Brand.RED)
    }

    /**
     * Loads heart rate for the value in the hero and the chart's track. Demo data has its own,
     * so the demo shows both with no watch and no Health Connect.
     */
    private fun refreshHeartRate(restart: Boolean = true) {
        refreshSteps()
        updateHeartRow()
        val settings = store.load()
        chart.showHeart = settings.heartTrack
        val now = System.currentTimeMillis()
        if (settings.demo) {
            heartRead?.cancel()
            showHeart(DemoData.heartRate(now, HEART_HOURS))
            return
        }
        // A read still running is left to finish on the minute's tick: the first one of an install goes through 14 days.
        if (heartRead?.isActive == true) { if (restart) heartRead?.cancel() else return }
        heartReadAt = now
        heartRead = scope.launch {
            fun same() = store.load().let { it.configurationKey == settings.configurationKey && it.demo == settings.demo }
            val from = now - HEART_HOURS * 3_600_000L
            // What the phone already keeps shows at once (Livia, 2026-12-14: a red heart with no number while the read ran).
            runCatching { heartSource.saved(from) }.getOrNull()?.takeIf { it.isNotEmpty() && same() }?.let(::showHeart)
            // A read that failed keeps what is shown; only a finished one may say there is nothing.
            val read = try { heartSource.samples(from) } catch (e: CancellationException) { throw e } catch (_: Exception) { return@launch }
            if (same()) showHeart(read)
        }
    }

    /** Home's minute: the pulse's age and the lanes follow the clock, and Health Connect is asked again every five minutes. */
    private fun tickHeart() {
        if (store.load().demo || System.currentTimeMillis() - heartReadAt >= HEART_REFRESH_MS) refreshHeartRate(restart = false)
        else if (heartSamples.isNotEmpty()) showHeart(heartSamples)
    }

    /** Steps per 15 minutes for the chart's steps lane: the demo's own, Health Connect's where allowed, else the source's saved steps. */
    private fun refreshSteps() {
        val settings = store.load()
        val now = System.currentTimeMillis()
        val from = now - HEART_HOURS * 3_600_000L
        if (settings.demo) { chart.steps = DemoData.steps(now, HEART_HOURS); return }
        scope.launch {
            val bins = runCatching {
                runCatching { stepsSource.bins(from, now) }.getOrDefault(emptyList()).ifEmpty { null } ?: withContext(Dispatchers.IO) {
                    val read = PhoneTracks(this@MainActivity).source(settings, from, now).read("steps", from, now)
                    glucowatch.core.MyViewSeries.stepBins(read.rows.mapNotNull { row ->
                        row.value?.let { glucowatch.core.StepInterval(row.time, row.end ?: row.time, it) } }, from, now)
                }
            }.getOrDefault(emptyList())
            val current = store.load()
            if (current.configurationKey == settings.configurationKey && current.demo == settings.demo) chart.steps = bins
        }
    }

    private fun showHeart(samples: List<HeartSample>) {
        heartSamples = samples
        chart.heart = samples
        val summary = HeartRateSource.summarize(samples)
        // A value more than 30 minutes old is not "current"; show it greyed rather than as now.
        val fresh = summary != null && summary.ageMinutes <= 30
        heartValue.text = summary?.bpm?.toString() ?: "—"
        heartValue.setTextColor(if (fresh) Brand.TEXT else Brand.MUTED)
        heartIcon.imageTintList = android.content.res.ColorStateList.valueOf(if (fresh) Brand.HEART else Brand.MUTED)
    }

    // ---------------------------------------------------------------- rendering

    private var chartHistory = glucowatch.core.ChartHistory()
    private var chartHistoryOf: Pair<String, Int>? = null

    /**
     * What was downloaded or imported, for the holes in the chart. Read once when the app opens and again only after an import or another
     * account: a refresh, each minute, reads nothing of it.
     */
    private fun fillChartFromHistory(state: PhoneState) {
        val of = (if (state.settings.connected && !state.settings.demo) ExerciseHistoryStore(this).accountKey(state.settings) else "") to HistoryImports.revision
        if (chartHistoryOf == of) return
        if (chartHistoryOf?.first != of.first) chartHistory = glucowatch.core.ChartHistory()
        chartHistoryOf = of
        if (of.first.isEmpty()) return
        scope.launch {
            val read = try {
                withContext(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    // What the person removed stays removed, and what they logged here is drawn from the log itself.
                    val owner = PhoneTracks(this@MainActivity).owner(state.settings)
                    val removed = PhoneTracks(this@MainActivity).store.refresh().tombstones.filter { it.owner == owner }
                    val start = now - PhoneRepository.HISTORY_HOURS * 3_600_000L
                    val kept = ExerciseHistoryStore(this@MainActivity).load(state.settings, start - HistoryClock.DAY, now + 1) { row ->
                        val signal = when (row.kind) { ExportRow.KIND_GLUCOSE -> "glucose"; ExportRow.KIND_BOLUS -> "bolus"; ExportRow.KIND_MEAL -> "carbs"; else -> null }
                        signal != null && row.source != "phone_log" && removed.none { it.hides(owner, signal, row.timeMillis) }
                    }
                    glucowatch.core.ChartHistory.of(HistoryClock(this@MainActivity, start, now + 1).place(kept).filter { it.timeMillis in start..now })
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { android.util.Log.w("GlucoPhone", "The chart could not read the saved history: ${e.javaClass.simpleName}"); return@launch }
            catch (_: OutOfMemoryError) { return@launch }
            if (chartHistoryOf != of) return@launch
            chartHistory = read
            render(repository.state())
        }
    }

    private fun render(state: PhoneState) {
        updateLamps(state)
        val latest = state.latest
        val u = state.settings.unit
        val now = System.currentTimeMillis()
        fillChartFromHistory(state)
        chart.readings = chartHistory.fill(state.readings)
        chart.unit = u
        val forecastMinutes = repository.defaultForecastMinutes(state)
        val logged = foodLog.all()
        chart.food = logged.filter { it.isMeal }
        // Insulin logged on the phone joins what Nightscout reported, so a Share user has some too.
        chart.treatments = (chartHistory.fillTreatments(state.treatments) + logged.filter { it.insulin > 0 }
            .map { Treatment(it.timeMillis, insulin = it.insulin, insulinKind = it.insulinKind) }).sortedBy { it.timeMillis }
        chart.basalProfiles = state.therapy.profiles
        updateInsulinLine(state, now)
        chartUnit.text = u.label
        valueUnit.text = u.label

        logEntries = logged
        logRows = logRows(logged.filter { it.timeMillis > now - PhoneRepository.HISTORY_HOURS * 3_600_000L }, state.treatments, sourceName(state.settings))
        updateLogList(moved = false)

        if (latest == null) {
            value.text = "—"
            value.setTextColor(Brand.MUTED)
            trendArrow.text = ""
            age.text = ""
            statusPill.visibility = View.GONE
            sourceLine.text = when {
                !state.settings.connected -> "Not connected. Open Connect to choose your glucose source (Dexcom, Nightscout, CareLink), " +
                    "or pick Demo data there to try the app with made-up numbers."
                state.settings.demo -> DEMO_LABEL
                else -> "${state.settings.sourceLabel} · No glucose readings yet"
            }
            rangeValue.text = "—"
            changeValue.text = "—"
            changeNote.text = "Need 30 min history"
            changeNote.setTextColor(Brand.MUTED)
            clearForecastNumber()
        } else {
            val minutes = ((now - latest.timeMillis) / 60_000).coerceAtLeast(0)
            // Match the watch's ten-minute freshness limit.
            val stale = now - latest.timeMillis > 10 * 60_000L
            val readingColor = if (stale) Brand.MUTED else Brand.glucoseColor(latest.mgdl)
            value.text = u.format(latest.mgdl.toDouble())
            value.setTextColor(readingColor)
            trendArrow.text = if (stale) "" else latest.trend.arrow
            trendArrow.setTextColor(readingColor)
            age.text = if (minutes == 0L) "just now" else "${formatAge(minutes)} ago"
            statusPill.visibility = View.VISIBLE
            val status = when {
                stale -> "STALE"
                latest.mgdl < Brand.TARGET_LOW -> "LOW"
                latest.mgdl > Brand.TARGET_HIGH -> "HIGH"
                else -> "IN RANGE"
            }
            statusPill.text = if (state.settings.demo) "DEMO" else status
            statusPill.setTextColor(readingColor)
            statusPill.background = outline(readingColor)
            val recentDelta = state.readings.filter {
                it.timeMillis >= latest.timeMillis - glucowatch.core.GlucoseHistory.GAP_MS
            }.lastDelta()
            sourceLine.text = if (stale) "${state.settings.sourceLabel} · Last known glucose\n" +
                "${state.settings.label(state.settings.source)} has no recent glucose readings."
            // D37: no source or device named while all is well (Livia: "I don't need to know from what I am reading");
            // a problem still names it, so the person knows what to fix.
            else latest.trend.description.ifEmpty { "trend unavailable" }.replaceFirstChar { it.uppercase() } +
                (recentDelta?.let { "  ·  ${u.formatDelta(it)} in 5 min" } ?: "")
            // Every number on this screen is made up in demo mode: say so above everything else (D23).
            if (state.settings.demo) sourceLine.text = DEMO_LABEL + "\n" + sourceLine.text

            val day = state.readings.filter { it.timeMillis >= now - 24 * 3_600_000L }
            rangeValue.text = if (day.isEmpty()) "—"
                else "${100 * day.count { it.mgdl in Brand.TARGET_LOW..Brand.TARGET_HIGH } / day.size}%"
            rangeValue.setTextColor(Brand.TEXT)
            val change = glucowatch.core.GlucoseHistory.change30Minutes(state.readings, now)
            changeValue.text = change?.let { u.formatDelta(it.mgdl) } ?: "—"
            changeValue.setTextColor(Brand.TEXT)
            changeNote.text = when {
                stale -> "No recent data"
                change == null -> "Need 30 min history"
                change.hasGap -> "Gap in data"
                kotlin.math.abs(change.elapsedMillis - 30 * 60_000L) >= 60_000L -> "${change.elapsedMillis / 60_000} min apart"
                else -> u.label
            }
            changeNote.setTextColor(if (change?.hasGap == true) Brand.RED else Brand.MUTED)
        }
        modelForecastNote.text = if (state.settings.predictorId == OnnxPredictor.ID) {
            val model = modelStore.predictor() as? glucowatch.core.GlucoseDaoPredictor
            when {
                model != null -> listOfNotNull(model.displayName,
                    "Supports ${model.contract.horizonSteps * 5} min · showing ${repository.defaultForecastMinutes(state)} min",
                    if (model.contract.channels.any { it.contains("carb") }) "Inputs: glucose, basal U/h, bolus U, carbs g"
                    else "Inputs: glucose, basal U/h, bolus U (no carb channel)",
                    model.lastProblem).joinToString(" · ")
                modelStore.loading -> "Preparing imported model locally · using glucose trend while it loads"
                modelStore.loadProblem != null -> modelStore.loadProblem.orEmpty()
                modelStore.available -> "Imported ONNX is ready. Inputs: glucose only; this model has no pump channels."
                else -> "Imported ONNX stays selected. Choose a GlucoseDao model or your own file."
            }
        } else ""
        state.lastError?.takeIf { state.settings.source != LinkSource.DEMO }?.let { sourceLine.append("\n⚠ $it") }
        // An imported ONNX model can take seconds per forecast on a phone: it runs off the main thread, so the tabs
        // stay usable. The chart keeps the previous forecast until the new one is ready.
        forecastJob?.cancel()
        forecastJob = scope.launch {
            val (forecast, problem) = withContext(Dispatchers.Default) { repository.forecast(state, forecastMinutes).let { it to repository.forecastProblem } }
            showForecast(state, forecast)
            // No forecast: say why under the number, instead of a bare dash.
            if (forecast == null && problem != null && state.latest != null) forecastNote.text = problem
        }
    }

    private var forecastJob: Job? = null

    /** The state and forecast the Forecast number was last drawn from, so a tap can redraw it. */
    private var shownForecast: Pair<PhoneState, glucowatch.core.Prediction?>? = null

    private val forecastReadoutPrefs by lazy { getSharedPreferences("forecast-readout", MODE_PRIVATE) }

    /** Which horizon the Forecast number shows (ForecastReadout), remembered across launches. */
    private var forecastReadout: Int
        get() = forecastReadoutPrefs.getInt("choice", glucowatch.core.ForecastReadout.DEFAULT)
        set(value) { forecastReadoutPrefs.edit().putInt("choice", value).apply() }

    private fun cycleForecastReadout() {
        val (state, prediction) = shownForecast ?: return
        val origin = state.latest?.timeMillis ?: return
        // A short forecast has one distinct point: a tap there would only overwrite the remembered horizon.
        if (!glucowatch.core.ForecastReadout.cyclable(prediction, origin)) return
        forecastReadout = glucowatch.core.ForecastReadout.next(prediction, origin, forecastReadout)
        showForecastNumber(state, prediction)
    }

    /** No readings: no number, no hint, and nothing a tap could bring back from the previous source. */
    private fun clearForecastNumber() {
        shownForecast = null
        forecastValue.text = "—"
        forecastValue.setTextColor(Brand.TEXT)
        forecastNote.text = ""
        (forecastValue.parent as? View)?.contentDescription = "Forecast: none"
    }

    /** The number at the chosen horizon, not the forecast's last point: that can be ten hours away. */
    private fun showForecastNumber(state: PhoneState, prediction: glucowatch.core.Prediction?) {
        val latest = state.latest ?: return clearForecastNumber()
        shownForecast = state to prediction
        val u = state.settings.unit
        val readout = glucowatch.core.ForecastReadout.pick(prediction, latest.timeMillis, forecastReadout)
        val cyclable = glucowatch.core.ForecastReadout.cyclable(prediction, latest.timeMillis)
        forecastValue.text = readout?.let { u.format(it.point.mgdl) } ?: "—"
        forecastValue.setTextColor(readout?.let { Brand.glucoseColor(it.point.mgdl.toInt()) } ?: Brand.TEXT)
        forecastNote.text = readout?.label.orEmpty()
        (forecastValue.parent as? View)?.contentDescription = readout?.let {
            "Forecast ${it.label}: ${u.format(it.point.mgdl)} ${u.label}." + if (cyclable) " Tap for another time." else ""
        } ?: "Forecast: none"
    }

    private fun showForecast(state: PhoneState, prediction: glucowatch.core.Prediction?) {
        val latest = state.latest
        val now = System.currentTimeMillis()
        chart.forecastName = prediction?.modelId?.let(glucowatch.core.ForecastReviewer::chartName)
        chart.forecast = prediction
        if (latest != null) showForecastNumber(state, prediction) else clearForecastNumber()
        if (BuildConfig.DEBUG && intent.getBooleanExtra("exportDebugSnapshot", false) && latest != null) {
            val json = org.json.JSONObject()
                .put("upstream", glucowatch.core.link.LinkCrypto.sha256(state.settings.configurationKey.toByteArray()).take(12).joinToString("") { "%02x".format(it) })
                .put("sourceLabel", state.settings.sourceLabel)
                .put("readings", glucowatch.core.CacheFormat.encodeReadings(state.readings.filter { now-it.timeMillis <= 24*3_600_000L }))
                .put("treatments", glucowatch.core.CacheFormat.encodeTreatments(state.treatments.filter { now-it.timeMillis <= 24*3_600_000L }))
                .put("loop", glucowatch.core.CacheFormat.encodeLoop(state.loop))
                .put("forecast", glucowatch.core.CacheFormat.encodePrediction(chart.forecast))
                .put("error", state.lastError.orEmpty())
            filesDir.resolve("debug-phone-snapshot.json").writeText(json.toString())
        }
    }

    /** Whose meals and boluses the source's are. With two sources that may carry them, a merged one is not named: it could be either's. */
    private fun sourceName(settings: PhoneSettings) = (settings.extras + settings.source).filter { it != LinkSource.SHARE }.distinct()
        .singleOrNull()?.let { settings.label(it).substringBefore(" (") } ?: "your sources"

    /** The meals and insulin of the hours the chart shows: the sum of what was logged on this phone, and the list (D46). */
    private fun updateLogList(moved: Boolean) {
        // Following now, the hours end now, also when the last reading is hours old and the chart ends there.
        val shown = if (chart.live) System.currentTimeMillis().let { it - (chart.hours * 3_600_000).toLong()..it } else chart.shownHours
        // The sum is this phone's own log: a meal also written in the pump would count twice.
        val entries = logEntries.filter { it.timeMillis in shown }
        val carbs = entries.sumOf { it.carbs }
        val bolus = entries.filter { it.insulinKind == InsulinKind.BOLUS }.sumOf { it.insulin }
        val basal = entries.filter { it.insulinKind == InsulinKind.BASAL }.sumOf { it.insulin }
        val clock = SimpleDateFormat(if (android.text.format.DateUtils.isToday(shown.first)) "HH:mm" else "EEE HH:mm", Locale.getDefault())
        val span = if (chart.live) "in the last ${formatAmount(chart.hours, 0)} h"
            else "${clock.format(Date(shown.first))}–${clock.format(Date(shown.last))}"
        mealSummary.text = if (entries.isEmpty()) "Nothing logged on this phone $span."
            else listOfNotNull(
                carbs.takeIf { it > 0 }?.let { "${formatAmount(it, 0)} g" },
                bolus.takeIf { it > 0 }?.let { "bolus ${formatAmount(it, 2)} U" },
                basal.takeIf { it > 0 }?.let { "basal ${formatAmount(it, 2)} U" },
            ).joinToString(" · ") + " logged on this phone $span"
        logList.show(logRows, shown, chart.live, moved)
    }

    /**
     * What the loop last reported, and the last bolus: Nightscout's, or one logged here. Hidden when
     * there is none, as with Dexcom Share and nothing logged.
     */
    private fun updateInsulinLine(state: PhoneState, now: Long) {
        val loop = state.loop?.fresh(now)
        val bolus = chart.treatments.lastManualBolus(now)
        iobValue.text = loop?.iob?.let { "${formatAmount(it, 1)} U" } ?: "—"
        // A loop's own estimate when there is one. Without it, the meals of the places the person's meal profile names
        // (D41), each meal counted once and counted down over three hours (LoggedCarbs), marked as an estimate from
        // the log. With no profile saved that is the phone's own log alone, as before.
        val logged = if (loop?.cob != null) null else {
            val profile = mealStore.profile() ?: glucowatch.core.MealProfile()
            val beyondPhone = profile.sources.any { it.place != "phone" }
            val key = PhoneMeals.historyKey(this, state.settings)
            if (beyondPhone) refreshStoredMeals(key, now)
            val entries = PhoneMeals.logged(foodLog) + if (beyondPhone) repository.meals(state.settings, storedRows[key].orEmpty(), now) else emptyList()
            glucowatch.core.MealCounting.onBoard(entries, profile, now, mealStore.corrections())
        }
        cobValue.text = loop?.cob?.let { "${formatAmount(it, 0)} g" } ?: logged?.let { "≈ ${formatAmount(it, 0)} g" } ?: "—"
        cobNote.text = "Log estimate · ${glucowatch.core.LoggedCarbs.ABSORB_MINUTES / 60} h"
        cobNote.visibility = if (logged != null) View.VISIBLE else View.GONE
        val parts = listOfNotNull(
            bolus?.let { "last bolus ${formatAmount(it.insulin, 1)} U${if (it.plan != null) " set, running" else ""}, ${formatAge((now - it.timeMillis) / 60_000)} ago" },
            // A temporary basal that still runs is said first: a later pulse or reported rate does not hide it (#41).
            chart.treatments.basalNow(now, state.therapy.profiles.lastOrNull { it.effective <= now }?.rate(now)?.toDouble())
                ?: chart.treatments.lastBasal(now)?.let { "${it.basalDescription()}, ${formatAge((now - it.timeMillis) / 60_000)} ago" },
        )
        insulinLine.text = parts.joinToString("  ·  ").replaceFirstChar { it.uppercase() }
        insulinLine.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
    }

    /** When stored history was last read for carbs on board, and for which accounts; see [glucowatch.core.StoredMealCache]. */
    private val storedMeals = glucowatch.core.StoredMealCache()

    /** The carbohydrate rows of the last half day from stored history, under the one history key they were read for. */
    private var storedRows: Map<String, List<glucowatch.core.ExportRow>> = emptyMap()

    /**
     * Reads [storedRows] again off the main thread when they are due for the accounts [key] names. A switch of
     * account empties them at once; what a read brings back after such a switch is dropped before anything is kept
     * or drawn; a read that is kept draws the line anew from the state as it is then, never the one this call saw.
     */
    private fun refreshStoredMeals(key: String, now: Long) {
        if (key !in storedRows) storedRows = emptyMap()
        if (!storedMeals.due(key, now)) return
        scope.launch {
            val settings = PhoneSettingsStore(this@MainActivity).load()
            if (PhoneMeals.historyKey(this@MainActivity, settings) != key) return@launch
            val rows = runCatching {
                repository.placedRows(now - glucowatch.core.LoggedCarbs.LOGGING_MINUTES * 60_000L, now + 1)
                    .filter { it.kind == glucowatch.core.ExportRow.KIND_MEAL }
            }.getOrNull() ?: return@launch
            val current = repository.state()
            if (PhoneMeals.historyKey(this@MainActivity, current.settings) != key) return@launch
            if (storedMeals.put(key, glucowatch.core.MealGathering.stored(rows, PhoneMeals.account(current.settings))) || key !in storedRows) {
                storedRows = mapOf(key to rows)
                updateInsulinLine(current, System.currentTimeMillis())
            }
        }
    }

    // ---------------------------------------------------------------- source, pairing

    private fun updateVisibility() {
        val chosen = pickedSource()
        val nocturne = selected(source) == NOCTURNE
        fun used(of: LinkSource) = chosen == of || (chosen != LinkSource.DEMO && therapySources[of]?.isChecked == true)
        therapySources.forEach { (of, checkbox) -> checkbox.isEnabled = chosen != LinkSource.DEMO && chosen != of }
        dexcomNotifications.visibility = if (chosen == LinkSource.SHARE) View.VISIBLE else View.GONE
        val notifications = chosen == LinkSource.SHARE && dexcomNotifications.isChecked
        notificationFields.forEach { it.visibility = if (notifications) View.VISIBLE else View.GONE }
        notificationAccess.text = if (DexcomNotificationService.hasAccess(this)) "Notification access allowed · Manage" else "Allow notification access"
        shareFields.forEach { it.visibility = if (chosen == LinkSource.SHARE && !notifications) View.VISIBLE else View.GONE }
        nightscoutFields.forEach { it.visibility = if (used(LinkSource.NIGHTSCOUT) && !nocturne) View.VISIBLE else View.GONE }
        nocturneFields.forEach { it.visibility = if (nocturne) View.VISIBLE else View.GONE }
        carelinkFields.forEach { it.visibility = if (used(LinkSource.CARELINK)) View.VISIBLE else View.GONE }
        carelinkStatus.text = PhoneCareLinkStore(this).load()?.let { "Signed in (${it.country})" } ?: "Not signed in"
    }

    private fun connectionSettings(): PhoneSettings? {
        val old = store.load()
        val sinceText = deviceSince.text.toString().trim()
        val since = if (sinceText.isEmpty()) null else runCatching { LocalDate.parse(sinceText) }.getOrElse {
            result.text = "Device start date must be yyyy-MM-dd."
            return null
        }
        val deviceName = latestDevice.findViewById<RadioButton>(latestDevice.checkedRadioButtonId)?.tag as? String
        val picked = pickedSource()
        val nocturne = selected(source) == NOCTURNE
        val site = if (!nocturne) null else try {
            glucowatch.core.NocturneLink.parse(nocturneLink.text.toString())
        } catch (e: glucowatch.core.NocturneLink.Refused) {
            result.text = e.message; return null
        }
        return old.copy(
            nocturne = nocturne,
            source = picked,
            // Ticking Demo data in Connect is the person's own choice of made-up numbers (D23).
            demoChosen = old.demoChosen || picked == LinkSource.DEMO && sourceTouched,
            dexcomNotifications = dexcomNotifications.isChecked,
            username = username.text.toString().trim(),
            password = password.text.toString(),
            region = Region.valueOf(selected(region)),
            nightscoutUrl = site?.url ?: nightscoutUrl.text.toString().trim(),
            nightscoutToken = if (site != null) (nocturneToken.text.toString().trim().ifEmpty { site.token.orEmpty() }).takeUnless { site.share }.orEmpty()
                else nightscoutToken.text.toString().trim(),
            // Nocturne serves Nightscout's v1 API, which reads a share host without a token.
            nightscoutApi = if (site != null) NightscoutApi.V1 else NightscoutApi.valueOf(selected(nightscoutApi)),
            unit = GlucoseUnit.valueOf(selected(unit)),
            latestDevice = deviceName?.let { runCatching { LatestDevice.valueOf(it) }.getOrNull() },
            latestDeviceSince = since,
            alsoFrom = therapySources.filterValues { it.isChecked }.keys.toSet(),
            carelinkCountry = carelinkCountry.text.toString().trim().uppercase(),
            carelinkUsername = carelinkUsername.text.toString().trim(),
            carelinkPassword = carelinkPassword.text.toString(),
        )
    }

    /**
     * Saves and tests the Connect form when it is left, only if something changed. Not after each pause in typing:
     * a half-typed Dexcom password sent over and over can lock the Dexcom account.
     */
    private fun saveConnectionOnLeaving(quietly: Boolean = false) {
        if (!::result.isInitialized) return
        val new = connectionSettings() ?: return
        if (new == store.load()) return
        saveAndTest(asking = !quietly)
    }

    override fun onPause() {
        // Leaving the app counts as leaving the page; no question is asked while the app goes away.
        if (currentSection == 1 && connectPage in setOf("sensor", "pump")) saveConnectionOnLeaving(quietly = true)
        super.onPause()
    }

    private fun saveAndTest(force: Boolean = false, asking: Boolean = true) {
        val old = store.load()
        val new = connectionSettings() ?: run { android.widget.Toast.makeText(this, result.text, android.widget.Toast.LENGTH_LONG).show(); return }
        if (!force && new == old) return
        val providerChanged = old.glucoseProvider != new.glucoseProvider &&
            old.source != LinkSource.DEMO && new.source != LinkSource.DEMO
        if (providerChanged) {
            if (!asking) return
            AlertDialog.Builder(this)
                .setTitle("Change glucose source?")
                .setMessage("You are changing from ${old.sourceLabel} to ${new.sourceLabel}. " +
                    "Keep the glucose history already on the chart, or clear it and start with the new source?")
                .setPositiveButton("Keep history") { _, _ -> applyConnectionSettings(old, new, keepHistory = true) }
                .setNegativeButton("Clear history") { _, _ -> applyConnectionSettings(old, new, keepHistory = false) }
                .setNeutralButton("Cancel", null)
                .show()
            return
        }
        applyConnectionSettings(old, new, keepHistory = false)
    }

    /** Keep the forecast that is on screen now, so later readings can be laid over it. */
    private fun checkPrediction() {
        // A large model takes seconds to load and run. Say so at once and keep the work off the screen's
        // thread: before, the tap looked as if it did nothing until the result came, or not at all.
        val working = AlertDialog.Builder(this).setMessage("Storing the forecast…").setCancelable(false).show()
        val shown = chart.forecast
        scope.launch {
            val message = try {
                withContext(Dispatchers.Default) {
                    val state = repository.state()
                    val minutes = repository.defaultForecastMinutes(state)
                    val prediction = repository.forecast(state, minutes) ?: shown?.let(repository::present)
                    if (prediction == null || prediction.points.isEmpty()) {
                        "No forecast to store. Pick a model on the Model tab and wait for a recent reading, then check again."
                    } else {
                        withContext(Dispatchers.IO) {
                            repository.archiveAvailable(state)
                            PhonePredictionArchive(this@MainActivity).save(state,prediction)
                        }
                        val stored = prediction.points.lastOrNull()?.let { point ->
                            state.latest?.let { ((point.timeMillis - it.timeMillis) / 60_000L).toInt() }
                        } ?: minutes
                        "Stored this forecast, $stored min. Prediction history compares it with later readings."
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Could not store the forecast: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                working.dismiss()
            }
            AlertDialog.Builder(this@MainActivity)
                .setMessage(message)
                .setPositiveButton("Close", null)
                .show()
        }
    }

    /** Both Connect and configuration import can replace the source while Home is still on screen. */
    private fun refreshHomeActivity(old: PhoneSettings, new: PhoneSettings) {
        if (old.configurationKey != new.configurationKey || old.demo != new.demo || old.source != new.source) {
            // Clear both the lanes and the current pulse before starting the new asynchronous reads.
            chart.steps = emptyList()
            showHeart(emptyList())
            refreshHeartRate()
        } else if (old.heartTrack != new.heartTrack) {
            chart.showHeart = new.heartTrack
            updateHeartRow()
        }
    }

    private fun applyConnectionSettings(old: PhoneSettings, new: PhoneSettings, keepHistory: Boolean) {
        result.text = "Testing…"
        scope.launch {
            repository.changeSettings(new, keepHistory)
            refreshHomeActivity(old, new)
            val state = repository.refresh()
            render(state)
            result.text = when {
                new.source == LinkSource.DEMO -> "Saved. The watch gets demo data."
                state.lastError != null -> "⚠ ${state.lastError}"
                state.latest == null -> "Connected, but no readings in the last 24 h"
                else -> "OK. Paired watches get this now."
            }
            updateLamps(state)
            // D21: a failure also comes once as a short message; the lamps on Connect keep the state.
            state.lastError?.takeIf { new.source != LinkSource.DEMO }?.let {
                android.widget.Toast.makeText(this@MainActivity, it, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun importConfiguration(read: suspend () -> ImportedConfiguration) {
        if (configurationImport?.isActive == true) return
        modelLookup?.cancel()
        fun enabled(view: View, value: Boolean) {
            view.isEnabled = value
            if (view is android.view.ViewGroup) for (i in 0 until view.childCount) enabled(view.getChildAt(i), value)
        }
        sections.drop(1).take(2).forEach { enabled(it, false) }
        configStatus.text = "Reading configuration…"
        configurationImport = scope.launch {
            try {
                val imported = read() // Parse and validate the entire document before changing anything.
                val previous = store.load()
                var settings = imported.applyTo(previous)
                if (!imported["HF_MODEL_ADDRESS"].isNullOrBlank()) settings = settings.copy(automaticModel = false)
                // A different glucose account must not silently inherit another person's pump.
                if (settings.accountKey != previous.accountKey && imported.alsoFrom == null)
                    settings = settings.copy(alsoFrom = emptySet())
                val carelinkStore = PhoneCareLinkStore(this@MainActivity)
                val clearCarelink = imported.carelinkToken == null && imported["CARELINK_COUNTRY"] != null &&
                    carelinkStore.load()?.country?.equals(settings.carelinkCountry, true) == false
                if (clearCarelink) {
                    settings = settings.copy(carelinkAccount = "")
                }
                repository.changeSettings(settings, keepGlucoseHistory = false) {
                    imported.carelinkToken?.let(carelinkStore::save)
                    if (clearCarelink) carelinkStore.save(null)
                }
                refreshHomeActivity(previous, settings)
                fillConfigurationFields(settings)
                var modelOutcome = ""
                if (!imported["HF_MODEL_ADDRESS"].isNullOrBlank() ||
                    (settings.automaticModel && settings.huggingFaceToken.isNotBlank() && !modelStore.available)) {
                    configStatus.text = "Settings imported. Downloading and checking prediction model…"
                    try {
                        val address = imported["HF_MODEL_ADDRESS"]?.takeIf { it.isNotBlank() } ?: HuggingFaceModel.DEFAULT_GLUCOSE_DAO
                        val model = if (HuggingFaceModel.isSearch(address)) {
                            val matches = modelStore.searchHuggingFace(address, settings.huggingFaceToken)
                            require(matches.size == 1) { "Use owner/model when a model name matches multiple repositories" }
                            matches.single().repo
                        } else address
                        val listing = modelStore.listHuggingFace(model, settings.huggingFaceToken)
                        val file = when {
                            listing.files.size == 1 -> listing.files.single()
                            "onnx/model.onnx" in listing.files -> "onnx/model.onnx"
                            "model.onnx" in listing.files -> "model.onnx"
                            "decode.onnx" in listing.files -> "decode.onnx"
                            else -> error("Repository has multiple ONNX variants; supply a link to the desired file")
                        }
                        modelStore.choosing { }
                        modelStore.importHuggingFace(listing.model, file, settings.huggingFaceToken)
                        // Merge with current preferences rather than overwrite changes from another activity.
                        settings = store.load().copy(predictorId = OnnxPredictor.ID, modelAddress = address, automaticModel = false)
                        repository.changeSettings(settings, keepGlucoseHistory = false)
                        checkRadio(predictor, settings.predictorId)
                        modelOutcome = " Prediction model downloaded and selected."
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) {
                        modelOutcome = " Model setup failed; the previous predictor was kept. Check the model address/access and try again on the Model tab."
                    }
                }
                updateModelStatus()
                configStatus.text = "Configuration imported.$modelOutcome Testing connections…"
                val state = repository.refresh()
                render(state)
                configStatus.text = "Configuration imported.$modelOutcome " + when {
                    state.lastError != null -> "Some source data is unavailable; see Today."
                    state.latest == null -> "Connected; no recent glucose readings."
                    else -> "Source test passed."
                }
                val usesCarelink = settings.source == LinkSource.CARELINK || LinkSource.CARELINK in settings.extras
                if (usesCarelink && carelinkStore.load() == null) {
                    configStatus.append(" Complete CareLink browser sign-in to connect the pump.")
                    startActivity(Intent(this@MainActivity, CareLinkSignInActivity::class.java)
                        .putExtra("country", settings.carelinkCountry))
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { configStatus.text = "Could not import configuration: ${e.message ?: "invalid file"}" }
            finally {
                sections.drop(1).take(2).forEach { enabled(it, true) }
                updateVisibility()
            }
        }
    }

    private fun checkRadio(group: RadioGroup, selected: String) {
        for (i in 0 until group.childCount) {
            val radio = group.getChildAt(i) as RadioButton
            if (radio.tag == selected) group.check(radio.id)
        }
    }

    private fun fillConfigurationFields(s: PhoneSettings) {
        username.setText(s.username); password.setText(s.password)
        nightscoutUrl.setText(s.nightscoutUrl); nightscoutToken.setText(s.nightscoutToken)
        carelinkCountry.setText(s.carelinkCountry)
        carelinkUsername.setText(s.carelinkUsername); carelinkPassword.setText(s.carelinkPassword)
        modelInput.setText(s.modelAddress); modelToken.setText(s.huggingFaceToken); otherModelToken.setText(s.otherModelToken)
        nocturneLink.setText(if (s.nocturne) s.nightscoutUrl else "")
        nocturneToken.setText(if (s.nocturne) s.nightscoutToken else "")
        fillingSource = true
        try {
            checkRadio(source, if (s.source == LinkSource.NIGHTSCOUT && s.nocturne) NOCTURNE else s.source.name)
        } finally {
            fillingSource = false
        }
        checkRadio(region, s.region.name)
        checkRadio(nightscoutApi, s.nightscoutApi.name); checkRadio(unit, s.unit.name)
        dexcomNotifications.isChecked = s.dexcomNotifications
        therapySources.forEach { (of, checkbox) -> checkbox.isChecked = of in s.alsoFrom }
        updateVisibility()
    }

    /** Runs [action] now, or after the user allows Nearby devices. Also asks once for the service's notification. */
    private fun withBluetooth(action: () -> Unit) {
        val wanted = buildList {
            if (!LinkService.hasPermission(this@MainActivity)) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Manifest.permission.BLUETOOTH_CONNECT !in wanted) {
            action()
            if (wanted.isEmpty()) return
        } else {
            afterBluetooth = action
        }
        requestPermissions(wanted.toTypedArray(), REQUEST_BLUETOOTH)
    }

    private fun startPairing() = withBluetooth {
        PairingWindow.open(this)
        LinkService.update(this)
    }

    private fun confirmPairing() {
        val pending = PairingWindow.pending ?: return
        watches.add(pending.watchId, pending.watchName, pending.keys.key)
        PairingWindow.close()
        LinkService.update(this)
        updateWatches()
        result.text = "Paired with ${pending.watchName}. Confirm on the watch too."
    }

    private fun updatePairing() {
        val pending = PairingWindow.pending
        val open = PairingWindow.isOpen
        pairingText.text = when {
            pending != null -> "${pending.watchName} wants to pair. Check that the watch shows the same code."
            open -> listOfNotNull(LinkService.problem,
                "Waiting for watch…\nOn the watch: GlucoWatch → Settings → Pair with phone. If it is already searching, leave it there; it will connect automatically. This phone waits for 3 minutes.").joinToString("\n")
            PairingWindow.expired -> "Pairing timed out. Start again here or on the watch, then start the other device."
            else -> ""
        }
        pairingText.visibility = if (pairingText.text.isEmpty()) View.GONE else View.VISIBLE
        pairingCode.text = pending?.keys?.displayCode.orEmpty()
        pairingCode.visibility = if (pending != null) View.VISIBLE else View.GONE
        pairingButtons.visibility = if (pending != null || open) View.VISIBLE else View.GONE
        confirmPairButton.visibility = if (pending != null) View.VISIBLE else View.GONE
        pairButton.visibility = if (open || pending != null) View.GONE else View.VISIBLE
    }

    private fun updateWatches() {
        watchList.removeAllViews()
        val all = watches.all()
        if (all.isEmpty()) watchList.addView(hint("No watch paired yet."))
        all.forEach { watch ->
            watchList.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(this@MainActivity).apply { text = watch.name; textSize = 16f; setTextColor(Brand.TEXT) })
                    // What the watch last said it runs; it says so at a sync (a watch app before 0.1.35: the full build only).
                    val versions = watches.versions(watch.id)
                    val report = versions?.let {
                        glucowatch.core.update.WatchVersions.describe(it.installed, BuildConfig.VERSION_CODE.toLong(), BuildConfig.VERSION_NAME)
                    }
                    addView(hint(report?.text ?: "Version not reported yet. The watch reports it when it next reaches this phone."))
                    if (versions != null && versions.at > 0) addView(hint("Reported " + android.text.format.DateUtils.formatDateTime(this@MainActivity, versions.at,
                        android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_TIME or android.text.format.DateUtils.FORMAT_ABBREV_MONTH)))
                    report?.advice?.let { advice -> addView(TextView(this@MainActivity).apply { text = advice; textSize = 14f; setTextColor(Brand.TEXT) }) }
                }, weight())
                addView(Button(this@MainActivity).apply {
                    text = "Forget"; Brand.style(this, false)
                    setOnClickListener {
                        watches.remove(watch.id)
                        LinkService.update(this@MainActivity)
                        updateWatches()
                        updateLamps()
                    }
                })
            })
        }
    }

    // ---------------------------------------------------------------- small builders

    private fun field(hint: String, value: String, variation: Int) = EditText(this).apply {
        this.hint = hint; setText(value); isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or variation
    }

    /** An explicit, accessible password control; the eye reinforces what the checkbox reveals. */
    private fun passwordToggle(field: EditText, text: String) = CheckBox(this).apply {
        this.text = text
        setTextColor(Brand.MUTED)
        buttonTintList = android.content.res.ColorStateList.valueOf(Brand.MUTED)
        setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_visibility, 0)
        compoundDrawablePadding = dp(8)
        compoundDrawableTintList = android.content.res.ColorStateList.valueOf(Brand.MUTED)
        setOnCheckedChangeListener { _, visible ->
            field.transformationMethod = if (visible) null else PasswordTransformationMethod.getInstance()
            field.setSelection(field.text.length)
        }
    }

    private fun radios(options: List<Pair<String, String>>, checked: String) = RadioGroup(this).apply {
        options.forEach { (key, text) ->
            addView(RadioButton(this@MainActivity).apply {
                id = View.generateViewId(); tag = key; this.text = text; isChecked = key == checked
            })
        }
    }

    private fun selected(group: RadioGroup): String =
        group.findViewById<RadioButton>(group.checkedRadioButtonId)?.tag as? String
            ?: (group.getChildAt(0).tag as String)

    private fun icon(drawable: Int, color: Int, size: Int) = ImageView(this).apply {
        setImageResource(drawable)
        imageTintList = android.content.res.ColorStateList.valueOf(color)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    /** A tappable row with an icon and a label, used for the food button and the found models. */
    private fun actionRow(drawable: Int, text: String, color: Int, action: () -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(Brand.ROW, 14)
        setPadding(dp(14), dp(13), dp(14), dp(13))
        isClickable = true
        addView(icon(drawable, color, 20), LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(12) })
        addView(TextView(this@MainActivity).apply { this.text = text; textSize = 15f; setTextColor(color) }, weight())
        addView(icon(R.drawable.ic_chevron, Brand.MUTED, 13))
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text; textSize = 14f; setTextColor(Brand.TEXT); setPadding(0, dp(14), 0, 0)
    }

    private fun hint(text: String) = TextView(this).apply {
        this.text = text; textSize = 13f; setTextColor(Brand.MUTED); setPadding(0, dp(6), 0, 0)
    }

    private fun weight() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

    private fun metricValue() = TextView(this).apply {
        textSize = 24f; setTextColor(Brand.TEXT); typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(4), 0, 0)
    }

    private fun metricColumn(title: String, number: TextView, note: TextView? = null) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        addView(TextView(this@MainActivity).apply {
            text = title; textSize = 12f; setTextColor(Brand.MUTED); gravity = Gravity.CENTER
        })
        addView(number)
        note?.let(::addView)
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(Brand.MUTED and 0x38FFFFFF)
        layoutParams = LinearLayout.LayoutParams(dp(1), LinearLayout.LayoutParams.MATCH_PARENT)
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun outline(color: Int) = GradientDrawable().apply {
        setColor(0)
        cornerRadius = dp(6).toFloat()
        setStroke(dp(1).coerceAtLeast(1), color)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = rounded(Brand.SURFACE, 20)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) }
    }

    private fun cardTitle(text: String) = TextView(this).apply {
        this.text = text; textSize = 17f; setTextColor(Brand.TEXT); typeface = Typeface.DEFAULT_BOLD
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private companion object {
        /** The Connect choice for a Nocturne site, which the app reads as Nightscout. */
        const val NOCTURNE = "NOCTURNE"
        /** Where demo numbers are shown: they are made up, never a person's (D23). */
        const val DEMO_LABEL = "DEMO · made-up numbers, not anyone's real glucose. Choose your own source under Connect."
        const val REQUEST_BLUETOOTH = 1
        const val REQUEST_MODEL = 2
        const val REQUEST_HEART = 3
        const val REQUEST_STEPS = 31
        const val REQUEST_NIGHT = 32
        const val REQUEST_LOCK_SCREEN = 33
        const val REQUEST_FOOD_PHOTO = 4
        const val REQUEST_CONFIG = 5
        const val REQUEST_EXPORT = 6
        const val DEXCOM_SKIPPED = "Dexcom download skipped: made from the data on this phone."
        const val REQUEST_HISTORY_PORTAL = 8
        const val REQUEST_WORKOUT = 9
        const val REQUEST_MEAL_IMAGE = 41
        const val REQUEST_CAMERA_PHOTO = 42

        /** The period presets under the chart; pinching moves freely between them. */
        val PERIODS = listOf(3, 6, 12, 24)

        /** How much heart rate to load: enough for the widest window the chart can be pinched to. */
        const val HEART_HOURS = 48
        const val HEART_REFRESH_MS = 5 * 60_000L


        /** A repo can hold dozens of exports; more than this is noise in a phone-sized list. */
        const val MAX_LISTED_FILES = 12
    }
}
