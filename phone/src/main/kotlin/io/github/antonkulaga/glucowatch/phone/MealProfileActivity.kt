package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.widget.*
import glucowatch.core.*
import glucowatch.core.link.LinkSource

/**
 * The person's meal profile and what they corrected in meal history (D41), in the app's private storage. With no
 * profile saved, [profile] is null and only the phone's own log is counted, as before the profile existed.
 */
class MealStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("meals", Context.MODE_PRIVATE)

    fun profile(): MealProfile? = MealFormat.decodeProfile(prefs.getString(PROFILE, null))
    fun save(profile: MealProfile) = prefs.edit().putString(PROFILE, MealFormat.encode(profile)).apply()
    fun corrections(): MealCorrections = MealFormat.decodeCorrections(prefs.getString(CORRECTIONS, null))
    fun save(corrections: MealCorrections) = prefs.edit().putString(CORRECTIONS, MealFormat.encode(corrections)).apply()

    private companion object { const val PROFILE = "profile"; const val CORRECTIONS = "corrections" }
}

/** Meal entries from what this phone holds, each under the account its source is read with now. */
internal object PhoneMeals {
    fun logged(log: FoodLog): List<MealEntry> =
        log.all().filter { it.carbs > 0 }.map { MealGathering.phone(it.timeMillis, it.carbs, fromPhoto = it.photo != null || it.estimated) }

    fun account(settings: PhoneSettings): (MealSource) -> String = { source ->
        when (source) {
            MealSource.PUMP -> settings.keyOf(LinkSource.CARELINK)
            MealSource.NIGHTSCOUT -> settings.keyOf(LinkSource.NIGHTSCOUT)
            MealSource.SENSOR_CSV -> "clarity"
            else -> ""
        }
    }

    /** The complete key of the history the phone reads now: the stored archive's account and every account in use. */
    fun historyKey(context: Context, settings: PhoneSettings): String =
        ExerciseHistoryStore(context).accountKey(settings) + "|" + settings.configurationKey

    /** What a place is called beside one of its entries, shorter than the settings label. */
    fun kind(source: MealSource) = when (source) {
        MealSource.PHONE_MANUAL -> "Entered by hand"
        MealSource.PHONE_PHOTO -> "Photo estimate"
        MealSource.PUMP -> "Pump entry"
        MealSource.NIGHTSCOUT -> "Nightscout entry"
        MealSource.SENSOR_CSV -> "Sensor app entry"
    }

    fun about(source: MealSource) = when (source) {
        MealSource.PHONE_MANUAL -> "Carbs entered without a picture"
        MealSource.PHONE_PHOTO -> "Camera or saved image, including edits"
        MealSource.PUMP -> "Carbs given to the pump for a bolus"
        MealSource.NIGHTSCOUT -> "Loop uploads or meals entered by hand"
        MealSource.SENSOR_CSV -> "Logged carbs from an imported CSV"
    }

    /** Null when the phone can read this place now, else where to connect it. */
    fun missing(source: MealSource, settings: PhoneSettings): String? {
        val connected = if (settings.connected) listOf(settings.source) + settings.extras else emptyList()
        return when (source) {
            MealSource.PUMP -> "Not connected yet: Connect › Pump".takeIf { LinkSource.CARELINK !in connected }
            MealSource.NIGHTSCOUT -> "Not connected yet: Connect › Sensor or Pump".takeIf { LinkSource.NIGHTSCOUT !in connected }
            else -> null
        }
    }
}

/** Three steps, asked once (D41): how the person takes insulin and their main log, the other places, the one rule. */
class MealProfileActivity : PhoneScreenActivity(PhoneDestination.CONNECT) {
    private lateinit var body: LinearLayout
    private val store by lazy { MealStore(this) }
    private val settings by lazy { PhoneSettingsStore(this).load() }
    private var step = 1
    private var draft = MealProfile()
    /** The person picked the main log themselves, so choosing another way of taking insulin no longer moves it. */
    private var mainChosen = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val saved = store.profile()
        draft = MealFormat.decodeProfile(state?.getString("draft")) ?: saved ?: MealProfile()
        mainChosen = state?.getBoolean("mainChosen") ?: (saved != null)
        step = state?.getInt("step") ?: 1
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(10), dp(18), dp(24)) }
        setContentView(ScrollView(this).apply { setBackgroundColor(Brand.BACKGROUND); addView(body) })
        if (android.os.Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, android.window.OnBackInvokedCallback { if (!up()) finish() })
        render()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("draft", MealFormat.encode(draft)); out.putBoolean("mainChosen", mainChosen); out.putInt("step", step)
    }

    /** Back goes one step back; true when it did. */
    private fun up(): Boolean { if (step == 1) return false; go(step - 1); return true }

    @Deprecated("Legacy dispatch for Android 10-12; Android 13+ uses OnBackInvokedDispatcher")
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() { if (!up()) super.onBackPressed() }

    private fun go(to: Int) { step = to; render(); (body.parent as ScrollView).scrollTo(0, 0) }

    private fun render() {
        body.removeAllViews()
        text("Meal profile · $step of 3", 13f)
        when (step) { 1 -> insulin(); 2 -> sources(); else -> counting() }
    }

    private fun insulin() {
        text("How do you use insulin?", 26f)
        text("You can change this at any time under Connect › Meal profile.", 14f)
        val group = RadioGroup(this).also(body::addView)
        InsulinSetup.entries.forEach { setup ->
            group.addView(RadioButton(this).apply {
                id = 100 + setup.ordinal; isChecked = setup == draft.setup; styled(this)
                text = if (setup == InsulinSetup.LOOP) twoLines(setup.label, "Pump connected to a loop app") else setup.label
            })
        }
        text("Where do you log most meals?", 16f, bold = true)
        val main = button("${draft.main.label} ▾") {}
        fun setMain(source: MealSource) { draft = draft.copy(main = source, also = draft.also - source); main.text = "${source.label} ▾" }
        main.setOnClickListener {
            val all = MealSource.entries
            android.app.AlertDialog.Builder(this).setTitle("Where do you log most meals?")
                .setItems(all.map { it.label }.toTypedArray()) { _, i -> mainChosen = true; setMain(all[i]) }.show()
        }
        group.setOnCheckedChangeListener { _, id ->
            val setup = InsulinSetup.entries[id - 100]
            draft = draft.copy(setup = setup)
            if (!mainChosen) setMain(setup.usualLog)
        }
        text("GlucoPhone reads recorded carbs for tracking. It never sends commands to your pump.", 14f)
        button("Choose meal sources", primary = true) { go(2) }
    }

    private fun sources() {
        text("Meal sources", 26f)
        text("Use your main log alone or include any other places you record carbs.", 14f)
        text("Main log", 13f)
        text(draft.main.label, 17f, bold = true)
        PhoneMeals.missing(draft.main, settings)?.let { text(it, 13f) }
        text("Also include", 16f, bold = true)
        MealSource.entries.filter { it != draft.main }.forEach { source ->
            body.addView(CheckBox(this).apply {
                isChecked = source in draft.also; styled(this)
                text = twoLines(source.label, listOfNotNull(PhoneMeals.about(source), PhoneMeals.missing(source, settings)).joinToString("\n"))
                setOnCheckedChangeListener { _, on -> draft = draft.copy(also = if (on) draft.also + source else draft.also - source) }
            })
        }
        pair("Back", { go(1) }, "See how it works") { go(3) }
    }

    private fun counting() {
        text("Counting carbs", 26f)
        text("If two logs describe the same meal, count it once. Choose a rule for all meals.", 14f)
        val group = RadioGroup(this).also(body::addView)
        CountingRule.entries.forEach { rule ->
            group.addView(RadioButton(this).apply { id = 200 + rule.ordinal; text = rule.label; isChecked = rule == draft.rule; styled(this) })
        }
        val example = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply { setColor(Brand.SURFACE); cornerRadius = dp(16).toFloat() }
        }.also(body::addView)
        fun showExample() {
            example.removeAllViews()
            // The rule itself counts the example, so the screen cannot say other than what will happen. Only places
            // the person chose are shown: the main log and one other place, or one entry when they write in one place.
            val second = (listOf(MealSource.PHONE_PHOTO, MealSource.PHONE_MANUAL, MealSource.PUMP, MealSource.NIGHTSCOUT, MealSource.SENSOR_CSV))
                .firstOrNull { it in draft.also && it.place != draft.main.place }
            if (second == null) {
                text("Example · One log", 13f, parent = example)
                row(example, draft.main.label, "37 g")
                row(example, "Counted", "37 g", bold = true)
                text("You write meals in one place, so every entry is a meal of its own.", 13f, parent = example)
                return
            }
            // The smaller amount stands in the phone's log when one of the two is the phone, as in a photo estimate.
            val (small, large) = if (draft.main.place == "phone") draft.main to second else if (second.place == "phone") second to draft.main else draft.main to second
            val entries = listOf(MealEntry("a", small, 0, 37.0), MealEntry("b", large, 4 * 60_000L, 70.0))
            val meal = MealCounting.count(entries, draft, 5 * 60_000L).single()
            text("Example · One meal in two places", 13f, parent = example)
            entries.forEach { row(example, it.source.label, "${formatAmount(it.carbs, 0)} g") }
            row(example, "Counted once", "${formatAmount(meal.carbs, 0)} g", bold = true)
            text("Both entries stay visible in history.", 13f, parent = example)
        }
        showExample()
        group.setOnCheckedChangeListener { _, id -> draft = draft.copy(rule = CountingRule.entries[id - 200]); showExample() }
        text("Separate meals stay separate", 16f, bold = true)
        text("Logging a snack adds a new entry. Editing a meal replaces its previous amount.", 14f)
        text("Entries in two places within ${MealCounting.SAME_MEAL_MS / 60_000} minutes are taken for one meal. That is a guess: change a match later in meal history. You won't be asked each time you eat.", 14f)
        pair("Back", { go(2) }, "Save profile") {
            store.save(draft)
            Toast.makeText(this, "Meal profile saved", Toast.LENGTH_SHORT).show()
            finish()
        }
        if (store.profile() != null) button("Meal history") { startActivity(Intent(this, MealHistoryActivity::class.java)) }
    }

    private fun styled(button: CompoundButton) {
        button.setTextColor(Brand.TEXT); button.textSize = 16f; button.setPadding(dp(6), dp(10), 0, dp(10))
        button.buttonTintList = android.content.res.ColorStateList.valueOf(Brand.TEXT)
    }

    private fun twoLines(title: String, below: String) = SpannableString("$title\n$below").apply {
        setSpan(RelativeSizeSpan(0.8f), title.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(ForegroundColorSpan(Brand.MUTED), title.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun row(parent: LinearLayout, left: String, right: String, bold: Boolean = false) {
        parent.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, dp(8))
            fun cell(value: String) = TextView(this@MealProfileActivity).apply {
                text = value; textSize = if (bold) 18f else 16f; setTextColor(Brand.TEXT); if (bold) typeface = Typeface.DEFAULT_BOLD
            }
            addView(cell(left), LinearLayout.LayoutParams(0, -2, 1f)); addView(cell(right))
        })
    }

    private fun pair(back: String, onBack: () -> Unit, next: String, onNext: () -> Unit) {
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, 0)
            addView(Button(this@MealProfileActivity).apply { text = back; Brand.style(this, false); setOnClickListener { onBack() } }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Button(this@MealProfileActivity).apply { text = next; Brand.style(this, true); setOnClickListener { onNext() } }, LinearLayout.LayoutParams(0, -2, 2f))
        })
    }

    private fun text(value: String, size: Float = 16f, bold: Boolean = false, parent: LinearLayout = body) = TextView(this).apply {
        text = value; textSize = size; setTextColor(if (size < 16) Brand.MUTED else Brand.TEXT); setPadding(0, dp(7), 0, dp(7))
        if (bold || size >= 21) typeface = Typeface.DEFAULT_BOLD
    }.also(parent::addView)

    private fun button(value: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = value; Brand.style(this, primary); gravity = Gravity.CENTER; setOnClickListener { action() }
    }.also(body::addView)

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
}
