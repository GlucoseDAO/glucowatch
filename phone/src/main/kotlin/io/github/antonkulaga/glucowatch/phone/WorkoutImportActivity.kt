package io.github.antonkulaga.glucowatch.phone

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowInsets
import android.provider.DocumentsContract
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.EditText
import android.widget.CheckBox
import android.text.TextWatcher
import android.text.Editable
import kotlinx.coroutines.*
import java.time.Instant
import java.time.ZoneId

/** Browser-owned Google sign-in. Only a user-downloaded file is imported; no site scripts. */
class WorkoutImportActivity : PhoneScreenActivity(PhoneDestination.WORKOUTS) {
    private val scope = MainScope()
    private val store by lazy { WorkoutStore(this) }
    private val folder by lazy { ExportDownloadFolder(this) }
    private val pending by lazy { getSharedPreferences("workout-import", MODE_PRIVATE) }
    private lateinit var column: LinearLayout
    private lateinit var status: TextView
    private var watch: Job? = null
    private var busy = false
    private var restored = false
    private var renderGeneration = 0
    private var section = "home"
    private var settingsPanel: WorkoutSettingsPanel? = null
    private val selectedExports = linkedSetOf<String>()
    private var exportPage = 0
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Android 13 and later hand Back to this callback; an app built for Android 16 no longer gets onBackPressed.
        if (android.os.Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, android.window.OnBackInvokedCallback { back() })
        column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(12), dp(18), dp(24)); setBackgroundColor(Brand.BACKGROUND) }
        setContentView(ScrollView(this).apply {
            addView(column)
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                    view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                insets
            }
        })
        section = state?.getString("section") ?: intent.getStringExtra("section") ?: "home"
        selectedExports.addAll(state?.getStringArrayList("selectedExports").orEmpty())
        render()
        scope.launch {
            try { withContext(Dispatchers.IO) { ReportFiles.ensureLayout(this@WorkoutImportActivity) } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { status.text = "Could not prepare download folders: ${e.message}" }
        }
        consumeReady(intent)
    }
    private fun button(label: String, parent: LinearLayout = column, action: () -> Unit) { parent.addView(Button(this).apply {
        text = label; Brand.style(this, false); setOnClickListener { if (!busy) action() }
    }) }
    private fun text(label: String, parent: LinearLayout = column) = TextView(this).apply { text = label; textSize = 15f; setTextColor(Brand.TEXT); setPadding(4, 12, 4, 12) }.also(parent::addView)
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun render() {
        val generation = ++renderGeneration
        column.removeAllViews(); settingsPanel = null
        if (section == "home") {
            column.addView(WorkoutHomePanel(this)); status = text(""); return
        }
        text(when (section) { "settings" -> "Workout settings"; "exports" -> "Generate & export"; else -> "Strava downloads" }).apply {
            textSize = 30f; typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        status = text("")
        when (section) {
            "settings" -> settingsPanel = WorkoutSettingsPanel(this).also(column::addView)
            "exports" -> exports(generation)
            else -> downloads()
        }
    }
    private fun back() {
        if (settingsPanel?.validate() == false) return
        if (section == "home" || intent.hasExtra("section")) finish()
        else { section = "home"; render() }
    }
    @Deprecated("Platform back navigation")
    override fun onBackPressed() = back()
    override fun onSaveInstanceState(out: Bundle) {
        out.putString("section", section); out.putStringArrayList("selectedExports", ArrayList(selectedExports))
        super.onSaveInstanceState(out)
    }
    private fun downloads() {
        text("Sign in using Chrome, choose an activity and Export Original. Login stays in your browser.")
        button("Import workout from Strava") { openStrava(pending.getBoolean("generateReport", false)) }
        button("Choose downloaded FIT files") { pending.edit().putBoolean("report", false).apply(); chooseFit() }
        if (Build.VERSION.SDK_INT >= 31 && folder.whole()) text("Your GlucoPhone folder is allowed. Workouts you put into Downloads/GlucoPhone/Raw, or a folder in it, are added when you open Export → Glucose & pump data.")
        else if (Build.VERSION.SDK_INT >= 31) button("Allow the GlucoPhone folder") {
            AlertDialog.Builder(this).setTitle("Your GlucoPhone folder")
                .setMessage("Android opens Downloads/GlucoPhone/Raw. Tap \"Use this folder\" there. This one permission also serves Export and Storage, so you are not asked again. Files keep their names.")
                .setPositiveButton("Choose folder") { _, _ -> startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                    .putExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload%2FGlucoPhone%2FRaw")), FOLDER) }
                .setNegativeButton("Cancel", null).show()
        }
        button("Stop waiting for workout") {
            pending.edit().remove("since").remove("report").apply(); watch?.cancel(); ExportDownloadService.stop(this)
            status.text = "Import cancelled. Downloaded files are kept."
        }
    }
    private fun exports(generation: Int) {
        text("Choose saved activities and export PDF, CSV or both. All selected activities share one confirmed calendar range; day context appears once per day.")
        val pdf = CheckBox(this).apply { text = "PDF exercise report"; setTextColor(Brand.TEXT); isChecked = pending.getBoolean("exportPdf", true) }
        val csv = CheckBox(this).apply { text = "CSV with activity observations"; setTextColor(Brand.TEXT); isChecked = pending.getBoolean("exportCsv", true) }
        column.addView(pdf); column.addView(csv)
        fun formats() { pending.edit().putBoolean("exportPdf", pdf.isChecked).putBoolean("exportCsv", csv.isChecked).apply() }
        pdf.setOnCheckedChangeListener { _, _ -> formats() }; csv.setOnCheckedChangeListener { _, _ -> formats() }
        val count = text("")
        val generate = Button(this).apply { text = "Generate selected exports"; Brand.style(this, true)
            setOnClickListener { if (pdf.isChecked || csv.isChecked) report(selectedExports.toList()) else status.text = "Choose PDF, CSV or both." }
        }.also(column::addView)
        val search = EditText(this).apply { hint = "Search activity or date"; setTextColor(Brand.TEXT); setHintTextColor(Brand.MUTED); setSingleLine() }.also(column::addView)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also(column::addView)
        scope.launch {
            try {
                val entries = withContext(Dispatchers.IO) { store.catalog() }
                if (generation != renderGeneration) return@launch
                selectedExports.retainAll(entries.map { it.id }.toSet())
                fun selection() { count.text = "${selectedExports.size} selected · choose up to 50"; generate.isEnabled = selectedExports.isNotEmpty() }
                fun show() {
                    list.removeAllViews()
                    val query = search.text.toString().trim()
                    val matches = entries.filter { query.isEmpty() || (it.name + " " + Instant.ofEpochMilli(it.start).atZone(ZoneId.systemDefault()).toLocalDate()).contains(query, true) }
                    val pages = ((matches.size + 39) / 40).coerceAtLeast(1); exportPage = exportPage.coerceIn(0, pages - 1)
                    text("${matches.size} saved activities · page ${exportPage + 1}/$pages", list)
                    matches.drop(exportPage * 40).take(40).forEach { entry ->
                        list.addView(CheckBox(this@WorkoutImportActivity).apply {
                            text = "${entry.name}\n${Instant.ofEpochMilli(entry.start).atZone(ZoneId.systemDefault()).toLocalDate()} · ${entry.sport.ifBlank { "Other" }}"
                            textSize = 17f; setTextColor(Brand.TEXT); isChecked = entry.id in selectedExports
                            setOnCheckedChangeListener { _, checked ->
                                if (checked && selectedExports.size >= 50) { isChecked = false; status.text = "Select at most 50 activities." }
                                else { if (checked) selectedExports.add(entry.id) else selectedExports.remove(entry.id); selection() }
                            }
                        })
                    }
                    if (exportPage > 0) button("Previous activities", list) { exportPage--; show() }
                    if (exportPage + 1 < pages) button("Next activities", list) { exportPage++; show() }
                    if (matches.isEmpty()) text("No matching saved activities. Use Import to add recordings first.", list)
                    selection()
                }
                search.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun afterTextChanged(s: Editable?) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { exportPage = 0; show() }
                })
                show()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { status.text = "Could not read saved activities: ${e.message}" }
        }
    }
    override fun onNewIntent(next: Intent) {
        super.onNewIntent(next); setIntent(next); consumeReady(next)
    }
    private fun consumeReady(next: Intent) {
        if (next.action != READY) return
        section = "downloads"; render()
        val id = next.getStringExtra("workoutId") ?: return
        scope.launch {
            try {
                val entry = withContext(Dispatchers.IO) { store.entries().single { it.id == id } }
                accepted(entry to next.getBooleanExtra("fresh", false))
                setIntent(Intent(next).setAction(Intent.ACTION_MAIN))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { status.text = "Could not open the imported workout. Choose it from saved workouts." }
        }
    }
    override fun onResume() {
        super.onResume()
        if (!restored) {
            restored = true
            if (intent.action in listOf(Intent.ACTION_VIEW, Intent.ACTION_SEND)) {
                @Suppress("DEPRECATION")
                val uri: Uri? = if (intent.action == Intent.ACTION_SEND) intent.getParcelableExtra(Intent.EXTRA_STREAM) else intent.data
                uri?.takeIf { it.scheme == "content" }?.let { import(it); return }
            }
        }
        watchFolder()
    }
    private fun openStrava(eventReport: Boolean) {
        scope.launch {
            watch?.cancelAndJoin(); watch = null
            pending.edit().putLong("since", System.currentTimeMillis()).putBoolean("report", eventReport).apply()
            if (!ExportBrowser.openChrome(this@WorkoutImportActivity, "https://www.strava.com/athlete/training", BROWSER)) {
                pending.edit().remove("since").remove("report").apply()
                status.text = "Chrome is required for this sign-in. Install or enable Chrome, then tap Import workout from Strava again."
                return@launch
            }
            watchFolder()
        }
    }
    private fun chooseFit() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            putExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.parse("content://com.android.externalstorage.documents/document/primary:Download"))
        }, FIT)
    }
    private fun watchFolder() {
        if (watch?.isActive == true || folder.tree() == null || busy) return
        val since = pending.getLong("since", 0)
        if (since <= 0 || System.currentTimeMillis() - since > 86_400_000) return
        runCatching { ExportDownloadService.start(this, workout = true) }
        watch = scope.launch {
            val seen = mutableMapOf<String, Long>()
            val rejected = mutableSetOf<String>()
            try {
                status.text = "Waiting for a completed FIT in the selected download folder."
                while (isActive && !busy && pending.getLong("since", 0) == since) {
                    val files = withContext(Dispatchers.IO) { folder.fitFiles(since) }
                    for (f in files) {
                        if (f.fingerprint in rejected) continue
                        val first = seen.getOrPut(f.fingerprint) { android.os.SystemClock.elapsedRealtime() }
                        if (android.os.SystemClock.elapsedRealtime() - first < 1500 || !withContext(Dispatchers.IO) { folder.indexed(f) }) continue
                        // FIT CRC/length validation also prevents accepting an incomplete download.
                        val result = runCatching { withContext(Dispatchers.IO) { store.import(f.uri) } }
                        if (result.isFailure) {
                            val error = result.exceptionOrNull()
                            if (error is CancellationException) throw error
                            rejected += f.fingerprint; status.text = error?.message; continue
                        }
                        if (pending.getLong("since", 0) != since) return@launch
                        val (entry, fresh) = result.getOrThrow()
                        startActivity(Intent(this@WorkoutImportActivity, WorkoutImportActivity::class.java).setAction(READY)
                            .putExtra("workoutId", entry.id).putExtra("fresh", fresh)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                        return@launch
                    }
                    delay(500)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { status.text = "Collection stopped. Choose downloaded FIT to continue." }
            finally { ExportDownloadService.stop(this@WorkoutImportActivity) }
        }
    }
    private fun import(uri: Uri) {
        if (busy) return
        val name = runCatching { contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } }.getOrNull().orEmpty()
        if (name.endsWith(".zip", true)) {
            startActivity(Intent(this, ExerciseActivity::class.java).setAction(Intent.ACTION_VIEW).setData(uri)
                .apply { clipData = android.content.ClipData.newRawUri("Strava ZIP", uri) }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            finish(); return
        }
        watch?.cancel(); busy = true; status.text = "Validating and saving FIT…"
        scope.launch {
            try { accepted(withContext(Dispatchers.IO) { store.import(uri) }) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { status.text = e.message ?: "Could not import FIT." }
            finally { busy = false }
        }
    }
    private fun accepted(result: Pair<WorkoutStore.Entry, Boolean>) {
        val (entry, fresh) = result
        val generate = pending.getBoolean("report", false)
        pending.edit().remove("since").remove("report").apply()
        ExportDownloadService.stop(this)
        if (generate) { report(entry.id); return }
        render()
        status.text = (if (fresh) "Workout imported" else "Already imported") + ": ${entry.file}." +
            if (entry.uri != null) " Original saved in Raw/Strava/Unedited; dated copy in Raw/Strava." else " Saved in the private workout archive; Downloads copy unavailable."
        AlertDialog.Builder(this).setTitle(if (fresh) "Workout imported" else "Already imported")
            .setMessage("${entry.name}\n${entry.file}")
            .setPositiveButton("Done", null).setNeutralButton("Generate event report") { _, _ -> report(entry.id) }.show()
    }
    private fun report(id: String) = report(listOf(id))
    private fun report(ids: List<String>) {
        if (!pending.getBoolean("exportPdf", true) && !pending.getBoolean("exportCsv", true)) { status.text = "Choose PDF, CSV or both in Generate & export."; return }
        scope.launch {
            try {
                val workouts = withContext(Dispatchers.IO) { ids.distinct().map(store::load) }
                val range = glucowatch.core.WorkoutReportRange.covering(workouts, ZoneId.systemDefault())
                require(range.last < java.time.LocalDate.now()) {
                    "Activity files are saved. CareLink can export only completed days; generate reports for today's activities tomorrow."
                }
                val box = LinearLayout(this@WorkoutImportActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(36, 12, 36, 12) }
                box.addView(TextView(this@WorkoutImportActivity).apply {
                    text = "${workouts.size} selected activities require sensor and pump data from ${range.first} to ${range.last}, including both dates. You can extend this interval."
                })
                var start = range.first; var end = range.last
                val from = Button(this@WorkoutImportActivity).apply { text = "Start: $start" }
                val until = Button(this@WorkoutImportActivity).apply { text = "End: $end" }
                fun pick(initial: java.time.LocalDate, action: (java.time.LocalDate) -> Unit) {
                    android.app.DatePickerDialog(this@WorkoutImportActivity, { _, year, month, day -> action(java.time.LocalDate.of(year, month + 1, day)) },
                        initial.year, initial.monthValue - 1, initial.dayOfMonth).apply {
                        datePicker.maxDate = java.time.LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()-1
                    }.show()
                }
                from.setOnClickListener { pick(start) { start = it; from.text = "Start: $start" } }
                until.setOnClickListener { pick(end) { end = it; until.text = "End: $end" } }
                box.addView(from); box.addView(until)
                val error = TextView(this@WorkoutImportActivity).apply { setTextColor(Brand.RED) }; box.addView(error)
                val dialog = AlertDialog.Builder(this@WorkoutImportActivity).setTitle("Confirm report dates")
                    .setView(box).setPositiveButton("Use these dates", null).setNegativeButton("Cancel", null).create()
                dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    try {
                        range.validate(start, end)
                        require(end < java.time.LocalDate.now()) { "CareLink exports completed days only. Today’s activity is saved; generate its combined report tomorrow." }
                        val result = Intent().putStringArrayListExtra("workoutIds", ArrayList(ids.distinct()))
                            .putExtra("reportStart", start.toString()).putExtra("reportEnd", end.toString())
                            .putExtra("exportPdf", pending.getBoolean("exportPdf", true)).putExtra("exportCsv", pending.getBoolean("exportCsv", true))
                        if (callingActivity != null) setResult(RESULT_OK, result)
                        else startActivity(Intent(this@WorkoutImportActivity, MainActivity::class.java).setAction(ACTION_REPORT)
                            .putExtras(result).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                        dialog.dismiss(); finish()
                    } catch (failure: IllegalArgumentException) { error.text = failure.message }
                } }
                dialog.show()
            } catch (failure: CancellationException) { throw failure }
            catch (failure: Exception) { status.text = failure.message ?: "Could not prepare activity selection." }
        }
    }
    private fun importSelection(uris: List<Uri>) {
        if (busy) return
        if (uris.size !in 1..50) { status.text = "Select 1 to 50 FIT files."; return }
        busy = true; watch?.cancel(); status.text = "Validating ${uris.size} FIT files…"
        scope.launch {
            val entries = mutableListOf<WorkoutStore.Entry>()
            val failures = mutableListOf<String>()
            try {
                uris.forEachIndexed { index, uri ->
                    status.text = "Importing activity ${index + 1} of ${uris.size}…"
                    try { entries += withContext(Dispatchers.IO) { store.import(uri).first } }
                    catch (failure: CancellationException) { throw failure }
                    catch (failure: Exception) { failures += "File ${index + 1}: ${failure.message ?: "Could not import FIT"}" }
                }
                val generate = pending.getBoolean("report", false)
                pending.edit().remove("since").remove("report").apply(); ExportDownloadService.stop(this@WorkoutImportActivity)
                val ids = entries.map { it.id }.distinct()
                if (!generate) {
                    status.text = "${ids.size} activities saved; ${failures.size} files could not be imported. Open Viewer or Generate & export from Workouts."
                    if (failures.isNotEmpty()) AlertDialog.Builder(this@WorkoutImportActivity).setTitle("Import notes").setMessage(failures.joinToString("\n")).setPositiveButton("Close", null).show()
                } else if (failures.isNotEmpty()) {
                    status.text = "${ids.size} activities imported; ${failures.size} files could not be imported."
                    AlertDialog.Builder(this@WorkoutImportActivity).setTitle("FIT import results").setMessage(failures.joinToString("\n"))
                        .setPositiveButton(if (ids.isEmpty()) "Close" else "Report valid activities") { _, _ -> if (ids.isNotEmpty()) report(ids) }
                        .setNegativeButton("Cancel", null).show()
                } else report(ids)
            } finally { busy = false }
        }
    }
    @Deprecated("Platform result API")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (result != RESULT_OK) {
            if (request == FIT && pending.getLong("since", 0) == 0L) pending.edit().remove("report").apply()
            return
        }
        if (request == FIT) {
            val uris = data?.clipData?.let { clips -> (0 until clips.itemCount).map { clips.getItemAt(it).uri } }
                ?: listOfNotNull(data?.data)
            importSelection(uris.distinct()); return
        }
        val uri = data?.data ?: return
        if (request == FOLDER) runCatching { folder.remember(uri, data.flags)?.let { status.text = it }; watchFolder() }
            .onFailure { status.text = "Could not retain folder access. Choose a FIT file instead." }
    }
    override fun onDestroy() { watch?.cancel(); scope.cancel(); ExportDownloadService.stop(this); super.onDestroy() }
    companion object {
        const val ACTION_REPORT = "io.github.antonkulaga.glucowatch.phone.WORKOUT_REPORT"
        private const val FIT = 1
        private const val FOLDER = 2
        private const val BROWSER = 3
        private const val READY = "io.github.antonkulaga.glucowatch.phone.WORKOUT_IMPORTED"
    }
}
