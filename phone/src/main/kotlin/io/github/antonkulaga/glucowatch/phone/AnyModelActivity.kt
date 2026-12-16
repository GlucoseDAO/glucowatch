package io.github.antonkulaga.glucowatch.phone

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import glucowatch.core.anymodel.AnyInput
import glucowatch.core.anymodel.AnyModel
import glucowatch.core.anymodel.AnyModelChat
import glucowatch.core.anymodel.AnyPlace
import glucowatch.core.anymodel.AnyTurn
import glucowatch.core.anymodel.AnyValues
import glucowatch.core.anymodel.HubCatalog
import java.io.File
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
 * "Any model": models a person adds to try on anything, health or not: a recipe from a photo, a label read
 * out, a plain chat. Three pages: the list (my models, and ready-made examples added with one tap), a form
 * to add or change a model (what it takes, where it runs, what it is told to do), and the model's own page,
 * built from that description: a photo button when it takes photos, a text box when it takes text, and the
 * conversation below.
 *
 * A model at a service is sent only what the person puts into its conversation, after they agreed to that
 * service once. Conversations are not kept: leaving the page forgets them.
 */
class AnyModelActivity : PhoneScreenActivity(PhoneDestination.ANY_MODEL) {
    private val scope = MainScope()
    private val store by lazy { AnyModelStore(this) }
    private val photos by lazy { FoodLog(this) }
    private lateinit var body: LinearLayout
    private lateinit var scroll: ScrollView
    private var page = "list"
    private var current: AnyModel? = null
    private val turns = mutableListOf<AnyTurn>()
    private var attached: ByteArray? = null
    private var pendingPhoto: File? = null
    private var busy = false
    private var phoneJob: Job? = null
    private var phonePhoto: ImageDecoder.Source? = null
    private var phoneCapture: File? = null
    private var phoneAnswer: List<AnyValues.NamedValue>? = null
    private var phoneProblem = ""
    /** What the last run on this page took, said under its result. */
    private var phoneTiming = ""
    /** A sensor model's recording in progress, the finished one waiting to run, and its last result. */
    private var recorder: Recorder? = null
    /** Only the latest start, live or a video, may leave its recording here (issue #38). */
    private val take = glucowatch.core.anymodel.RecordingSlot<Map<String, List<glucowatch.core.anymodel.SensorPrep.Sample>>>()
    private var liveTicket = 0
    private var phoneWalk: AnyPhoneModel.Recording? = null
    private var recordingTicker: Job? = null
    /** An example the form starts from, when the person chose one to change. */
    private var template: AnyModel? = null
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Android 13 and later hand Back to this callback; an app built for Android 16 no longer gets onBackPressed.
        if (android.os.Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, android.window.OnBackInvokedCallback { if (!up()) finish() })
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(4), dp(18), dp(28)) }
        scroll = ScrollView(this).apply { setBackgroundColor(Brand.BACKGROUND); addView(body) }
        setContentView(scroll)
        state?.getString("phoneModel")?.let { id ->
            current = store.all().firstOrNull { it.id == id && it.place == AnyPlace.PHONE }
            if (current != null) {
                page = "model"
                pendingPhoto = state.getString("phoneCameraFile")?.let(::File)
            }
        }
        show()
        if (state == null && BuildConfig.DEBUG) intent.getStringExtra("anyAuto")?.let(::automate)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        current?.takeIf { page == "model" && it.place == AnyPlace.PHONE }?.let {
            outState.putString("phoneModel", it.id)
            outState.putString("phoneCameraFile", pendingPhoto?.path)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            REQUEST_CAMERA_PHOTO -> if (granted) takePhoto() else toastLine("Allow the camera to take a photo, or pick one instead.")
            REQUEST_CAMERA_MODEL -> if (granted) { phoneProblem = ""; show() }
        }
    }

    override fun onPause() {
        // A photo still waiting for its card is never taken over another screen: leaving cancels it.
        photoWait?.cancel(); photoWait = null
        super.onPause()
    }

    override fun onStop() {
        // The camera and torch are never held behind another app: a recording in progress ends unused.
        if (recorder is CameraRecorder) {
            recordingTicker?.cancel(); recordingTicker = null
            recorder?.stop(); recorder = null; take.clear()
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            phoneProblem = "The recording stopped when the app went to the background. Start again."
            stoppedInBackground = true
        }
        super.onStop()
    }

    /** Set when [onStop] ended a recording: the page is drawn again on return, so no stale Stop button is left. */
    private var stoppedInBackground = false

    override fun onStart() {
        super.onStart()
        if (stoppedInBackground) { stoppedInBackground = false; show() }
    }

    override fun onDestroy() {
        clearPhone()
        if (isFinishing) pendingPhoto?.delete()
        scope.cancel()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!up()) @Suppress("DEPRECATION") super.onBackPressed()
    }

    /** Back inside Any model: from a model's page to the list. False on the list, where Back leaves the screen. */
    private fun up(): Boolean {
        if (page == "list") return false
        clearPhone(); downloadOnOpen = false; page = "list"; current = null; turns.clear(); attached = null; show(); return true
    }

    private fun show() {
        body.removeAllViews()
        val model = current
        when {
            page == "form" -> showForm(model)
            page == "model" && model != null -> showModel(model)
            else -> showList()
        }
    }

    // ---- the list ----

    private fun showList() {
        page = "list"; current = null
        val mine = store.all()
        body.addView(title("Any model"))
        body.addView(note("Try a model on anything: a recipe from a photo, a label read out, a question. It need not be about health."))
        if (mine.isNotEmpty()) {
            body.addView(caption("My models"))
            mine.forEach { model -> body.addView(entry(model.name, lineOf(model), "open:${model.id}") { open(model) }) }
        }
        showCatalogue(mine)
        val fresh = AnyModel.examples.filter { example -> mine.none { it.id == example.id } }
        if (fresh.isNotEmpty()) {
            body.addView(caption(if (mine.isEmpty()) "Start with one of these" else "More ready-made ones"))
            fresh.forEach { example -> body.addView(entry(example.name, example.about, "add:${example.id}") { store.save(example); open(example) }) }
        }
        body.addView(caption("Your own"))
        body.addView(button("Add a model", primary = mine.isEmpty() && fresh.isEmpty()) { current = null; template = null; page = "form"; show() })
        body.addView(note("From an online service, or an ONNX model from Hugging Face."))
    }

    // ---- GlucoseDao's models ----

    /** The catalogue as last read (kept in prefs, so it stands at once and offline), and the one lookup on its way. */
    private var catalogue: List<glucowatch.core.anymodel.HubEntry>? = null
    private var catalogueLookup: Job? = null
    private var catalogueAsked = false
    private var catalogueProblem = ""
    /** Set by a catalogue tap: the model's page starts its download at once, so one tap installs it. */
    private var downloadOnOpen = false

    /**
     * Every GlucoseDao model with `anymodel.json`: the ones this phone runs with one tap to install, the others greyed
     * with why. Asked of huggingface.co once each time the screen opens, never at the app's launch.
     */
    private fun showCatalogue(mine: List<AnyModel>) {
        val known = catalogue ?: store.hubCatalogKept().also { catalogue = it }
        if (!catalogueAsked) {
            catalogueAsked = true
            catalogueLookup = scope.launch {
                try { catalogue = store.hubCatalog(); catalogueProblem = "" }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { catalogueProblem = "GlucoseDao's models could not be listed: ${e.message ?: "no answer from huggingface.co"}" }
                catalogueLookup = null
                if (page == "list") show()
            }
        }
        body.addView(caption("GlucoseDao's models"))
        known.forEach { item ->
            val added = mine.firstOrNull { it.place == AnyPlace.PHONE && it.phoneRepository()?.repo == item.repo }
            val state = when {
                !item.runsHere -> item.why
                added != null && store.installed(added) != null -> "✓ on this phone"
                added != null -> "added, not downloaded yet"
                else -> "tap to install"
            }
            // Two models of one task differ by what they are built on and how well they did (the cards say both).
            val line = listOf(item.summary, item.detail, listOf(item.size, state).filter { it.isNotEmpty() }.joinToString(" · "))
                .filter { it.isNotEmpty() }.joinToString("\n")
            body.addView(entry(item.name, line, "hub:${item.repo}") {
                if (!item.runsHere) return@entry
                val model = store.entryFor(item)
                downloadOnOpen = store.installed(model) == null
                open(model)
            }.apply { if (!item.runsHere) { alpha = 0.5f; isClickable = false } })
        }
        when {
            catalogueLookup != null && known.isEmpty() -> body.addView(note("Asking huggingface.co…"))
            catalogueProblem.isNotEmpty() -> body.addView(note("⚠ $catalogueProblem"))
            known.isEmpty() -> body.addView(note("No model listed yet."))
        }
    }

    /** A tapped photo waiting for its model's card (issue 50); cancelled by anything else the person does. */
    private var photoWait: Job? = null

    private fun open(model: AnyModel) {
        clearPhone(); current = model; turns.clear(); attached = null; page = "model"; show()
        // A photo model downloaded before its card named a camera takes the newer card in (issue 50), quietly;
        // the store runs one look per model at a time, however often the page opens.
        if (model.place == AnyPlace.PHONE) scope.launch { store.refreshCamera(model) }
    }

    // ---- add or change a model ----

    private var testJob: kotlinx.coroutines.Job? = null
    private var typing: kotlinx.coroutines.Job? = null

    private fun showForm(existing: AnyModel?) {
        val base = existing ?: template?.copy(id = store.newId(), name = "My " + template!!.name.replaceFirstChar { it.lowercase() }) ?: AnyModel(store.newId(), "")
        body.addView(title(if (existing == null) "Add a model" else "Change ${existing.name}"))
        if (existing == null) {
            // The easy way in: take a working example and change what differs.
            body.addView(caption("Start from"))
            body.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                AnyModel.examples.chunked(2).forEach { pair ->
                    addView(LinearLayout(this@AnyModelActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        pair.forEach { example ->
                            addView(button(example.name, primary = template?.id == example.id, tag = "from:${example.id}") { template = example; show() },
                                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
                        }
                    })
                }
            })
        }
        val name = field("For example: Recipe from a photo", base.name)
        body.addView(caption("Name")); body.addView(name)

        body.addView(caption("What you give it"))
        val boxes = AnyInput.entries.associateWith { kind ->
            check(if (kind.built) kind.label else "${kind.label} (not built yet)", kind.built && kind in base.inputs).apply {
                isEnabled = kind.built; if (!kind.built) setTextColor(Brand.MUTED); tag = "input:${kind.name}"
            }
        }
        // Only the inputs an online service can take today are offered. Glucose and heart-rate models exist, on
        // their own pages, so they are pointed to rather than shown here as "not built yet" (the owner, 2026-12-12).
        val serviceInputs = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            boxes.filterKeys { it.built }.values.forEach(::addView)
            addView(note("Glucose forecast models are on the Model tab. Heart rate from the camera and other " +
                "on-phone models: choose On this phone below."))
        }
        val phoneInput = note("Photo")
        body.addView(serviceInputs); body.addView(phoneInput)
        body.addView(caption("What you get back"))
        val output = note("")
        body.addView(output)

        body.addView(caption("Where it runs"))
        val service = RadioButton(this).apply { this.text = "Online service"; setTextColor(Brand.TEXT); textSize = 16f; id = View.generateViewId(); tag = "placeService" }
        val phone = RadioButton(this).apply { this.text = "On this phone"; setTextColor(Brand.TEXT); textSize = 16f; id = View.generateViewId(); tag = "placePhone" }
        val place = RadioGroup(this).apply { addView(service); addView(phone) }
        body.addView(place)

        val servicePanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val url = field("https://…", base.url, InputType.TYPE_TEXT_VARIATION_URI)
        val modelName = field("The model's name at the service", base.model, InputType.TYPE_TEXT_VARIATION_URI)
        val key = field("Leave empty to keep the key already set", "", InputType.TYPE_TEXT_VARIATION_PASSWORD).apply { typeface = Typeface.DEFAULT; isSaveEnabled = false; importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO }
        val instruction = EditText(this).apply {
            hint = "For example: Write a recipe for the dish on the photo."; setText(base.instruction); minLines = 3; maxLines = 8; gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setTextColor(Brand.TEXT); setHintTextColor(Brand.MUTED); textSize = 16f
        }
        val action = field("Send", base.action)
        val keyNote = note("")
        val advanced = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "advanced" }
        advanced.addView(label("Address (API base URL)")); advanced.addView(url)
        advanced.addView(label("Model ID")); advanced.addView(modelName)
        advanced.addView(label("Button text")); advanced.addView(action)
        // The defaults work as they are; a person who changed them sees them at once.
        val changed = base.url != AnyModel.DEFAULT_URL || base.model != AnyModel.DEFAULT_MODEL
        advanced.visibility = if (changed) View.VISIBLE else View.GONE
        servicePanel.addView(caption("What it should do")); servicePanel.addView(instruction)
        servicePanel.addView(label("API key")); servicePanel.addView(key)
        servicePanel.addView(keyNote)
        // D21: the key and model are tested on their own a moment after typing stops; a failure also comes as a toast.
        fun test(quietly: Boolean) {
            val tried = base.copy(name = "test", url = url.text.toString().trim().ifBlank { AnyModel.DEFAULT_URL }, model = modelName.text.toString().trim(), place = AnyPlace.SERVICE)
            val useKey = key.text.toString().trim().ifBlank { store.key(tried.host) }
            if (useKey.isBlank()) { keyNote.text = "No key for ${tried.host} yet: make one on the service's website."; return }
            val withPhoto = boxes[AnyInput.PHOTO]?.isChecked == true
            keyNote.text = "Checking the key…"
            testJob?.cancel()
            testJob = scope.launch {
                val wrong = withContext(Dispatchers.IO) {
                    // A tiny grey square stands in for a photo: enough to learn whether the model takes pictures.
                    val square = if (!withPhoto) null else java.io.ByteArrayOutputStream().also {
                        Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF888888.toInt()) }.compress(Bitmap.CompressFormat.JPEG, 80, it)
                    }.toByteArray()
                    tried.problem() ?: AnyModelChat(tried, useKey).check(square)
                }
                keyNote.text = if (wrong == null) "● ✓ ${tried.host} takes the key, and ${tried.model} answers" + (if (withPhoto) " to a photo." else ".") else "● ⚠ $wrong"
                keyNote.setTextColor(if (wrong == null) Brand.GREEN else Brand.RED)
                if (wrong != null) android.widget.Toast.makeText(this@AnyModelActivity, wrong, android.widget.Toast.LENGTH_LONG).show()
                else if (!quietly) android.widget.Toast.makeText(this@AnyModelActivity, "${tried.host} takes the key", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        servicePanel.addView(button("Test again", tag = "testModel") { test(quietly = false) })
        servicePanel.addView(button("Advanced: another service or model", tag = "advancedToggle") { advanced.visibility = if (advanced.visibility == View.VISIBLE) View.GONE else View.VISIBLE })
        servicePanel.addView(advanced)
        fun keyState() {
            val host = base.copy(url = url.text.toString().trim()).host
            keyNote.text = if (store.key(host).isNotBlank()) "A key for $host is already set on this phone." else
                "No key for $host yet: make one on the service's website."
        }
        url.setOnFocusChangeListener { _, focused -> if (!focused) keyState() }
        keyState()

        val phonePanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val hub = field("owner/name, or https://…/anymodel.json", base.hub, InputType.TYPE_TEXT_VARIATION_URI)
        val hubNote = note("")
        // The organisation's models that fit the phone, asked of the Hub only on this tap.
        phonePanel.addView(button("Choose one of GlucoseDao's models ▾", tag = "hubChoices") {
            hubNote.text = "Asking Hugging Face…"
            scope.launch {
                val found = runCatching {
                    withContext(Dispatchers.IO) {
                        val token = PhoneSettingsStore(application).load().otherModelToken
                        fun page(address: String) = HuggingFaceDownload.read(java.net.URL(address), token, 4L * 1024 * 1024).toString(Charsets.UTF_8)
                        HubCatalog.candidates(page(HubCatalog.listingUrl())).take(40).map { repo ->
                            // A model the app cannot run yet (another kind of input) is not offered; a failed lookup is counted.
                            runCatching {
                                val detail = page(HubCatalog.detailUrl(repo))
                                HubCatalog.manifestUrl(detail)?.let { HubCatalog.runnable(detail, page(it)) }
                            }
                        }
                    }
                }
                val choices = found.getOrNull()?.mapNotNull { it.getOrNull() }
                val failed = found.getOrNull()?.count { it.isFailure } ?: 0
                hubNote.text = when {
                    choices == null -> "⚠ The list could not be read: ${found.exceptionOrNull()?.message ?: "no answer"}. Type the repository below."
                    choices.isEmpty() && failed > 0 -> "⚠ $failed of GlucoseDao's models could not be read from huggingface.co. Try again, or type a repository below."
                    choices.isEmpty() -> "No model there fits the phone yet. Type a repository below."
                    failed > 0 -> "⚠ $failed of GlucoseDao's models could not be read from huggingface.co and are not in the list."
                    else -> ""
                }
                if (!choices.isNullOrEmpty() && !isFinishing) AlertDialog.Builder(this@AnyModelActivity)
                    .setTitle("GlucoseDao's models for the phone")
                    .setItems(choices.map { it.label }.toTypedArray()) { _, picked ->
                        hub.setText(choices[picked].repo)
                        if (name.text.isBlank()) name.setText(choices[picked].repo.substringAfter('/'))
                    }
                    .setNegativeButton("Cancel", null).show()
            }
        })
        phonePanel.addView(hubNote)
        phonePanel.addView(label("Hugging Face repository, or a link to the model's anymodel.json on any server")); phonePanel.addView(hub)
        phonePanel.addView(note("It needs anymodel.json and the .onnx file it names, side by side. A Hugging Face token is only ever sent to huggingface.co."))

        body.addView(servicePanel); body.addView(phonePanel)
        fun panels() {
            val local = phone.isChecked
            serviceInputs.visibility = if (local) View.GONE else View.VISIBLE
            phoneInput.visibility = if (local) View.VISIBLE else View.GONE
            output.text = if (local) "Named numbers" else "Text"
            servicePanel.visibility = serviceInputs.visibility
            phonePanel.visibility = phoneInput.visibility
        }
        place.setOnCheckedChangeListener { _, _ -> panels() }
        place.check(if (base.place == AnyPlace.PHONE) phone.id else service.id); panels()

        val problem = note("").apply { setTextColor(Brand.TEXT) }
        body.addView(problem)
        fun made() = base.copy(name = name.text.toString().trim(),
            inputs = if (phone.isChecked) setOf(AnyInput.PHOTO) else boxes.filter { (kind, box) -> kind.built && box.isChecked }.keys,
            place = if (phone.isChecked) AnyPlace.PHONE else AnyPlace.SERVICE,
            url = url.text.toString().trim().ifBlank { AnyModel.DEFAULT_URL }, model = modelName.text.toString().trim(),
            instruction = instruction.text.toString().trim(), hub = hub.text.toString().trim(), action = action.text.toString().trim())
        fun keep(model: AnyModel) { if (model.place == AnyPlace.SERVICE && key.text.isNotBlank()) store.setKey(model.host, key.text.toString().trim()) }
        // D21: a model already added saves each change on its own; a new one is added with one button, as an item.
        var tested = ""
        fun changed() {
            typing?.cancel()
            typing = scope.launch {
                delay(1_200)
                val model = made()
                val wrong = model.problem()
                problem.text = wrong?.let { "⚠ $it" }.orEmpty()
                if (existing != null && wrong == null) { keep(model); store.save(model) }
                val what = "${url.text}\n${modelName.text}\n${key.text}\n${boxes[AnyInput.PHOTO]?.isChecked}"
                if (service.isChecked && what != tested) { tested = what; test(quietly = true) }
            }
        }
        val watcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = changed()
        }
        listOf(name, url, modelName, key, instruction, action, hub).forEach { it.addTextChangedListener(watcher) }
        boxes.values.forEach { it.setOnCheckedChangeListener { _, _ -> changed() } }
        place.setOnCheckedChangeListener { _, _ -> panels(); changed() }
        if (existing == null) body.addView(button("Add this model", primary = true, tag = "saveModel") {
            val model = made()
            val wrong = model.problem()
            if (wrong != null) { problem.text = "⚠ $wrong"; scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }; return@button }
            keep(model); template = null; store.save(model); open(model)
        }) else body.addView(button("Done", primary = true, tag = "saveModel") {
            typing?.cancel()
            val model = made()
            if (model.problem() == null) { keep(model); store.save(model); open(model) } else open(existing)
        })
        if (existing != null) body.addView(button("Remove this model") {
            AlertDialog.Builder(this).setTitle("Remove ${existing.name}?")
                .setPositiveButton("Remove") { _, _ -> store.remove(existing.id); page = "list"; current = null; show() }
                .setNegativeButton("Keep", null).show()
        })
        if (existing == null) body.addView(button("Cancel") { template = null; page = "list"; show() })
    }

    // ---- one model's page ----

    private fun showModel(model: AnyModel) {
        body.addView(title(model.name))
        body.addView(note(lineOf(model)))
        if (model.place == AnyPlace.PHONE) {
            showPhoneModel(model)
            return
        }
        if (store.key(model.host).isBlank()) {
            body.addView(note("⚠ No key for ${model.host} yet. Put one in under Change this model."))
        }
        var lastAnswer: View? = null
        turns.forEach { turn -> body.addView(bubble(turn).also { if (!turn.mine) lastAnswer = it }) }
        if (busy) body.addView(note("Waiting for ${model.host}…").apply { tag = "waiting" })

        attached?.let { jpeg ->
            body.addView(ImageView(this).apply {
                setImageBitmap(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)); adjustViewBounds = true; contentDescription = "The photo you are about to send"
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(180)).apply { topMargin = dp(10) })
            body.addView(button("Remove the photo") { attached = null; show() })
        }
        val words = EditText(this).apply {
            hint = when {
                AnyInput.TEXT !in model.inputs -> ""
                turns.isEmpty() && AnyInput.PHOTO in model.inputs -> "Add a photo, write, or both"
                turns.isEmpty() -> "Write to the model"
                else -> "Ask more"
            }
            minLines = 1; maxLines = 5; tag = "words"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setTextColor(Brand.TEXT); setHintTextColor(Brand.MUTED); textSize = 16f
        }
        if (AnyInput.PHOTO in model.inputs && attached == null && !busy) {
            body.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(button("Take a photo", primary = turns.isEmpty()) { takePhoto() }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
                addView(button("Pick a photo") { pickPhoto() }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            })
        }
        if (AnyInput.TEXT in model.inputs) body.addView(words)
        val needsPhoto = AnyInput.TEXT !in model.inputs
        if (needsPhoto && attached == null && !busy && turns.isEmpty()) body.addView(note("Take or pick a photo first."))
        if (!busy && !(needsPhoto && attached == null)) body.addView(button(if (turns.isEmpty()) model.action.ifBlank { "Send" } else "Send", primary = attached != null || AnyInput.PHOTO !in model.inputs || turns.isNotEmpty(), tag = "send") {
            val said = words.text.toString().trim()
            if (said.isEmpty() && attached == null) return@button
            send(model, said)
        })
        if (turns.isNotEmpty() && !busy) body.addView(button("Start over") { turns.clear(); attached = null; show() })
        body.addView(button("Change this model") { page = "form"; show() })
        if (turns.isEmpty()) body.addView(note(model.about.ifBlank { "What you send goes to ${model.host}." }))
        // A fresh answer is read from its beginning; while waiting, the end of the page is where things happen.
        val answer = lastAnswer
        if (answer != null && !busy && turns.lastOrNull()?.mine == false) scroll.post { scroll.smoothScrollTo(0, (answer.top - dp(8)).coerceAtLeast(0)) }
        else if (turns.isNotEmpty()) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun showPhoneModel(model: AnyModel) {
        body.addView(note(model.hub))
        val status = note(phoneProblem)
        body.addView(status)
        val results = TextView(this).apply {
            setTextColor(Brand.TEXT); textSize = 16f; setTextIsSelectable(true)
            text = phoneAnswer?.mapNotNull { item ->
                item.shown?.let { "${item.name} $it" }
            }?.joinToString("\n").orEmpty()
        }
        body.addView(results)
        val timing = note(phoneTiming).apply { visibility = if (phoneTiming.isEmpty()) View.GONE else View.VISIBLE }
        body.addView(timing)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(actions)
        fun run(label: String, action: suspend () -> Unit) {
            actions.visibility = View.GONE
            results.text = ""
            status.text = label
            phoneProblem = ""
            phoneAnswer = null
            phoneTiming = ""
            timing.visibility = View.GONE
            phoneJob = scope.launch {
                try {
                    action()
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { phoneProblem = "⚠ ${e.message ?: "Model failed"}" }
                phoneJob = null
                show()
            }
        }
        val installed = store.installed(model)
        val sensorInput = installed?.sensors
        if (installed != null && sensorInput != null) {
            showSensorModel(model, installed, sensorInput, status, results, actions, ::run)
            actions.addView(button("Change this model") { clearPhone(); page = "form"; show() })
            return
        }
        val pulseInput = installed?.ppg
        if (installed != null && pulseInput != null) {
            showPulseModel(model, installed, pulseInput, status, actions, ::run)
            actions.addView(button("Change this model") { clearPhone(); page = "form"; show() })
            return
        }
        if (installed == null) {
            fun download() = run("Reading the repository…") {
                store.download(model) { progress -> runOnUiThread { status.text = progress.label } }
            }
            actions.addView(button("Download", primary = true) { download() })
            // A tap in GlucoseDao's list installs: the download starts as the page opens.
            if (downloadOnOpen) { downloadOnOpen = false; if (phoneJob == null) download() }
        } else {
            val photo = phonePhoto
            if (photo != null) {
                actions.addView(note("Photo selected"))
                actions.addView(button("Run model", primary = true) {
                    run("Running…") {
                        val answer = installed.run(photo)
                        phoneTiming = installed.lastTiming?.line.orEmpty()
                        phoneAnswer = answer
                        if (answer.none { it.value != null }) phoneProblem = "⚠ No usable values"
                        withContext(Dispatchers.IO) {
                            val details = org.json.JSONArray().also { list -> answer.forEach { v -> list.put(org.json.JSONObject()
                                .put("name", v.name).put("unit", v.unit).put("value", v.value ?: org.json.JSONObject.NULL)) } }.toString()
                            PhoneTracks(this@AnyModelActivity).keepModelResult(model.id, System.currentTimeMillis(),
                                values = answer.mapNotNull { v -> v.value?.let { v.name to it.toDouble() } }, details = details)
                        }
                    }
                })
            }
            actions.addView(button("Take a photo") { takePhoto() })
            actions.addView(button("Pick a photo") { pickPhoto() })
        }
        actions.addView(button("Change this model") { clearPhone(); page = "form"; show() })
    }

    /** A model fed the phone's sensors: record a walk, run it, and see it beside the earlier ones. */
    private fun showSensorModel(model: AnyModel, installed: AnyPhoneModel, input: glucowatch.core.anymodel.AnyManifest.SensorsInput,
                                status: TextView, results: TextView, actions: LinearLayout,
                                run: (String, suspend () -> Unit) -> Unit) {
        val event = (installed.manifest.output as glucowatch.core.anymodel.AnyManifest.EventsOutput).event
        val camera = installed.camera
        val walks = getSharedPreferences("any-recordings", MODE_PRIVATE)
        val earlier = walks.getString(model.id, "").orEmpty().lines().filter { it.isNotBlank() }
        results.text = buildString {
            phoneWalk?.let { walk ->
                val trusted = walk.trusted(installed.manifest)
                append(glucowatch.core.anymodel.SensorReading.text(installed.manifest.quality, walk.quality, event, walk.summary,
                    retry = if (camera != null) "Hold still, cover the lens and the light fully with your fingertip, and try again." else "Record again.",
                    from = if (camera != null && trusted) "From ${phoneSource.ifEmpty { "a recording" }} of ${walk.samples / input.rateHz} s, at $phoneMeasuredAt. " +
                        "An estimate for a game or a study, not a medical measurement." else null))
            }
            val past = earlier.dropLast(if (phoneWalk?.trusted(installed.manifest) == true) 1 else 0).takeLast(3).reversed()
            if (past.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append("Earlier:")
                past.forEach { line ->
                    val (at, count, mean, spread) = (line.split(',') + listOf("", "", "", "")).take(4)
                    val day = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                        .format(java.util.Date(at.toLongOrNull() ?: 0L))
                    append("\n$day: $count ${event}s")
                    mean.toDoubleOrNull()?.let { append(", %.2f s".format(java.util.Locale.ROOT, it)) }
                    spread.toDoubleOrNull()?.let { append(", spread %.1f %%".format(java.util.Locale.ROOT, it * 100)) }
                }
            }
        }
        if (camera != null && phoneWalk?.trusted(installed.manifest) == true && results.text.startsWith("Heart rate")) {
            val text = android.text.SpannableString(results.text)
            val end = text.indexOf('\n').let { if (it < 0) text.length else it }
            text.setSpan(android.text.style.RelativeSizeSpan(1.9f), 0, end, 0)
            text.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, end, 0)
            results.text = text
        }
        val active = recorder
        if (active != null) {
            status.text = if (camera != null) "Recording… keep your fingertip still over the ${camera.camera} camera and its light. It stops by itself after ${camera.maxSeconds} s."
                else "Recording… put the phone in your trouser pocket and walk. Then take it out and tap Stop."
            actions.addView(button("Stop and run", primary = true) {
                // A button drawn for a recording that already ended (the app went to the background) does nothing.
                if (recorder !== active) { show(); return@button }
                recordingTicker?.cancel(); recordingTicker = null
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                finish(active)
                show()
            })
            actions.addView(button("Cancel") {
                if (recorder !== active) { show(); return@button }
                recordingTicker?.cancel(); recordingTicker = null
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                active.stop(); recorder = null; show()
            })
            return
        }
        val recording = take.recording
        if (recording != null) {
            actions.addView(note("Recording ready"))
            actions.addView(button("Run model", primary = true) {
                run("Running…") {
                    // The result is said with the source of the recording it was run on, and only that one is used up.
                    val from = take.source
                    val result = installed.run(recording)
                    phoneTiming = installed.lastTiming?.line.orEmpty()
                    phoneSource = from
                    if (take.recording === recording) take.clear()
                    phoneWalk = result
                    phoneMeasuredAt = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())
                    val at = System.currentTimeMillis()
                    // An uncertain recording keeps nothing, an unclear one only its quality: a count would read as a real
                    // result, here under "Earlier" and in the saved tracks (D23, #42).
                    val kept = glucowatch.core.anymodel.SensorReading.keep(installed.manifest.quality, result.quality, event, result.summary, result.events, at)
                    if (kept != null) {
                        kept.earlier?.let { walks.edit().putString(model.id, (earlier + it).takeLast(50).joinToString("\n")).apply() }
                        withContext(Dispatchers.IO) {
                            PhoneTracks(this@AnyModelActivity).keepModelResult(model.id, at, values = kept.values,
                                details = org.json.JSONObject().put("samples", result.samples).apply {
                                    kept.events?.let { put("events", org.json.JSONArray(it)) } ?: put("trusted", false)
                                }.toString())
                        }
                    }
                }
            })
        }
        actions.addView(button(if (camera != null) "Record with the camera" else "Start recording", primary = recording == null) {
            if (camera != null && checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(android.Manifest.permission.CAMERA), REQUEST_CAMERA_MODEL)
                phoneProblem = "Allow the camera, then tap Start recording again"; show(); return@button
            }
            val fresh: Recorder = if (camera != null) CameraRecorder(this, camera) else SensorRecorder(this, input.sensors, input.rateHz)
            val missing = fresh.missing()
            if (missing.isNotEmpty()) { phoneProblem = "⚠ This phone has no ${missing.joinToString(" or ")}"; show(); return@button }
            // A video still being read is outdated from here on: it must not replace this recording when it ends.
            videoJob?.cancel(); videoJob = null
            phoneProblem = ""; phoneWalk = null; phoneTiming = ""; liveTicket = take.begin()
            try { fresh.start() } catch (e: Exception) {
                fresh.stop(); phoneProblem = "⚠ The recording could not start: ${e.message ?: e.javaClass.simpleName}"; show(); return@button
            }
            recorder = fresh
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            // Stop by itself at the model's longest recording.
            recordingTicker = scope.launch {
                kotlinx.coroutines.delay(input.maxSeconds * 1000L)
                if (recorder === fresh) { finish(fresh)
                    window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); show() }
            }
            show()
        })
        // A camera model can also be fed a video of a fingertip over a lens: testing without a finger, or another app's film.
        if (camera != null) actions.addView(button("Choose a video", primary = recording == null, tag = "use-video") {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*"), REQUEST_VIDEO)
        })
        if (phoneWalk == null && recording == null && phoneProblem.isEmpty())
            status.text = if (camera != null) "Cover the ${camera.camera} camera${if (camera.torch) " and the light beside it" else ""} with a fingertip, " +
                "gently, and hold still for at least ${input.minSeconds} s (at most ${input.maxSeconds}). The light shines through your finger, " +
                "and its colour changes with each heartbeat. Or choose a video filmed that way."
                else "Record at least ${input.minSeconds} s, at most ${input.maxSeconds} s."
    }

    /** A pulse model's last result on this page: the number, or why there is none, and when it was measured. */
    private data class PulseShown(val value: String?, val from: String, val at: String)
    private var pulseShown: PulseShown? = null

    /**
     * A pulse model (issue 49), as the owner's mockup of 16 December lays it out: what it reads, how to record, then
     * the number with how many stretches it came from and the makers' own caveat. The watch does not send its pulse
     * sensor yet, so a saved recording (one sample per line at the model's rate) is the way in for now.
     */
    private fun showPulseModel(model: AnyModel, installed: AnyPhoneModel, input: glucowatch.core.anymodel.AnyManifest.PpgInput,
                               status: TextView, actions: LinearLayout, run: (String, suspend () -> Unit) -> Unit) {
        actions.addView(box(label("Reads").apply { setPadding(0, 0, 0, 0) },
            TextView(this).apply { text = "Your watch's pulse sensor (green light)"; textSize = 16f; setTextColor(Brand.TEXT) }))
        val shown = pulseShown
        if (shown == null) {
            if (phoneProblem.isEmpty()) status.text = ""
            actions.addView(TextView(this).apply {
                text = "Wear the watch snugly and keep your arm still."; textSize = 16f; setTextColor(Brand.TEXT); setPadding(0, dp(18), 0, 0)
            })
            actions.addView(note(if (input.minSeconds <= 60) "At least ${if (input.minSeconds == 60) "one minute" else "${input.minSeconds} s"}; " +
                "two minutes give a steadier number." else "At least ${input.minSeconds / 60} minutes."))
            actions.addView(note("Recording on the watch is not built yet: choose a saved recording, one sample per line at ${input.rateHz} Hz."))
        } else {
            if (shown.value != null) {
                actions.addView(TextView(this).apply { text = "About"; textSize = 18f; setTextColor(Brand.MUTED); setPadding(0, dp(18), 0, 0) })
                actions.addView(TextView(this).apply { text = shown.value; textSize = 44f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT); tag = "pulse-value" })
                actions.addView(note("${shown.from} · ${shown.at}"))
            } else {
                actions.addView(TextView(this).apply { text = shown.from; textSize = 16f; setTextColor(Brand.TEXT); setPadding(0, dp(18), 0, 0); tag = "pulse-none" })
            }
            val quoted = installed.manifest.caveat != null
            actions.addView(box(TextView(this).apply {
                text = glucowatch.core.anymodel.PulseReading.caveat(installed.manifest); textSize = 15f; setTextColor(Brand.TEXT); setLineSpacing(0f, 1.2f)
            }, *if (quoted) arrayOf(label("(from the model's card)").apply { setPadding(0, dp(4), 0, 0) }) else emptyArray()))
        }
        actions.addView(button(if (shown == null) "Choose a recording" else "Choose another recording", primary = shown == null, tag = "pulse-file") {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/*", "application/octet-stream")), REQUEST_PULSE)
        })
        pulseRun = { raw ->
            run("Reading the pulse…") {
                pulseShown = null
                val result = installed.run(raw)
                phoneTiming = installed.lastTiming?.line.orEmpty()
                val total = result.accepted + result.refused
                val at = System.currentTimeMillis()
                val clock = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(at))
                val value = result.values?.firstOrNull()?.takeIf { result.accepted > 0 }
                val number = value?.value
                pulseShown = if (value != null && number != null) PulseShown(glucowatch.core.anymodel.PulseReading.value(number, value.unit),
                    glucowatch.core.anymodel.PulseReading.from(result.accepted, total, input.windowSeconds), clock)
                    else PulseShown(null, glucowatch.core.anymodel.PulseReading.noneUsable(total, input.windowSeconds), clock)
                // Only a number read from steady stretches is kept, with how many it came from.
                if (value != null && number != null) withContext(Dispatchers.IO) {
                    PhoneTracks(this@AnyModelActivity).keepModelResult(model.id, at, values = listOf(value.name to number.toDouble()),
                        details = org.json.JSONObject().put("accepted", result.accepted).put("windows", total).toString())
                }
            }
        }
    }

    /** Runs the pulse model on the page on a recording; set while a pulse model's page is shown. */
    private var pulseRun: ((DoubleArray) -> Unit)? = null

    /** Reads a saved pulse recording and runs the page's pulse model on it; the file itself is not kept. */
    private fun readPulse(read: () -> String) {
        val go = pulseRun ?: return
        scope.launch {
            val raw = withContext(Dispatchers.IO) { runCatching { glucowatch.core.anymodel.PulseReading.parse(read()) } }
            raw.onSuccess(go).onFailure { phoneProblem = "⚠ The recording could not be read: ${it.message ?: it.javaClass.simpleName}"; pulseShown = null; show() }
        }
    }

    /** A rounded panel, as the mockup's "Reads" and caveat boxes. */
    private fun box(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12))
        background = android.graphics.drawable.GradientDrawable().apply { setColor(Brand.ROW); cornerRadius = dp(12).toFloat() }
        views.forEach(::addView)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
    }

    /**
     * Ends a recording: what it took becomes the recording to run, unless the camera failed on the way, when nothing
     * is run (a broken capture must not give a heart rate).
     */
    private fun finish(active: Recorder) {
        val taken = active.stop(); recorder = null
        val failed = (active as? CameraRecorder)?.problem
        if (failed != null) { if (take.current(liveTicket)) take.clear(); phoneProblem = "⚠ $failed. Nothing was measured; try again." }
        else take.put(liveTicket, taken, "a camera recording")
    }

    private var videoJob: kotlinx.coroutines.Job? = null
    /** Where the recording the result was run on came from, and when it was measured, said with the result. */
    private var phoneSource = ""
    private var phoneMeasuredAt = ""

    /** Reads a video's frames as a camera recording; the frames themselves are not kept. */
    private fun readVideo(uri: android.net.Uri) {
        phoneProblem = ""; phoneWalk = null; phoneTiming = ""
        val ticket = take.begin()
        show()
        videoJob?.cancel()
        videoJob = scope.launch {
            val read = withContext(Dispatchers.IO) { runCatching { VideoFrames.read(this@AnyModelActivity, uri) { isActive } } }
            read.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            // A recording or another video started meanwhile: this one is outdated, and says nothing.
            if (!take.current(ticket)) return@launch
            read.onSuccess { take.put(ticket, it, "a video") }.onFailure { phoneProblem = "⚠ The video could not be read: ${it.message ?: it.javaClass.simpleName}" }
            show()
        }
    }

    /** What goes in and out: an installed sensor model says so, since a model's entry is made before its manifest is read. */
    private fun lineOf(model: AnyModel): String {
        val installed = if (model.place == AnyPlace.PHONE) store.installed(model) else null
        val output = installed?.manifest?.output as? glucowatch.core.anymodel.AnyManifest.EventsOutput
        return when {
            installed?.camera != null && output != null -> (if (output.event == "beat") "Heart rate from a fingertip on the camera" else "Fingertip on the camera in, ${output.event}s out") + " · on this phone"
            installed?.sensors != null && output != null -> "Phone sensors in, ${output.event}s out · on this phone"
            installed?.ppg != null -> "Experimental · runs on this phone"
            else -> model.line
        }
    }

    private fun clearPhone() {
        photoWait?.cancel(); photoWait = null
        videoJob?.cancel(); videoJob = null
        recordingTicker?.cancel(); recordingTicker = null
        recorder?.stop(); recorder = null
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        take.clear()
        phoneWalk = null
        pulseShown = null
        pulseRun = null
        phoneJob?.cancel()
        phoneJob = null
        phoneCapture?.delete()
        phoneCapture = null
        phonePhoto = null
        phoneAnswer = null
        phoneProblem = ""
        phoneTiming = ""
    }

    private fun send(model: AnyModel, said: String) {
        val key = store.key(model.host)
        if (key.isBlank()) { toastLine("Put in a key for ${model.host} first: Change this model."); return }
        if (!store.agreed(model.host)) {
            AlertDialog.Builder(this)
                .setTitle("Send to ${model.host}?")
                .setMessage("Your words and photos in this conversation go to ${model.host} (model ${model.model}). Nothing else is sent.")
                .setPositiveButton("Send") { _, _ -> store.agree(model.host); send(model, said) }
                .setNegativeButton("Cancel", null).show()
            return
        }
        turns += AnyTurn(true, said, attached)
        attached = null; busy = true; show()
        val sent = turns.toList()
        scope.launch {
            val (result, saveProblem) = withContext(Dispatchers.IO) {
                val answer = runCatching { AnyModelChat(model, key).ask(sent) }
                val saved = answer.getOrNull()?.let { text -> runCatching {
                    PhoneTracks(this@AnyModelActivity).keepModelResult(model.id, System.currentTimeMillis(), text = text)
                } }
                answer to saved?.exceptionOrNull()
            }
            busy = false
            saveProblem?.let { toastLine("The model answered, but its result could not be saved: ${it.message}") }
            if (current?.id != model.id || page != "model") return@launch
            turns += AnyTurn(false, result.getOrElse { "⚠ ${it.message ?: "No answer came"}" })
            show()
        }
    }

    private fun bubble(turn: AnyTurn) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(8), dp(12), dp(8)); setBackgroundColor(if (turn.mine) Brand.BACKGROUND else Brand.ROW)
        addView(TextView(this@AnyModelActivity).apply { text = if (turn.mine) "You" else "The model"; textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.MUTED) })
        turn.jpeg?.let { jpeg ->
            addView(ImageView(this@AnyModelActivity).apply { setImageBitmap(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)); adjustViewBounds = true; contentDescription = "A photo you sent" },
                LinearLayout.LayoutParams(dp(150), dp(150)))
        }
        if (turn.text.isNotEmpty()) addView(TextView(this@AnyModelActivity).apply {
            text = if (turn.mine) turn.text else marked(turn.text); textSize = 16f; setTextColor(Brand.TEXT); setTextIsSelectable(true); setLineSpacing(dp(3).toFloat(), 1f)
        })
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
    }

    /** A model's answer with its `**bold**` shown as bold and its `#` headings as bold lines: models write markdown unasked. */
    private fun marked(text: String): CharSequence {
        val out = android.text.SpannableStringBuilder()
        text.lines().forEachIndexed { index, raw ->
            if (index > 0) out.append('\n')
            val heading = raw.trimStart().startsWith("#")
            val line = if (heading) raw.trimStart().trimStart('#').trim() else raw
            val from = out.length
            var rest = line
            while (true) {
                val open = rest.indexOf("**"); val close = if (open >= 0) rest.indexOf("**", open + 2) else -1
                if (close < 0) { out.append(rest); break }
                out.append(rest.substring(0, open))
                val start = out.length
                out.append(rest.substring(open + 2, close))
                out.setSpan(android.text.style.StyleSpan(Typeface.BOLD), start, out.length, 0)
                rest = rest.substring(close + 2)
            }
            if (heading) out.setSpan(android.text.style.StyleSpan(Typeface.BOLD), from, out.length, 0)
        }
        return out
    }

    // ---- photos ----

    private fun takePhoto() {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.CAMERA), REQUEST_CAMERA_PHOTO); return
        }
        // A card that names another camera may still be on its way: wait for it, a few seconds at most, and only
        // while the person stays on the page they tapped on.
        if (photoWait?.isActive == true) return
        val model = current
        val pending = model?.let { store.cardPending(it.id) }
        if (pending != null) {
            photoWait = scope.launch {
                kotlinx.coroutines.withTimeoutOrNull(4000) { pending.await() }
                photoWait = null
                if (current === model && page == "model" && !isFinishing) takePhotoNow()
            }
            return
        }
        takePhotoNow()
    }

    private fun takePhotoNow() {
        val file = photos.newPhotoFile()
        // The camera the model asks for, opened inside the app so its side can be chosen; the camera app otherwise.
        val model = current
        if (PhotoCaptureActivity.available(this)) {
            val installed = model?.takeIf { it.place == AnyPlace.PHONE }?.let { store.installed(it) }
            val side = (installed?.manifest?.input as? glucowatch.core.anymodel.AnyManifest.ImageInput)?.camera ?: "rear"
            pendingPhoto = file
            @Suppress("DEPRECATION") startActivityForResult(
                PhotoCaptureActivity.intent(this, file, side, model?.let { "Photo for ${it.name}" } ?: "Take a photo"), REQUEST_TAKE)
            return
        }
        val capture = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        val uri = runCatching { FileProvider.getUriForFile(this, "$packageName.photos", file) }.getOrNull()
        if (uri == null) { toastLine("No camera app was found. Pick a photo instead."); return }
        capture.putExtra(MediaStore.EXTRA_OUTPUT, uri).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        pendingPhoto = file
        @Suppress("DEPRECATION") runCatching { startActivityForResult(capture, REQUEST_TAKE) }.onFailure {
            pendingPhoto = null
            file.delete()
            toastLine("No camera app was found. Pick a photo instead.")
        }
    }

    private fun pickPhoto() {
        photoWait?.cancel(); photoWait = null
        val pick = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        @Suppress("DEPRECATION") runCatching { startActivityForResult(pick, REQUEST_PICK) }.onFailure { toastLine("No app to pick a photo with was found.") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_TAKE -> {
                val file = pendingPhoto; pendingPhoto = null
                data?.getStringExtra(PhotoCaptureActivity.EXTRA_PROBLEM)?.let { toastLine("$it. Pick a photo instead.") }
                if (resultCode == RESULT_OK && file != null && file.isFile && page == "model" && current?.place == AnyPlace.PHONE) {
                    clearPhone()
                    phoneCapture = file
                    phonePhoto = ImageDecoder.createSource(file)
                    show()
                } else {
                    if (resultCode == RESULT_OK && file != null && file.isFile) attach(file)
                    file?.delete()
                }
            }
            REQUEST_VIDEO -> data?.data?.takeIf { resultCode == RESULT_OK }?.let(::readVideo)
            REQUEST_PULSE -> data?.data?.takeIf { resultCode == RESULT_OK }?.let { uri ->
                readPulse { contentResolver.openInputStream(uri)?.use { it.readBounded() } ?: throw IllegalStateException("The file could not be opened") }
            }
            REQUEST_PICK -> data?.data?.takeIf { resultCode == RESULT_OK }?.let { uri ->
                if (page == "model" && current?.place == AnyPlace.PHONE) {
                    clearPhone()
                    phonePhoto = ImageDecoder.createSource(contentResolver, uri)
                    show()
                    return
                }
                // A copy in the app's cache, read once and deleted: the picked file itself is not kept.
                val copy = File(cacheDir, "any-pick.jpg")
                runCatching { contentResolver.openInputStream(uri)?.use { input -> copy.outputStream().use(input::copyTo) } }
                if (copy.isFile) attach(copy)
                copy.delete()
            }
        }
    }

    /** Keeps a copy of the photo small enough to send; the file itself is the caller's to delete. */
    private fun attach(file: File) {
        attached = photos.jpegForEstimate(file)
        if (attached == null) toastLine("That file could not be read as a photo.")
        if (page == "model") show()
    }

    // ---- development ----

    /** `anyAuto`: "form" opens the form; "example-recipe" adds and opens that example; with `anyPhoto` (a file in the app's files) and "send" it runs once. */
    private fun automate(auto: String) {
        if (auto == "form") { page = "form"; show(); return }
        if ("wipe" in auto) store.all().forEach { store.remove(it.id) }
        // An on-phone model from the Hub repository in `anyHub`; `anyPhoto` selects a photo for it once it is installed.
        intent.getStringExtra("anyHub")?.let { hub ->
            val phone = store.all().firstOrNull { it.id == "auto-phone" || (it.place == AnyPlace.PHONE && it.hub == hub) }
                ?: AnyModel("auto-phone", hub.trimEnd('/').substringAfterLast('/').removeSuffix(".json").ifEmpty { "Model on this phone" }, inputs = setOf(AnyInput.PHOTO), place = AnyPlace.PHONE, hub = hub).also(store::save)
            open(phone)
            intent.getStringExtra("anyPhoto")?.let { name ->
                filesDir.resolve(name).takeIf { it.isFile && it.parentFile == filesDir }?.let { phonePhoto = ImageDecoder.createSource(it); show() }
            }
            // A saved recording (CSV: timestamp_ns,sensor,x,y,z) for a sensor model, as a model author's reference walk is.
            intent.getStringExtra("anySensors")?.let { name ->
                filesDir.resolve(name).takeIf { it.isFile && it.parentFile == filesDir }?.let { take.put(take.begin(), SensorRecorder.read(it), ""); show() }
            }
            // A video of a fingertip for a camera model, read as the Use a video button reads one.
            intent.getStringExtra("anyVideo")?.let { name ->
                filesDir.resolve(name).takeIf { it.isFile && it.parentFile == filesDir }?.let { readVideo(android.net.Uri.fromFile(it)) }
            }
            // A saved pulse recording (one sample per line, as the makers' raw.csv) for a pulse model: the emulator has no watch sensor.
            intent.getStringExtra("anyPulse")?.let { name ->
                filesDir.resolve(name).takeIf { it.isFile && it.parentFile == filesDir }?.let { file -> show(); readPulse { file.inputStream().use { it.readBounded() } } }
            }
            // A saved camera recording (CSV: t_ns,red_mean,green_mean,blue_mean) for a camera model: the emulator has no fingertip.
            intent.getStringExtra("anyCamera")?.let { name ->
                filesDir.resolve(name).takeIf { it.isFile && it.parentFile == filesDir }?.let { take.put(take.begin(), CameraRecorder.read(it), ""); show() }
            }
            return
        }
        val model = AnyModel.examples.firstOrNull { it.id in auto } ?: run { show(); return }
        store.save(model); open(model)
        intent.getStringExtra("anyPhoto")?.let { name -> filesDir.resolve(name).takeIf { it.isFile && it.parentFile == filesDir }?.let(::attach) }
        if ("send" in auto) { store.agree(model.host); send(model, intent.getStringExtra("anyText").orEmpty()) }
    }

    // ---- small parts ----

    private fun toastLine(text: String) = android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show()
    private fun title(text: String) = TextView(this).apply { this.text = text; textSize = 22f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT); setPadding(0, dp(10), 0, dp(4)) }
    private fun caption(text: String) = TextView(this).apply { this.text = text; textSize = 16f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT); setPadding(0, dp(18), 0, dp(2)) }
    private fun label(text: String) = TextView(this).apply { this.text = text; textSize = 13f; setTextColor(Brand.MUTED); setPadding(0, dp(8), 0, 0) }
    private fun note(text: String) = TextView(this).apply { this.text = text; textSize = 14f; setTextColor(Brand.MUTED); setPadding(0, dp(4), 0, dp(4)) }
    private fun button(text: String, primary: Boolean = false, tag: String = text, action: () -> Unit) = Button(this).apply {
        this.text = text; this.tag = tag; Brand.style(this, primary); setOnClickListener { action() }
    }
    private fun check(text: String, checked: Boolean) = CheckBox(this).apply { this.text = text; isChecked = checked; setTextColor(Brand.TEXT); textSize = 16f }
    private fun field(hint: String, value: String, type: Int = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) = EditText(this).apply {
        this.hint = hint; setText(value); isSingleLine = true; inputType = InputType.TYPE_CLASS_TEXT or type
        setTextColor(Brand.TEXT); setHintTextColor(Brand.MUTED); textSize = 16f
    }
    /** A list row: the name, and under it one muted line. */
    private fun entry(name: String, line: String, tag: String, action: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12)); setBackgroundColor(Brand.ROW)
        isClickable = true; isFocusable = true; this.tag = tag; contentDescription = "$name. $line"
        addView(TextView(this@AnyModelActivity).apply { text = name; textSize = 17f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT) })
        if (line.isNotEmpty()) addView(TextView(this@AnyModelActivity).apply { text = line; textSize = 14f; setTextColor(Brand.MUTED); setPadding(0, dp(2), 0, 0) })
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
    }

    private companion object { const val REQUEST_TAKE = 71; const val REQUEST_PICK = 72; const val REQUEST_CAMERA_MODEL = 73; const val REQUEST_VIDEO = 75; const val REQUEST_CAMERA_PHOTO = 76; const val REQUEST_PULSE = 77
        /** A pulse recording of 24 hours at 25 Hz fits well under this; a larger file is refused unread. */
        const val MAX_PULSE_BYTES = 64L * 1024 * 1024
        fun java.io.InputStream.readBounded(): String {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = read(buffer); if (n < 0) break
                out.write(buffer, 0, n)
                require(out.size() <= MAX_PULSE_BYTES) { "The file is larger than 64 MB" }
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }
}
