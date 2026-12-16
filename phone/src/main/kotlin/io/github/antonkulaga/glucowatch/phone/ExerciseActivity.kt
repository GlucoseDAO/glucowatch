package io.github.antonkulaga.glucowatch.phone

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowInsets
import android.widget.*
import glucowatch.core.*
import kotlinx.coroutines.*
import java.time.ZoneId
import kotlin.coroutines.resume

/** Import tools and interactive viewer share the original archive and account-bound history. */
class ExerciseActivity : PhoneScreenActivity(PhoneDestination.WORKOUTS) {
    private val scope = MainScope()
    private val store by lazy { WorkoutStore(this) }
    private lateinit var body: LinearLayout
    private lateinit var status: TextView
    private var work: Job? = null
    private var viewer: WorkoutViewerPanel? = null
    private var section = "viewer"
    private val zone get() = ZoneId.systemDefault()
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        section = state?.getString("section") ?: intent.getStringExtra("section") ?: "viewer"
        if (state == null && intent.action in listOf(Intent.ACTION_SEND, Intent.ACTION_VIEW)) section = "import"
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Brand.BACKGROUND) }
        status = TextView(this).apply { setTextColor(Brand.MUTED); textSize = 15f; setPadding(0, dp(6), 0, dp(6)); visibility = if (section == "import") android.view.View.VISIBLE else android.view.View.GONE }.also(root::addView)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(24)) }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) { val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime()); view.setPadding(dp(18)+b.left,b.top,dp(18)+b.right,b.bottom) }
            else { @Suppress("DEPRECATION") view.setPadding(dp(18)+insets.systemWindowInsetLeft,insets.systemWindowInsetTop,dp(18)+insets.systemWindowInsetRight,insets.systemWindowInsetBottom) }; insets
        }
        setContentView(root)
        if (section == "import") imports() else viewer = WorkoutViewerPanel(this, scope, state, intent.getStringExtra("workoutId")).also(body::addView)
        if (state == null && intent.action in listOf(Intent.ACTION_SEND, Intent.ACTION_VIEW)) {
            @Suppress("DEPRECATION")
            val uri: Uri? = if (intent.action == Intent.ACTION_SEND) intent.getParcelableExtra(Intent.EXTRA_STREAM) else intent.data
            // A zip opened or shared to the app: read from a private copy, as a Samsung Health export when its entries say so,
            // else as a Strava archive.
            uri?.takeIf { it.scheme == "content" }?.let { importActivities(it, true) }
        }
    }
    override fun onResume() { super.onResume(); viewer?.start() }
    override fun onPause() { viewer?.stop(); super.onPause() }
    override fun onSaveInstanceState(out: Bundle) { out.putString("section", section); viewer?.save(out); super.onSaveInstanceState(out) }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
    private fun text(value: String, size: Float = 16f) = TextView(this).apply {
        text = value; textSize = size; setTextColor(Brand.TEXT); setPadding(0, dp(8), 0, dp(8))
        if (size > 20) typeface = android.graphics.Typeface.DEFAULT_BOLD
    }.also(body::addView)
    private fun button(value: String, action: () -> Unit) { body.addView(Button(this).apply { text = value; textSize = 17f; Brand.style(this, false); setOnClickListener { if (work?.isActive != true) action() } }) }
    private fun picker(request: Int, multiple: Boolean = false) {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), request)
    }
    private fun imports() {
        body.removeAllViews(); text("Import", 30f)
        text("Add recordings and matching historical data. Exact recording duplicates are reused; original files stay intact.")
        button("Import Strava ZIP") { picker(ZIP) }
        button("Import Samsung Health export") { picker(SAMSUNG) }
        button("Add activity · FIT, GPX or TCX") { picker(ACTIVITY) }
        button("Import historical glucose / pump CSV") { picker(HISTORY) }
        button("Strava downloads & download folder") { startActivity(Intent(this, WorkoutImportActivity::class.java).putExtra("section", "downloads")) }
        text("ZIP imports accept the complete account export: Strava's, or the one Samsung Health makes under Settings › Download personal data, read on this phone. Individual recordings can be gzip-compressed. Glucose and pump imports remain associated with the current source/account.")
        button("Organize stored activities in GlucoPhone folders") {
            work = scope.launch {
                try { val job = currentCoroutineContext(); val n = withContext(Dispatchers.IO) { store.organize { i,total -> job.ensureActive(); if (i % 20 == 0) runOnUiThread { status.text = "Organizing saved activities: $i / $total" } } }; status.text = "$n activities available in GlucoPhone/Raw/Strava. Existing identical files were reused." }
                catch(e: CancellationException) { throw e }
                catch(e: Exception) { status.text = "Could not organize saved activities: ${e.message}" }
            }
        }
        button("Open Viewer") { startActivity(Intent(this, ExerciseActivity::class.java).putExtra("section", "viewer")) }
    }
    private fun importActivities(uri: Uri, zip: Boolean) {
        if (work?.isActive == true) return
        status.text = "Reading activities… Keep this page open. Saved activities survive interruption."
        work = scope.launch {
            var fresh = 0; var reused = 0
            // A zip that is a Samsung Health export, whatever its name, is known from the private copy, before anything
            // of it is written to Downloads; it then goes to the Samsung import and never to the Strava folder.
            // The private copy of a picked zip, deleted on every way out of here, cancellation included.
            var temporary: java.io.File? = null
            var samsung = false
            try {
                val issues = withContext(Dispatchers.IO) {
                    val job = currentCoroutineContext()
                    fun accept(r: StravaArchive.Recording) {
                        job.ensureActive()
                        if (store.import(r).second) fresh++ else reused++
                        if ((fresh + reused) % 10 == 0) runOnUiThread { status.text = "Imported $fresh · already saved $reused…" }
                    }
                    if (zip) {
                        val copy = java.io.File.createTempFile("strava-", ".zip", cacheDir).also { temporary = it }
                        contentResolver.openInputStream(uri)?.use { input -> copy.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024); var total = 0L
                            while (true) { job.ensureActive(); val n = input.read(buffer); if (n < 0) break; total += n
                                require(total <= StravaArchive.MAX_ARCHIVE_BYTES) { "ZIP exceeds 2 GB." }; output.write(buffer, 0, n) }
                        } } ?: error("Could not open the ZIP.")
                        val original = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
                        when (glucowatch.core.samsung.SamsungHealthExport.detect(copy, original)) {
                            glucowatch.core.samsung.SamsungHealthExport.Detected.EXPORT -> { samsung = true; return@withContext emptyList<String>() }
                            // Possibly a damaged health export: refused, and nothing of it published.
                            glucowatch.core.samsung.SamsungHealthExport.Detected.UNSURE -> error("This ZIP could not be read as a Strava or Samsung Health export")
                            glucowatch.core.samsung.SamsungHealthExport.Detected.OTHER -> {}
                        }
                        val result = StravaArchive.read(copy, ::accept)
                        // Kept in Downloads only once it read as a Strava archive.
                        ReportFiles.archiveStravaZip(this@ExerciseActivity, copy, original ?: "Strava.zip")
                        result.issues
                    } else {
                        val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: error("Missing activity filename.")
                        val bytes = contentResolver.openInputStream(uri)?.let { StravaArchive.bounded(it, FitWorkoutReader.MAX_BYTES) } ?: error("Could not open activity.")
                        if (store.import(bytes, name).second) fresh++ else reused++
                        emptyList()
                    }
                }
                val copy = temporary
                if (samsung && copy != null) { readSamsung { cancelled, progress -> SamsungHealthImport.run(this@ExerciseActivity, copy, cancelled, progress) }; return@launch }
                imports()
                status.text = "$fresh activities added · $reused already saved · ${issues.size} import notes."
                if (issues.isNotEmpty()) AlertDialog.Builder(this@ExerciseActivity).setTitle("Import notes")
                    .setMessage(issues.take(80).joinToString("\n") + if (issues.size > 80) "\n…${issues.size - 80} more notes." else "")
                    .setPositiveButton("Close", null).show()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { status.text = "Import stopped: ${e.message}. $fresh activities saved; retrying reuses duplicates." }
            finally { temporary?.delete() }
        }
    }
    /** Samsung Health's own export, read here; its months saved one by one, so an interrupted import resumes. */
    private fun importSamsung(uri: Uri) {
        if (work?.isActive == true) return
        work = scope.launch { readSamsung { cancelled, progress -> SamsungHealthImport.run(this@ExerciseActivity, uri, cancelled, progress) } }
    }
    private suspend fun readSamsung(read: (cancelled: () -> Boolean, progress: (String) -> Unit) -> SamsungHealthImport.Outcome) {
        status.visibility = android.view.View.VISIBLE
        status.text = "Reading the Samsung Health export… Keep this page open."
        try {
            val outcome = withContext(Dispatchers.IO) {
                val job = currentCoroutineContext()
                var shown = 0L
                read({ !job.isActive }) { line ->
                    val now = System.currentTimeMillis()
                    if (now - shown > 250) { shown = now; runOnUiThread { status.text = line } }
                }
            }
            status.text = "Samsung Health import finished."
            AlertDialog.Builder(this@ExerciseActivity).setTitle("Samsung Health")
                .setMessage(SamsungHealthImport.message(outcome)).setPositiveButton("Close", null).show()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { status.text = "Samsung Health import stopped: ${e.message}. Months already saved stay; importing again goes on from there." }
    }
    private fun history(uri: Uri) {
        if (work?.isActive == true) return
        work = scope.launch {
            try {
                val settings = PhoneSettingsStore(this@ExerciseActivity).load()
                val raw = withContext(Dispatchers.IO) { contentResolver.openInputStream(uri)?.let { StravaArchive.bounded(it, HistoricalCsv.MAX_BYTES).toString(Charsets.UTF_8) } ?: error("Could not open CSV.") }
                val inferred = HistoricalCsv.inferDateOrder(raw)
                val order = inferred ?: suspendCancellableCoroutine<HistoricalCsv.DateOrder> { continuation ->
                    val dialog = AlertDialog.Builder(this@ExerciseActivity).setTitle("CSV date format")
                        .setItems(arrayOf("Day / month / year", "Month / day / year")) { _, index -> continuation.resume(if (index == 0) HistoricalCsv.DateOrder.DAY_FIRST else HistoricalCsv.DateOrder.MONTH_FIRST) }
                        .setOnCancelListener { continuation.cancel() }.show()
                    continuation.invokeOnCancellation { dialog.dismiss() }
                }
                val rows = withContext(Dispatchers.IO) {
                    SavedHealthArchive.importRaw(this@ExerciseActivity, raw, settings, zone, order)
                }
                status.text = "Saved $rows historical events for exercise comparisons."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { status.text = "Historical import failed: ${e.message}" }
        }
    }
    @Deprecated("Platform result API")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (result != RESULT_OK) return
        val uri = data?.data ?: return
        when (request) { ZIP -> importActivities(uri, true); SAMSUNG -> importSamsung(uri); ACTIVITY -> importActivities(uri, false); HISTORY -> history(uri) }
    }
    companion object { private const val ZIP = 20; private const val ACTIVITY = 21; private const val HISTORY = 22; private const val SAMSUNG = 23 }
}
