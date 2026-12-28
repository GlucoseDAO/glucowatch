package io.github.antonkulaga.glucowatch.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import glucowatch.core.CareLinkToken
import io.github.antonkulaga.glucowatch.BuildConfig
import glucowatch.core.GlucoseUnit
import glucowatch.core.ForecastStart
import glucowatch.core.LoopStatus
import glucowatch.core.NightscoutApi
import glucowatch.core.Predictors
import glucowatch.core.DohResolver
import glucowatch.core.ProxyEndpoint
import glucowatch.core.Region
import glucowatch.core.HttpRequest
import glucowatch.core.UrlConnectionTransport
import glucowatch.core.link.LinkAccount
import glucowatch.core.link.LinkSource
import glucowatch.core.link.PhoneLink
import glucowatch.core.link.PairingSearch
import glucowatch.core.link.WatchLinkClient
import io.github.antonkulaga.glucowatch.R
import io.github.antonkulaga.glucowatch.data.CareLinkTokenStore
import io.github.antonkulaga.glucowatch.data.DataSource
import io.github.antonkulaga.glucowatch.data.GlucoseRepository
import io.github.antonkulaga.glucowatch.data.PhoneConnection
import io.github.antonkulaga.glucowatch.data.PhonePairing
import io.github.antonkulaga.glucowatch.data.PhonePairingStore
import io.github.antonkulaga.glucowatch.data.RefreshReceiver
import io.github.antonkulaga.glucowatch.data.Settings
import io.github.antonkulaga.glucowatch.data.SettingsStore
import io.github.antonkulaga.glucowatch.data.StaleAlert
import io.github.antonkulaga.glucowatch.data.StaleAlertReceiver
import io.github.antonkulaga.glucowatch.data.toHex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Source (demo, Dexcom Share, Nightscout, CareLink or the phone app), its login, the sources that
 * add insulin and carbs, pairing with the phone, units and the optional forecast.
 * For development the fields can be prefilled from adb, see README ("Connect real Share data").
 */
class SettingsActivity : Activity() {
    private val scope = MainScope()
    private val store by lazy { SettingsStore(this) }
    private val pairings by lazy { PhonePairingStore(this) }
    private val carelinkTokens by lazy { CareLinkTokenStore(this) }

    private lateinit var scroll: ScrollView
    private lateinit var source: RadioGroup
    private lateinit var username: EditText
    private lateinit var password: EditText
    private lateinit var region: RadioGroup
    private lateinit var shareProxy: EditText
    private lateinit var proxyResult: TextView
    private lateinit var shareDoh: CheckBox
    private lateinit var dohEndpoint: RadioGroup
    private lateinit var nightscoutUrl: EditText
    private lateinit var nightscoutToken: EditText
    private lateinit var nightscoutApi: RadioGroup
    private lateinit var unit: RadioGroup
    private lateinit var prediction: CheckBox
    private lateinit var predictor: RadioGroup
    private lateinit var staleAlert: RadioGroup
    private lateinit var alertPermission: Button
    private lateinit var result: TextView
    private lateinit var shareFields: List<View>
    private lateinit var nightscoutFields: List<View>
    private lateinit var loopPredictor: View
    private lateinit var phonePredictor: View
    private lateinit var forecastHint: TextView
    private lateinit var phoneFields: List<View>
    private lateinit var carelinkFields: List<View>
    private lateinit var carelinkStatus: TextView
    private lateinit var carelinkButton: Button

    /** "Also import insulin and carbs from" boxes, one per [Settings.THERAPY_SOURCES]. */
    private lateinit var alsoFrom: Map<DataSource, CheckBox>
    private lateinit var alsoFromNotes: List<View>

    /** The CareLink account signed in on this screen, saved with the other settings. */
    private var carelinkAccount = ""
    private lateinit var phoneStatus: TextView
    private lateinit var pairButton: Button
    private lateinit var cancelPairButton: Button
    private lateinit var copyButton: Button
    private lateinit var withoutPhone: CheckBox
    private lateinit var withoutPhoneHint: TextView
    private lateinit var codeBlock: View
    private lateinit var codeView: TextView
    private lateinit var codesMatch: Button

    /** Pairing and copy messages, beside their buttons rather than at the end of the screen. */
    private lateinit var phoneResult: TextView

    /** A pairing the phone agreed to, shown as a code until the user confirms it here. */
    private var pendingPairing: PhonePairing? = null
    private var pairingSearch: PairingSearch? = null
    private var pairingConnection: PhoneConnection? = null
    private var pairingJob: Job? = null

    /** What to do once the user allows Nearby devices. */
    private var afterBluetooth: (() -> Unit)? = null
    private var afterBluetoothAlways = false
    private lateinit var heartButton: Button
    private lateinit var heartStatus: TextView
    private val nightBeats = io.github.antonkulaga.glucowatch.extras.NightBeats
    private var beatsLine: TextView? = null
    private var beatsButton: Button? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = fromIntent(store.load())
        carelinkAccount = s.carelinkAccount
        // Round screens clip the corners: inset the column and let the ends scroll to the middle.
        val screen = resources.displayMetrics.widthPixels
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((screen * 0.11).toInt(), (screen * 0.17).toInt(), (screen * 0.11).toInt(), (screen * 0.3).toInt())
        }

        source = radios(DataSource.entries.map { it.name to it.label }, s.source.name)
        // A new install shows Demo data checked before anyone chose it, so a tap there changes nothing on the screen.
        source.findViewWithTag<View>(DataSource.DEMO.name).setOnClickListener { demoTapped = true }
        username = EditText(this).apply {
            hint = "Dexcom username / email"; setText(s.username); isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        password = EditText(this).apply {
            hint = "Password"; setText(s.password); isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        region = radios(Region.entries.map { it.name to it.label }, s.region.name)
        shareProxy = EditText(this).apply {
            hint = "proxy.example:8080"; setText(s.shareProxy); isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        proxyResult = hint("")
        shareDoh = CheckBox(this).apply { text = "Resolve over HTTPS"; isChecked = s.shareDoh }
        dohEndpoint = radios(DohResolver.PRESETS.map { (name, url) -> url to name }, endpointOf(s.dohEndpoint))
        nightscoutUrl = EditText(this).apply {
            hint = "https://your-site.example"; setText(s.nightscoutUrl); isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        nightscoutToken = EditText(this).apply {
            hint = "optional"; setText(s.nightscoutToken); isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        nightscoutApi = radios(NightscoutApi.entries.map { it.name to it.label }, s.nightscoutApi.name)
        unit = radios(GlucoseUnit.entries.map { it.name to it.label }, s.unit.name)
        prediction = CheckBox(this).apply { text = "Show forecast"; isChecked = s.predictionEnabled }
        predictor = radios(
            Predictors.all.map { it.id to it.displayName } + (LoopStatus.MODEL_ID to "Loop (Nightscout)") + (PhoneLink.MODEL_ID to "Phone app model") + (if (io.github.antonkulaga.glucowatch.BuildConfig.DEBUG) listOf("onnx" to "Local ONNX (development)") else emptyList()),
            s.predictorId,
        )
        predictorPicked = s.predictorPicked
        // A tap is a pick, also on the one already checked; what the screen checks by itself is none.
        for (i in 0 until predictor.childCount) predictor.getChildAt(i).setOnClickListener { predictorPicked = true }
        staleAlert = radios(StaleAlert.entries.map { it.name to it.label }, s.staleAlert.name)
        alertPermission = Button(this).apply {
            text = "Allow stale alerts"; Brand.style(this, primary = false)
            setOnClickListener { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS) }
        }
        loopPredictor = predictor.findViewWithTag(LoopStatus.MODEL_ID)
        phonePredictor = predictor.findViewWithTag(PhoneLink.MODEL_ID)
        forecastHint = hint("Phone app model shows the forecast from the phone. Pick the model in GlucoPhone, on its Model tab. The watch does not download it. Untick Show forecast to hide it.")
        result = TextView(this).apply { textSize = 12f; gravity = Gravity.CENTER; setTextColor(Brand.TEXT) }

        shareFields = listOf(
            label("Account"), username, revealable(password), label("Region"), region,
            label("If DNS fails"), shareDoh,
            hint(
                "Some mobile networks will not resolve Dexcom. This asks a resolver over HTTPS instead, and " +
                    "still checks Dexcom's certificate. It cannot help when the network blocks the address itself.",
            ),
            dohEndpoint,
            label("Proxy fallback (optional)"), shareProxy,
            hint("Leave empty for the watch network. Use only a proxy you trust."),
            Button(this).apply {
                text = "Test proxy"; Brand.style(this, primary = false)
                setOnClickListener { testProxy() }
            },
            proxyResult,
        )
        nightscoutFields = listOf(
            label("Nightscout address"), nightscoutUrl,
            label("Token or API secret"), revealable(nightscoutToken), hint("A token with the readable role is safer. v3 needs a token."),
            label("API"), nightscoutApi,
        )
        phoneFields = listOf(
            hint(
                "The phone app fetches and passes it on over Bluetooth, with insulin and carbs from the phone's " +
                    "other sources. No login or internet on the watch.",
            ),
        )
        carelinkStatus = hint("")
        carelinkButton = Button(this).apply {
            text = "Get CareLink sign-in from phone"; Brand.style(this, primary = false)
            setOnClickListener { moveCareLink() }
        }
        val debugSignIn = Button(this).apply {
            text = "Sign in to CareLink"
            Brand.style(this, primary = true)
            visibility = if (BuildConfig.DEV_CARELINK_USERNAME.isNotBlank() && BuildConfig.DEV_CARELINK_PASSWORD.isNotEmpty()) View.VISIBLE else View.GONE
            setOnClickListener {
                startActivity(Intent(this@SettingsActivity, CareLinkSignInActivity::class.java)
                    .putExtra("country", BuildConfig.DEV_CARELINK_COUNTRY.ifBlank { "DE" }))
            }
        }
        carelinkFields = listOf(
            label("CareLink"), carelinkStatus, debugSignIn, carelinkButton,
            hint(
                if (BuildConfig.DEV_CARELINK_PASSWORD.isNotEmpty())
                    "This debug build fills the CareLink page from .env. Solve the captcha. The password is not saved on the watch."
                else
                    "CareLink's sign-in needs a browser, which the watch lacks. Sign in in the phone app, then get " +
                        "it here. The sign-in moves to the watch: the phone keeps no copy.",
            ),
        )
        alsoFrom = Settings.THERAPY_SOURCES.associateWith { extra ->
            CheckBox(this).apply {
                text = extra.label; isChecked = extra in s.alsoFrom
                setOnCheckedChangeListener { _, _ -> updateVisibility() }
            }
        }
        phoneStatus = hint("")
        pairButton = Button(this).apply { Brand.style(this, primary = false); setOnClickListener { pair() } }
        cancelPairButton = Button(this).apply {
            text = "Cancel pairing"; Brand.style(this, primary = false)
            setOnClickListener { cancelPairing(); phoneResult.text = "Pairing cancelled."; updatePhone() }
        }
        codeView = TextView(this).apply {
            textSize = 26f; gravity = Gravity.CENTER; setTextColor(Brand.TEXT); typeface = Typeface.DEFAULT_BOLD
        }
        codeBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(codeView)
            codesMatch = Button(this@SettingsActivity).apply { text = "Codes match"; Brand.style(this, primary = true); setOnClickListener { confirmPairing() } }
            addView(codesMatch)
            addView(Button(this@SettingsActivity).apply { text = "Cancel"; Brand.style(this, primary = false); setOnClickListener { pendingPairing = null; phoneResult.text = ""; updatePhone() } })
        }
        phoneResult = TextView(this).apply { textSize = 12f; gravity = Gravity.CENTER; setTextColor(Brand.TEXT) }
        copyButton = Button(this).apply { text = "Copy login from phone"; Brand.style(this, primary = false); setOnClickListener { copyLogin() } }
        val fallback = io.github.antonkulaga.glucowatch.data.PhoneFallbackStore(this)
        withoutPhone = CheckBox(this).apply {
            text = "Without the phone, fetch myself"; isChecked = fallback.enabled
            setOnCheckedChangeListener { _, on -> fallback.enabled = on; updatePhone() }
        }
        withoutPhoneHint = hint("")

        listOf(label("Glucose from"), source).forEach(column::addView)
        alsoFromNotes = listOf(
            label("Also import insulin and carbs from"),
            hint("For a pump on CareLink next to a Dexcom sensor. Readings still come from one source."),
        )
        column.addView(alsoFromNotes[0])
        alsoFrom.values.forEach(column::addView)
        column.addView(alsoFromNotes[1])
        shareFields.forEach(column::addView)
        nightscoutFields.forEach(column::addView)
        carelinkFields.forEach(column::addView)
        phoneFields.forEach(column::addView)
        listOf(label("Phone"), phoneStatus, pairButton, cancelPairButton, codeBlock, copyButton, phoneResult, withoutPhone, withoutPhoneHint).forEach(column::addView)
        val forecastLabel = label("Forecast")
        heartButton = Button(this).apply {
            text = "Allow heart rate"; Brand.style(this, primary = false)
            setOnClickListener { requestPermissions(arrayOf(heartPermission), REQUEST_HEART_RATE) }
        }
        heartStatus = hint("On the \u201cGlucose, time and heart\u201d tile. Allowed; change it in the watch's app permissions.")
        listOf(
            label("Units"), unit, forecastLabel, prediction, predictor, forecastHint,
            label("Old reading alert (after 10 min)"), staleAlert, alertPermission,
            Button(this).apply {
                text = "Current glucose warnings"; Brand.style(this, primary = false)
                setOnClickListener { startActivity(android.content.Intent(this@SettingsActivity, GlucoseAlertsActivity::class.java)) }
            },
            label("Heart rate"), heartButton, heartStatus,
        ).forEach(column::addView)
        nightBeatsRows().forEach(column::addView)
        listOf(
            result,
            Button(this).apply {
                text = "Connection check"; Brand.style(this, primary = false)
                // The check reads the saved settings, so it checks what is on this screen.
                setOnClickListener { save(); startActivity(android.content.Intent(this@SettingsActivity, DiagnosticsActivity::class.java)) }
            },
            hint("Where a fetch stops: name, route, handshake or the request itself."),
            Button(this).apply {
                text = "Watch info"; Brand.style(this, primary = false)
                // Saved first, as before the connection check: an update installed from Watch info ends the process,
                // and what was changed on this screen must not be lost with it.
                setOnClickListener { save(); startActivity(android.content.Intent(this@SettingsActivity, WatchInfoActivity::class.java)) }
            },
            hint("Which build this is and its version."),
        ).forEach(column::addView)
        updateHeartRate()
        updateNightBeats()
        updateAlertPermission()
        updatePhone()
        updateCareLink()
        scroll = ScrollView(this).apply { addView(column); attachRotary() }
        setContentView(scroll)

        source.setOnCheckedChangeListener { _, _ -> offerPhoneForecast(); askForSource(); updateVisibility() }
        prediction.setOnCheckedChangeListener { _, _ -> updateVisibility() }
        updateVisibility()
        // What the screen showed on opening, after its own corrections; only a change from it is saved.
        opened = fromForm(store.load()).first
        if (intent.getBooleanExtra(EXTRA_FORECAST, false)) {
            // Sent by Check prediction or Alarms: the forecast on, whichever is picked or fits the source,
            // and the screen at that section. It is saved when the user goes back.
            if (!prediction.isChecked) {
                prediction.isChecked = true
            }
            scroll.post { scroll.scrollTo(0, forecastLabel.top) }
            android.widget.Toast.makeText(this, "Choose the forecast, then go back.", android.widget.Toast.LENGTH_LONG).show()
        }
        updateVisibility()

        if (isDebuggable && intent.getBooleanExtra("save", false)) save(force = true)?.let { test(it, result::setText) }
    }

    /** The form as it stood when the screen opened; null until then. */
    private var opened: Settings? = null

    /** Demo data was tapped, also where it was checked already: the person's own choice of it. */
    private var demoTapped = false

    /**
     * Settings are saved whenever this screen is left: Back, a swipe, or a screen opened from here.
     * After a change, leaving also tests the connection and shows the outcome as a toast, so there is no
     * Save button to forget.
     */
    override fun onPause() {
        super.onPause()
        // Only on leaving: a permission dialog or a screen timeout also pauses, often halfway through a login.
        if (!isFinishing) return
        val changed = save() ?: return
        val app = applicationContext
        android.widget.Toast.makeText(app, "Saved. Testing the connection…", android.widget.Toast.LENGTH_SHORT).show()
        test(changed) { android.widget.Toast.makeText(app, it, android.widget.Toast.LENGTH_LONG).show() }
    }

    /**
     * A source that needs a permission asks for it when it is chosen: leaving the screen, where the
     * settings are saved, cannot wait for a dialog.
     */
    private fun askForSource() {
        val chosen = DataSource.valueOf(selected(source))
        // One request at a time: Android cancels a second request while the first one's dialog is showing,
        // which left stale-reading alerts blocked. The notification request waits for Nearby devices' answer.
        if (chosen == DataSource.PHONE) withBluetooth(always = true) { askNotifications(chosen) } else askNotifications(chosen)
    }

    private fun askNotifications(chosen: DataSource) {
        if (chosen != DataSource.DEMO && selected(staleAlert) != StaleAlert.OFF.name &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_HEART_RATE) {
            updateHeartRate()
            RefreshReceiver.updateComplications(this)
        }
        if (requestCode == REQUEST_BEATS || requestCode == REQUEST_BEATS_BACKGROUND) {
            // The background permission is asked only once the foreground one is allowed; Android wants them apart.
            val background = beatPermissions(background = true).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (requestCode == REQUEST_BEATS && beatPermissions(background = false).all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } && background.isNotEmpty()) {
                requestPermissions(background.toTypedArray(), REQUEST_BEATS_BACKGROUND)
            } else {
                nightBeats.setProblem(this, null)
                nightBeats.arrange(this)
            }
            updateNightBeats()
        }
        if (requestCode == REQUEST_BLUETOOTH) {
            val action = afterBluetooth
            val always = afterBluetoothAlways
            afterBluetooth = null
            afterBluetoothAlways = false
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) action?.invoke()
            else {
                phoneResult.text = "⚠ Allow Nearby devices for GlucoWatch on this watch. The phone app source and pairing need it."
                if (always) action?.invoke()
            }
        }
        if (requestCode == REQUEST_NOTIFICATIONS) {
            updateAlertPermission()
            StaleAlertReceiver.schedule(this, GlucoseRepository(this).state())
        }
    }

    /** Runs [action] now, or after the user allows Nearby devices (Android 12 and later). */
    /** Runs [action] once Nearby devices is allowed; with [always], also after a refusal. */
    private fun withBluetooth(always: Boolean = false, action: () -> Unit) {
        if (PhoneConnection(this).hasPermission()) return action()
        afterBluetooth = action
        afterBluetoothAlways = always
        requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQUEST_BLUETOOTH)
    }

    private fun updateCareLink() {
        val token = carelinkTokens.load()?.takeIf { it.subject == carelinkAccount && carelinkAccount.isNotEmpty() }
        carelinkStatus.text = token?.let { "Signed in to CareLink (${it.country})." } ?: "Not signed in to CareLink."
        carelinkButton.text = if (token == null) "Get CareLink sign-in from phone" else "Get a new sign-in from phone"
        carelinkButton.visibility = if (pairings.load() != null) View.VISIBLE else View.GONE
    }

    /** Takes the phone's CareLink sign-in. Stored at once: the phone has already forgotten it. */
    private fun moveCareLink() = withBluetooth {
        val pairing = pairings.load() ?: return@withBluetooth
        carelinkStatus.text = "Asking the phone…"
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    PhoneConnection(this@SettingsActivity).open(pairing.address) { _, input, output ->
                        WatchLinkClient(pairings.watchId).carelink(input, output, pairing.key)
                    }
                }
            }.onSuccess { token ->
                useCareLink(token)
                carelinkStatus.text = "Got the CareLink sign-in (${token.country}). It is used once you leave Settings."
            }.onFailure { carelinkStatus.text = "⚠ ${it.message}" }
        }
    }

    /** Keeps [token] and saves the account with it, so the next refresh uses the new sign-in. */
    private fun useCareLink(token: CareLinkToken) {
        carelinkTokens.save(token)
        carelinkAccount = token.subject.orEmpty()
        val old = store.load()
        val new = old.copy(carelinkAccount = carelinkAccount)
        if (new.accountKey != old.accountKey) GlucoseRepository(this).clearCache()
        store.save(new)
        updateCareLink()
    }

    private fun updatePhone() {
        val pairing = pairings.load()
        val pending = pendingPairing != null
        phoneStatus.text = when {
            pairingSearch != null -> "Waiting for phone (3 min).\nIn GlucoPhone: ${PhoneLink.PHONE_PAIR_PATH}."
            pending -> "Compare the code with GlucoPhone, then confirm on both devices."
            else -> pairing?.let { "Paired with ${it.phoneName}." }
                ?: "Not paired. Start here, or in GlucoPhone: Connect tab → Watch."
        }
        pairButton.text = if (pairing == null) "Pair with phone" else "Pair again"
        pairButton.visibility = if (pending || pairingSearch != null) View.GONE else View.VISIBLE
        cancelPairButton.visibility = if (pairingSearch != null) View.VISIBLE else View.GONE
        codeBlock.visibility = if (pending) View.VISIBLE else View.GONE
        copyButton.visibility = if (pairing != null && !pending && pairingSearch == null) View.VISIBLE else View.GONE
        val fallback = io.github.antonkulaga.glucowatch.data.PhoneFallbackStore(this)
        withoutPhone.visibility = copyButton.visibility
        withoutPhoneHint.visibility = copyButton.visibility
        withoutPhoneHint.text = when {
            !fallback.enabled -> "After 15 min without the phone, the watch reads the phone's Dexcom or Nightscout itself. Copies the phone's login."
            fallback.problem != null -> "⚠ ${fallback.problem}"
            fallback.account() != null -> "Uses the phone's ${fallback.label} login, copied at the last sync."
            else -> "The phone's login is copied at the next sync."
        }
        if (::carelinkButton.isInitialized) updateCareLink()
    }

    /** The code and its button in the middle of the round screen: below the status text they start off screen. */
    private fun showCode() {
        fun centre() = scroll.scrollTo(0, codeBlock.top + (codeView.top + codesMatch.bottom) / 2 - scroll.height / 2)
        if (!scroll.isLayoutRequested) return centre()
        // The block has no place before its first layout, which waits for the screen to come on if it went off meanwhile.
        scroll.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                scroll.removeOnLayoutChangeListener(this)
                scroll.post { centre() }
            }
        })
    }

    /** Agrees on a key with the phone and shows the code the user compares on both screens. */
    private fun pair() = withBluetooth {
        if (pairingSearch != null) return@withBluetooth
        val search = PairingSearch()
        val connection = PhoneConnection(this)
        pairingSearch = search
        pairingConnection = connection
        phoneResult.text = "Checking the phone… Leave both pairing screens open. This watch retries automatically."
        updatePhone()
        pairingJob = scope.launch {
            val found = runCatching {
                withContext(Dispatchers.IO) {
                    search.await(onRetry = { error -> runOnUiThread {
                        if (pairingSearch === search) phoneResult.text = "Retrying automatically…\n${error.message}"
                    } }) { budget ->
                        connection.open(null, timeoutMs = budget, totalTimeoutMs = budget) { address, input, output ->
                            val offer = WatchLinkClient(pairings.watchId).pair(input, output)
                            PhonePairing(offer.phoneId.toHex(), offer.phoneName, address, offer.keys.key) to offer.keys.displayCode
                        }
                    }
                }
            }
            coroutineContext.ensureActive()
            pairingSearch = null
            pairingConnection = null
            found.onSuccess { (pairing, code) ->
                pendingPairing = pairing
                codeView.text = code
                phoneResult.text = "Check that ${pairing.phoneName} shows the same code, then confirm on both."
            }.onFailure { phoneResult.text = "⚠ ${it.message}\nTap Pair with phone to wait again. In GlucoPhone: ${PhoneLink.PHONE_PAIR_PATH}." }
            updatePhone()
            if (pendingPairing != null) showCode()
        }
    }

    private fun cancelPairing() {
        pairingSearch?.cancel()
        pairingConnection?.cancel()
        pairingJob?.cancel()
        pairingSearch = null
        pairingConnection = null
        pairingJob = null
    }

    private fun confirmPairing() {
        val pairing = pendingPairing ?: return
        pendingPairing = null
        pairings.save(pairing)
        val old = store.load()
        val new = old.copy(phoneId = pairing.phoneId)
        if (new.accountKey != old.accountKey) GlucoseRepository(this).clearCache()
        store.save(new)
        phoneResult.text = "Paired. Confirm on the phone too. Then pick Phone app above, or copy the phone's login."
        updatePhone()
    }

    private fun copyLogin() = withBluetooth {
        val pairing = pairings.load() ?: return@withBluetooth
        phoneResult.text = "Asking the phone…"
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    PhoneConnection(this@SettingsActivity).open(pairing.address) { _, input, output ->
                        WatchLinkClient(pairings.watchId).account(input, output, pairing.key)
                    }
                }
            }.onSuccess(::fillFrom).onFailure { phoneResult.text = "⚠ ${it.message}" }
        }
    }

    /** Puts the phone's login into the fields. It is saved when the user leaves Settings. */
    private fun fillFrom(account: LinkAccount) {
        when (account.source) {
            LinkSource.CARELINK -> {
                phoneResult.text = "Choose Phone app to relay the combined chart, or use Get CareLink sign-in from phone to move its login here."
                return
            }
            LinkSource.DEMO -> {
                phoneResult.text = "The phone shows demo data, so there is no login to copy."
                return
            }
            LinkSource.SHARE -> {
                username.setText(account.username)
                password.setText(account.password)
                check(region, account.region.name)
            }
            LinkSource.NIGHTSCOUT -> {
                nightscoutUrl.setText(account.nightscoutUrl)
                nightscoutToken.setText(account.nightscoutToken)
                check(nightscoutApi, account.nightscoutApi.name)
            }
        }
        check(source, account.source.name)
        phoneResult.text = "Copied the phone's ${DataSource.valueOf(account.source.name).label} login. It is used once you leave Settings."
    }

    /** Wear OS 6 asks per health data type; older watches have the one body-sensors permission. */
    private val heartPermission
        get() = if (Build.VERSION.SDK_INT >= 36) "android.permission.health.READ_HEART_RATE" else Manifest.permission.BODY_SENSORS

    private fun updateHeartRate() {
        val granted = checkSelfPermission(heartPermission) == PackageManager.PERMISSION_GRANTED
        heartButton.visibility = if (granted) View.GONE else View.VISIBLE
        heartStatus.visibility = if (granted) View.VISIBLE else View.GONE
    }

    /**
     * Night beats (D43): only in a build that carries a recorder (the full build on a Galaxy watch). Off or Nights,
     * the line saying what it does, and a button while a permission it needs is missing. No screen of its own.
     */
    private fun nightBeatsRows(): List<View> {
        if (nightBeats.sources.isEmpty()) return emptyList()
        val mode = radios(io.github.antonkulaga.glucowatch.extras.NightBeats.Mode.entries.map { it.name to it.label }, nightBeats.mode(this).name)
        mode.setOnCheckedChangeListener { _, _ ->
            nightBeats.setMode(this, io.github.antonkulaga.glucowatch.extras.NightBeats.Mode.valueOf(selected(mode)))
            updateNightBeats()
        }
        val line = hint("").also { beatsLine = it }
        val button = Button(this).apply {
            text = "Allow heart rate at night"; Brand.style(this, primary = false)
            setOnClickListener {
                val missing = beatPermissions(background = false).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), REQUEST_BEATS)
                else requestPermissions(beatPermissions(background = true).toTypedArray(), REQUEST_BEATS_BACKGROUND)
            }
        }.also { beatsButton = it }
        return listOf(label("Night beats"), mode, line, button,
            hint("Beat-to-beat intervals from 22:00 to 10:00, sent to the phone app for the morning HRV card."))
    }

    private fun beatPermissions(background: Boolean) = nightBeats.sources.flatMap { if (background) it.backgroundPermissions() else it.permissions() }.distinct()

    private fun updateNightBeats() {
        val line = beatsLine ?: return
        val on = nightBeats.mode(this) != io.github.antonkulaga.glucowatch.extras.NightBeats.Mode.OFF
        val missing = (beatPermissions(false) + beatPermissions(true)).any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        line.text = "Night beats: " + nightBeats.line(this).replaceFirstChar { it.lowercase() }
        beatsButton?.visibility = if (on && missing) View.VISIBLE else View.GONE
    }

    private fun updateAlertPermission() {
        alertPermission.visibility = if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) View.GONE else View.VISIBLE
    }

    override fun onResume() {
        super.onResume()
        if (::carelinkStatus.isInitialized) {
            carelinkAccount = store.load().carelinkAccount
            updateCareLink()
        }
        updateNightBeats()
        scroll.requestFocus()
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean =
        if (scroll.onRotaryScroll(event)) true else super.onGenericMotionEvent(event)

    override fun onDestroy() {
        cancelPairing()
        scope.cancel()
        super.onDestroy()
    }

    /**
     * A person who makes the phone app the source has set a model up there and expects its forecast here.
     * With the forecast still off, choosing Phone app turns "Show forecast" on with the phone's model, where
     * they see it before saving and can untick it. One already on, with any model, is left as it is.
     */
    private fun offerPhoneForecast() {
        if (DataSource.valueOf(selected(source)) != DataSource.PHONE || prediction.isChecked) return
        prediction.isChecked = true
    }

    /** The person picked the forecast that is checked; without a pick it follows the source ([ForecastStart]). */
    private var predictorPicked = false

    private fun updateVisibility() {
        val source = DataSource.valueOf(selected(source))
        // An extra's box is hidden while it is the main source; its fields show for either role.
        // The phone app relays its own extras (Settings.extras), so the watch offers none of its own.
        val ownExtras = source != DataSource.DEMO && source != DataSource.PHONE
        alsoFromNotes.forEach { it.visibility = if (ownExtras) View.VISIBLE else View.GONE }
        alsoFrom.forEach { (extra, box) -> box.visibility = if (extra == source || !ownExtras) View.GONE else View.VISIBLE }
        fun used(of: DataSource) = source == of || (ownExtras && alsoFrom[of]?.isChecked == true)
        shareFields.forEach { it.visibility = if (source == DataSource.SHARE) View.VISIBLE else View.GONE }
        nightscoutFields.forEach { it.visibility = if (used(DataSource.NIGHTSCOUT)) View.VISIBLE else View.GONE }
        carelinkFields.forEach { it.visibility = if (used(DataSource.CARELINK)) View.VISIBLE else View.GONE }
        phoneFields.forEach { it.visibility = if (source == DataSource.PHONE) View.VISIBLE else View.GONE }
        val loop = source in GlucoseRepository.LOOP_SOURCES || used(DataSource.NIGHTSCOUT)
        val phone = source == DataSource.PHONE
        loopPredictor.visibility = if (loop) View.VISIBLE else View.GONE
        phonePredictor.visibility = if (phone) View.VISIBLE else View.GONE
        forecastHint.visibility = if (phone && prediction.isChecked) View.VISIBLE else View.GONE
        val chosen = selected(predictor)
        // A pick that this source cannot give is no pick any more.
        if ((!loop && chosen == LoopStatus.MODEL_ID) || (!phone && chosen == PhoneLink.MODEL_ID)) predictorPicked = false
        if (!predictorPicked) check(predictor, if (phone) PhoneLink.MODEL_ID else ForecastStart.BUILT_IN)
        val choices = Predictors.all.size + (if (loop) 1 else 0) + (if (phone) 1 else 0)
        predictor.visibility = if (prediction.isChecked && choices > 1) View.VISIBLE else View.GONE
    }

    /**
     * Stores what the screen shows if the user changed it since it opened ([force]: always); returns
     * what was stored, or null for no change.
     */
    private fun save(force: Boolean = false): Settings? {
        val start = opened ?: return null
        val old = store.load()
        val (new, proxyProblem) = fromForm(old)
        // A proxy that was typed but cannot be used leaves the settings as they were, so the "no change"
        // return below would hide it: say so first.
        proxyProblem?.let {
            proxyResult.text = "⚠ $it"
            android.widget.Toast.makeText(applicationContext, "Proxy not saved: $it", android.widget.Toast.LENGTH_LONG).show()
        }
        if (!force && new == start && !(demoTapped && new.demo && !old.demo)) return null
        if (new != old) {
            if (new.accountKey != old.accountKey) GlucoseRepository(this).clearCache()
            store.save(new)
        }
        return new
    }

    /** The settings the screen shows, on top of [old], and why a typed proxy was left out, if it was. */
    private fun fromForm(old: Settings): Pair<Settings, String?> {
        var proxyText = shareProxy.text.toString().trim()
        // Keep the rest; an unusable proxy must not stop the login from being saved.
        val proxyProblem = if (DataSource.valueOf(selected(source)) == DataSource.SHARE && proxyText.isNotEmpty())
            runCatching { ProxyEndpoint.parse(proxyText) }.exceptionOrNull()?.message else null
        if (proxyProblem != null) proxyText = old.shareProxy
        val picked = DataSource.valueOf(selected(source))
        val new = old.copy(
            source = picked,
            // Saving Settings with Demo data selected is the person's own choice of made-up numbers (D23).
            demoChosen = old.demoChosen || picked == DataSource.DEMO,
            username = username.text.toString().trim(),
            password = password.text.toString(),
            region = Region.valueOf(selected(region)),
            shareProxy = proxyText,
            shareDoh = shareDoh.isChecked,
            dohEndpoint = selected(dohEndpoint),
            nightscoutUrl = nightscoutUrl.text.toString().trim(),
            nightscoutToken = nightscoutToken.text.toString().trim(),
            nightscoutApi = NightscoutApi.valueOf(selected(nightscoutApi)),
            carelinkAccount = carelinkAccount,
            alsoFrom = alsoFrom.filterValues { it.isChecked }.keys,
            unit = GlucoseUnit.valueOf(selected(unit)),
            predictionEnabled = prediction.isChecked,
            predictorId = selected(predictor),
            predictorPicked = predictorPicked,
            staleAlert = StaleAlert.valueOf(selected(staleAlert)),
        )
        return new to proxyProblem
    }

    /** Fetches with [new] and hands [show] a one-line verdict. Runs past this screen, which is usually closing. */
    private fun test(new: Settings, show: (String) -> Unit) {
        val app = applicationContext
        testScope.launch {
            val state = RefreshReceiver.refreshNow(app)
            val latest = state.latest
            val latestAge = state.ageMinutes()
            show(when {
                state.lastError != null -> "⚠ ${state.lastError}"
                latest == null && new.source == DataSource.NIGHTSCOUT -> "Connected, but no readings in the last 24 h"
                latest == null && new.source == DataSource.PHONE -> "Connected, but the phone has no readings yet"
                latest == null && new.source == DataSource.CARELINK -> "Connected, but CareLink has no sensor readings in the last 24 h"
                latest == null -> "Logged in, but no readings. Is Share on with at least one follower?"
                new.source == DataSource.SHARE && latestAge != null && latestAge >= 7 ->
                    "Share answered, but its newest reading is $latestAge min old"
                else -> "OK: ${new.unit.format(latest.mgdl.toDouble())} ${new.unit.label}, ${state.ageMinutes()} min ago" +
                    state.loop?.let { "\nLoop reported ${it.ageMinutes()} min ago" }.orEmpty() +
                    (if (new.extras.isNotEmpty()) "\nInsulin and carbs also from " + new.extras.joinToString(" and ") { it.label } else "")
            })
        }
    }

    /** Test only the HTTPS tunnel to Dexcom; never send a login during a proxy test. */
    private fun testProxy() {
        val endpoint = runCatching { ProxyEndpoint.parse(shareProxy.text.toString()) }
            .getOrElse { proxyResult.text = "⚠ ${it.message}"; return }
        val server = Region.valueOf(selected(region)).baseUrl
        proxyResult.text = "Testing proxy…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    UrlConnectionTransport(connectTimeoutMs = 5_000, readTimeoutMs = 5_000,
                        openConnection = { it.openConnection(endpoint.javaProxy()) })
                        .execute(HttpRequest.get(server))
                }
            }
            proxyResult.text = result.fold(
                onSuccess = { "Proxy tunnel reached Dexcom (HTTP ${it.status}; 404 here is expected)" },
                onFailure = { "⚠ Proxy failed: ${it.message ?: it.javaClass.simpleName}" },
            )
        }
    }

    /**
     * adb shell am start -n …/.ui.SettingsActivity --es source SHARE --es username … (debug builds only).
     * Nightscout: --es source NIGHTSCOUT --es nightscoutUrl https://… --es nightscoutToken … --es nightscoutApi v1.
     * Extras: --es also CARELINK,NIGHTSCOUT (or --es also "" for none). CareLink: --es carelinkToken
     * with the JSON scripts/carelink_login.py saved (scripts/carelink_to_watch.py sends it).
     */
    private fun fromIntent(s: Settings): Settings {
        if (!isDebuggable) return s
        val e = intent.extras ?: return s
        val token = e.getString("carelinkToken")?.let(CareLinkToken::decode)
        if (token != null) carelinkTokens.save(token)
        return s.copy(
            carelinkAccount = token?.subject ?: s.carelinkAccount,
            alsoFrom = e.getString("also")?.split(',')?.mapNotNull { name -> DataSource.entries.firstOrNull { it.name == name.trim().uppercase() } }?.toSet()
                ?: s.alsoFrom,
            source = e.getString("source")?.let { DataSource.valueOf(it.uppercase()) } ?: s.source,
            demoChosen = s.demoChosen || e.getString("source").equals("demo", ignoreCase = true),
            username = e.getString("username") ?: s.username,
            password = e.getString("password") ?: s.password,
            region = e.getString("region")?.let(Region::parse) ?: s.region,
            shareProxy = e.getString("shareProxy") ?: s.shareProxy,
            nightscoutUrl = e.getString("nightscoutUrl") ?: s.nightscoutUrl,
            nightscoutToken = e.getString("nightscoutToken") ?: s.nightscoutToken,
            nightscoutApi = e.getString("nightscoutApi")?.let(NightscoutApi::parse) ?: s.nightscoutApi,
            unit = e.getString("unit")?.let(GlucoseUnit::parse) ?: s.unit,
            predictionEnabled = if (e.containsKey("prediction")) e.getBoolean("prediction") else s.predictionEnabled,
            predictorId = e.getString("predictor") ?: s.predictorId,
            predictorPicked = s.predictorPicked || e.containsKey("predictor"),
        )
    }

    companion object {
        /** Opens the screen at the forecast, turned on; Check prediction uses it. */
        const val EXTRA_FORECAST = "forecast"
        private const val REQUEST_HEART_RATE = 1
        /** Outlives the screen, so the test started on leaving can still report. */
        private val testScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)
        private const val REQUEST_BLUETOOTH = 2
        private const val REQUEST_NOTIFICATIONS = 3
        private const val REQUEST_BEATS = 4
        private const val REQUEST_BEATS_BACKGROUND = 5
    }

    private val isDebuggable get() = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    private fun radios(options: List<Pair<String, String>>, checked: String) = RadioGroup(this).apply {
        options.forEach { (key, text) ->
            addView(RadioButton(this@SettingsActivity).apply {
                id = View.generateViewId(); tag = key; this.text = text; isChecked = key == checked
            })
        }
    }

    private fun check(group: RadioGroup, key: String) = group.check(group.findViewWithTag<View>(key).id)

    /** Falls back to the default resolver when the stored one is not one of the presets. */
    private fun endpointOf(stored: String) =
        if (DohResolver.PRESETS.any { it.second == stored }) stored else DohResolver.CLOUDFLARE

    private fun selected(group: RadioGroup): String =
        group.findViewById<RadioButton>(group.checkedRadioButtonId)?.tag as? String
            ?: (group.getChildAt(0).tag as String)

    private fun label(text: String) = TextView(this).apply {
        this.text = text; textSize = 12f; setTextColor(Brand.TEXT); setPadding(0, dp(10), 0, 0)
    }

    /** [field] with an eye button after it that shows or hides what was typed. Starts hidden. */
    private fun revealable(field: EditText): View {
        val hidden = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val shown = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        val eye = ImageButton(this).apply {
            setImageResource(R.drawable.ic_visibility)
            background = null
            contentDescription = "Show"
            setPadding(dp(6), dp(6), dp(6), dp(6))
            setOnClickListener {
                val reveal = field.inputType != shown
                val cursor = field.selectionEnd
                field.inputType = if (reveal) shown else hidden
                // Changing the input type resets the font to monospace for hidden text; keep one font.
                field.typeface = Typeface.DEFAULT
                field.setSelection(cursor.coerceIn(0, field.length()))
                setImageResource(if (reveal) R.drawable.ic_visibility_off else R.drawable.ic_visibility)
                contentDescription = if (reveal) "Hide" else "Show"
            }
        }
        field.typeface = Typeface.DEFAULT
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(field, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(eye, LinearLayout.LayoutParams(dp(40), dp(40)))
        }
    }

    private fun hint(text: String) = TextView(this).apply {
        this.text = text; textSize = 11f; setTextColor(Brand.MUTED)
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
