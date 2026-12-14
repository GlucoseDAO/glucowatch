package io.github.antonkulaga.glucowatch.phone

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.widget.*
import glucowatch.core.*
import kotlinx.coroutines.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Stored history of carbohydrates as they are counted (D41): each meal once, every original entry beside it, why an
 * amount was taken, and the one correction a person makes here instead of being asked at every meal: "These were
 * separate meals", or back. It reads what the phone holds and fetches nothing.
 */
class MealHistoryActivity : PhoneScreenActivity(PhoneDestination.ABOUT) {
    private val scope = MainScope()
    private var loading: Job? = null
    private lateinit var body: LinearLayout
    private val store by lazy { MealStore(this) }
    private var days = 7
    private var originals = false
    /** The first entry of the meal whose details are open, or null on the list. */
    private var open: MealKey? = null
    private var entries: List<MealEntry> = emptyList()
    private val zone get() = ZoneId.systemDefault()
    private val clock get() = DateTimeFormatter.ofPattern("HH:mm").withZone(zone)
    private val date get() = DateTimeFormatter.ofPattern("EEE d MMM yyyy").withZone(zone)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // A rebuilt screen (a turn, another text size) comes back to the same days, tab and open meal.
        state?.let { saved ->
            days = saved.getInt("days", days); originals = saved.getBoolean("originals")
            open = saved.getStringArray("open")?.takeIf { it.size == 3 }?.let { (source, account, id) ->
                runCatching { MealKey(MealSource.valueOf(source), account, id) }.getOrNull()
            }
        }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(10), dp(18), dp(24)) }
        setContentView(ScrollView(this).apply { setBackgroundColor(Brand.BACKGROUND); addView(body) })
        if (android.os.Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, android.window.OnBackInvokedCallback { if (!up()) finish() })
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("days", days); out.putBoolean("originals", originals)
        open?.let { out.putStringArray("open", arrayOf(it.source.name, it.account, it.id)) }
    }

    override fun onStart() { super.onStart(); load() }
    override fun onStop() { loading?.cancel(); super.onStop() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    /** Back from a meal's details goes to the list; true when it did. */
    private fun up(): Boolean { if (open == null) return false; open = null; render(); return true }

    @Deprecated("Legacy dispatch for Android 10-12; Android 13+ uses OnBackInvokedDispatcher")
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() { if (!up()) super.onBackPressed() }

    private fun load() {
        loading?.cancel(); body.removeAllViews()
        text("Stored history", 28f)
        val status = text("Reading saved meals…")
        loading = scope.launch {
            try {
                val now = System.currentTimeMillis()
                val from = now - days * 86_400_000L
                val settings = PhoneSettingsStore(this@MealHistoryActivity).load()
                val repository = PhoneRepository(this@MealHistoryActivity)
                val key = PhoneMeals.historyKey(this@MealHistoryActivity, settings)
                val rows = repository.historyRows(from, now + 1)
                val logged = withContext(Dispatchers.IO) { PhoneMeals.logged(FoodLog(this@MealHistoryActivity)) }
                check(PhoneMeals.historyKey(this@MealHistoryActivity, PhoneSettingsStore(this@MealHistoryActivity).load()) == key) { "Source changed. Reopen meal history." }
                entries = (logged + repository.meals(settings, rows, now)).filter { it.timeMillis >= from }
                render()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { status.text = "Meal history unavailable: ${e.message}" }
        }
    }

    private fun render() {
        body.removeAllViews()
        val now = System.currentTimeMillis()
        val saved = store.profile()
        val profile = saved ?: MealProfile()
        val corrections = store.corrections()
        val meals = MealCounting.count(entries, profile, now, corrections).sortedByDescending { it.timeMillis }
        val shown = open?.let { key -> meals.firstOrNull { meal -> meal.entries.any { it.key == key } } }
        if (shown != null) return details(shown, profile, corrections)
        open = null
        text("Stored history", 28f)
        text("Carbs · last $days days · times in ${zone.id}", 14f)
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            fun tab(label: String, on: Boolean, pick: () -> Unit) = addView(Button(this@MealHistoryActivity).apply {
                text = label; Brand.style(this, on); setOnClickListener { pick() }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            tab("Meals", !originals) { originals = false; render() }
            tab("Original entries", originals) { originals = true; render() }
        })
        if (saved == null) {
            text("Only meals logged on this phone are counted. To count a pump's, Nightscout's or a sensor app's entries too, set a meal profile.", 14f)
            button("Set a meal profile") { startActivity(Intent(this, MealProfileActivity::class.java)) }
        }
        if (originals) originals(profile, now) else meals(meals, corrections)
        button("Show ${days + 7} days") { days += 7; load() }
    }

    private fun meals(meals: List<CountedMeal>, corrections: MealCorrections) {
        if (meals.isEmpty()) text("No meals are stored for these days.")
        var day = ""
        meals.forEach { meal ->
            date.format(Instant.ofEpochMilli(meal.timeMillis)).takeIf { it != day }?.let { day = it; text(it, 13f) }
            val parted = meal.entries.any { corrections.parted(it.key) }
            val below = when {
                meal.entries.size > 1 -> "${meal.entries.size} entries · ${matched(meal.match)}"
                parted -> "${meal.counted.source.label} · kept separate by you"
                else -> meal.counted.source.label
            }
            val tappable = meal.entries.size > 1 || parted
            card("${clock.format(Instant.ofEpochMilli(meal.timeMillis))} · One meal", "${formatAmount(meal.carbs, 0)} g",
                if (tappable) "$below\nWhy ${formatAmount(meal.carbs, 0)} g?  ›" else below,
                if (tappable) ({ open = meal.entries.first().key; render() }) else null)
        }
        text("The meal total shows the carbs recorded for the meal. Carbs on board can change over time.", 14f)
    }

    private fun originals(profile: MealProfile, now: Long) {
        // Every record as it stands, of every place the phone holds, whether or not the profile counts it.
        val everything = MealProfile(profile.setup, profile.main, MealSource.entries.toSet(), profile.rule)
        val records = MealCounting.current(entries, everything, now).sortedByDescending { it.timeMillis }
        if (records.isEmpty()) text("No carbohydrate entries are stored for these days.")
        var day = ""
        records.forEach { entry ->
            date.format(Instant.ofEpochMilli(entry.timeMillis)).takeIf { it != day }?.let { day = it; text(it, 13f) }
            val counted = entry.source in profile.sources
            card("${clock.format(Instant.ofEpochMilli(entry.timeMillis))} · ${entry.source.label}", "${formatAmount(entry.carbs, 0)} g",
                PhoneMeals.kind(entry.source) + if (counted) "" else " · not counted: this place is not in your meal profile", null)
        }
        text("Every entry is saved as it was written. A meal total counts entries of one meal once.", 14f)
    }

    private fun details(meal: CountedMeal, profile: MealProfile, corrections: MealCorrections) {
        text("Meal details", 28f)
        text("${date.format(Instant.ofEpochMilli(meal.timeMillis))} · ${clock.format(Instant.ofEpochMilli(meal.timeMillis))}", 14f)
        text("${formatAmount(meal.carbs, 0)} g counted", 30f)
        text(if (meal.entries.size == 1) "One entry" else "${meal.entries.size} entries for one meal", 14f)
        meal.entries.forEach { entry ->
            val note = when {
                meal.entries.size == 1 -> PhoneMeals.kind(entry.source)
                entry.key == meal.counted.key -> meal.why
                else -> "Already covered by the ${PhoneMeals.kind(meal.counted.source).replaceFirstChar { if (meal.counted.source == MealSource.NIGHTSCOUT) it else it.lowercaseChar() }}"
            }
            card("${clock.format(Instant.ofEpochMilli(entry.timeMillis))} · ${entry.source.label}", "${formatAmount(entry.carbs, 0)} g", note, null)
        }
        if (meal.entries.size > 1) {
            text("Why one meal", 16f, bold = true)
            val apart = (meal.entries.last().timeMillis - meal.entries.first().timeMillis) / 60_000
            text(when (meal.match) {
                MealMatch.PERSON -> "You said these entries are the same meal."
                MealMatch.LINKED -> "The source says one entry repeats the other."
                else -> "These entries were written in different places, $apart minutes apart. That is a guess: if they were two meals, say so below."
            }, 14f)
            text("Rule used for this meal", 16f, bold = true)
            text(if (profile.rule == CountingRule.MAIN_LOG) "Prefer the main log's amount when two entries refer to the same meal. Keep both originals in history."
                else "Use the larger amount when two entries refer to the same meal. Keep both originals in history.", 14f)
            button("These were separate meals") {
                store.save(corrections.split(meal.entries.map { it.key }))
                open = null; render()
            }
        } else {
            val key = meal.entries.single().key
            if (corrections.parted(key)) {
                text("You kept this entry separate from what was written close to it.", 14f)
                // The whole parting is taken back, from whichever of its entries this is.
                button("Count them as one meal again") { store.save(corrections.rejoined(key)); open = null; render() }
            }
        }
        button("Back to stored history", primary = true) { open = null; render() }
    }

    private fun matched(match: MealMatch) = when (match) {
        MealMatch.PERSON -> "one meal, as you said"
        MealMatch.LINKED -> "linked by their source"
        else -> "close in time, a guess"
    }

    private fun card(title: String, amount: String, below: String, action: (() -> Unit)?) {
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply { setColor(Brand.SURFACE); cornerRadius = dp(16).toFloat() }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(TextView(context).apply { text = title; textSize = 16f; setTextColor(Brand.TEXT) }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(context).apply { text = amount; textSize = 20f; setTextColor(Brand.TEXT); typeface = Typeface.DEFAULT_BOLD })
            })
            addView(TextView(context).apply { text = below; textSize = 13f; setTextColor(Brand.MUTED); setPadding(0, dp(4), 0, 0) })
            if (action != null) { isClickable = true; isFocusable = true; setOnClickListener { action() } }
        })
    }

    private fun text(value: String, size: Float = 16f, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size; setTextColor(if (size < 16) Brand.MUTED else Brand.TEXT); setPadding(0, dp(7), 0, dp(7))
        if (bold || size >= 21) typeface = Typeface.DEFAULT_BOLD
    }.also(body::addView)

    private fun button(value: String, primary: Boolean = false, action: () -> Unit) {
        body.addView(Button(this).apply { text = value; Brand.style(this, primary); setOnClickListener { action() } })
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
}
