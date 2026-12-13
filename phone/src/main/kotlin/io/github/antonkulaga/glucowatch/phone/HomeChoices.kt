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

    var steps: Boolean get() = flag("steps", true); set(v) = set("steps", v)
    var insulinOnBoard: Boolean get() = flag("iob", true); set(v) = set("iob", v)
    var carbsOnBoard: Boolean get() = flag("cob", true); set(v) = set("cob", v)
    var forecast: Boolean get() = flag("forecast", true); set(v) = set("forecast", v)
    var logFood: Boolean get() = flag("logFood", true); set(v) = set("logFood", v)
    var logInsulin: Boolean get() = flag("logInsulin", true); set(v) = set("logInsulin", v)
    /** The side menu beside the chart stays open; otherwise Log, or a swipe up on the range row, opens it. */
    var keepShortcutsOpen: Boolean get() = flag("keepOpen", false); set(v) = set("keepOpen", v)
}
