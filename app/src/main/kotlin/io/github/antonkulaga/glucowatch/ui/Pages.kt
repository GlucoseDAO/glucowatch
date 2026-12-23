package io.github.antonkulaga.glucowatch.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.abs

/**
 * Whole screens one under another, moved one at a time by a swipe or by the bezel and crown
 * (Livia, 2026-12-23: "i want to be able to use the scroll wheel to navigate in between tabs as well").
 *
 * Every page is at least a screen tall. A page that grows taller (large text, a long source line) gets a
 * second stop at its end, so nothing on it is out of reach. A swipe, a fling or one bezel detent moves to
 * the next stop; a slow drag settles on the nearest one.
 */
internal class PageScroll(context: Context) : ScrollView(context) {
    val pages = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    /** Called with the page shown, after every move. */
    var onPage: ((Int) -> Unit)? = null

    private var stops = intArrayOf(0)
    private var pageTops = intArrayOf(0)
    private var flung = false
    private var downY = 0
    private var rotary = 0f
    private var lastRotaryMove = 0L
    private var shown = -1

    init {
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        isFocusable = true
        isFocusableInTouchMode = true
        descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        addView(pages)
        setOnGenericMotionListener { _, event -> onRotary(event) }
    }

    fun addPage(page: View) {
        pages.addView(page, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val screen = MeasureSpec.getSize(heightMeasureSpec)
        for (i in 0 until pages.childCount) pages.getChildAt(i).minimumHeight = screen
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val screen = b - t
        val tops = mutableListOf<Int>()
        val all = sortedSetOf<Int>()
        for (i in 0 until pages.childCount) {
            val page = pages.getChildAt(i)
            tops += page.top
            all += page.top
            if (page.height > screen + 1) all += page.bottom - screen
        }
        pageTops = tops.toIntArray()
        stops = all.toIntArray()
        report()
    }

    /** The page whose area holds the middle of the screen. */
    fun page(): Int {
        val middle = scrollY + height / 2
        return pageTops.indexOfLast { it <= middle }.coerceAtLeast(0)
    }

    fun pageCount() = pages.childCount

    fun goToPage(index: Int, smooth: Boolean = true) {
        val y = pageTops.getOrNull(index) ?: return
        if (smooth) smoothScrollTo(0, y) else scrollTo(0, y)
    }

    // Here, not in onTouchEvent: a swipe that starts on a button reaches this view only by interception, without its DOWN.
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) { flung = false; downY = scrollY }
        return super.dispatchTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val handled = super.onTouchEvent(ev)
        if ((ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) && !flung) {
            // A slow swipe still turns the page once it has gone an eighth of the screen; a shorter one springs back.
            val moved = scrollY - downY
            settle(if (abs(moved) > height / 8) moved else 0)
        }
        return handled
    }

    /** A fling goes one stop in its direction from where the touch began, never several pages at once. */
    override fun fling(velocityY: Int) {
        flung = true
        settle(velocityY)
    }

    private fun settle(direction: Int) {
        val y = scrollY
        val slack = height / 20
        val target = when {
            direction > 0 -> stops.firstOrNull { it > y + slack } ?: stops.last()
            direction < 0 -> stops.lastOrNull { it < y - slack } ?: stops.first()
            else -> stops.minByOrNull { abs(it - y) } ?: 0
        }
        smoothScrollTo(0, target)
    }

    /** One bezel detent, or a short turn of the crown, moves one stop. */
    fun onRotary(event: MotionEvent): Boolean {
        val steps = event.rotarySteps() ?: return false
        if (event.eventTime - lastRotaryMove < ROTARY_PAUSE_MS) return true
        rotary += steps
        if (abs(rotary) < ROTARY_STEP) return true
        val y = scrollY
        val target = if (rotary > 0) stops.firstOrNull { it > y + 1 } ?: stops.last()
            else stops.lastOrNull { it < y - 1 } ?: stops.first()
        rotary = 0f
        lastRotaryMove = event.eventTime
        smoothScrollTo(0, target)
        return true
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        report()
    }

    private fun report() {
        val now = page()
        if (now != shown) {
            shown = now
            onPage?.invoke(now)
        }
    }

    companion object {
        /** A crown sends many small steps; a bezel detent sends about one. */
        const val ROTARY_STEP = 0.5f
        /** After a move, the rest of the same turn is let go, so one detent is one page. */
        const val ROTARY_PAUSE_MS = 250L
    }
}

/** Small dots at the right edge, the current page white: shows that there is more below, and where you are. */
internal class PageDots(context: Context) : View(context) {
    var count = 3
        set(value) { field = value; invalidate() }
    var current = 0
        set(value) { field = value; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val radius = width * 0.009f + 2f
        val gap = radius * 3.6f
        val x = width * 0.955f
        val top = height / 2f - gap * (count - 1) / 2
        for (i in 0 until count) {
            paint.color = if (i == current) Brand.TEXT else 0xFF5A5F62.toInt()
            canvas.drawCircle(x, top + i * gap, if (i == current) radius * 1.25f else radius, paint)
        }
    }
}
