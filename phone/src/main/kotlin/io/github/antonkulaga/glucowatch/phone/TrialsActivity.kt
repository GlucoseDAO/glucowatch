package io.github.antonkulaga.glucowatch.phone

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import glucowatch.core.GlucoseUnit
import glucowatch.core.trial.BadTrial
import glucowatch.core.trial.Completion
import glucowatch.core.trial.DueTask
import kotlin.math.roundToInt
import glucowatch.core.trial.GuessRefused
import glucowatch.core.trial.Outgoing
import glucowatch.core.trial.TrialTask
import glucowatch.core.trial.TrackChoice
import glucowatch.core.trial.TrialBackends
import glucowatch.core.trial.TrialConsent
import glucowatch.core.trial.TrialJoin
import glucowatch.core.trial.TrialLayout
import glucowatch.core.trial.TrialRow
import glucowatch.core.trial.TrialEndpoint
import glucowatch.core.trial.SharedFiles
import glucowatch.core.trial.TrialExport
import glucowatch.core.trial.TrialFailure
import glucowatch.core.trial.TrialFileLink
import glucowatch.core.trial.TrialInvite
import glucowatch.core.trial.TrialProgress
import glucowatch.core.trial.TrialProtocol
import glucowatch.core.trial.TrialRules
import glucowatch.core.trial.TrialSession
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Citizen trials on the phone (docs/citizen-trials.md). A person can host trials and take part in trials,
 * several at once. Solo trials are local sessions with no server or invitation; shared trials have two views:
 *
 * - A **host** makes a trial (a title, which data is shared and which is guessed, the server) and makes
 *   invitations: one string per invited person, with that person's own login inside.
 * - A **participant** opens one string. They see what the trial asks for and tick their own boxes; there is
 *   no server to set up. A host takes part through an invitation they make for themselves.
 *
 * Nothing leaves the phone before Start or after Stop, and only the data ticked for that trial. Trials do
 * not share anything: each has its own made-up person id, its own boxes and its own guesses, and one reading
 * goes to every running trial it was ticked for and to no other. A trial goes on in the background at its own interval
 * ([TrialRounds]); with "only while this screen is open", sharing runs while this screen is open;
 * readings taken meanwhile are sent when it is opened again.
 */
class TrialsActivity : PhoneScreenActivity(PhoneDestination.TRIALS) {
    private val scope = MainScope()
    private val store by lazy { TrialStore(this) }
    private val runner by lazy { TrialRunner(this) }
    private lateinit var body: LinearLayout
    private var page = "list"
    private var entries = mutableListOf<TrialEntry>()
    private var current: TrialEntry? = null
    private var loop: Job? = null
    private val status = mutableMapOf<String, String>()
    private var statusView: TextView? = null
    private val charts = mutableMapOf<String, TrialCurveView>()
    /** What the person typed or picked for a question but did not save yet, by trial and task: kept when the page is drawn again. */
    private val answerDrafts = mutableMapOf<String, String>()
    /** The questions the open page shows, so a round that makes another one due draws the page again. */
    private var shownDue: List<String> = emptyList()
    /** The completion each shared trial last sent from this phone, by trial id, so the same count is not sent again. */
    private val sentCompletion = mutableMapOf<String, Completion>()
    /**
     * Insulin doses and meals of the last day, from the phone's sources and its own log: what sugar-sugar showed
     * beside the line, so a guess can take them into account. Automatic micro-boluses and basal are left out.
     */
    private fun doseAndMealMarks(): List<TrialCurveView.Mark> {
        val since = System.currentTimeMillis() - 24 * 3_600_000L
        fun amount(v: Double) = if (v >= 10) v.roundToInt().toString() else "%.1f".format(java.util.Locale.ROOT, v)
        val state = runCatching { PhoneRepository(this).state() }.getOrNull()
        val logged = runCatching { FoodLog(this).all() }.getOrDefault(emptyList())
        val doses = (state?.treatments.orEmpty().filter { !it.automatic && it.basalRate == null }
            // The parts of one dual bolus are one mark here.
            .groupBy { it.timeMillis }.map { (at, parts) -> at to parts.sumOf { it.insulin } } +
            logged.filter { it.insulin > 0 }.map { it.timeMillis to it.insulin })
            .filter { it.first >= since && it.second > 0 }.distinct()
        val meals = (state?.treatments.orEmpty().map { it.timeMillis to it.carbs } + logged.filter { it.isMeal }.map { it.timeMillis to it.carbs })
            .filter { it.first >= since && it.second > 0 }.distinct()
        return doses.map { TrialCurveView.Mark(it.first, "${amount(it.second)} U") } + meals.map { TrialCurveView.Mark(it.first, "${amount(it.second)} g") }
    }

    /** Unfinished drawings by trial and track: the page is rebuilt on return and on each result, the drawing stays. */
    private val drafts = mutableMapOf<String, List<Double?>>()
    /** Each guessed track's line under its chart, redrawn with the chart, so "Loading…" gives way once readings come. */
    private val hints = mutableMapOf<String, TextView>()
    private val clock = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Android 13 and later hand Back to this callback; an app built for Android 16 no longer gets onBackPressed.
        if (android.os.Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, android.window.OnBackInvokedCallback { if (!up()) finish() })
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(4), dp(18), dp(28)) }
        setContentView(ScrollView(this).apply { setBackgroundColor(Brand.BACKGROUND); addView(body) })
        val auto = if (state == null && BuildConfig.DEBUG) intent.getStringExtra("trialAuto").orEmpty() else ""
        if ("leave" in auto) store.all().forEach { store.remove(it.id) }
        resultsToSave = state?.getString("results")?.let { java.io.File(it) }
        // A results file that was sent stays readable for the app that took it; an old one is not kept.
        results.tidy(System.currentTimeMillis(), keep = resultsToSave); trialFiles.tidy(System.currentTimeMillis())
        // Before 0.1.47 a sent trial file lay beside these two folders.
        java.io.File(cacheDir, "trials").listFiles()?.filter { it.isFile }?.forEach { it.delete() }
        entries = store.all().toMutableList()
        page = state?.getString("page") ?: "list"
        current = state?.getString("trial")?.let { id -> entries.firstOrNull { it.id == id } }
        val link = linkFrom(intent)
        when {
            state == null && link != null -> showJoin(link)
            else -> { show(); if (state == null && !openTrialLink(intent)) fileFrom(intent)?.let(::openFile) }
        }
        if (auto.isNotEmpty()) automate(auto, intent)
    }

    override fun onNewIntent(next: Intent) {
        super.onNewIntent(next)
        linkFrom(next)?.let(::showJoin) ?: run { if (!openTrialLink(next)) fileFrom(next)?.let(::openFile) }
    }

    @Deprecated("A one-off file pick; this screen has no ComponentActivity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_TRIAL && resultCode == RESULT_OK) data?.data?.let(::openFile)
        if (requestCode == SAVE_TRIAL && resultCode == RESULT_OK) {
            val trial = toSave; val uri = data?.data
            if (trial != null && uri != null) runCatching { contentResolver.openOutputStream(uri)?.use { it.write(fileText(trial).toByteArray(Charsets.UTF_8)) } }
                .onSuccess { android.widget.Toast.makeText(this, "Trial file saved", android.widget.Toast.LENGTH_SHORT).show() }
                .onFailure { android.widget.Toast.makeText(this, "The file could not be saved", android.widget.Toast.LENGTH_LONG).show() }
        }
        if (requestCode == SAVE_RESULTS) {
            val file = resultsToSave; val uri = data?.data
            if (resultCode == RESULT_OK && file != null && uri != null) scope.launch {
                val saved = withContext(Dispatchers.IO) { runCatching {
                    (contentResolver.openOutputStream(uri) ?: error("no file")).use { out -> file.inputStream().use { it.copyTo(out) } }; results.remove(file)
                } }
                android.widget.Toast.makeText(this@TrialsActivity, if (saved.isSuccess) "Results saved" else "The results could not be saved", android.widget.Toast.LENGTH_LONG).show()
            } else file?.let(results::remove)
            resultsToSave = null
        }
        toSave = null
    }

    /** The results file a "Save" pick waits to copy; kept across a rebuilt screen, since the picker may push this one out. */
    private var resultsToSave: java.io.File? = null

    /** A trial file handed to this screen: opened from a file manager or a chat (VIEW), or shared to it (SEND). */
    private fun fileFrom(intent: Intent): android.net.Uri? = when (intent.action) {
        Intent.ACTION_VIEW -> intent.data?.takeIf { it.scheme == "content" || it.scheme == "file" }
        Intent.ACTION_SEND -> @Suppress("DEPRECATION") (intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM))
        else -> null
    }

    /** Reads a trial file (at most [MAX_FILE] bytes) and shows it; a file that is not a trial says why. */
    private fun openFile(uri: android.net.Uri) {
        scope.launch {
            val read = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = contentResolver.openInputStream(uri)?.use { input -> java.io.ByteArrayOutputStream().also { out -> val buf = ByteArray(8192); while (out.size() <= MAX_FILE) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n) } }.toByteArray() } ?: error("The file could not be opened")
                    if (bytes.size > MAX_FILE) throw BadTrial("This file is too large to be a trial file")
                    TrialProtocol.parse(String(bytes, Charsets.UTF_8))
                }
            }
            showFile(read.getOrNull(), read.exceptionOrNull()?.let { (it as? BadTrial)?.message ?: "This is not a trial file." })
        }
    }

    /** The trial a "Save the trial file" pick waits to write. */
    private var toSave: TrialProtocol? = null

    /** A trial file's text: the canonical form, so it reads back with the same id anywhere. */
    private fun fileText(trial: TrialProtocol): String = trial.canonical()

    private fun fileName(trial: TrialProtocol): String =
        trial.title.replace(Regex("[^A-Za-z0-9]+"), "-").trim('-').lowercase().ifEmpty { "trial" }.take(40) + ".json"

    /** Hands the trial file to the app the person picks (a chat, mail, a drive), through this app's file provider. */
    private fun sendFile(trial: TrialProtocol) {
        val file = trialFiles.create(fileName(trial)).apply { writeText(fileText(trial)) }
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.photos", file)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, trial.title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Send the trial file")
            // This screen opens trial files too: without this the chooser can pick it alone and hand the file back here.
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(this, TrialsActivity::class.java)))
            // The chooser shows a preview of the file: it reads it under the same grant as the app picked.
            .apply { clipData = android.content.ClipData.newRawUri(trial.title, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) })
    }

    private fun saveFile(trial: TrialProtocol) {
        toSave = trial
        @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json").putExtra(Intent.EXTRA_TITLE, fileName(trial)), SAVE_TRIAL)
    }

    /** A trial-file link (a QR code a camera read) handed to this screen: shown as a trial file. False when it is none. */
    private fun openTrialLink(intent: Intent): Boolean {
        val text = intent.dataString ?: return false
        val read = runCatching { TrialFileLink.parse(text) }
        if (read.isSuccess && read.getOrNull() == null) return false
        showFile(read.getOrNull(), (read.exceptionOrNull() as? BadTrial)?.message)
        return true
    }

    /**
     * The trial as a QR code, black on white whatever the theme, since a camera needs the light border. It holds a
     * trial-file link, so a phone's camera opens this app at the trial; a file too long for a readable code says so.
     */
    private fun showQr(trial: TrialProtocol) {
        val link = TrialFileLink.link(trial) ?: run {
            AlertDialog.Builder(this).setMessage("This trial is too long for a QR code. Send or save its file instead.").setPositiveButton("OK", null).show(); return
        }
        val matrix = com.google.zxing.qrcode.QRCodeWriter().encode(link, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
            mapOf(com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M, com.google.zxing.EncodeHintType.MARGIN to 4))
        val small = android.graphics.Bitmap.createBitmap(matrix.width, matrix.height, android.graphics.Bitmap.Config.ARGB_8888)
        for (x in 0 until matrix.width) for (y in 0 until matrix.height) small.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        val side = minOf(resources.displayMetrics.widthPixels - dp(64), dp(320))
        val image = android.widget.ImageView(this).apply {
            setImageBitmap(android.graphics.Bitmap.createScaledBitmap(small, side, side, false)); tag = "qr"
            setPadding(dp(16), dp(16), dp(16), dp(8))
        }
        AlertDialog.Builder(this).setTitle(trial.title).setView(image)
            .setMessage("Scan it with another phone's camera. It opens GlucoWatch at this trial's file: its rules only, never readings or results.")
            .setPositiveButton("Done", null).show()
    }

    /**
     * Send and Save, for any trial file on screen. Each button says what the person who gets it can do, with the
     * explanation right under it: the file holds the rules only, never readings or results, and joining a shared trial
     * still needs the host's invitation (gluco-astra's walk: people sent the rules meaning to invite).
     */
    private fun shareButtons(into: LinearLayout, trial: TrialProtocol) {
        into.addView(caption("Pass on the rules"))
        into.addView(note("The trial file holds the rules only: the title, what is guessed and asked, and for how long. " +
            "Never readings, guesses, answers or results. Whoever gets it can play it on their own or make a new version; " +
            "it does not let anyone into a shared trial."))
        into.addView(button("Show the rules as a QR code", tag = "file-qr") { showQr(trial) })
        into.addView(note("For a phone next to you: its camera opens the rules in GlucoWatch."))
        into.addView(button("Send the rules to someone", tag = "file-send") { sendFile(trial) })
        into.addView(note("As a file, through a chat or mail app you pick."))
        into.addView(button("Save the rules as a file", tag = "file-save") { saveFile(trial) })
        into.addView(note("Into a folder you pick, for yourself."))
    }

    /**
     * A new version of [base]: the same rules with the changes typed here, naming [base] as the one it replaces. It is a
     * file to send or play; a running trial is never changed under the people in it.
     */
    private fun showEdit(base: TrialProtocol) {
        page = "edit"; current = null
        body.removeAllViews(); charts.clear(); hints.clear(); statusView = null; boardReload = null; progressReload = null
        body.addView(title("A new version"))
        body.addView(note("Change what you like. The new version names this one, so people who have it see what changed. The trial on this phone stays as it is."))
        body.addView(caption("Title")); val name = field("Title", base.title).also(body::addView)
        body.addView(caption("Description")); val about = field("What it is about", base.summary).also(body::addView)
        val minutes = base.predicted.map { rules ->
            body.addView(caption("${trackLabel(rules.track).replaceFirstChar(Char::uppercase)}: minutes you guess ahead"))
            rules.track to field("Minutes", (rules.horizonS / 60).toString(), 0).apply { inputType = InputType.TYPE_CLASS_NUMBER; tag = "minutes:${rules.track}" }.also(body::addView)
        }
        val said = note("")
        body.addView(button("Make the new version", primary = true, tag = "edit-make") {
            val next = try {
                val horizons = minutes.associate { (track, box) -> track to ((box.text.toString().toIntOrNull() ?: 0) * 60) }
                if (horizons.values.any { it !in 300..86400 }) throw BadTrial("Guess between 5 minutes and 24 hours ahead")
                TrialProtocol.parse(base.copy(title = name.text.toString().trim(), summary = about.text.toString().trim(),
                    tracks = base.tracks.map { r -> horizons[r.track]?.let { r.copy(horizonS = it) } ?: r }).editOf(base).canonical())
            } catch (e: BadTrial) { said.text = "⚠ ${e.message}"; return@button }
            if (next.changesFrom(base).isEmpty()) { said.text = "Nothing changed yet."; return@button }
            showFile(next, null)
        })
        body.addView(said)
        body.addView(button("Back") { page = "list"; show() })
    }

    /**
     * A trial file someone sent: what it asks, what changed from the version this phone already holds, and a solo game
     * on its rules. Joining the shared trial needs the host's invitation, which carries the server; a file has none.
     */
    /** A track as a person reads it, lower case inside a sentence: "heart rate", not heart_rate. */
    private fun trackLabel(track: String): String = (TrialRunner.available.toMap()[track] ?: track.replace('_', ' ')).lowercase()

    private fun showFile(trial: TrialProtocol?, problem: String?) {
        page = "file"; current = null
        body.removeAllViews(); charts.clear(); hints.clear(); statusView = null; boardReload = null; progressReload = null
        body.addView(title("A trial file"))
        if (trial == null) {
            body.addView(note("⚠ This is not a trial file" + (problem?.takeIf { it != "This is not a trial file." }?.let { ": " + it.replaceFirstChar(Char::lowercase) } ?: ".")))
            body.addView(button("Back") { page = "list"; show() })
            return
        }
        body.addView(caption(trial.title))
        if (trial.summary.isNotBlank()) body.addView(note(trial.summary))
        if (trial.organizer.isNotBlank()) body.addView(note("Run by ${trial.organizer}"))
        val lineage = trial.lineage(entries.flatMap { listOfNotNull(it.trial, it.file) })
        when {
            lineage.same -> body.addView(note("You already have this trial, the same version."))
            lineage.replaces != null -> {
                body.addView(caption("What changed since the version you have"))
                val changes = trial.changesFrom(lineage.replaces!!, ::trackLabel)
                body.addView(note(if (changes.isEmpty()) "Nothing in the rules; only its version." else changes.joinToString("\n") { "• $it" }).apply { tag = "changes" })
            }
            lineage.replacedBy != null -> body.addView(note("You already have a newer version of this trial, \"${lineage.replacedBy!!.title}\". This file is the older one."))
            trial.previous.isNotEmpty() -> body.addView(note("This is a new version of a trial this phone has not seen."))
        }
        body.addView(caption("It asks for"))
        if (trial.questionsOnly) body.addView(note("No readings and no guesses: only the questions below.")) else body.addView(note(trial.tracks.joinToString("\n") { rules ->
            val name = TrialRunner.available.toMap()[rules.track] ?: rules.track
            if (rules.predict) "• $name: you guess the next ${rules.horizonS / 60} min" else "• $name: shared only"
        }))
        if (trial.models.isNotEmpty()) {
            body.addView(caption("Models you are compared with"))
            body.addView(note(trial.models.joinToString("\n") { "• ${it.name}" + if (it.builtIn) "" else ", a model file you import" }))
        }
        if (trial.tasks.isNotEmpty()) {
            body.addView(caption("Questions"))
            // Grouped by when they are asked, so the schedule reads before anyone starts: "At 10:00 and 14:00", then its questions.
            body.addView(note(trial.tasks.groupBy { asked(it) }.entries.joinToString("\n\n") { (whenAsked, tasks) ->
                whenAsked.replaceFirstChar(Char::uppercase) + ":\n" + tasks.joinToString("\n") { "• ${it.prompt}" }
            }))
        }
        if (trial.streamed) body.addView(note("In the shared trial everyone guesses the host's readings. On your own you guess your own."))
        if (!trial.leaderboard) body.addView(note("The shared trial has no leaderboard: people see only their own results."))
        shareButtons(body, trial)
        val said = note("")
        body.addView(plain(soloKeeps(trial), "solo-keeps"))
        body.addView(button("Play it on my own", primary = true, tag = "file-solo") {
            val entry = try { TrialEntry.soloFrom(trial, PhoneSettingsStore(this).load().accountKey) }
                catch (e: BadTrial) { said.text = "⚠ ${e.message}"; return@button }
            store.save(entry); entries += entry; open(entry)
        })
        body.addView(said)
        body.addView(note("To join the shared trial, open the invitation link or QR code from its host."))
        body.addView(button("Back") { page = "list"; show() })
    }

    override fun onSaveInstanceState(out: Bundle) { out.putString("page", page); out.putString("results", resultsToSave?.path); out.putString("trial", current?.id); super.onSaveInstanceState(out) }
    override fun onResume() {
        super.onResume()
        // While this screen shows, its own loop plays every trial and the background rounds stand aside.
        TrialRounds.visible = true
        // A short interval's service may only start from a visible screen: after a reboot or Android's daily limit, here.
        TrialRounds.schedule(this)
        if (page == "trial" && current?.localOnly == true) show()
        // People join and guess while the host is elsewhere: coming back shows the table as it is now.
        if (System.currentTimeMillis() - progressReadMs >= 5_000L) progressReload?.invoke()
        scope.launch {
            // A background round may have played the trials since this screen read them: wait for it, then read them again.
            runner.idle()
            reloadIfBehind()
            startLoop()
        }
    }
    override fun onPause() { TrialRounds.visible = false; loop?.cancel(); loop = null; super.onPause() }

    /**
     * Reads the trials again when the store holds a newer copy of any (a background round played it): the screen then
     * never saves an old copy over what was scored or sent meanwhile. Forms being filled are left alone.
     */
    private fun reloadIfBehind() {
        val ids = entries.map { it.id }
        if (ids == store.all().map { it.id } && entries.all { store.rev(it.id) == it.rev }) return
        entries = store.all().toMutableList()
        current = current?.id?.let { id -> entries.firstOrNull { it.id == id } }
        if (page == "trial" && current == null) page = "list"
        if (page == "list" || page == "trial") show()
    }
    override fun onDestroy() { resultsUndecided.forEach(results::remove); scope.cancel(); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!up()) @Suppress("DEPRECATION") super.onBackPressed()
    }

    /** Back inside Trials: from a trial or a form to the list. False on the list, where Back leaves the screen. */
    private fun up(): Boolean { if (page == "list") return false; page = "list"; current = null; show(); return true }

    /** A trial string this screen was opened with: tapped in a chat, scanned by the camera, or shared to the app. */
    private fun linkFrom(intent: Intent): String? =
        (intent.dataString ?: intent.getStringExtra(Intent.EXTRA_TEXT))?.takeIf { TrialInvite.parse(it) != null }

    // ---- pages ----

    private fun show() {
        body.removeAllViews(); charts.clear(); hints.clear(); statusView = null; boardReload = null; progressReload = null
        val entry = current
        when {
            page == "solo" -> showSolo()
            page == "make" -> showMake()
            page == "join" -> showJoin("")
            page == "trial" && entry != null -> showTrial(entry)
            else -> showList()
        }
    }

    /** Opens [entry]'s page at its top: Create and Join stand at the bottom of long forms, and the page kept their place. */
    private fun open(entry: TrialEntry) {
        current = entry; page = "trial"; show()
        body.post { (body.parent as? ScrollView)?.scrollTo(0, 0) }
    }

    private fun showList() {
        page = "list"; current = null
        body.addView(title("Trials"))
        body.addView(note("Guess how your own glucose or heart rate will go on, and see how close you were. " +
            "Play on this phone, or choose a shared trial with other people."))
        val solo = entries.filter { it.localOnly }
        val hosted = entries.filter { it.hosted }
        val joined = entries.filter { !it.hosted && !it.localOnly }
        if (solo.isNotEmpty()) {
            body.addView(caption("My solo trials"))
            solo.forEach { entry -> body.addView(button(line(entry), tag = "open:${entry.id}") { open(entry) }) }
        }
        if (hosted.isNotEmpty()) {
            body.addView(caption("Trials I host"))
            hosted.forEach { entry -> body.addView(button(line(entry), tag = "open:${entry.id}") { open(entry) }) }
        }
        if (joined.isNotEmpty()) {
            body.addView(caption("Trials I take part in"))
            joined.forEach { entry -> body.addView(button(line(entry), tag = "open:${entry.id}") { open(entry) }) }
        }
        if (entries.any { it.running && it.backgroundSeconds == 0 && !it.localOnly })
            body.addView(note("A trial set to \"only while this screen is open\" sends readings while this screen is open. What is read meanwhile is sent when you come back."))
        body.addView(caption(if (entries.isEmpty()) "Begin" else "More"))
        body.addView(button("Play on my own", primary = true) { page = "solo"; show() })
        body.addView(note("Your own readings, guesses and results stay on this phone. No server or invitation needed."))
        body.addView(button("Join a trial") { page = "join"; show() })
        body.addView(note("You got an invitation link or QR code from a trial's host."))
        body.addView(button("Open a trial file") {
            @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_TRIAL)
        })
        body.addView(note("Someone sent you a trial's file. You see what it asks and play it on your own."))
        body.addView(button("Host a trial") { page = "make"; show() })
        body.addView(note("You have a server for it and want to invite other people."))
        body.addView(note("This is a game with your own readings, not medical advice."))
    }

    private fun line(entry: TrialEntry): String = entry.trial.title + "  ·  " + when {
        entry.localOnly -> if (entry.running) "running on this phone" else "saved on this phone"
        entry.running -> "sharing"
        entry.session != null -> "not sharing"
        else -> "${entry.invitations.size} invited"
    }

    // ---- playing alone, without a trial server ----

    private fun showSolo() {
        page = "solo"
        body.removeAllViews()
        val name = field("Title, for example My next hour", "My solo trial")
        val boxes = TrialRunner.available.map { (track, label) ->
            Triple(track, CheckBox(this).apply {
                text = "Use $label"; isChecked = track == TrialRunner.GLUCOSE; setTextColor(Brand.TEXT); textSize = 16f
            }, predict(track == TrialRunner.GLUCOSE))
        }
        val result = note("")
        body.addView(title("Play on my own"))
        body.addView(note("Use readings already available to this phone. This trial keeps its charts, guesses and scores here; it has no server, invitations or other players."))
        body.addView(caption("Title")); body.addView(name)
        body.addView(caption("What I want to use"))
        boxes.forEach { (_, use, prediction) -> body.addView(row(use, prediction)); bind(use, prediction) }
        body.addView(caption("How far ahead you guess"))
        val (lengthView, length) = lengthChooser(result)
        body.addView(lengthView)
        body.addView(note("Predict lets you draw a guess, a point every five minutes, for glucose and heart rate alike. " +
            "Heart rate needs samples available through Health Connect. Demo data works without an account or network."))
        body.addView(button("Create solo trial", primary = true, tag = "solo-create") {
            val horizon = length() ?: return@button
            val tracks = boxes.filter { it.second.isChecked }.mapNotNull { (track, _, prediction) -> TrialRunner.rulesFor(track, prediction.isChecked, horizon) }
            val entry = try { TrialEntry.solo(name.text.toString(), tracks, PhoneSettingsStore(this).load().accountKey) }
                catch (e: BadTrial) { result.text = e.message; return@button }
            store.save(entry); entries += entry; open(entry)
        })
        body.addView(result)
        body.addView(button("Back") { page = "list"; show() })
    }

    // ---- the host's view ----

    private var serverTest: kotlinx.coroutines.Job? = null
    private var serverTyping: kotlinx.coroutines.Job? = null

    private fun showMake() {
        page = "make"
        body.removeAllViews()
        val saved = store.lastHost
        val name = field("Title, for example Lunch and pulse", intent.getStringExtra("trialTitle").orEmpty().takeIf { BuildConfig.DEBUG }.orEmpty())
        val url = field("Server address (Apache IoTDB), https://…", saved?.url.orEmpty(), InputType.TYPE_TEXT_VARIATION_URI)
        val user = field("Host login", saved?.user.orEmpty())
        val password = field("Password", saved?.password.orEmpty(), InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val boxes = TrialRunner.available.map { (track, label) -> Triple(track, share(label, true), predict(track == TrialRunner.GLUCOSE)) }
        val result = note("")
        body.addView(title("Host a trial"))
        body.addView(caption("Title")); body.addView(name)
        body.addView(caption("What the trial asks people for"))
        body.addView(note("Share: the readings are sent while a person's trial runs. Predict: people also draw guesses for it."))
        boxes.forEach { (_, shareBox, predictBox) -> body.addView(row(shareBox, predictBox)) }
        body.addView(caption("How far ahead people guess"))
        val (lengthView, length) = lengthChooser(result)
        body.addView(lengthView)
        body.addView(caption("Whose readings do people guess?"))
        val whose = android.widget.RadioGroup(this)
        fun choice(text: String, tag: String, about: String) = android.widget.RadioButton(this).apply {
            this.text = text; id = View.generateViewId(); this.tag = tag; setTextColor(Brand.TEXT); textSize = 16f
        }.also { whose.addView(it); whose.addView(note(about).apply { setPadding(dp(32), 0, 0, dp(6)) }) }
        val theirs = choice("Everyone guesses their own", "own-readings", "Each person needs a source of their own on their phone.")
        val streamed = choice("Everyone guesses mine", "streamed",
            "For people without a sensor. Your phone streams the ticked data, and everyone you invite sees it.")
        whose.check(if (BuildConfig.DEBUG && intent.getBooleanExtra("trialStreamed", false)) streamed.id else theirs.id)
        body.addView(whose)
        // What a host's institution may require before anyone joins (GDPR and the like): folded away until asked for (D48).
        val study = switch("This is a research study", "study", false)
        body.addView(study)
        body.addView(note("Adds a consent form. Everyone reads it and agrees before they can join, and their agreement is recorded on the server."))
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        fun line(label: String, hint: String, value: String = "", type: Int = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES): EditText {
            form.addView(note(label))
            return field(hint, value, type).apply { contentDescription = label }.also(form::addView)
        }
        val controller = line("Who is responsible for the data", "Needed")
        val contact = line("Contact for questions, withdrawal and deletion", "Needed", type = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val purpose = line("What the data is for", "Needed").apply {
            // Up to 1000 characters: it wraps, so the host reads all of what participants will read.
            isSingleLine = false; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val days = line("Kept for how many days", "Needed", "365").apply { inputType = InputType.TYPE_CLASS_NUMBER }
        val basis = line("Legal basis (optional)", "Optional", "Consent of the participant")
        val link = line("Link to the information sheet (optional)", "https://…", type = InputType.TYPE_TEXT_VARIATION_URI)
        form.addView(note("The filled-in lines are suggestions. Check them against what your institution asks for."))
        body.addView(form)
        // The suggested purpose follows the choices above until the host writes their own.
        var suggested = ""
        fun suggest() {
            if (purpose.text.toString() != suggested) return
            val guessed = boxes.filter { it.second.isChecked && it.third.isChecked }.map { trackLabel(it.first) }
            suggested = if (guessed.isEmpty()) "Research" else "Research: how well people predict ${if (streamed.isChecked) "another person's" else "their own"} ${guessed.joinToString(" and ")}"
            purpose.setText(suggested)
        }
        suggest()
        whose.setOnCheckedChangeListener { _, _ -> suggest() }
        boxes.forEach { (_, shareBox, predictBox) -> bind(shareBox, predictBox) { suggest() } }
        study.setOnCheckedChangeListener { _, on -> form.visibility = if (on) View.VISIBLE else View.GONE }
        val board = switch("Show people a leaderboard", "leaderboard", true)
        val boardNote = note("")
        fun sayBoard() {
            boardNote.text = if (board.isChecked) "Everyone in the trial sees how close everyone's guesses came, by number, never by name."
                else "Each person sees only their own results; you still see everyone's. Their invitation cannot read other people's data on the server either."
        }
        sayBoard(); board.setOnCheckedChangeListener { _, _ -> sayBoard() }
        body.addView(board); body.addView(boardNote)
        body.addView(caption("Where the trial runs"))
        body.addView(url); body.addView(user); body.addView(password)
        body.addView(note("An Apache IoTDB you run, with a login that may make invitations. Readings go only there. " +
            "The people you invite never see this address or login."))
        // D21: the server is tested on its own once address, login and password are typed; the line under it is
        // the lamp, and a failure also comes once as a toast. "Test again" stays for a person who wants it.
        val lamp = note("")
        fun testServer(quietly: Boolean) {
            val endpoint = TrialEndpoint(url.text.toString().trim(), user.text.toString().trim(), password.text.toString())
            if (endpoint.url.isBlank() || endpoint.user.isBlank() || endpoint.password.isEmpty()) { lamp.text = ""; return }
            if (!endpoint.url.startsWith("http")) { lamp.text = "● The server address starts with https:// (or http:// on your own network)."; lamp.setTextColor(Brand.RED); return }
            lamp.text = "● Checking the server…"; lamp.setTextColor(Brand.YELLOW)
            serverTest?.cancel()
            serverTest = scope.launch {
                val problem = withContext(Dispatchers.IO) {
                    try {
                        val backend = TrialBackends.open(endpoint)
                        backend.participants("000000000000")
                        backend.storageProblem()
                    } catch (e: TrialFailure) { e.message }
                }
                lamp.text = if (problem == null) "● The server answers, takes this login and can store data." else "● ⚠ $problem"
                lamp.setTextColor(if (problem == null) Brand.GREEN else Brand.RED)
                if (problem != null) android.widget.Toast.makeText(this@TrialsActivity, problem, android.widget.Toast.LENGTH_LONG).show()
                else if (!quietly) android.widget.Toast.makeText(this@TrialsActivity, "The server is ready", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        val watcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                serverTyping?.cancel()
                serverTyping = scope.launch { kotlinx.coroutines.delay(1_500); testServer(quietly = true) }
            }
        }
        listOf(url, user, password).forEach { it.addTextChangedListener(watcher) }
        body.addView(lamp)
        body.addView(button("Test again") { serverTyping?.cancel(); testServer(quietly = false) })
        testServer(quietly = true)
        body.addView(button("Create", primary = true) {
            val endpoint = TrialEndpoint(url.text.toString().trim(), user.text.toString().trim(), password.text.toString())
            val horizon = length() ?: return@button
            val tracks = boxes.filter { it.second.isChecked }.mapNotNull { (track, _, predictBox) -> TrialRunner.rulesFor(track, predictBox.isChecked, horizon) }
            val filled = listOf(controller, contact, purpose, days, basis, link).map { it.text.toString().trim() }
            val consent = if (!study.isChecked) null else try {
                TrialConsent(filled[0], filled[1], filled[2], filled[3].toIntOrNull() ?: 0, filled[4], filled[5])
            } catch (e: BadTrial) { result.text = e.message; return@button }
            when {
                name.text.isBlank() -> result.text = "Give the trial a title."
                tracks.isEmpty() -> result.text = "Tick at least one kind of data to share."
                !endpoint.url.startsWith("http") -> result.text = "The server address starts with https:// (or http:// on your own network)."
                else -> create(name.text.toString(), tracks, endpoint, result, if (streamed.isChecked) TrialProtocol.HOST else "", consent, board.isChecked)
            }
        })
        body.addView(result)
        body.addView(button("Back") { page = "list"; show() })
    }

    private fun create(name: String, tracks: List<TrialRules>, endpoint: TrialEndpoint, result: TextView, subject: String = "", consent: TrialConsent? = null, leaderboard: Boolean = true) {
        // The random part keeps this trial apart from any other with the same title and rules on the server.
        val trial = try { TrialProtocol.parse(TrialProtocol.of(name.trim(), "", "", tracks, TrialProtocol.newNonce(), subject, consent, leaderboard = leaderboard).canonical()) } catch (e: BadTrial) { result.text = e.message; return }
        host(trial, endpoint, result)
    }

    /** Stores [trial] on the host's server and opens it as a trial this phone hosts. */
    private fun host(trial: TrialProtocol, endpoint: TrialEndpoint, result: TextView) {
        result.text = "Storing the trial on the server…"
        scope.launch {
            val problem = withContext(Dispatchers.IO) {
                try { TrialBackends.open(endpoint).let { it.storageProblem() ?: run { it.register(trial, System.currentTimeMillis()); null } } } catch (e: TrialFailure) { e.message }
            }
            if (problem != null) { result.text = "⚠ $problem"; return@launch }
            store.lastHost = endpoint
            val entry = TrialEntry(trial, host = endpoint)
            store.save(entry); entries += entry
            open(entry)
        }
    }

    /**
     * Makes [count] invitations: a login per person, held to that person's branch, and the string that carries
     * it. Returns the ones made, in order, and the problem that stopped it early, if any. The list is changed
     * here, on the screen's thread, so two requests cannot mix their invitations up.
     */
    private suspend fun invite(entry: TrialEntry, count: Int, label: String? = null): Pair<List<TrialInvitation>, String?> {
        val host = entry.host ?: return emptyList<TrialInvitation>() to "Only the host makes invitations"
        val made = mutableListOf<TrialInvitation>()
        var problem: String? = null
        repeat(count) {
            if (problem != null) return@repeat
            val person = TrialSession.newPerson()
            val own = withContext(Dispatchers.IO) {
                try { TrialBackends.open(host).invite(entry.trial, person, TrialSession.newPassword()) } catch (e: TrialFailure) { problem = e.message; null }
            } ?: return@repeat
            val invitation = TrialInvitation(person, label ?: "Person ${entry.invitations.count { it.label.startsWith("Person ") } + 1}", TrialInvite(own, entry.id, person).link())
            entry.invitations += invitation; made += invitation
            store.save(entry)
        }
        return made to problem
    }

    private fun showHost(entry: TrialEntry) {
        val host = entry.host ?: return
        body.addView(caption("You host this trial"))
        body.addView(note("Each person you invite gets one invitation link, which lets that one person join this shared trial; send each link to one person only. They write only their own " +
            if (entry.trial.questionsOnly) "answers; written notes stay on their phones." else listOfNotNull(
                "readings".takeIf { !entry.trial.streamed }, "guesses".takeIf { entry.trial.predicted.isNotEmpty() },
                "scores".takeIf { entry.trial.predicted.isNotEmpty() }, "answers".takeIf { entry.trial.tasks.isNotEmpty() },
            ).let { if (it.size < 2) it.joinToString() else it.dropLast(1).joinToString(", ") + " and " + it.last() } + "."))
        if (entry.trial.streamed) body.addView(note("Everyone you invite guesses your readings. Stream them below; they keep going with the screen closed, at the interval you choose."))
        val count = field("How many", "1").apply { inputType = InputType.TYPE_CLASS_NUMBER }
        val result = note("")
        val make = button("Make invitations", primary = true) {}
        make.setOnClickListener {
            val wanted = count.text.toString().toIntOrNull()?.coerceIn(1, 50) ?: 1
            result.text = "Making $wanted…"; make.isEnabled = false
            scope.launch {
                val (_, problem) = invite(entry, wanted)
                if (problem != null) { result.text = "⚠ $problem"; make.isEnabled = true } else if (current === entry) show()
            }
        }
        body.addView(row(count, make)); body.addView(result)
        // Who has really sent something, as the server sees it: an invitation handed out is not yet a participant.
        val labels = mutableMapOf<String, TextView>()
        body.addView(caption("Who has done how much"))
        val table = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "host-progress" }
        body.addView(table)
        fun load() {
            progressReadMs = System.currentTimeMillis()
            if (table.childCount == 0) table.addView(note("Reading…"))
            scope.launch {
                val read = withContext(Dispatchers.IO) { runCatching { TrialBackends.open(host).progress(entry.trial) } }
                if (current !== entry) return@launch
                table.removeAllViews()
                read.onSuccess { people ->
                    progressTable(table, entry, people)
                    // Beside each invitation: whether its person has started.
                    val here = people.map { it.person }.toSet()
                    labels.forEach { (person, label) -> if (person in here && !label.text.endsWith(HAS_SENT)) label.text = "${label.text}$HAS_SENT" }
                }.onFailure { table.addView(note("⚠ ${it.message ?: "The server could not be read"}")) }
            }
        }
        body.addView(button("Refresh", tag = "progress-refresh") { load() })
        progressReload = ::load
        load()
        body.addView(caption("Export the results"))
        body.addView(note("One file with everyone's readings, guesses, scores and answers. People are numbers, never names. You then choose where to save or send it."))
        val exported = note("").apply { tag = "export-said" }
        val csv = button("CSV", tag = "export-csv") {}
        val parquet = button("Parquet", tag = "export-parquet") {}
        csv.setOnClickListener { export(entry, host, false, exported, csv, parquet) }
        parquet.setOnClickListener { export(entry, host, true, exported, csv, parquet) }
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            listOf(csv, parquet).forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
        })
        body.addView(note("CSV opens in a spreadsheet. Parquet is for Python, R and other analysis tools."))
        body.addView(exported)
        if (entry.invitations.isNotEmpty()) body.addView(caption("Invitations"))
        entry.invitations.forEach { invitation ->
            val mine = invitation.person == entry.session?.person
            val label = note(if (mine) "${invitation.label} (this phone)" else invitation.label)
            labels[invitation.person] = label
            body.addView(row(label, row(
                button("Send", tag = "share:${invitation.person}") {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, invitation.link), "Invitation to ${entry.trial.title}"))
                }, button("Copy", tag = "copy:${invitation.person}") {
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Trial invitation", invitation.link))
                    statusView?.text = "${invitation.label}'s invitation link is copied"
                })))
        }
        if (entry.session == null && entry.trial.streamed) {
            val streamNote = note("Streaming stops by itself after ${TrialRounds.span(TrialRounds.DEFAULT_LENGTH_S)}; once it runs, Run longer extends it.")
            body.addView(button("Stream my readings", primary = true, tag = "stream") {
                // Never a made-up curve as if it were the host's (D23): demo data streams only in a development build.
                val own = PhoneSettingsStore(this).load()
                if (!own.connected && entry.trial.track(TrialRunner.GLUCOSE) != null) { streamNote.text = "Connect your glucose source first (Connect tab): there is nothing to stream yet."; return@button }
                if (own.demo && !BuildConfig.DEBUG) { streamNote.text = "This phone shows demo data, which is made up. Choose your real source under Connect to stream."; return@button }
                // The host writes their own branch with the host login; no invitation is made for it.
                entry.mine = host
                entry.session = TrialSession(entry.trial, TrialProtocol.HOST, entry.trial.tracks.associate { it.track to TrackChoice(share = true, predict = false) })
                    .apply { start(System.currentTimeMillis()) }
                entry.began(System.currentTimeMillis())
                store.save(entry)
                TrialRounds.schedule(this)
                show(); startLoop()
            })
            body.addView(streamNote)
        } else if (entry.session == null) {
            val own = note("")
            var warned = false
            body.addView(button("Take part myself", tag = "self") {
                own.text = "Making your own invitation…"
                val again = warned
                warned = false
                scope.launch {
                    // A trial with a data protection notice is joined like anyone else's: the notice, the box and what Join sends.
                    if (entry.trial.consent != null) {
                        val mine = entry.invitations.lastOrNull { it.label == "You" } ?: invite(entry, 1, label = "You").let { (made, problem) ->
                            made.firstOrNull() ?: run { own.text = "⚠ ${problem ?: "No invitation was made"}"; return@launch } }
                        if (current === entry) showJoin(mine.link)
                        return@launch
                    }
                    val (made, problem) = invite(entry, 1, label = "You")
                    val invite = made.firstOrNull()?.let { TrialInvite.parse(it.link) }
                    if (invite == null) { own.text = "⚠ ${problem ?: "No invitation was made"}"; return@launch }
                    enter(entry, invite, entry.trial.tracks.associate { it.track to TrackChoice(share = true, predict = it.predict) }, again) { warned = true }?.let { own.text = "⚠ $it" }
                }
            })
            body.addView(own)
        }
    }

    /** One row per invited or seen person: guesses, scores, questions and when they last sent anything. */
    private fun progressTable(into: LinearLayout, entry: TrialEntry, people: List<TrialProgress>) {
        val invited = entry.invitations.associate { it.person to if (it.person == entry.session?.person) "You" else it.label }
        val seen = people.associateBy { it.person }
        val rows = invited.keys.toList() + people.map { it.person }.filter { it !in invited }
        if (rows.isEmpty()) { into.addView(note("Nobody is invited yet.")); return }
        val guesses = entry.trial.predicted.isNotEmpty(); val asks = entry.trial.tasks.isNotEmpty()
        fun line(cells: List<String>, head: Boolean = false) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(0, dp(if (head) 2 else 8), 0, dp(if (head) 2 else 8))
            cells.forEachIndexed { i, text -> addView(TextView(context).apply {
                this.text = text; textSize = if (head) 13f else 15f; setTextColor(if (head) Brand.MUTED else Brand.TEXT)
                gravity = if (i == 0) android.view.Gravity.START else android.view.Gravity.END
            }, LinearLayout.LayoutParams(0, -2, if (i == 0) 1.7f else if (i == cells.lastIndex) 1.5f else 1.2f)) }
        }
        into.addView(line(listOfNotNull("Person", "Guesses".takeIf { guesses }, "Scored".takeIf { guesses }, "Questions".takeIf { asks }, "Last sent"), head = true))
        rows.forEach { person ->
            val p = seen[person]
            val done = p?.completion
            into.addView(line(listOfNotNull((invited[person] ?: "p$person") + (if (person in invited) "\np$person" else ""),
                "${p?.guesses ?: 0}".takeIf { guesses }, "${p?.scored ?: 0}".takeIf { guesses },
                (if (done == null) "none yet" else "${done.answered} of ${done.asked}" + done.percent?.let { "\n$it %" }.orEmpty()).takeIf { asks },
                if (p?.withdrawn == true) "withdrew" else p?.lastMs?.let(::lastSent) ?: "not yet")).apply { tag = "progress:$person" })
        }
        val skipped = people.filter { (it.completion?.skipped ?: 0) > 0 }
        into.addView(note("${people.size} of ${rows.size} ${if (rows.size == 1) "person has" else "people have"} sent something." +
            (if (skipped.isNotEmpty()) " Questions skipped: " + skipped.joinToString(", ") { "${invited[it.person] ?: "p${it.person}"} ${it.completion!!.skipped}" } + "." else "") +
            (if (asks) " Each phone updates its questions when its trial page is opened." else "")))
    }

    /** "today 09:40", or the day and time of an earlier one. */
    private fun lastSent(ms: Long): String {
        val at = Instant.ofEpochMilli(ms)
        return if (at.atZone(ZoneId.systemDefault()).toLocalDate() == java.time.LocalDate.now()) "today ${clock.format(at)}" else stamp.format(at)
    }

    /** Reads the whole trial from its server into one file, then asks where it goes. A file cut short is never offered. */
    private fun export(entry: TrialEntry, host: TrialEndpoint, parquet: Boolean, said: TextView, vararg buttons: Button) {
        buttons.forEach { it.isEnabled = false }
        said.text = "Reading everyone's results from the server…"
        scope.launch {
            val made = withContext(Dispatchers.IO) {
                runCatching {
                    val day = java.time.LocalDate.now()
                    val file = results.create("${fileName(entry.trial).removeSuffix(".json")}-results-$day.${if (parquet) "parquet" else "csv"}")
                    try {
                        resultsUndecided += file
                        val backend = TrialBackends.open(host)
                        file to if (parquet) file.outputStream().buffered().use { TrialExport.writeParquet(backend, entry.trial, it) }
                            else file.bufferedWriter().use { TrialExport.write(backend, entry.trial, it) }
                    } catch (e: Throwable) { results.remove(file); throw e }
                }
            }
            buttons.forEach { it.isEnabled = true }
            made.onFailure { if (it is CancellationException) throw it; said.text = "⚠ No file was made: ${it.message}" }
            made.onSuccess { (file, rows) ->
                if (rows == 0) { results.remove(file); said.text = "Nobody has sent anything yet, so there is nothing to export."; return@launch }
                said.text = "${file.name}: $rows rows, read at ${clock.format(Instant.now())}."
                if (isFinishing || isDestroyed) { results.remove(file); return@launch }
                AlertDialog.Builder(this@TrialsActivity).setTitle("The results are ready").setMessage("${file.name}, $rows rows.\n\nIt holds other people's health data: keep it as you told them you would.")
                    .setPositiveButton("Save") { _, _ -> resultsUndecided -= file; saveResults(file) }
                    .setNeutralButton("Send") { _, _ -> resultsUndecided -= file; sendResults(entry, file) }
                    .setNegativeButton("Cancel") { dialog, _ -> dialog.cancel() }
                    .setOnCancelListener { results.remove(file); said.text = "" }.show()
            }
        }
    }

    /** Exported results and sent trial files: each share has a path of its own, so a late reader never gets another's. */
    private val results by lazy { SharedFiles(java.io.File(cacheDir, "trials/results")) }
    /** An export being written, or waiting for Save or Send: other people's health data, removed when this screen goes. */
    private val resultsUndecided: MutableSet<java.io.File> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val trialFiles by lazy { SharedFiles(java.io.File(cacheDir, "trials/files")) }

    private fun mime(file: java.io.File) = if (file.extension == "csv") "text/csv" else "application/vnd.apache.parquet"

    private fun saveResults(file: java.io.File) {
        resultsToSave = file
        @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(mime(file)).putExtra(Intent.EXTRA_TITLE, file.name), SAVE_RESULTS)
    }

    private fun sendResults(entry: TrialEntry, file: java.io.File) {
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.photos", file)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime(file)).putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "${entry.trial.title}: results").apply { clipData = ClipData.newRawUri(file.name, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) },
            "Send the results"))
    }

    // ---- the participant's view ----

    private fun showJoin(link: String) {
        page = "join"; current = null
        body.removeAllViews()
        // The string holds a login. Opened from a link it is not put on the screen at all, and a pasted one is
        // shown as dots, so a glance or a screenshot does not give the invitation away.
        val pasted = field("Paste the invitation link", "", InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val found = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val result = note("")
        body.addView(title("Join a trial"))
        if (link.isBlank()) {
            body.addView(note("Open the invitation link or QR code you got from the host on this phone, or paste the link here. There is nothing else to set up."))
            body.addView(pasted)
        } else {
            body.addView(note("You opened an invitation. There is nothing else to set up."))
        }
        val read = button("Open the invitation", primary = true) {}
        read.setOnClickListener {
            val invite = TrialInvite.parse(link.ifBlank { pasted.text.toString() })
            when {
                invite == null -> result.text = "This is not an invitation link. One starts with glucowatch://trial"
                entries.any { it.id.startsWith(invite.trialId) && it.session != null } -> result.text = "You already take part in this trial."
                else -> {
                    result.text = "Opening the invitation on the trial's server, ${invite.endpoint.url.substringAfter("://").substringBefore('/').substringBefore(':')}…"
                    found.removeAllViews()
                    scope.launch {
                        val trial = withContext(Dispatchers.IO) { runCatching { TrialBackends.open(invite.endpoint).protocol(invite.trialId) } }
                        val protocol = trial.getOrNull()
                        when {
                            trial.isFailure -> {
                                result.text = "⚠ The trial's server could not be reached. Check that this phone is online, then tap Open the invitation again. " +
                                    "Nothing was shared. If it keeps failing, tell the person who invited you.\n(${trial.exceptionOrNull()?.message})"
                            }
                            protocol == null -> result.text = "The server has no such trial."
                            else -> { result.text = ""; offer(found, protocol, invite, result) }
                        }
                    }
                }
            }
        }
        body.addView(read); body.addView(result); body.addView(found)
        body.addView(button("Back") { page = "list"; show() })
        if (link.isNotBlank()) read.performClick()
    }

    /** What a trial asks for, with the person's own boxes: they join with what they tick, never more. */
    private fun offer(into: LinearLayout, trial: TrialProtocol, invite: TrialInvite, result: TextView) {
        into.addView(caption(trial.title))
        if (trial.summary.isNotBlank()) into.addView(note(trial.summary))
        if (trial.organizer.isNotBlank()) into.addView(note("Run by ${trial.organizer}"))
        trial.lineage(entries.flatMap { listOfNotNull(it.trial, it.file) }).replaces?.let { earlier ->
            into.addView(caption("What changed since the version you have"))
            val changes = trial.changesFrom(earlier, ::trackLabel)
            into.addView(note(if (changes.isEmpty()) "Nothing in the rules; only its version." else changes.joinToString("\n") { "• $it" }).apply { tag = "changes" })
        }
        if (trial.streamed) into.addView(note("In this trial everyone guesses the host's readings, so you need no sensor. " +
            "Nothing of yours is sent but the guesses you draw and how close they were${if (trial.tasks.isEmpty()) "" else ", and what you answer to its questions"}, under a made-up id, never your name. You can watch:"))
        else if (trial.questionsOnly) into.addView(note("This trial asks only questions: no readings and no guesses. You can skip any question."))
        else into.addView(note("You choose what you give. While you are sharing, the readings you tick go to the trial's server. " +
            "The host and the people with the trial's dashboard see them under a made-up id, never your name. " +
            "Predict also sends the guesses you draw and how close they were. This trial asks for:"))
        if (trial.predicted.isNotEmpty()) into.addView(note(if (trial.leaderboard) "The leaderboard shows everyone in the trial how close your guesses came, by a number, never your name."
            else "The leaderboard is off: in the app, only you and the host see your results.").apply { tag = "join-board" })
        val known = TrialRunner.available.toMap()
        val server = invite.endpoint.url.substringAfter("://").substringBefore('/').substringBefore(':')
        val sends = plain("", "join-sends")
        var boxesNow: () -> Map<String, TrackChoice> = { emptyMap() }
        val sendsRefresh = { sends.text = joinSends(trial, server, boxesNow()) }
        val boxes = trial.tracks.map { rules ->
            // In a streamed trial the readings are the host's: this phone need not have the track at all.
            val has = trial.streamed || rules.track in known
            val shareBox = (if (trial.streamed) CheckBox(this).apply { text = "Watch the host's ${known[rules.track] ?: rules.track}"; isChecked = true; setTextColor(Brand.TEXT); textSize = 16f }
                else share(known[rules.track] ?: rules.track, has)).apply { isEnabled = has }
            val predictBox = predict(has && rules.predict).apply { isEnabled = has && rules.predict; visibility = if (rules.predict) View.VISIBLE else View.INVISIBLE }
            into.addView(row(shareBox, predictBox)); bind(shareBox, predictBox, canPredict = rules.predict) { sendsRefresh() }
            if (!has) into.addView(note("This phone has no ${rules.track} to share."))
            Triple(rules.track, shareBox, predictBox)
        }
        val agreed = trial.consent?.let { consent ->
            into.addView(caption("Data protection"))
            into.addView(note(consentText(consent)))
            CheckBox(this).apply { text = "I have read this and agree to take part"; tag = "consent"; setTextColor(Brand.TEXT); textSize = 16f }.also(into::addView)
        }
        boxesNow = { boxes.associate { (track, shareBox, predictBox) -> track to TrackChoice(shareBox.isChecked, predictBox.isChecked) } }
        // What Join sends, and to whom, right above the button: the newly shared data where the decision is made.
        into.addView(caption("What Join sends"))
        into.addView(sends); sendsRefresh()
        // What Join answers stands beside the button: above a long data protection notice it would be off the screen.
        val said = note("").apply { tag = "joinSaid" }
        // A trial this phone left is joined again only by a second tap on this offer, after the first one said so.
        // The first tap belongs to the offer on screen: opening an invitation again, or another one, starts anew (#37).
        var warned = false
        into.addView(button("Join", primary = true) {
            result.text = ""
            if (agreed != null && !agreed.isChecked) { said.text = "Read the data protection notice and tick that you agree, or do not join."; return@button }
            val entry = entries.firstOrNull { it.id == trial.id } ?: TrialEntry(trial)
            val again = warned
            warned = false
            said.text = "Joining…"
            scope.launch {
                enter(entry, invite, boxes.associate { (track, shareBox, predictBox) -> track to TrackChoice(shareBox.isChecked, predictBox.isChecked) }, again) { warned = true }
                    ?.let { said.text = "⚠ $it" }
            }
        })
        into.addView(said)
    }

    /**
     * Takes a place in a trial. An invitation for one person is claimed first: a second phone that opens the
     * same string is told it is in use. A group string gives every phone a new made-up id.
     */
    /**
     * [leftBefore] is called when the answer is "you left this before": the caller's next Join, from the same offer,
     * is then the person's second start.
     */
    private suspend fun enter(entry: TrialEntry, invite: TrialInvite, choices: Map<String, TrackChoice>, again: Boolean = false, leftBefore: () -> Unit = {}): String? {
        if (entry.localOnly) return "A solo trial stays on this phone. Join the shared trial separately."
        val left = store.left(entry.id)
        // Nothing is claimed and no agreement is written for a trial this phone left, until the person asks again (#37).
        val outcome = withContext(Dispatchers.IO) {
            TrialJoin.enter(left, again, invite.person, entry.trial.consent != null, System.currentTimeMillis(), TrialSession::newPerson,
                claim = { person -> TrialBackends.open(invite.endpoint).claim(entry.id, person, store.device, System.currentTimeMillis()) },
                agree = { person, at -> TrialBackends.open(invite.endpoint).insert(entry.id, person, TrialLayout.CONSENT, listOf(TrialRow(at, mapOf(TrialLayout.GIVEN to 1.0)))) })
        }
        if (outcome is TrialJoin.Refused) { if (outcome.leftBefore) leftBefore(); return outcome.message }
        outcome as TrialJoin.Joined
        val self = outcome.person
        val agreedMs = outcome.agreedMs
        entry.mine = invite.endpoint
        entry.consentMs = agreedMs
        entry.session = TrialSession(entry.trial, self, choices)
        store.save(entry, again = outcome.again)
        // Rows of an earlier time in this trial were promised under other boxes: none of them goes out now.
        store.savePending(entry.id, emptyList())
        if (entries.none { it.id == entry.id }) entries += entry
        open(entry)
        return null
    }

    /**
     * Everyone's standing in a shared trial, read from the trial's server with this phone's own login (an invitation may
     * read the whole trial), laid out as sugar-sugar's board: a "Your place" card, then one table per guessed track
     * (tabs when there are several) with rank, player, scored points and average error. Medals for the top three, your
     * row marked, other people as "Player N" by rank; the host's stream is not a player.
     */
    private fun showLeaderboard(entry: TrialEntry) {
        // A host who takes part too reads with the host's login: their own invitation may not see the others.
        val endpoint = entry.host ?: entry.mine ?: return
        val tracks = entry.trial.predicted.ifEmpty { return }
        body.addView(caption(if (entry.trial.leaderboard) "Leaderboard" else "Leaderboard, only you see it"))
        if (!entry.trial.leaderboard) body.addView(note("You turned the leaderboard off: in the app, each person sees only their own results."))
        val known = TrialRunner.available.toMap()
        val me = entry.session?.person
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (tracks.size > 1) body.addView(tabs)
        val board = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(board)
        var tables: List<Pair<TrialRules, List<glucowatch.core.trial.TrialStanding>>> = emptyList()
        if (boardTrack !in tracks.map { it.track }) boardTrack = tracks.first().track

        fun cell(text: String, weight: Float, bold: Boolean = false, color: Int = Brand.TEXT, end: Boolean = false) = TextView(this).apply {
            this.text = text; textSize = 15f; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
            gravity = if (end) android.view.Gravity.END else android.view.Gravity.START
            layoutParams = LinearLayout.LayoutParams(0, -2, weight)
        }
        fun row(vararg cells: TextView, you: Boolean = false, head: Boolean = false) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(if (head) 6 else 11), dp(12), dp(if (head) 6 else 11))
            cells.forEach(::addView)
            if (you) background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Brand.ROW); cornerRadius = dp(10).toFloat(); setStroke(dp(1), Brand.TEXT)
            }
        }
        fun card() = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply { setColor(Brand.SURFACE); cornerRadius = dp(16).toFloat() }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(6), 0, dp(6)) }
        }

        fun draw() {
            board.removeAllViews(); tabs.removeAllViews()
            tracks.forEach { rules ->
                tabs.addView(button(known[rules.track] ?: rules.track, primary = rules.track == boardTrack, tag = "board-tab:${rules.track}") {
                    boardTrack = rules.track; draw()
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            val (rules, rows) = tables.firstOrNull { it.first.track == boardTrack } ?: return
            val ranked = rows.filter { it.meanError != null }
            val mine = ranked.indexOfFirst { it.person == me }
            // Your place, the hero of sugar-sugar's board.
            board.addView(card().apply {
                addView(TextView(this@TrialsActivity).apply { text = "YOUR PLACE"; textSize = 12f; setTextColor(Brand.MUTED); letterSpacing = 0.12f })
                if (mine >= 0) {
                    val place = mine + 1
                    addView(TextView(this@TrialsActivity).apply { text = "#$place of ${ranked.size}"; textSize = 34f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT) })
                    val top = kotlin.math.ceil(100.0 * place / ranked.size).toInt()
                    addView(TextView(this@TrialsActivity).apply {
                        text = "Top $top %  ·  your error ${err(rules, ranked[mine].meanError)} ${errorUnit(rules)}" +
                            if (ranked[mine].beatNoChange) "  ·  you beat \"no change\"" else ""
                        textSize = 15f; setTextColor(Brand.TEXT)
                    })
                } else addView(TextView(this@TrialsActivity).apply {
                    text = if (me == null || me == TrialProtocol.HOST) "You host this trial; the players are below."
                        else "Not ranked yet: lock a guess, and it counts once its time has passed."
                    textSize = 15f; setTextColor(Brand.TEXT); setPadding(0, dp(4), 0, 0)
                })
            })
            board.addView(card().apply {
                addView(TextView(this@TrialsActivity).apply {
                    text = "${known[rules.track] ?: rules.track}: average distance from what happened"; textSize = 15f
                    typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT); setPadding(0, 0, 0, dp(6))
                })
                if (ranked.isEmpty()) { addView(note("No guess has been scored yet. The board fills as guesses are scored.")); return@apply }
                addView(row(cell("#", 0.7f, color = Brand.MUTED), cell("Player", 2.6f, color = Brand.MUTED),
                    cell("Scored", 1.2f, color = Brand.MUTED, end = true), cell("Error, ${errorUnit(rules)}", 2f, color = Brand.MUTED, end = true), head = true))
                ranked.take(20).forEachIndexed { i, standing ->
                    val you = standing.person == me
                    val medal = when (i) { 0 -> "🥇"; 1 -> "🥈"; 2 -> "🥉"; else -> "${i + 1}" }
                    addView(row(cell(medal, 0.7f, bold = true), cell(if (you) "You" else "Player ${i + 1}", 2.6f, bold = you),
                        cell("${standing.scored}", 1.2f, color = Brand.MUTED, end = true),
                        cell(err(rules, standing.meanError) + if (standing.beatNoChange) " ✓" else "", 2f, bold = true, end = true), you = you).apply {
                        tag = "board:${rules.track}:$i"
                    })
                }
                if (mine >= 20) addView(row(cell("${mine + 1}", 0.7f, bold = true), cell("You", 2.6f, bold = true),
                    cell("${ranked[mine].scored}", 1.2f, color = Brand.MUTED, end = true), cell(one(ranked[mine].meanError), 2f, bold = true, end = true), you = true))
                val waiting = rows.size - ranked.size
                addView(note((if (waiting > 0) "$waiting more ${if (waiting == 1) "player has" else "players have"} no scored guess yet. " else "") +
                    "Ranked by average error: lower is better. Scored: how many guessed points have been checked so far. " +
                    "✓ beat \"no change\", a flat line at the last value.").apply { setPadding(0, dp(8), 0, 0) })
            })
        }
        fun load() {
            boardReadMs = System.currentTimeMillis()
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching { TrialBackends.open(endpoint).let { backend -> tracks.map { it to backend.standings(entry.id, it.track) } } }
                }
                result.onSuccess { tables = it; draw() }
                    .onFailure { board.removeAllViews(); board.addView(note("⚠ ${it.message ?: "The leaderboard could not be read"}")) }
            }
        }
        board.addView(note("Reading everyone's results…"))
        body.addView(button("Refresh leaderboard", tag = "board-refresh") { load() })
        boardReload = ::load
        load()
    }

    /** In a trial without a leaderboard: this person's own average for each guessed track, from this phone alone. */
    private fun showOwnResults(entry: TrialEntry, session: TrialSession) {
        val tracks = entry.trial.predicted.ifEmpty { return }
        body.addView(caption("Your results"))
        tracks.filter { session.choices[it.track]?.predict == true }.forEach { rules ->
            val (mine, flat, count) = session.standing(rules.track)
            body.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14)); tag = "own:${rules.track}"
                background = android.graphics.drawable.GradientDrawable().apply { setColor(Brand.SURFACE); cornerRadius = dp(16).toFloat() }
                addView(TextView(context).apply { text = trackLabel(rules.track).replaceFirstChar(Char::uppercase); textSize = 15f; setTextColor(Brand.MUTED) })
                addView(TextView(context).apply {
                    text = if (count > 0) "${err(rules, mine)} ${errorUnit(rules)}" else "No score yet"
                    textSize = if (count > 0) 30f else 18f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT)
                })
                addView(note(if (count > 0) "Average distance from what happened, over $count ${if (count == 1) "guess" else "guesses"}. \"No change\" was ${err(rules, flat)} ${errorUnit(rules)} away."
                    else "Lock a guess, and it is scored once its time has passed."))
            }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(6), 0, dp(6)) })
        }
        body.addView(note("The host turned the leaderboard off, so the app shows you only your own results."))
    }

    /** The track the leaderboard shows, kept while the page is rebuilt. */
    private var boardTrack = ""

    /** Reads the leaderboard shown on this page again; the round calls it, at most once a minute. */
    private var boardReload: (() -> Unit)? = null
    /** Reads the host's table of who has done how much again, and when it was last read. */
    private var progressReload: (() -> Unit)? = null
    private var progressReadMs = 0L
    private var boardReadMs = 0L

    /**
     * How often this trial goes on with the screen closed. Each send carries everything new since the last, so the choice
     * sets freshness and battery. Under five minutes it runs as a service with a notification, which uses more battery.
     */
    private var lengthLine: (() -> Unit)? = null
    private fun showLength(entry: TrialEntry, session: TrialSession) {
        lengthLine = null
        // Read each time it is said: the interval can change on this page, below.
        fun how() = when {
            // A questionnaire collects nothing by itself: its questions wait here until the page is opened.
            entry.trial.questionsOnly -> "Its questions show here whenever you open this page."
            entry.backgroundSeconds == 0 -> "It works only while this screen is open."
            else -> "With the screen closed it goes on ${TrialRounds.label(entry.backgroundSeconds).lowercase()}, which uses some battery."
        }
        if (session.running) {
            val end = entry.endsAtMs
            val now = System.currentTimeMillis()
            fun words() = if (end == null) "Runs until you stop it. ${how()}"
                else "Runs until ${stamp.format(Instant.ofEpochMilli(end))} (${left(end - System.currentTimeMillis())} left), then stops by itself. ${how()}"
            val line = note(words()).apply { tag = "length" }
            // The time left moves with each round, as the charts do.
            lengthLine = { line.text = words() }
            body.addView(line)
            body.addView(button("Run longer", tag = "length-more") {
                val labels = TrialRounds.EXTENSIONS.map { if (it == 0) "Until I stop it" else "${TrialRounds.span(it)} more" }
                AlertDialog.Builder(this).setTitle("Run this trial longer").setItems(labels.toTypedArray()) { _, which ->
                    val add = TrialRounds.EXTENSIONS[which]
                    val at = System.currentTimeMillis()
                    // The dialog may have stayed open past the end, and a round may have stopped the trial meanwhile: only
                    // the saved trial, still on the same run and not yet at its end, is made longer; nothing restarts here.
                    val saved = store.get(entry.id)
                    val live = saved?.session
                    if (saved == null || live == null || !live.running || live.sharingSince != session.sharingSince || saved.endsAtMs?.let { it <= at } == true) {
                        status[entry.id] = "This trial has already stopped. Start it again to run it longer."
                        reloadIfBehind(); show(); return@setItems
                    }
                    // From the end it has now; a trial with no end has nothing to add to.
                    saved.endsAtMs = if (add == 0) null else (saved.endsAtMs ?: at) + add * 1000L
                    if (add == 0) saved.lengthS = 0
                    store.saveIfCurrent(saved); reloadIfBehind(); show()
                }.setNegativeButton("Cancel", null).show()
            })
            return
        }
        // Folded: most people keep two hours, and Start stays one tap.
        val line = note("").apply { tag = "length" }
        fun say() { line.text = (if (entry.lengthS == 0) "Runs until you stop it. " else "Stops by itself after ${TrialRounds.span(entry.lengthS)}. ") + how() }
        say(); lengthLine = ::say
        body.addView(line)
        val group = android.widget.RadioGroup(this).apply { visibility = View.GONE }
        val change = button("Change trial duration", tag = "length-change") {}
        change.setOnClickListener { group.visibility = View.VISIBLE; change.visibility = View.GONE }
        TrialRounds.LENGTHS.forEach { seconds ->
            group.addView(android.widget.RadioButton(this).apply {
                id = View.generateViewId(); tag = "length:$seconds"; textSize = 15f; setTextColor(Brand.TEXT)
                text = when (seconds) { 0 -> "Until I stop it  (uses battery all the time)"; TrialRounds.DEFAULT_LENGTH_S -> "${TrialRounds.span(seconds)}  (recommended)"; else -> TrialRounds.span(seconds) }
                isChecked = seconds == entry.lengthS
            })
        }
        group.setOnCheckedChangeListener { g, checked ->
            val seconds = (g.findViewById<View>(checked)?.tag as? String)?.substringAfter(':')?.toIntOrNull() ?: return@setOnCheckedChangeListener
            if (seconds == entry.lengthS) return@setOnCheckedChangeListener
            entry.lengthS = seconds; store.save(entry); say()
        }
        body.addView(change); body.addView(group)
    }

    private val stamp = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", java.util.Locale.ENGLISH).withZone(java.time.ZoneId.systemDefault())
    private fun left(ms: Long): String {
        val minutes = (ms.coerceAtLeast(0) + 59_999) / 60_000
        return when {
            minutes >= 2 * 1440 -> "${minutes / 1440} days"
            minutes >= 120 -> "${minutes / 60} h"
            minutes >= 60 -> "1 h ${minutes - 60} min"
            else -> "$minutes min"
        }
    }

    private fun showBackgroundChoice(entry: TrialEntry) {
        body.addView(caption("With the screen closed"))
        body.addView(note(TrialRounds.label(entry.backgroundSeconds) + when {
            entry.backgroundSeconds == 0 -> ": nothing happens until you open this screen again."
            entry.backgroundSeconds < TrialRounds.FAST_BELOW_SECONDS -> ". A notification stays, and it uses more battery."
            entry.localOnly -> ". Your guesses are scored with the phone locked; nothing leaves this phone."
            else -> ". Your data is sent and your guesses scored with the phone locked. Your own glucose refreshes as before."
        }))
        // Folded: most people keep the recommended five minutes, and six choices read like a server's settings.
        val group = android.widget.RadioGroup(this).apply { visibility = View.GONE }
        val explain = note("Nothing is lost between sends: each one carries everything new since the last. Every 5 minutes suits a CGM, " +
            "which reads every 5 minutes; Android may stretch it in deep sleep. Shorter intervals keep a notification and use more battery, " +
            "and Android 15 allows them about 6 hours a day, after which the 5-minute rounds carry on.").apply { visibility = View.GONE }
        val change = button("Change how often", tag = "background-change") {}
        change.setOnClickListener { group.visibility = View.VISIBLE; explain.visibility = View.VISIBLE; change.visibility = View.GONE }
        TrialRounds.CHOICES.forEach { seconds ->
            group.addView(android.widget.RadioButton(this).apply {
                id = View.generateViewId(); tag = "background:$seconds"; textSize = 15f; setTextColor(Brand.TEXT)
                text = TrialRounds.label(seconds) + when {
                    seconds in 1 until TrialRounds.FAST_BELOW_SECONDS -> "  (a notification stays; more battery)"
                    seconds == TrialRounds.DEFAULT_SECONDS -> "  (recommended)"
                    else -> ""
                }
                isChecked = seconds == entry.backgroundSeconds
            })
        }
        group.setOnCheckedChangeListener { g, checked ->
            val seconds = (g.findViewById<android.widget.RadioButton>(checked)?.tag as? String)?.removePrefix("background:")?.toIntOrNull() ?: return@setOnCheckedChangeListener
            entry.backgroundSeconds = seconds
            store.save(entry)
            lengthLine?.invoke()
            askBackgroundHealth(entry)
            TrialRounds.schedule(this)
        }
        body.addView(change); body.addView(group); body.addView(explain)
    }

    /**
     * Heart rate read with the screen closed needs Health Connect's background permission (Android 14+): asked when a
     * trial that sends this phone's heart rate starts or gets an interval. A follower sends none, so it is not asked.
     * Heart rate itself is asked in the same dialog when it was never allowed: without it the trial would get none.
     */
    private fun askBackgroundHealth(entry: TrialEntry) {
        val session = entry.session ?: return
        if (session.follows || session.choices[TrialRunner.HEART]?.share != true || android.os.Build.VERSION.SDK_INT < 34) return
        val wanted = listOfNotNull(android.health.connect.HealthPermissions.READ_HEART_RATE, BACKGROUND_HEALTH.takeIf { entry.backgroundSeconds > 0 })
            .filter { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) requestPermissions(wanted.toTypedArray(), 74)
    }

    /** A consent form in plain words, as a participant reads it before joining and on the trial's page. */
    private fun consentText(consent: TrialConsent): String = buildString {
        append("Responsible for the data: ${consent.controller}\n")
        append("Purpose: ${consent.purpose}\n")
        append("Kept for ${if (consent.retentionDays == 1) "1 day" else "${consent.retentionDays} days"}.\n")
        if (consent.legalBasis.isNotEmpty()) append("Legal basis: ${consent.legalBasis}\n")
        append("Questions, withdrawal and deletion: ${consent.contact}")
        if (consent.link.isNotEmpty()) append("\nFull information: ${consent.link}")
        append("\nYou appear only under a made-up id. You can withdraw at any time on this trial's page.")
    }

    /**
     * Stops sharing at once, records the withdrawal on the server, and leaves the trial on this phone. What was already
     * sent stays until the person responsible deletes it: the contact is shown for that request.
     */
    private fun withdraw(entry: TrialEntry, consent: TrialConsent) {
        AlertDialog.Builder(this).setMessage("Sharing stops now and your withdrawal is recorded. To have what was already sent deleted, " +
            "ask ${consent.controller} at ${consent.contact}. This trial is then removed from this phone.")
            .setPositiveButton("Withdraw") { _, _ ->
                val session = entry.session ?: return@setPositiveButton
                val endpoint = entry.mine
                session.stop(System.currentTimeMillis()); store.save(entry)
                // Nothing more leaves for this trial, not even what waited to be sent; only the withdrawal itself below.
                store.withdraw(entry.id)
                TrialRounds.schedule(this)
                scope.launch {
                    val sent = endpoint != null && withContext(Dispatchers.IO) {
                        runCatching { TrialBackends.open(endpoint).insert(entry.id, session.person, TrialLayout.CONSENT, listOf(TrialRow(System.currentTimeMillis(), mapOf(TrialLayout.GIVEN to 0.0)))) }.isSuccess
                    }
                    AlertDialog.Builder(this@TrialsActivity).setMessage(
                        (if (sent) "Your withdrawal is recorded. " else "Your withdrawal could not reach the server; sharing has stopped on this phone. ") +
                            "Ask ${consent.controller} at ${consent.contact} to delete what was sent, quoting your id p${session.person}.")
                        .setPositiveButton("OK") { _, _ -> store.remove(entry.id); entries.remove(entry); TrialRounds.schedule(this@TrialsActivity); page = "list"; current = null; show(); startLoop() }
                        .setCancelable(false).show()
                }
            }.setNegativeButton("Stay", null).show()
    }

    // ---- one trial ----

    private fun showTrial(entry: TrialEntry) {
        page = "trial"
        val session = entry.session
        body.addView(title(entry.trial.title))
        body.addView(note(status[entry.id].orEmpty()).also { statusView = it })
        // A host looks for the invitations first; their own chart comes after.
        if (entry.hosted) showHost(entry)
        if (session != null) showSession(entry, session)
        if (!entry.localOnly) { if (entry.trial.leaderboard || entry.hosted) showLeaderboard(entry) else session?.let { showOwnResults(entry, it) } }
        val consent = entry.trial.consent
        if (consent != null && session != null && session.person != TrialProtocol.HOST) {
            body.addView(caption("Data protection"))
            body.addView(note((entry.consentMs?.let { "You agreed on ${DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(it))}. " }.orEmpty()) +
                consentText(consent)))
            body.addView(button("Withdraw consent", tag = "withdraw") { withdraw(entry, consent) })
        }
        shareButtons(body, entry.file ?: entry.trial)
        if (entry.host != null) body.addView(note("To let someone into this shared trial, send them an invitation from \"You host this trial\" above."))
        else if (!entry.localOnly) body.addView(note("To let someone into this shared trial, ask its host for an invitation for them."))
        body.addView(button("Edit the rules as a new version", tag = "edit") { showEdit(entry.file ?: entry.trial) })
        body.addView(note("Makes a new file that names this one; this trial stays as it is."))
        body.addView(caption("This trial"))
        body.addView(note(if (entry.localOnly) "Stored only on this phone" else "Trial ${entry.id.take(12)}" + (entry.mine ?: entry.host)?.let { " · on ${it.url.substringAfter("://").substringBefore('/')}" }.orEmpty()))
        // Leaving stands apart from Share and Edit, with what it does beside it, so a hurried tap does not reach it.
        body.addView(View(this), LinearLayout.LayoutParams(-1, dp(28)))
        body.addView(caption(when { entry.localOnly -> "Delete"; entry.hosted -> "Remove"; else -> "Leave" }))
        body.addView(note(when {
            entry.localOnly -> "Deletes this trial and its readings, guesses, answers and results from this phone. You are asked first."
            entry.hosted -> "Removes this trial from this phone. You are asked first."
            else -> "Stops sharing and forgets this trial on this phone. You are asked first."
        }))
        body.addView(button(when { entry.localOnly -> "Delete solo trial"; entry.hosted -> "Remove this trial from my phone"; else -> "Leave this trial" }) {
            val message = if (entry.localOnly) "This trial stops, and its saved readings, guesses, answers and results are deleted from this phone. Your source history is kept."
                else "Sharing stops and this trial's results on this phone are forgotten. What was already sent stays on the server." +
                    if (entry.hosted) " The invitations you made keep working for the people who have them." else ""
            AlertDialog.Builder(this).setMessage(message)
                .setTitle(when { entry.localOnly -> "Delete this solo trial?"; entry.hosted -> "Remove this trial?"; else -> "Leave this trial?" })
                .setPositiveButton(when { entry.localOnly -> "Delete"; entry.hosted -> "Remove"; else -> "Leave" }) { _, _ -> entry.session?.stop(System.currentTimeMillis()); store.remove(entry.id); entries.remove(entry); TrialRounds.schedule(this); page = "list"; show(); startLoop() }
                .setNegativeButton("Stay", null).show()
        })
    }

    private fun showSession(entry: TrialEntry, session: TrialSession) {
        val trial = entry.trial
        val since = { clock.format(Instant.ofEpochMilli(session.sharingSince ?: session.startedMs!!)) }
        // With the leaderboard off no other participant sees this person in the app, under any number.
        val seen = (if (trial.leaderboard) "others see you" else "the host sees you") + " as p${session.person}"
        body.addView(note(if (trial.questionsOnly) {
            // A questionnaire: no readings and no guesses, only the questions below.
            if (entry.localOnly) { if (session.running) "Questionnaire running since ${since()} · your answers stay on this phone" else "Questionnaire · saved only on this phone" }
            else if (session.running) "Answering since ${since()} · $seen" else "Not answering: nothing leaves this phone · $seen"
        } else if (entry.localOnly) {
            if (session.running) "Solo trial running · readings, guesses and scores stay on this phone" else "Solo trial · saved only on this phone"
        } else if (session.follows) {
            if (session.running) "Playing since ${clock.format(Instant.ofEpochMilli(session.sharingSince ?: session.startedMs!!))}: you guess the host's readings · $seen"
            else "Not playing: nothing leaves this phone · $seen"
        } else if (trial.streamed) {
            if (session.running) "Streaming your readings since ${clock.format(Instant.ofEpochMilli(session.sharingSince ?: session.startedMs!!))} · ${TrialRounds.label(entry.backgroundSeconds).lowercase()} · everyone in the trial guesses them"
            else "Not streaming: the people in this trial get no new readings"
        } else if (session.running) "Sharing since ${clock.format(Instant.ofEpochMilli(session.sharingSince ?: session.startedMs!!))} · ${TrialRounds.label(entry.backgroundSeconds).lowercase()} · $seen"
            else "Not sharing: nothing leaves this phone · $seen"))
        val sameSource = entry.acceptsSource(PhoneSettingsStore(this).load().accountKey)
        if (!sameSource) body.addView(note(if (!entry.localOnly) "Your data source changed since you started sharing. " +
            (if (session.running) "Switch back, or stop and start again to share the new one." else "Start shares the new one.")
            else "This solo trial belongs to your previous data source. Switch back to continue, or create a new solo trial. Its saved results remain here."))
        body.addView(note(if (session.follows) "Only your guesses${if (trial.tasks.isEmpty()) " and scores" else ", scores and answers"} go to this trial's server. The glucose and heart rate this phone records stay on it, " +
            "and your alarms and forecasts work as before." else "This changes nothing else in the app: your glucose, alarms and forecasts work as before."))
        val action = when {
            trial.questionsOnly -> if (session.running) "Stop the questionnaire" else "Start the questionnaire"
            entry.localOnly -> if (session.running) "Stop trial" else "Start trial"
            session.follows -> if (session.running) "Stop playing" else "Start playing"
            trial.streamed -> if (session.running) "Stop streaming" else "Start streaming"
            else -> if (session.running) "Stop sharing" else "Start sharing"
        }
        body.addView(button(action, primary = true, tag = if (session.running) "Stop" else "Start") {
            val now = System.currentTimeMillis()
            val settings = PhoneSettingsStore(this).load()
            if (session.running) { session.stop(now); entry.endsAtMs = null } else {
                if (!entry.localOnly && !session.follows && !trial.questionsOnly) {
                    // Only the person's own, connected source is shared (D23), and the trial keeps to it from here on.
                    // A trial this person gives no glucose to needs no source and is tied to none (#58).
                    if (settings.demo && !BuildConfig.DEBUG) {
                        statusView?.text = "⚠ This phone shows demo data, which is never shared. Choose your real source under Connect."; return@button
                    }
                    if (session.sharesGlucose && !settings.connected) {
                        statusView?.text = "⚠ Connect your own glucose source first: demo data is never shared."; return@button
                    }
                    entry.sourceKey = settings.accountKey.takeIf { session.sharesGlucose }
                } else if (!entry.acceptsSource(settings.accountKey)) return@button
                session.start(now)
                entry.began(now)
                entry.trial.tracks.forEach { drafts.remove("${entry.id}/${it.track}") }
                askBackgroundHealth(entry)
            }
            store.save(entry)
            status.remove(entry.id)
            TrialRounds.schedule(this)
            show(); startLoop()
        }.apply { isEnabled = session.running || sameSource || !entry.localOnly })
        showLength(entry, session)
        showQuestions(entry, session)
        val known = TrialRunner.available.toMap()
        for (rules in trial.tracks) {
            val choice = session.choices[rules.track] ?: continue
            val name = known[rules.track] ?: rules.track
            // Glucose in the person's own unit, as on Home; the trial itself keeps mg/dL.
            val shownUnit = if (rules.track == TrialRunner.GLUCOSE) PhoneSettingsStore(this).load().unit.label else rules.unit
            body.addView(caption(if (session.follows) "The host's ${name.lowercase()}, $shownUnit" else "$name, $shownUnit"))
            if (!choice.share) { body.addView(note(if (entry.localOnly) "Not selected for this trial." else "Not shared by you in this trial.")); continue }
            val chart = TrialCurveView(this).apply { unit = PhoneSettingsStore(this@TrialsActivity).load().unit }
            charts[rules.track] = chart
            body.addView(chart, LinearLayout.LayoutParams(-1, dp(220)))
            chart.live = session.running
            chart.show(rules, session.readings(rules.track), chartEnd(session, rules.track), session.openCurve(rules.track))
            stoppedNote(session, rules.track)?.let { body.addView(note(it)) }
            // A drawing belongs to the running trial's own columns: none is kept or brought back on a stopped chart.
            if (session.running) drafts["${entry.id}/${rules.track}"]?.let(chart::restore) else drafts.remove("${entry.id}/${rules.track}")
            // A follower's chart is the host's: this phone's doses and meals do not belong on it.
            chart.marks = if (session.follows) emptyList() else doseAndMealMarks()
            if (!choice.predict) { body.addView(note(if (entry.localOnly) "Kept on this phone while the trial runs. No guesses for this one." else "Shared while the trial runs. No guesses for this one.")); continue }
            val hint = note(guessHint(session, rules))
            hints[rules.track] = hint
            val lock = button("Lock in my guess", primary = true) {}
            val again = button("Draw again") { chart.clear(); drafts.remove("${entry.id}/${rules.track}") }
            lock.isEnabled = false
            chart.onDrawn = { drawnAny ->
                lock.isEnabled = drawnAny && session.running && sameSource && session.openCurve(rules.track) == null
                if (session.running) drafts["${entry.id}/${rules.track}"] = chart.draft
            }
            lock.setOnClickListener { lockGuess(entry, session, rules, chart, hint) }
            val waiting = session.openCurve(rules.track) != null
            lock.visibility = if (waiting) View.GONE else View.VISIBLE
            again.visibility = lock.visibility
            body.addView(hint); body.addView(row(lock, again))
            val (mine, flat, count) = session.standing(rules.track)
            if (count > 0) body.addView(note("Average error of your guesses: ${err(rules, mine)} ${errorUnit(rules)}, over $count. " +
                "Average error of \"no change\" on the same guesses: ${err(rules, flat)} ${errorUnit(rules)}."))
            // The models that played beside the person (x-models, or the forecaster chosen on the Model tab), run once at each lock.
            val playing = session.openModels(rules.track).keys
            if (playing.isNotEmpty()) body.addView(note("Locked beside your guess: ${playing.sorted().joinToString(", ")}'s forecast."))
            val standings = session.modelStanding(rules.track).associateBy { it.model }
            // Every model the trial names gets a line, one that never ran too, so a missing model is not read as a loss.
            (trial.models.filter { it.track == rules.track }.map { it.name } + standings.keys).distinct().forEach { name ->
                val m = standings[name]
                body.addView(note(when {
                    m == null -> "$name: not compared yet. It has run beside none of your scored guesses."
                    m.error == null -> "$name: not scored yet. Compared with you on 0 guesses."
                    else -> "$name: average error ${err(rules, m.error)} ${errorUnit(rules)}, over ${m.scored}. Compared with you on ${if (m.paired == 1) "1 guess" else "${m.paired} guesses"}: you were closer in ${m.personCloser}."
                }))
            }
        }
        val results = session.results.takeLast(5).reversed()
        if (results.isNotEmpty()) {
            body.addView(caption("Latest results"))
            results.forEach { r ->
                val name = known[r.track] ?: r.track
                val rules = trial.track(r.track)
                fun e(v: Double?) = if (rules == null) one(v) else err(rules, v)
                body.addView(note(if (r.error == null) "${clock.format(Instant.ofEpochMilli(r.lockedMs))} $name: too few readings came (${r.known} of ${r.of}), not scored"
                    else "${clock.format(Instant.ofEpochMilli(r.lockedMs))} $name: average error ${e(r.error)}${rules?.let { " " + errorUnit(it) }.orEmpty()}, \"no change\" ${e(r.baseError)}" +
                        (if (r.baseError != null && r.error!! < r.baseError!!) "  ✓" else "") +
                        session.modelResults.filter { it.track == r.track && it.lockedMs == r.lockedMs && it.error != null }
                            .joinToString("") { ", ${it.model} ${e(it.error)}" }))
            }
        }
        // The settings come after the game: most people choose nothing here. A questionnaire has no rounds to time.
        if (!trial.questionsOnly) showBackgroundChoice(entry)
        if (!entry.localOnly) body.addView(button("Send everything again", tag = "resend") {
            // Every batch this phone kept for the trial, after the server lost some: the server takes repeats as the same rows.
            status[entry.id] = "Sending everything this phone kept for the trial…"; show()
            scope.launch {
                status[entry.id] = try { words(runner.resendAll(entry), false) } catch (e: CancellationException) { throw e } catch (e: Exception) { "⚠ ${e.message}" }
                if (current === entry) show()
            }
        })
        if (!entry.localOnly) body.addView(note("Only needed if the trial's host says data went missing on the server."))
    }

    /**
     * The questions and measurements the trial asks now (x-tasks). Every answer starts blank: nothing is chosen or
     * typed for the person. Save keeps the ones answered and leaves the blank ones asked; Skip skips one asking only,
     * and a question asked with a guess never touches the guess.
     */
    private fun showQuestions(entry: TrialEntry, session: TrialSession) {
        val due = session.due(System.currentTimeMillis())
        shownDue = due.map { it.key }
        // How much of the questionnaire the person has done so far, and until when it runs (Livia 654754003).
        val completion = session.completion(System.currentTimeMillis())
        // A shared trial's study team sees the same count, sent when it changes while the trial runs (Livia 654754003): nothing
        // goes out after Stop, nor in a trial that asks no questions; a solo trial sends nothing.
        if (!entry.localOnly && session.running && entry.trial.tasks.isNotEmpty() && session.person != TrialProtocol.HOST && sentCompletion[entry.id] != completion) {
            sentCompletion[entry.id] = completion
            scope.launch { completion.rows(System.currentTimeMillis()).forEach { if (!runner.send(entry, it).kept) sentCompletion.remove(entry.id) } }
        }
        completion.takeIf { session.startedMs != null && it.asked > 0 }?.let { c ->
            val end = entry.endsAtMs?.takeIf { session.running }?.let { ", until ${stamp.format(Instant.ofEpochMilli(it))}" }.orEmpty()
            body.addView(caption("Completed so far: ${c.percent} %"))
            body.addView(note("Answered ${c.answered} of the ${c.asked} questions asked$end" +
                (if (c.skipped > 0) ". Skipped ${c.skipped}" else "") + "." +
                (if (entry.trial.tasks.any { it.answer == TrialTask.TEXT }) " Written notes are not counted." else "") +
                (if (!entry.localOnly) " The study team ${if (entry.trial.leaderboard) "and the others in the trial can see" else "sees"} these numbers and your answers under your number, never your name." else "")).apply { tag = "completion" })
        }
        if (due.isNotEmpty()) {
            body.addView(caption(if (due.size == 1) "A question for you" else "${due.size} questions for you"))
            body.addView(note(if (entry.localOnly) "Your answers stay on this phone. Answer what you like; one left blank stays here for later."
                else "Your answers go to this trial under your number p${session.person}, never your name. Answer what you like; one left blank stays here for later."))
            val readers = mutableListOf<Pair<DueTask, () -> String>>()
            val said = note("")
            for (asked in due) {
                val task = asked.task
                // A draft belongs to the asking shown (this meal, this time of day), never to whichever asking of the
                // same question is due when Save is tapped (gluco-astra 654587019).
                val key = "${entry.id}/${asked.key}"
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(10))
                    background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setStroke(dp(1), Brand.MUTED) }
                }
                body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                card.addView(TextView(this).apply { text = task.prompt; textSize = 17f; setTextColor(Brand.TEXT) })
                card.addView(note(when (task.`when`) {
                    TrialTask.JOIN -> "Asked once."
                    TrialTask.GUESS -> "About your guess locked at ${clock.format(Instant.ofEpochMilli(asked.guessMs!!))}."
                    TrialTask.AT -> "Asked at ${TrialTask.spoken(task.at)}. This one is for ${clock.format(Instant.ofEpochMilli(asked.forMs!!))}, until the next time comes."
                    TrialTask.AFTER -> "Asked ${TrialTask.afterWords(task)}. This one is for your " + when (task.after) {
                        TrialTask.MEAL -> "meal at "; TrialTask.BOLUS -> "insulin dose at "; TrialTask.WORKOUT -> "workout that ended at "
                        else -> "guess locked at "
                    } + "${clock.format(Instant.ofEpochMilli(asked.forMs!!))}."
                    else -> "Asked ${every(task.everyS)} while the trial runs."
                }))
                readers += asked to answerInput(card, task, key)
                val skipWords = if (asked.guessMs != null) "Skip this question (your guess stays locked)" else "Skip this question"
                card.addView(button(skipWords, tag = "skip:${asked.key}") {
                    // This copy must be the saved one, or the skip would be forgotten.
                    if (store.rev(entry.id) != entry.rev) { reloadIfBehind(); return@button }
                    try { session.skip(task.id, System.currentTimeMillis(), asking = asked.key) }
                    catch (e: GuessRefused) { answerDrafts.remove(key); status[entry.id] = "⚠ \"${task.prompt}\": ${e.message}"; show(); return@button }
                    scope.launch {
                        val round = runner.send(entry, Outgoing(task.id, emptyList()))
                        if (round.kept) answerDrafts.remove(key) else { status[entry.id] = "⚠ ${round.problem}"; reloadIfBehind() }
                        if (current === entry) show()
                    }
                })
            }
            body.addView(button("Save answers", primary = true, tag = "save-answers") {
                val now = System.currentTimeMillis()
                val filled = readers.map { (asked, read) -> asked to read() }.filter { it.second.isNotBlank() }
                if (filled.isEmpty()) { said.text = "Nothing to save yet: every answer is still blank. Type or pick one, or skip it."; return@button }
                // This copy must be the saved one, or the answers would be lost; what was typed stays in the drafts.
                if (store.rev(entry.id) != entry.rev) { reloadIfBehind(); return@button }
                val outs = mutableListOf<Pair<String, Outgoing>>()
                val problems = mutableListOf<String>()
                for ((asked, typed) in filled) {
                    val task = asked.task
                    try { outs += "${entry.id}/${asked.key}" to session.answer(task.id, inTaskUnit(task, typed), now, asking = asked.key) }
                    catch (e: GuessRefused) { problems += "\"${task.prompt}\": ${e.message}" }
                }
                said.text = problems.joinToString("\n") { "⚠ $it" }
                if (outs.isEmpty()) return@button
                scope.launch {
                    for ((key, out) in outs) {
                        val round = runner.send(entry, out)
                        if (!round.kept) { status[entry.id] = "⚠ ${round.problem}"; reloadIfBehind(); return@launch }
                        answerDrafts.remove(key)
                    }
                    status[entry.id] = "Saved ${outs.size} answer${if (outs.size == 1) "" else "s"} at ${clock.format(Instant.now())}" +
                        if (problems.isNotEmpty()) "; ${problems.size} not saved" else ""
                    if (current === entry) { show(); if (problems.isNotEmpty()) statusView?.text = status[entry.id] + "\n" + problems.joinToString("\n") { "⚠ $it" } }
                }
            })
            body.addView(said)
        }
        val kept = session.answers.filter { !it.skipped }.takeLast(4).reversed()
        if (kept.isNotEmpty()) {
            body.addView(caption("Your latest answers"))
            body.addView(note(kept.joinToString("\n") { a ->
                val task = entry.trial.tasks.firstOrNull { it.id == a.task }
                val own = task?.let { typedUnit(it) }
                val shown = a.text ?: a.value?.let { raw -> val v = own?.let { u -> between(raw, GlucoseUnit.parse(task.unit), u) } ?: raw
                    (if (own == GlucoseUnit.MGDL || v == Math.floor(v)) Math.round(v).toString() else "%.1f".format(java.util.Locale.ROOT, v)) +
                        (own?.label ?: task?.unit)?.takeIf { it.isNotEmpty() }?.let { " $it" }.orEmpty() } ?: ""
                // Which asking it answered, so two meals' answers on one list can be told apart.
                val forWhat = a.forMs?.let { at ->
                    val time = clock.format(Instant.ofEpochMilli(at))
                    when {
                        task?.`when` == TrialTask.AT -> " (for $time)"
                        task?.`when` == TrialTask.AFTER -> " (" + when (task.after) {
                            TrialTask.MEAL -> "meal at "; TrialTask.BOLUS -> "dose at "; TrialTask.WORKOUT -> "workout ended "; else -> "guess at "
                        } + time + ")"
                        else -> ""
                    }
                } ?: a.guessMs?.takeIf { task?.`when` == TrialTask.GUESS }?.let { " (guess at ${clock.format(Instant.ofEpochMilli(it))})" }.orEmpty()
                "${clock.format(Instant.ofEpochMilli(a.timeMs))} ${task?.prompt ?: a.task}$forWhat: $shown"
            }))
        }
    }

    /** When a task is asked, in words: "at 10:00 and 14:00", "1 min after each meal", "once, when you start". */
    private fun asked(task: TrialTask): String = when (task.`when`) {
        TrialTask.JOIN -> "once, when you start"
        TrialTask.GUESS -> "with each guess you lock"
        TrialTask.AT -> "at ${TrialTask.spoken(task.at)}"
        TrialTask.AFTER -> TrialTask.afterWords(task)
        else -> every(task.everyS)
    }

    private fun every(seconds: Int): String = when {
        seconds % 86400 == 0 -> if (seconds == 86400) "every day" else "every ${seconds / 86400} days"
        seconds % 3600 == 0 -> if (seconds == 3600) "every hour" else "every ${seconds / 3600} hours"
        else -> "every ${seconds / 60} min"
    }

    /**
     * The person's own glucose unit, for a glucose measurement the trial keeps in the other one: they type what their
     * meter shows (120 mg/dL), and it is stored in the trial's unit (6.7 mmol/L). Null when the two agree, or for any
     * other task.
     */
    private fun typedUnit(task: TrialTask): GlucoseUnit? {
        if (task.kind != TrialTask.MEASURE) return null
        val kept = GlucoseUnit.entries.firstOrNull { it.label.equals(task.unit.trim(), ignoreCase = true) } ?: return null
        return PhoneSettingsStore(this).load().unit.takeIf { it != kept }
    }

    private fun between(value: Double, from: GlucoseUnit, to: GlucoseUnit): Double = when {
        from == to -> value
        from == GlucoseUnit.MGDL -> value / GlucoseUnit.MGDL_PER_MMOL
        else -> value * GlucoseUnit.MGDL_PER_MMOL
    }

    private fun plain(value: Double, unit: GlucoseUnit): String =
        if (unit == GlucoseUnit.MGDL) Math.round(value).toString() else "%.1f".format(java.util.Locale.ROOT, value)

    /** What the person typed, in the task's own unit: a glucose value typed in their unit is converted, and checked against the range in their unit. */
    private fun inTaskUnit(task: TrialTask, typed: String): String {
        val own = typedUnit(task) ?: return typed
        val kept = GlucoseUnit.parse(task.unit)
        val low = between(task.min.toDouble(), kept, own); val high = between(task.max.toDouble(), kept, own)
        val v = typed.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
        // Rounding the range as it is shown, so a value at its edge (40 mg/dL for 2.2 mmol/L) is not refused.
        if (v == null || v < plain(low, own).toDouble() || v > plain(high, own).toDouble())
            throw GuessRefused("Type a number from ${plain(low, own)} to ${plain(high, own)} ${own.label}")
        return "%.4f".format(java.util.Locale.ROOT, between(v, own, kept).coerceIn(task.min.toDouble(), task.max.toDouble()))
    }

    /** The field for one task's answer, blank at first, and a reader of what the person gave ("" for nothing). */
    private fun answerInput(card: LinearLayout, task: TrialTask, key: String): () -> String {
        val draft = answerDrafts[key].orEmpty()
        return when (task.answer) {
            TrialTask.SCALE, TrialTask.CHOICE -> {
                val options = if (task.answer == TrialTask.SCALE) (task.min..task.max).map { it.toString() } else task.choices
                var picked = draft.takeIf { it in options }.orEmpty()
                val buttons = mutableListOf<Button>()
                fun mark() = buttons.forEachIndexed { i, b ->
                    val option = options[i]
                    val on = option == picked
                    // The chosen one carries a check mark and a white outline, not only a brighter label.
                    Brand.style(b, on); b.isSelected = on; b.text = if (on) "✓ $option" else option
                    b.backgroundTintList = null
                    b.background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(8).toFloat(); setColor(if (on) Brand.ROW else Brand.SURFACE); if (on) setStroke(dp(2), Brand.TEXT)
                    }
                    b.contentDescription = option + (if (task.answer == TrialTask.SCALE) " of ${task.min} to ${task.max}" else "") + if (on) ", selected" else ", not selected"
                }
                val many = options.size > 5 || task.answer == TrialTask.CHOICE
                val holder = LinearLayout(this).apply { orientation = if (many) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
                options.forEach { option ->
                    val b = Button(this).apply { text = option; tag = "answer:${task.id}:$option"; minHeight = dp(52); setOnClickListener { picked = if (picked == option) "" else option; answerDrafts[key] = picked; mark() } }
                    buttons += b
                    holder.addView(b, (if (many) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(0, -2, 1f)).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) })
                }
                mark()
                if (task.answer == TrialTask.SCALE && options.size <= 11) {
                    card.addView(holder)
                    card.addView(LinearLayout(this).apply {
                        addView(note("${task.min} is the least"), LinearLayout.LayoutParams(0, -2, 1f))
                        addView(note("${task.max} is the most").apply { gravity = android.view.Gravity.END }, LinearLayout.LayoutParams(0, -2, 1f))
                    })
                } else card.addView(holder)
                return { picked }
            }
            else -> {
                val number = task.answer == TrialTask.NUMBER
                val own = typedUnit(task)
                val unitShown = own?.label ?: task.unit
                val range = own?.let { u -> val from = GlucoseUnit.parse(task.unit); "${plain(between(task.min.toDouble(), from, u), u)} to ${plain(between(task.max.toDouble(), from, u), u)}" } ?: "${task.min} to ${task.max}"
                val input = field(if (number) range else "Your answer", draft,
                    if (number) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_TEXT_FLAG_CAP_SENTENCES).apply {
                    // A decimal comma as well as a point, whatever the phone's language: 6,4 mmol/L is 6.4.
                    if (number) { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789.,") }
                    tag = "answer:${task.id}"
                    contentDescription = task.prompt + if (unitShown.isNotEmpty()) ", in $unitShown" else ""
                    addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                        override fun afterTextChanged(s: android.text.Editable?) { answerDrafts[key] = s?.toString().orEmpty() }
                    })
                }
                // The unit sits beside the field, never only in a hint that disappears as the person types.
                card.addView(LinearLayout(this).apply {
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    addView(input, LinearLayout.LayoutParams(0, -2, 1f))
                    if (unitShown.isNotEmpty()) addView(TextView(this@TrialsActivity).apply { text = unitShown; textSize = 17f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT); setPadding(dp(10), 0, 0, 0) })
                })
                return { input.text.toString() }
            }
        }
    }

    /**
     * Where a track's chart ends: now while the trial runs. A stopped trial keeps its readings, so its chart ends at
     * the last of them instead of at now (or at Stop, which may come hours after the last reading), where the kept
     * line had left the window and the chart stood empty.
     */
    private fun chartEnd(session: TrialSession, track: String): Long {
        val now = System.currentTimeMillis()
        if (session.running) return now
        return session.readings(track).lastOrNull()?.timeMs?.coerceAtMost(now) ?: now
    }

    private fun stoppedNote(session: TrialSession, track: String): String? {
        if (session.running || session.readings(track).isEmpty()) return null
        val end = chartEnd(session, track)
        val day = DateTimeFormatter.ofPattern("d MMM HH:mm").withZone(ZoneId.systemDefault())
        return "Stopped: the chart ends at the last reading kept, ${day.format(Instant.ofEpochMilli(end))}."
    }

    /** The clock times a curve locked at [lockedMs] covers, as "02:41 to 02:56". */
    private fun span(rules: TrialRules, lockedMs: Long): String = rules.grid(lockedMs).let {
        "${clock.format(Instant.ofEpochMilli(it.first()))} to ${clock.format(Instant.ofEpochMilli(it.last()))}"
    }

    private fun guessHint(session: TrialSession, rules: TrialRules): String {
        val open = session.openCurve(rules.track)
        val minutes = { seconds: Int -> if (seconds % 60 == 0) "${seconds / 60} min" else "$seconds s" }
        // A trial that stops before a guess can be scored drops that guess: said before it is locked, and after.
        val end = entries.firstOrNull { it.session === session }?.endsAtMs
        fun late(lockedMs: Long) = if (end != null && session.settlesAt(rules, lockedMs) > end)
            " ⚠ This trial stops at ${clock.format(Instant.ofEpochMilli(end))}, before this guess is scored: tap Run longer to keep it." else ""
        return when {
            open != null -> "Your guess is locked. It covers ${span(rules, open.lockedMs)}, and the result comes at about ${clock.format(Instant.ofEpochMilli(session.settlesAt(rules, open.lockedMs)))}. " +
                (if (entries.firstOrNull { it.session === session }?.backgroundSeconds == 0) "Keep this screen open: this trial works only while it shows."
                    else "You can lock your phone: it is scored with the screen closed.") + late(open.lockedMs)
            !session.running -> when {
                session.localOnly -> "Start the trial to draw a guess."
                session.follows -> "Start playing to draw a guess."
                else -> "Start sharing to draw a guess."
            }
            session.readings(rules.track).isEmpty() && System.currentTimeMillis() - (session.sharingSince ?: session.startedMs ?: 0L) < 90_000L ->
                "Loading ${if (session.follows) "the host's" else "your"} ${rules.track.replace('_', ' ')} readings… the first ones come within a minute."
            session.follows && session.readings(rules.track).lastOrNull().let { it == null || System.currentTimeMillis() - it.timeMs > session.freshMs(rules) } -> {
                val last = session.readings(rules.track).lastOrNull()
                "⚠ The host has streamed no ${rules.track.replace('_', ' ')} reading " + (if (last == null) "yet" else "since ${clock.format(Instant.ofEpochMilli(last.timeMs))}") +
                    ". The host's phone may be offline or paused; a guess can be drawn once a fresh reading comes."
            }
            session.readings(rules.track).lastOrNull().let { it == null || System.currentTimeMillis() - it.timeMs > session.freshMs(rules) } -> {
                val last = session.readings(rules.track).lastOrNull()
                "⚠ No ${rules.track.replace('_', ' ')} reading " + (if (last == null) "in the last day" else "since ${clock.format(Instant.ofEpochMilli(last.timeMs))}") +
                    ". Check that your sensor (or watch) is connected and sending. Until a fresh reading comes, this track gets no input and no guess can be drawn."
            }
            else -> "Drag across the right part of the chart to guess ${span(rules, System.currentTimeMillis())}: ${minutes(rules.horizonS)}; a part you leave out follows the line you drew" +
                (if (rules.startInS > 0) ", starting in ${minutes(rules.startInS)}" else "") + "." + late(System.currentTimeMillis())
        }
    }

    private fun lockGuess(entry: TrialEntry, session: TrialSession, rules: TrialRules, chart: TrialCurveView, hint: TextView) {
        if (!entry.acceptsSource(PhoneSettingsStore(this).load().accountKey)) { hint.text = "Data source changed. Switch back to continue this solo trial."; return }
        val guesses = chart.guesses ?: return
        // This copy must be the saved one, or the locked guess would be sent but never kept with the trial.
        if (store.rev(entry.id) != entry.rev) { reloadIfBehind(); return }
        // Past its end and waiting for the round that stops it: no guess is taken, and none is sent.
        if (entry.endsAtMs?.let { it <= System.currentTimeMillis() } == true) { hint.text = "This trial's time is up; it stops in a moment. Start it again to guess."; return }
        val out = try { session.lock(rules.track, guesses, System.currentTimeMillis()) } catch (e: GuessRefused) { hint.text = e.message; return }
        drafts.remove("${entry.id}/${rules.track}")
        val models = modelsFor(entry, session, rules)
        scope.launch {
            models()
            status[entry.id] = try { words(runner.send(entry, out), entry.localOnly) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                "⚠ ${e.message ?: e.javaClass.simpleName}"
            }
            if (current === entry) show()
        }
    }

    /**
     * The models' part of a guess just locked on [rules]: taken now, on the main thread, from the readings the guess was
     * drawn on; the returned step runs them once off the main thread and sets their curves beside the guess (x-models).
     * Call the step before the lock is sent, so the save after it keeps them.
     */
    private fun modelsFor(entry: TrialEntry, session: TrialSession, rules: TrialRules): suspend () -> Unit {
        val lockedMs = session.openCurve(rules.track)?.lockedMs ?: return {}
        val drawnOn = session.readings(rules.track).toList()
        val players = TrialModelPlayers.players(this, entry.trial, rules)
        if (players.isEmpty()) return {}
        return {
            runCatching {
                val curves = withContext(Dispatchers.Default) { TrialModelPlayers.curves(players, rules, drawnOn, lockedMs) }
                session.lockModels(rules.track, curves, System.currentTimeMillis())
            }.onFailure { if (it is CancellationException) throw it }
        }
    }

    // ---- the round that shares readings and scores finished guesses, for every running trial ----

    private fun startLoop() {
        loop?.cancel()
        if (entries.none { it.running }) return
        loop = scope.launch {
            while (isActive) {
                try {
                    val shown = current
                    val before = shown?.session?.results?.size
                    val rounds = runner.round(entries.toList())
                    rounds.forEach { (id, round) -> status[id] = words(round, entries.firstOrNull { it.id == id }?.localOnly == true) }
                    // A trial whose time was up played its last round above and stopped; one that could not play is stopped here.
                    val over = rounds.filterValues { it.ended }.keys + TrialRounds.endDue(this@TrialsActivity, say = false)
                    reloadIfBehind()
                    if (over.isNotEmpty()) {
                        over.forEach { status[it] = "Stopped: the time set for this trial was up." }
                        TrialRounds.schedule(this@TrialsActivity)
                        if (page == "list" || page == "trial") show()
                        if (entries.none { it.running }) break
                        continue
                    }
                    // A finished guess changes the page; otherwise only the charts and the status line move.
                    // The page open now is the one refreshed: a trial opened while the round read (the first read of a
                    // day takes seconds) would otherwise keep its empty chart until the next round.
                    val open = current
                    if (page == "trial" && open != null) {
                        val dueNow = open.session?.due(System.currentTimeMillis())?.map { it.key }.orEmpty()
                        if (open === shown && (open.session?.results?.size != before || dueNow != shownDue)) show() else refresh(open)
                    }
                } catch (e: CancellationException) { throw e } catch (e: Exception) { statusView?.text = "⚠ ${e.message ?: e.javaClass.simpleName}" }
                delay(ROUND_MS)
            }
        }
    }

    private fun refresh(entry: TrialEntry) {
        statusView?.text = status[entry.id].orEmpty()
        // Scores arrive while the page is open: the leaderboard follows them, without a query every round.
        if (System.currentTimeMillis() - boardReadMs >= 60_000L) boardReload?.invoke()
        if (System.currentTimeMillis() - progressReadMs >= 60_000L) progressReload?.invoke()
        val session = entry.session ?: return
        val now = System.currentTimeMillis()
        charts.forEach { (track, chart) -> entry.trial.track(track)?.let { chart.show(it, session.readings(track), if (session.running) now else chartEnd(session, track), session.openCurve(track)) } }
        hints.forEach { (track, hint) -> entry.trial.track(track)?.let { hint.text = guessHint(session, it) } }
        lengthLine?.invoke()
    }

    private fun words(round: TrialRunner.Round, localOnly: Boolean = false): String = when {
        round.problem != null -> "⚠ ${round.problem}" + if (round.waiting > 0) " ${round.waiting} readings wait on the phone." else ""
        localOnly -> "Saved on this phone · checked at ${clock.format(Instant.now())}"
        round.sent > 0 -> "Sent ${round.sent} readings to the trial at ${clock.format(Instant.now())}"
        else -> "Everything is sent · checked at ${clock.format(Instant.now())}"
    }

    // ---- development: screenshots drive this screen without touches ----

    private fun automate(auto: String, intent: Intent) {
        scope.launch {
            if ("make" in auto) {
                page = "make"; show()
                if ("study" in auto) body.findViewWithTag<android.widget.Switch>("study")?.isChecked = true
                if ("noboard" in auto) body.findViewWithTag<android.widget.Switch>("leaderboard")?.isChecked = false
                return@launch
            }
            if ("host" in auto) {
                // A host's whole path: make a trial on the given server, invite two people, take part oneself.
                val endpoint = TrialEndpoint(intent.getStringExtra("trialServer").orEmpty(), intent.getStringExtra("trialUser").orEmpty(), intent.getStringExtra("trialPassword").orEmpty())
                // A streamed trial guesses a quarter hour of both tracks, so one run sees each scored.
                val tracks = TrialRunner.available.mapNotNull { (track, _) -> TrialRunner.rulesFor(track, true) }
                    .map { if (it.track == TrialRunner.GLUCOSE || "stream" in auto) it.copy(horizonS = 900) else it }
                // "consent": a test form, so a check walks the consent screen and its record on the server.
                val form = if ("consent" in auto) TrialConsent("Emulator check of GlucoWatch", "trials@example.org",
                    "Testing the app's consent screen; no real person's data", 1, "consent") else null
                // "trialFile": host a given trial file (a trial-file link) instead of the made-up one, such as a questionnaire.
                val file = intent.getStringExtra("trialFile")?.let { TrialFileLink.parse(it) }
                if (file != null) host(file, endpoint, TextView(this@TrialsActivity))
                else create(intent.getStringExtra("trialTitle") ?: "Lunch and pulse", tracks, endpoint, TextView(this@TrialsActivity),
                    if ("stream" in auto) TrialProtocol.HOST else "", form, "noboard" !in auto)
                repeat(40) { if (current == null) delay(500) }
                val entry = current ?: return@launch
                // A streamed check makes its invitations on the server's side; none are left unused here.
                if ("stream" !in auto) invite(entry, 2); if (current === entry) show()
                if ("stream" in auto) {
                    body.findViewWithTag<Button>("stream")?.performClick()
                    repeat(40) { if (entry.session == null) delay(500) }
                }
                if ("self" in auto) {
                    body.findViewWithTag<Button>("self")?.performClick()
                    repeat(40) { if (entry.session == null) delay(500) }
                }
            }
            if ("solo" in auto && entries.none { it.session != null }) {
                // A solo trial on this phone's own source; "short" guesses a quarter hour, so one run sees it scored.
                page = "solo"; show()
                if ("short" in auto) body.findViewWithTag<android.widget.RadioButton>("length:15")?.performClick()
                body.findViewWithTag<Button>("solo-create")?.performClick()
                repeat(40) { if (current?.session == null) delay(500) }
            }
            repeat(40) { if (page == "join" && entries.none { it.session != null }) {
                // "agree" ticks the consent box, as a person who read it would; without it, joining such a trial is refused.
                if ("agree" in auto) body.findViewWithTag<CheckBox>("consent")?.isChecked = true
                body.findViewWithTag<Button>("Join")?.performClick(); delay(500)
            } }
            val entry = current ?: entries.firstOrNull { it.session != null } ?: return@launch
            val session = entry.session ?: return@launch
            if (current !== entry) open(entry)
            if ("start" in auto && !session.running) { session.start(System.currentTimeMillis()); entry.began(System.currentTimeMillis()); store.save(entry); TrialRounds.schedule(this@TrialsActivity); show(); startLoop() }
            if ("guess" in auto) {
                delay(6000)
                // The first round of a day reads for a while: wait for a fresh reading on every guessed track, at most a minute.
                repeat(30) {
                    val ready = entry.trial.predicted.all { r -> session.readings(r.track).lastOrNull()?.let { System.currentTimeMillis() - it.timeMs <= session.freshMs(r) } == true }
                    if (ready) return@repeat
                    delay(2000)
                }
                for (rules in entry.trial.predicted) {
                    if (session.choices[rules.track]?.predict != true || session.openCurve(rules.track) != null) continue
                    val last = session.readings(rules.track).lastOrNull()?.value ?: continue
                    val guesses = List(rules.points) { (last + (it - rules.points / 3.0) * (rules.high - rules.low) * 0.004).coerceIn(rules.low.toDouble(), rules.high.toDouble()) }
                    runCatching {
                        val out = session.lock(rules.track, guesses, System.currentTimeMillis())
                        modelsFor(entry, session, rules)()
                        runner.send(entry, out)
                    }
                }
                show()
            }
        }
    }

    // ---- small views ----

    private fun one(value: Double?) = if (value == null) "—" else "%.1f".format(java.util.Locale.ROOT, value)
    /** The unit a track's errors are shown in: glucose in the person's own unit, as its chart is; the trial keeps mg/dL. */
    private fun errorUnit(rules: TrialRules): String = if (rules.track == TrialRunner.GLUCOSE) PhoneSettingsStore(this).load().unit.label else rules.unit
    /** An error of [rules]'s track, without its unit, in the unit [errorUnit] names. */
    private fun err(rules: TrialRules, value: Double?): String =
        if (value == null || rules.track != TrialRunner.GLUCOSE) one(value) else PhoneSettingsStore(this).load().unit.let { u -> if (u == GlucoseUnit.MMOL) "%.1f".format(java.util.Locale.ROOT, u.convert(value)) else one(value) }
    private fun title(text: String) = TextView(this).apply { this.text = text; textSize = 22f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT); setPadding(0, dp(10), 0, dp(4)) }
    private fun caption(text: String) = TextView(this).apply { this.text = text; textSize = 16f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT); setPadding(0, dp(18), 0, dp(2)) }
    private fun note(text: String) = TextView(this).apply { this.text = text; textSize = 14f; setTextColor(Brand.MUTED); setPadding(0, dp(4), 0, dp(4)) }
    private fun button(text: String, primary: Boolean = false, tag: String = text, action: () -> Unit) = Button(this).apply {
        this.text = text; this.tag = tag; Brand.style(this, primary); setOnClickListener { action() }
    }
    private fun field(hint: String, value: String, type: Int = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) = EditText(this).apply {
        this.hint = hint; setText(value); isSingleLine = true; inputType = InputType.TYPE_CLASS_TEXT or type
        setTextColor(Brand.TEXT); setHintTextColor(Brand.MUTED); textSize = 16f
    }
    /**
     * How far ahead a guess goes: the offered lengths (1 hour first chosen, as sugar-sugar had) and any other
     * number of minutes, in five-minute steps up to a day. Returns the view and a reader that gives seconds, or
     * null with the reason shown.
     */
    private fun lengthChooser(result: TextView): Pair<View, () -> Int?> {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val group = android.widget.RadioGroup(this)
        fun words(m: Int) = if (m % 60 == 0) "${m / 60} h" else "$m min"
        val buttons = TrialRunner.LENGTHS.map { m ->
            android.widget.RadioButton(this).apply { text = words(m); id = View.generateViewId(); tag = "length:$m"; setTextColor(Brand.TEXT); textSize = 16f }
        }
        val custom = android.widget.RadioButton(this).apply { text = "Other"; id = View.generateViewId(); tag = "length:custom"; setTextColor(Brand.TEXT); textSize = 16f }
        val minutes = field("Minutes, for example 90", "").apply { inputType = InputType.TYPE_CLASS_NUMBER; visibility = View.GONE }
        buttons.forEach(group::addView); group.addView(custom)
        group.check(buttons[TrialRunner.LENGTHS.indexOf(TrialRunner.DEFAULT_HORIZON_S / 60)].id)
        group.setOnCheckedChangeListener { _, checked -> minutes.visibility = if (checked == custom.id) View.VISIBLE else View.GONE }
        box.addView(group); box.addView(minutes)
        return box to read@{
            val picked = buttons.firstOrNull { it.isChecked }?.let { (it.tag as String).removePrefix("length:").toInt() }
                ?: minutes.text.toString().trim().toIntOrNull()
            if (picked == null || picked !in 5..24 * 60 || picked % 5 != 0) {
                result.text = "Give the length as minutes: 5 to 1440, in steps of 5."
                return@read null
            }
            picked * 60
        }
    }

    private fun switch(label: String, tag: String, on: Boolean) = android.widget.Switch(this).apply {
        text = label; this.tag = tag; isChecked = on; textSize = 16f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT); setPadding(0, dp(18), 0, dp(2))
    }
    private fun share(label: String, checked: Boolean) = CheckBox(this).apply { text = "Share $label"; isChecked = checked; setTextColor(Brand.TEXT); textSize = 16f }
    private fun predict(checked: Boolean) = CheckBox(this).apply { text = "Predict"; isChecked = checked; setTextColor(Brand.TEXT); textSize = 16f }
    private fun row(first: View, second: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
        addView(first, LinearLayout.LayoutParams(0, -2, 1.4f)); addView(second, LinearLayout.LayoutParams(0, -2, 1f))
    }
    /** A track that is not shared cannot be guessed: unticking Share unticks and locks Predict. */
    private fun bind(shareBox: CheckBox, predictBox: CheckBox, canPredict: Boolean = true, changed: () -> Unit = {}) {
        predictBox.isEnabled = shareBox.isChecked && canPredict
        if (!shareBox.isChecked) predictBox.isChecked = false
        shareBox.setOnCheckedChangeListener { _, shared -> predictBox.isEnabled = shared && canPredict; if (!shared) predictBox.isChecked = false; changed() }
        predictBox.setOnCheckedChangeListener { _, _ -> changed() }
    }

    /**
     * What Join sends and who receives it, read from the boxes as they are ticked now. It stands right above Join, in
     * the text's full colour and size, so a person in a hurry reads it at the moment they decide (gluco-astra's walk).
     */
    private fun joinSends(trial: TrialProtocol, server: String, ticked: Map<String, TrackChoice>): String = buildString {
        val known = TrialRunner.available.toMap()
        fun name(track: String) = (known[track] ?: track.replace('_', ' ')).lowercase()
        val sent = mutableListOf<String>()
        val kept = mutableListOf<String>()
        if (trial.streamed) {
            if (ticked.values.any { it.share }) sent += "the guesses you draw and how close they came"
            kept += "the glucose and heart rate this phone records"
        } else trial.tracks.forEach { rules ->
            val choice = ticked[rules.track]
            when {
                choice == null || !choice.share -> kept += "your ${name(rules.track)}"
                choice.predict -> sent += "your ${name(rules.track)} readings, and the guesses you draw of them"
                rules.predict -> sent += "your ${name(rules.track)} readings (you chose not to guess them)"
                else -> sent += "your ${name(rules.track)} readings (nobody guesses these)"
            }
        }
        val answered = trial.tasks.filter { it.answer != TrialTask.TEXT }
        val written = trial.tasks.filter { it.answer == TrialTask.TEXT }
        if (answered.isNotEmpty()) sent += "your answers, when you save them, to " + answered.joinToString(", ") { "\"${it.prompt}\"" } + ". You can skip any of them"
        if (trial.tasks.isNotEmpty()) sent += "how many of the questions asked so far you answered and skipped"
        // An answer about a meal, a dose or a workout carries that event's time (asked_for).
        val about = if (trial.streamed) emptyList() else answered.filter { it.`when` == TrialTask.AFTER }.mapNotNull { when (it.after) {
            TrialTask.MEAL -> "meal"; TrialTask.BOLUS -> "insulin dose"; TrialTask.WORKOUT -> "workout"; else -> null } }.distinct()
        if (about.isNotEmpty()) sent += "with an answer about a ${about.joinToString(" or ")}, the time of it"
        if (written.isNotEmpty()) kept += "your written answers"
        append("Join sends to the trial's server, $server. The host and the people with its dashboard see it under a made-up id, never your name." +
            (if (trial.leaderboard) " The leaderboard is on, so the other people in the trial can read it on the server too." else "") + "\n")
        append(if (sent.isEmpty()) "• Nothing yet: tick something above to take part.\n" else sent.joinToString("") { "• " + it.replaceFirstChar(Char::uppercase).trimEnd('.') + ".\n" })
        if (kept.isNotEmpty()) append("\nStays on this phone: ${kept.joinToString(", ")}.")
    }.trim()

    /** The same for a solo game: nothing leaves the phone. */
    private fun soloKeeps(trial: TrialProtocol): String = if (trial.questionsOnly) "Nothing leaves this phone. Your answers stay here, and nobody else sees them." else
        "Nothing leaves this phone. Your readings, " + (if (trial.tasks.isNotEmpty()) "your answers, " else "") +
            "your guesses and your results stay here, and nobody else sees them."

    /** A box of plain text in full colour, for what a person must read before a button. */
    private fun plain(text: String, tag: String) = TextView(this).apply {
        this.text = text; this.tag = tag; textSize = 16f; setTextColor(Brand.TEXT); setPadding(0, dp(10), 0, dp(6))
    }

    private companion object {
        /** The request code of the "Open a trial file" picker. */
        const val PICK_TRIAL = 41
        /** The request code of the "Save the trial file" picker. */
        const val SAVE_TRIAL = 42
        const val SAVE_RESULTS = 43
        /** Beside an invitation whose person has sent something. */
        const val HAS_SENT = " · has sent data"
        /** A trial file is a few kilobytes; anything over this is refused unread. */
        const val MAX_FILE = 256 * 1024
        const val ROUND_MS = 20_000L
        const val BACKGROUND_HEALTH = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"
    }
}
