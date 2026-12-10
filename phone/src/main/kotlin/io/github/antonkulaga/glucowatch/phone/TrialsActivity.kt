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
import glucowatch.core.trial.BadTrial
import glucowatch.core.trial.GuessRefused
import glucowatch.core.trial.TrialEndpoint
import glucowatch.core.trial.TrialBackends
import glucowatch.core.trial.TrialFailure
import glucowatch.core.trial.TrackChoice
import glucowatch.core.trial.TrialInvite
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
 * Citizen trials on the phone (docs/citizen-trials.md): make a trial or join one, choose which of your data
 * you share and which you guess, start and stop, draw a guess on your own chart and see how it did.
 *
 * Nothing leaves the phone before Start or after Stop, and only the data ticked here. The trial's server is
 * an Apache IoTDB whose address the person or the trial's link gives; the app knows no server by name.
 * Sharing runs while this screen is open; readings taken meanwhile are sent when it is opened again.
 */
class TrialsActivity : PhoneScreenActivity(PhoneDestination.TRIALS) {
    private val scope = MainScope()
    private val store by lazy { TrialStore(this) }
    private val runner by lazy { TrialRunner(this) }
    private lateinit var body: LinearLayout
    private var page = "home"
    private var session: TrialSession? = null
    private var loop: Job? = null
    private var status = ""
    private val charts = mutableMapOf<String, TrialCurveView>()
    private val clock = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(4), dp(18), dp(28)) }
        setContentView(ScrollView(this).apply { setBackgroundColor(Brand.BACKGROUND); addView(body) })
        if (state == null && BuildConfig.DEBUG && "leave" in intent.getStringExtra("trialAuto").orEmpty()) store.leave()
        session = store.session()
        page = state?.getString("page") ?: "home"
        val link = linkFrom(intent)
        if (state == null && link != null) showJoin(link) else show()
        if (state == null && BuildConfig.DEBUG) automate(intent)
    }

    override fun onNewIntent(next: Intent) {
        super.onNewIntent(next)
        linkFrom(next)?.let(::showJoin)
    }

    override fun onSaveInstanceState(out: Bundle) { out.putString("page", page); super.onSaveInstanceState(out) }
    override fun onResume() { super.onResume(); startLoop() }
    override fun onPause() { loop?.cancel(); loop = null; super.onPause() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (page != "home") { page = "home"; show() } else @Suppress("DEPRECATION") super.onBackPressed()
    }

    /** A trial link this screen was opened with: tapped in a chat, scanned by the camera, or shared to the app. */
    private fun linkFrom(intent: Intent): String? =
        (intent.dataString ?: intent.getStringExtra(Intent.EXTRA_TEXT))?.takeIf { TrialInvite.parse(it) != null }

    // ---- pages ----

    private fun show() {
        body.removeAllViews(); charts.clear()
        when {
            page == "make" -> showMake()
            page == "join" -> showJoin("")
            session != null -> showSession(session!!)
            else -> showWelcome()
        }
    }

    private fun showWelcome() {
        page = "home"
        body.addView(title("Trials"))
        body.addView(note("Guess how your own glucose or heart rate will go on, and see how close you were. " +
            "Run a trial alone, or with others on a server you choose. Nothing is shared until you start a trial, and only what you tick."))
        body.addView(button("Make a trial", primary = true) { page = "make"; show() })
        body.addView(button("Join a trial") { page = "join"; show() })
        body.addView(note("This is a game with your own readings, not medical advice."))
    }

    private fun showMake() {
        page = "make"
        body.removeAllViews()
        val saved = store.endpoint
        val name = field("Title, for example Lunch and pulse", "")
        val url = field("Server address (Apache IoTDB), https://…", saved?.url.orEmpty(), InputType.TYPE_TEXT_VARIATION_URI)
        val user = field("User", saved?.user.orEmpty())
        val password = field("Password", saved?.password.orEmpty(), InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val boxes = TrialRunner.available.map { (track, label) -> Triple(track, share(label, true), predict(track == TrialRunner.GLUCOSE)) }
        val result = note("")
        body.addView(title("Make a trial"))
        body.addView(caption("Title")); body.addView(name)
        body.addView(caption("Your data in this trial"))
        body.addView(note("Share sends the readings while the trial runs. Predict lets people draw guesses for it."))
        boxes.forEach { (_, shareBox, predictBox) -> body.addView(row(shareBox, predictBox)); bind(shareBox, predictBox) }
        body.addView(caption("Where the trial runs"))
        body.addView(url); body.addView(user); body.addView(password)
        body.addView(note("The address of an Apache IoTDB you or the organiser runs. Readings go only there."))
        body.addView(button("Create", primary = true) {
            val endpoint = TrialEndpoint(url.text.toString().trim(), user.text.toString().trim(), password.text.toString())
            val tracks = boxes.filter { it.second.isChecked }.mapNotNull { (track, _, predictBox) -> TrialRunner.rulesFor(track, predictBox.isChecked) }
            when {
                name.text.isBlank() -> result.text = "Give the trial a title."
                tracks.isEmpty() -> result.text = "Tick at least one kind of data to share."
                !endpoint.url.startsWith("http") -> result.text = "The server address starts with https:// (or http:// on your own network)."
                else -> create(name.text.toString(), tracks, endpoint, result)
            }
        })
        body.addView(result)
        body.addView(button("Back") { page = "home"; show() })
    }

    private fun create(name: String, tracks: List<TrialRules>, endpoint: TrialEndpoint, result: TextView) {
        val trial = try { TrialProtocol.parse(TrialProtocol.of(name.trim(), "", "", tracks).canonical()) } catch (e: BadTrial) { result.text = e.message; return }
        result.text = "Storing the trial on the server…"
        scope.launch {
            val problem = withContext(Dispatchers.IO) {
                try { TrialBackends.open(endpoint).register(trial, System.currentTimeMillis()); null } catch (e: TrialFailure) { e.message }
            }
            if (problem != null) { result.text = "⚠ $problem"; return@launch }
            store.endpoint = endpoint
            enter(trial, trial.tracks.associate { it.track to TrackChoice(share = true, predict = it.predict) })
        }
    }

    private fun showJoin(link: String) {
        page = "join"
        body.removeAllViews()
        val pasted = field("Paste the trial's link", link, InputType.TYPE_TEXT_VARIATION_URI)
        val found = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val result = note("")
        body.addView(title("Join a trial"))
        body.addView(note("Open a trial's link or QR code on this phone, or paste the link here."))
        body.addView(pasted)
        val read = button("Read the trial", primary = true) {
            val invite = TrialInvite.parse(pasted.text.toString())
            if (invite == null) { result.text = "This is not a trial link. It starts with glucowatch://trial"; return@button }
            result.text = "Reading the trial from its server…"
            found.removeAllViews()
            scope.launch {
                val trial = withContext(Dispatchers.IO) { runCatching { TrialBackends.open(invite.endpoint).protocol(invite.trialId) } }
                val protocol = trial.getOrNull()
                when {
                    trial.isFailure -> result.text = "⚠ ${trial.exceptionOrNull()?.message}"
                    protocol == null -> result.text = "The server has no such trial."
                    else -> { result.text = ""; offer(found, protocol, invite.endpoint) }
                }
            }
        }
        body.addView(read); body.addView(result); body.addView(found)
        body.addView(button("Back") { page = "home"; show() })
        if (link.isNotBlank()) read.performClick()
    }

    /** What a trial asks for, with the person's own boxes: they join with what they tick, never more. */
    private fun offer(into: LinearLayout, trial: TrialProtocol, endpoint: TrialEndpoint) {
        into.addView(caption(trial.title))
        if (trial.summary.isNotBlank()) into.addView(note(trial.summary))
        if (trial.organizer.isNotBlank()) into.addView(note("Run by ${trial.organizer}"))
        into.addView(note("Readings go to ${endpoint.url}, under a made-up id, while the trial runs. This trial asks for:"))
        val known = TrialRunner.available.toMap()
        val boxes = trial.tracks.map { rules ->
            val has = rules.track in known
            val shareBox = share(known[rules.track] ?: rules.track, has).apply { isEnabled = has }
            val predictBox = predict(has && rules.predict).apply { isEnabled = has && rules.predict; visibility = if (rules.predict) View.VISIBLE else View.INVISIBLE }
            into.addView(row(shareBox, predictBox)); bind(shareBox, predictBox, canPredict = rules.predict)
            if (!has) into.addView(note("This phone has no ${rules.track} to share."))
            Triple(rules.track, shareBox, predictBox)
        }
        into.addView(button("Join", primary = true) {
            store.endpoint = endpoint
            enter(trial, boxes.associate { (track, shareBox, predictBox) -> track to TrackChoice(shareBox.isChecked, predictBox.isChecked) })
        })
    }

    private fun enter(trial: TrialProtocol, choices: Map<String, TrackChoice>) {
        store.leave()
        session = TrialSession(trial, TrialSession.newPerson(), choices).also(store::save)
        status = ""
        page = "home"; show()
    }

    private fun showSession(current: TrialSession) {
        page = "home"
        val trial = current.trial
        body.addView(title(trial.title))
        body.addView(note(listOf(if (current.running) "Running since ${clock.format(Instant.ofEpochMilli(current.startedMs!!))}" else "Not running: nothing is being shared",
            "you are p${current.person}").joinToString(" · ")))
        body.addView(button(if (current.running) "Stop" else "Start", primary = true) {
            val now = System.currentTimeMillis()
            if (current.running) current.stop(now) else current.start(now)
            store.save(current)
            status = ""
            show(); startLoop()
        })
        body.addView(note(status).also { statusView = it })
        val known = TrialRunner.available.toMap()
        for (rules in trial.tracks) {
            val choice = current.choices[rules.track] ?: continue
            val name = known[rules.track] ?: rules.track
            body.addView(caption("$name, ${rules.unit}"))
            if (!choice.share) { body.addView(note("Not shared by you in this trial.")); continue }
            val chart = TrialCurveView(this)
            charts[rules.track] = chart
            body.addView(chart, LinearLayout.LayoutParams(-1, dp(220)))
            chart.show(rules, current.readings(rules.track), System.currentTimeMillis(), current.openCurve(rules.track))
            if (!choice.predict) { body.addView(note("Shared while the trial runs. No guesses for this one.")); continue }
            val hint = note(guessHint(current, rules))
            val lock = button("Lock in my guess", primary = true) {}
            val again = button("Draw again") { chart.clear() }
            lock.isEnabled = false
            chart.onDrawn = { complete -> lock.isEnabled = complete && current.running && current.openCurve(rules.track) == null }
            lock.setOnClickListener { lockGuess(current, rules, chart, hint) }
            val waiting = current.openCurve(rules.track) != null
            lock.visibility = if (waiting) View.GONE else View.VISIBLE
            again.visibility = lock.visibility
            body.addView(hint); body.addView(row(lock, again))
            val (mine, flat, count) = current.standing(rules.track)
            if (count > 0) body.addView(note("Your guesses so far: off by ${one(mine)} ${rules.unit} on average over $count. " +
                "\"No change\" was off by ${one(flat)}."))
        }
        val results = current.results.takeLast(5).reversed()
        if (results.isNotEmpty()) {
            body.addView(caption("Latest results"))
            results.forEach { r ->
                val name = known[r.track] ?: r.track
                body.addView(note(if (r.error == null) "${clock.format(Instant.ofEpochMilli(r.lockedMs))} $name: too few readings came (${r.known} of ${r.of}), not scored"
                    else "${clock.format(Instant.ofEpochMilli(r.lockedMs))} $name: off by ${one(r.error)}, \"no change\" by ${one(r.baseError)}" +
                        if (r.baseError != null && r.error!! < r.baseError!!) "  ✓" else ""))
            }
        }
        body.addView(caption("This trial"))
        val invite = store.endpoint?.let { TrialInvite(it, trial.id) }
        if (invite != null) {
            body.addView(note("Others join with this link. Whoever has it can take part."))
            body.addView(row(button("Share the link") {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, invite.link()), "Share the trial"))
            }, button("Copy") {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Trial link", invite.link()))
                status = "Link copied"; statusView?.text = status
            }))
        }
        body.addView(note("Trial ${trial.id.take(12)} · server ${store.endpoint?.url ?: "not set"}"))
        body.addView(button("Leave this trial") {
            AlertDialog.Builder(this).setMessage("Leave this trial? Sharing stops and your results on this phone are forgotten. What was already sent stays on the server.")
                .setPositiveButton("Leave") { _, _ -> loop?.cancel(); store.leave(); session = null; show() }
                .setNegativeButton("Stay", null).show()
        })
    }

    private var statusView: TextView? = null

    private fun guessHint(current: TrialSession, rules: TrialRules): String {
        val open = current.openCurve(rules.track)
        val minutes = { seconds: Int -> if (seconds % 60 == 0) "${seconds / 60} min" else "$seconds s" }
        return when {
            open != null -> "Your guess is locked. The result comes at ${clock.format(Instant.ofEpochMilli(current.settlesAt(rules, open.lockedMs)))}."
            !current.running -> "Start the trial to draw a guess."
            else -> "Drag across the right part of the chart: the next ${minutes(rules.horizonS)}" +
                (if (rules.startInS > 0) ", starting in ${minutes(rules.startInS)}" else "") + "."
        }
    }

    private fun lockGuess(current: TrialSession, rules: TrialRules, chart: TrialCurveView, hint: TextView) {
        val guesses = chart.guesses ?: return
        val out = try { current.lock(rules.track, guesses, System.currentTimeMillis()) } catch (e: GuessRefused) { hint.text = e.message; return }
        scope.launch {
            val round = runner.send(current, out)
            status = words(round)
            show()
        }
    }

    // ---- the round that shares readings and scores finished guesses ----

    private fun startLoop() {
        loop?.cancel()
        val current = session?.takeIf { it.running } ?: return
        loop = scope.launch {
            while (isActive) {
                try {
                    val before = current.results.size
                    val round = runner.round(current)
                    status = words(round)
                    // A finished guess changes the page; otherwise only the charts and the status line move.
                    if (page == "home" && session === current) {
                        if (current.results.size != before) show() else refresh(current)
                    }
                } catch (e: CancellationException) { throw e } catch (e: Exception) { status = "⚠ ${e.message ?: e.javaClass.simpleName}"; statusView?.text = status }
                delay(ROUND_MS)
            }
        }
    }

    private fun refresh(current: TrialSession) {
        statusView?.text = status
        val now = System.currentTimeMillis()
        charts.forEach { (track, chart) -> current.trial.track(track)?.let { chart.show(it, current.readings(track), now, current.openCurve(track)) } }
    }

    private fun words(round: TrialRunner.Round): String = when {
        round.problem != null -> "⚠ ${round.problem}" + if (round.waiting > 0) " ${round.waiting} readings wait on the phone." else ""
        round.sent > 0 -> "Sent ${round.sent} at ${clock.format(Instant.now())}"
        else -> "Up to date at ${clock.format(Instant.now())}"
    }

    // ---- development: screenshots drive this screen without touches ----

    private fun automate(intent: Intent) {
        val auto = intent.getStringExtra("trialAuto") ?: return
        scope.launch {
            if ("make" in auto) { page = "make"; show(); return@launch }
            repeat(40) { if (session == null) { body.findViewWithTag<Button>("Join")?.performClick(); delay(500) } }
            val current = session ?: return@launch
            if ("start" in auto && !current.running) { current.start(System.currentTimeMillis()); store.save(current); show(); startLoop() }
            if ("guess" in auto) {
                delay(6000)
                for (rules in current.trial.predicted) {
                    if (current.choices[rules.track]?.predict != true || current.openCurve(rules.track) != null) continue
                    val last = current.readings(rules.track).lastOrNull()?.value ?: continue
                    val guesses = List(rules.points) { (last + (it - rules.points / 3.0) * (rules.high - rules.low) * 0.004).coerceIn(rules.low.toDouble(), rules.high.toDouble()) }
                    runCatching { runner.send(current, current.lock(rules.track, guesses, System.currentTimeMillis())) }
                }
                show()
            }
        }
    }

    // ---- small views ----

    private fun one(value: Double?) = if (value == null) "—" else "%.1f".format(java.util.Locale.ROOT, value)
    private fun title(text: String) = TextView(this).apply { this.text = text; textSize = 22f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT); setPadding(0, dp(10), 0, dp(4)) }
    private fun caption(text: String) = TextView(this).apply { this.text = text; textSize = 16f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT); setPadding(0, dp(18), 0, dp(2)) }
    private fun note(text: String) = TextView(this).apply { this.text = text; textSize = 14f; setTextColor(Brand.MUTED); setPadding(0, dp(4), 0, dp(4)) }
    private fun button(text: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
        this.text = text; tag = text; Brand.style(this, primary); setOnClickListener { action() }
    }
    private fun field(hint: String, value: String, type: Int = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) = EditText(this).apply {
        this.hint = hint; setText(value); isSingleLine = true; inputType = InputType.TYPE_CLASS_TEXT or type
        setTextColor(Brand.TEXT); setHintTextColor(Brand.MUTED); textSize = 16f
    }
    private fun share(label: String, checked: Boolean) = CheckBox(this).apply { text = "Share $label"; isChecked = checked; setTextColor(Brand.TEXT); textSize = 16f }
    private fun predict(checked: Boolean) = CheckBox(this).apply { text = "Predict"; isChecked = checked; setTextColor(Brand.TEXT); textSize = 16f }
    private fun row(first: View, second: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(first, LinearLayout.LayoutParams(0, -2, 1.4f)); addView(second, LinearLayout.LayoutParams(0, -2, 1f))
    }
    /** A track that is not shared cannot be guessed: unticking Share unticks and locks Predict. */
    private fun bind(shareBox: CheckBox, predictBox: CheckBox, canPredict: Boolean = true) {
        shareBox.setOnCheckedChangeListener { _, shared -> predictBox.isEnabled = shared && canPredict; if (!shared) predictBox.isChecked = false }
    }

    private companion object { const val ROUND_MS = 20_000L }
}
