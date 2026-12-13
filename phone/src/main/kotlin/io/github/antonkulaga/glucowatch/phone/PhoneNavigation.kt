package io.github.antonkulaga.glucowatch.phone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.*

/**
 * Which screen the Home tab shows (Anton, 2026-12-13: "a selector which tab will become home with possibility to
 * select my view, but default is glucose"): the glucose dashboard by default, or My view. The other one is the
 * second tab, under its own name. Chosen in My view's settings.
 */
object HomeScreen {
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("my-view", Context.MODE_PRIVATE)
    fun isMyView(context: Context) = prefs(context).getBoolean("homeIsMyView", false)
    fun setMyView(context: Context, on: Boolean) { prefs(context).edit().putBoolean("homeIsMyView", on).apply() }
}

/** One route table for the dashboard and every internal phone screen. */
enum class PhoneDestination(val label: String, val section: Int, val icon: Int) {
    /**
     * The first tab, the landing screen: the glucose dashboard (section 9) by default, or My view (section 0: glucose
     * now, the quick actions, then the tracks the person picked, issue #26), as [HomeScreen] says.
     */
    HOME("Home", 0, R.drawable.ic_today),
    /** The second tab: whichever of the two the Home tab does not show, under its own name. */
    GLUCOSE("Glucose", 9, R.drawable.ic_glucose),
    CONNECT("Connect", 1, R.drawable.ic_connect),
    MODEL("Model", 2, R.drawable.ic_model), ANALYSIS("Analysis", 6, R.drawable.ic_analysis),
    ALARMS("Alarms", 4, R.drawable.ic_alarms), WORKOUTS("Workouts", 5, R.drawable.ic_workouts),
    /** Trials is a screen of its own ([TrialsActivity]), not a section of the dashboard: its number names no section. */
    TRIALS("Trials", 10, R.drawable.ic_trials),
    /** Any model is a screen of its own too ([AnyModelActivity]). */
    ANY_MODEL("Any model", 11, R.drawable.ic_anymodel),
    EXPORT("Export", 7, R.drawable.ic_export), ABOUT("About", 8, R.drawable.ic_about);
    /** The section this tab shows: Home and the second tab swap when My view is chosen as Home. */
    fun sectionIn(context: Context): Int = when (this) {
        HOME -> if (HomeScreen.isMyView(context)) 0 else 9
        GLUCOSE -> if (HomeScreen.isMyView(context)) 9 else 0
        else -> section
    }
    fun labelIn(context: Context): String = if (this == GLUCOSE && !HomeScreen.isMyView(context)) "My view" else label
    /** Home keeps the house; the second tab shows what it holds: the glucose drop, or My view's stacked tracks. */
    fun iconIn(context: Context): Int = if (this == GLUCOSE && !HomeScreen.isMyView(context)) R.drawable.ic_myview else icon

    companion object {
        const val EXTRA = "phoneDestination"
        fun forSection(section: Int, context: Context) = entries.firstOrNull { it.sectionIn(context) == section } ?: CONNECT
        fun from(intent: Intent) = entries.firstOrNull { it.name == intent.getStringExtra(EXTRA) }
        fun open(activity: Activity, destination: PhoneDestination) {
            if (destination == TRIALS) {
                if (activity !is TrialsActivity) activity.startActivity(Intent(activity, TrialsActivity::class.java))
                return
            }
            if (destination == ANY_MODEL) {
                if (activity !is AnyModelActivity) activity.startActivity(Intent(activity, AnyModelActivity::class.java))
                return
            }
            activity.startActivity(Intent(activity, MainActivity::class.java).putExtra(EXTRA, destination.name)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
    }
}

internal class PhoneNavigationBar(context: Context, selected: PhoneDestination, navigate: (PhoneDestination) -> Unit) : HorizontalScrollView(context) {
    private val items = linkedMapOf<PhoneDestination, LinearLayout>()
    init {
        isHorizontalScrollBarEnabled = false; isFillViewport = true
        setBackgroundColor(Brand.BACKGROUND)
        contentDescription = "Main navigation. Swipe left or right for more categories."
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(dp(6), dp(4), dp(6), dp(4))
            PhoneDestination.entries.forEach { destination ->
                val item = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; minimumHeight = dp(62)
                    addView(ImageView(context).apply { setImageResource(destination.iconIn(context)) }, LinearLayout.LayoutParams(dp(23), dp(23)))
                    addView(TextView(context).apply { text = destination.labelIn(context); textSize = 12f; gravity = Gravity.CENTER; setPadding(0, dp(5), 0, 0) })
                    contentDescription = destination.labelIn(context); isFocusable = true; isClickable = true
                    setOnClickListener { navigate(destination) }
                }
                items[destination] = item; addView(item, LinearLayout.LayoutParams(dp(78), -2))
            }
        })
        select(selected)
    }
    /** After the Home choice changed: the second tab's name and icon follow it. */
    fun relabel() {
        items.forEach { (destination, item) ->
            (item.getChildAt(0) as ImageView).setImageResource(destination.iconIn(context))
            (item.getChildAt(1) as TextView).text = destination.labelIn(context)
            item.contentDescription = destination.labelIn(context)
        }
    }
    fun select(destination: PhoneDestination) {
        items.forEach { (key, item) ->
            val color = if (key == destination) Brand.TEXT else Brand.MUTED
            item.isSelected = key == destination
            (item.getChildAt(0) as ImageView).imageTintList = android.content.res.ColorStateList.valueOf(color)
            (item.getChildAt(1) as TextView).apply { setTextColor(color); typeface = if (key == destination) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
        }
        items[destination]?.let { item -> post { smoothScrollTo((item.left - (width - item.width) / 2).coerceAtLeast(0), 0) } }
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    // A phone shows about five of the ten entries. Without a hint nobody guesses the bar scrolls (a tester, 2026-12-11),
    // so each edge that hides entries fades out and carries a chevron pointing to them.
    private val fade = Paint()
    private val chevron = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Brand.TEXT; style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat()
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val left = scrollX.toFloat()
        val right = left + width
        val band = dp(36).toFloat()
        val clear = Brand.BACKGROUND and 0x00FFFFFF
        if (canScrollHorizontally(-1)) edge(canvas, left, left + band, Brand.BACKGROUND, clear, left + dp(12), -1)
        if (canScrollHorizontally(1)) edge(canvas, right - band, right, clear, Brand.BACKGROUND, right - dp(12), 1)
    }

    private fun edge(canvas: Canvas, from: Float, to: Float, start: Int, end: Int, tipX: Float, direction: Int) {
        fade.shader = LinearGradient(from, 0f, to, 0f, start, end, Shader.TileMode.CLAMP)
        canvas.drawRect(from, 0f, to, height.toFloat(), fade)
        val half = dp(6).toFloat()
        val mid = height / 2f
        path.reset()
        path.moveTo(tipX - direction * half, mid - half)
        path.lineTo(tipX, mid)
        path.lineTo(tipX - direction * half, mid + half)
        canvas.drawPath(path, chevron)
    }

    // While the keyboard is open the bar would sit on top of it and take a fifth of the screen (a tester, 2026-12-11).
    private val keyboardWatch = android.view.ViewTreeObserver.OnGlobalLayoutListener {
        if (Build.VERSION.SDK_INT >= 30) {
            val open = rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
            val wanted = if (open) View.GONE else View.VISIBLE
            if (visibility != wanted) visibility = wanted
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        rootView.viewTreeObserver.addOnGlobalLayoutListener(keyboardWatch)
    }

    override fun onDetachedFromWindow() {
        rootView.viewTreeObserver.removeOnGlobalLayoutListener(keyboardWatch)
        super.onDetachedFromWindow()
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        invalidate()
    }
}

internal object PhoneChrome {
    fun back(context: Context, action: () -> Unit) = ImageButton(context).apply {
        setImageResource(R.drawable.ic_back); imageTintList = android.content.res.ColorStateList.valueOf(Brand.TEXT)
        backgroundTintList = android.content.res.ColorStateList.valueOf(Brand.BACKGROUND)
        contentDescription = "Back"; setOnClickListener { action() }
    }
    fun wrap(activity: Activity, content: View, destination: PhoneDestination): View {
        fun dp(n: Int) = (n * activity.resources.displayMetrics.density).toInt()
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Brand.BACKGROUND)
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(back(activity) { @Suppress("DEPRECATION") activity.onBackPressed() }, LinearLayout.LayoutParams(dp(52), dp(52)))
                addView(TextView(activity).apply { text = destination.labelIn(activity); textSize = 20f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Brand.TEXT) })
            })
            addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(PhoneNavigationBar(activity, destination) { PhoneDestination.open(activity, it) })
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                    view.setPadding(b.left, b.top, b.right, b.bottom); WindowInsets.CONSUMED
                } else {
                    @Suppress("DEPRECATION")
                    view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                    @Suppress("DEPRECATION")
                    insets.consumeSystemWindowInsets()
                }
            }
        }
    }
}

open class PhoneScreenActivity(private val destination: PhoneDestination) : Activity() {
    override fun setContentView(view: View) { super.setContentView(PhoneChrome.wrap(this, view, destination)) }
}
