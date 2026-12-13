package io.github.antonkulaga.glucowatch.phone

import android.content.Context

/**
 * What Customize Home keeps (D37): the steps lane, the summary row's fields, and the side menu's shortcuts and
 * whether it stays open. The heart rate lane keeps its own setting (the heart rate track), which asks for access.
 */
internal class HomeChoices(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("home-custom", Context.MODE_PRIVATE)

    private fun flag(key: String, default: Boolean) = prefs.getBoolean(key, default)
    private fun set(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()

    /** Until D37 My view kept its own ticks: someone who had unticked steps there keeps them off. */
    var steps: Boolean
        get() = if (prefs.contains("steps")) flag("steps", true) else myViewShown()?.let { "steps" in it } ?: true
        set(v) = set("steps", v)
    private val myView = context.applicationContext.getSharedPreferences("my-view", Context.MODE_PRIVATE)
    /** My view's saved ticks: null when none were saved; an empty set when everything was turned off. */
    private fun myViewShown(): Set<String>? = myView.getString("shown", null)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
    var insulinOnBoard: Boolean get() = flag("iob", true); set(v) = set("iob", v)
    var carbsOnBoard: Boolean get() = flag("cob", true); set(v) = set("cob", v)
    var forecast: Boolean get() = flag("forecast", true); set(v) = set("forecast", v)
    var logFood: Boolean get() = flag("logFood", true); set(v) = set("logFood", v)
    var logInsulin: Boolean get() = flag("logInsulin", true); set(v) = set("logInsulin", v)
    /** The side menu beside the chart stays open; otherwise Log, or a swipe up on the range row, opens it. */
    var keepShortcutsOpen: Boolean get() = flag("keepOpen", false); set(v) = set("keepOpen", v)
}
