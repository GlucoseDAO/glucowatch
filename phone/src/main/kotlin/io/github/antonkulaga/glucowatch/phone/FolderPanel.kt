package io.github.antonkulaga.glucowatch.phone

import android.app.Activity
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import glucowatch.core.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * What the phone found by itself: days saved under earlier settings, and new files in the GlucoPhone folder. Files & storage shows all of it ([full]):
 * the one permission, what became of the files of each folder, and the button that reads every file again (Livia, D65). Export shows only what was
 * added and what needs an answer. [changed] is called when days were added.
 */
internal class FolderPanel(activity: Activity, private val scope: CoroutineScope, private val full: Boolean,
    /** In Files & storage: asks for the folder, and for one file from elsewhere. */ private val allow: () -> Unit = {}, private val one: () -> Unit = {}, private val changed: () -> Unit) : PageViews(activity) {
    val view = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    /** Days of earlier settings that the person left out: only here, never asked about again. */
    val others = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val imports = FolderImport(activity)
    private val earlier = EarlierDays(activity)
    private var finding: Job? = null
    private var news: String? = null

    fun stop() { finding?.cancel() }
    /** Returns when no file is being read: other long work waits for it, so that both do not need memory at once. */
    suspend fun settled() { finding?.join() }
    private fun files(n: Int) = if (n == 1) "1 file" else "$n files"
    private fun told(words: String) = text(words, 15f, Brand.TEXT).apply { setPadding(0, dp(12), 0, 0); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private fun said(words: String) { view.removeAllViews(); view.addView(told(words)) }

    /** Days saved under earlier settings: they come first, since the files of the folder may be of the same time. The one to ask about, or null. */
    private suspend fun findEarlier(allow: Set<EarlierDays.Group>): EarlierDays.Group? {
        var slow: Job? = scope.launch { delay(800); said("Looking for days saved under earlier settings…") }
        val result = (try { earlier.look(allow) { i, n -> slow?.cancel(); slow = null; if (i % 5 == 1 || i == n) said("Adding your earlier days, $i of $n…") } } finally { slow?.cancel() }) ?: return null
        if (result.added > 0) { news = "Added ${result.added} earlier days that this phone had saved under other settings."; changed() }
        if (result.failed) news = listOfNotNull(news, "Some earlier days could not be added yet. Share logs says why.").joinToString(" ")
        others.removeAllViews()
        result.left.forEach { g -> others.addView(link("Days saved under earlier settings: ${DayWords.range(ExportDates(g.first, g.last))}") { view.removeAllViews(); view.addView(question(g)) }) }
        return result.waiting.firstOrNull()
    }

    /**
     * Looks into the GlucoPhone folder and adds what is new there; asks only about files whose person or dates are not clear. [every]: the person asked for
     * all files to be read again, whatever was found in them before.
     */
    fun find(allow: Set<FolderImport.Waiting> = emptySet(), orders: Map<FolderImport.Waiting, HistoricalCsv.DateOrder> = emptyMap(), mine: Set<EarlierDays.Group> = emptySet(), every: Boolean = false) {
        if (finding?.isActive == true) return
        finding = scope.launch {
            val before = findEarlier(mine)
            // The first look can meet many old files.
            var slow: Job? = if (imports.ready()) launch { delay(800); said("Reading your GlucoPhone folder…") } else null
            val result = try { imports.look(allow, orders, every) { i, n -> scope.launch { if (finding?.isActive == true && n > 1) { slow?.cancel(); slow = null; said("Reading your GlucoPhone folder, file $i of $n… ${(i - 1) * 100 / n}% done")
                // The phone sleeping in the middle stopped a long reading (Livia, 2026-12-31): the screen stays on while the files are read, and only while this page shows.
                view.keepScreenOn = true } } } } finally { slow?.cancel(); view.keepScreenOn = false }
            if (result != null && result.added + result.failed + result.waiting.size > 0 && news?.contains("earlier days") != true) news = null
            if (result != null && result.added > 0) { news = listOfNotNull(news?.takeIf { "earlier days" in it }, "Added ${files(result.added)} from your GlucoPhone folder.").joinToString(" "); changed() }
            if (result != null && result.failed > 0) news = listOfNotNull(news, "${files(result.failed)} could not be read" + if (full) ", see below." else ": see About → Files & storage.").joinToString(" ")
            if (every && result != null && result.added + result.failed + result.waiting.size == 0) news = "All files were read again. " +
                if (result.places.all { it.ends.keys.all { end -> end == FolderImport.End.ADDED || end == FolderImport.End.STORED } }) "All of them are in your data already." else "Nothing was added. What became of each file is below."
            view.removeAllViews()
            if (full) status()
            news?.let { view.addView(told(it)) }
            // One question at a time; the days this phone already had come first.
            if (before != null) view.addView(question(before))
            else result?.waiting?.groupBy { it.why }?.toSortedMap()?.entries?.firstOrNull()?.let { (why, waiting) -> view.addView(question(why, waiting)) }
            if (full) { result?.let(::list); view.addView(button("Add one file from another folder", false) { one() }); (others.parent as? ViewGroup)?.removeView(others); view.addView(others) } else if (FolderImport.supported && (!imports.ready() || imports.part() != null) && !PhoneSettingsStore(activity).load().demo)
                view.addView(link((if (imports.ready()) "Only a part of your GlucoPhone folder is read" else "Your downloaded files are not read yet") + ": allow the folder once in Files & storage  ›") { open(activity) })
        }
    }

    /** Which folder is allowed, in words that hold whatever was chosen. */
    private fun status() {
        val part = imports.part()
        fun line(words: String, color: Int) = view.addView(text(words, 16f, color).apply { setPadding(0, dp(4), 0, dp(4)) })
        when {
            !FolderImport.supported -> line("Reading the folder by itself needs Android 12 or newer. Add your files one by one below.", Brand.TEXT)
            PhoneSettingsStore(activity).load().demo -> line("The app shows demo data now, so no files are added.", Brand.TEXT)
            !imports.ready() -> line("The app may not read Downloads/GlucoPhone/Raw yet. Allow it once: Dexcom, Medtronic, Strava and every other folder in it are then found by themselves.", Brand.YELLOW)
            part != null -> line("The app may read only Downloads/GlucoPhone/$part, so it does not see your other files. Allow Raw itself.", Brand.YELLOW)
            else -> line("✓ The app reads Downloads/GlucoPhone/Raw and every folder in it.", Brand.GREEN)
        }
        if (FolderImport.supported && ExportDownloadFolder(activity).above()) {
            if (imports.ready()) view.addView(text("Your earlier permission covers more than Raw. The app reads only Raw. You can narrow the permission to it.", 15f).apply { setPadding(0, dp(4), 0, dp(4)) })
            view.addView(button("Allow only the Raw folder", !imports.ready()) { allow() })
        } else if (FolderImport.supported && !ExportDownloadFolder(activity).whole()) view.addView(button("Allow the GlucoPhone folder", true) { allow() })
    }

    /** One line for each folder in GlucoPhone/Raw, with what became of its files. */
    private fun list(look: FolderImport.Look) {
        val clock = Instant.ofEpochMilli(look.at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
        view.addView(text("Read at $clock. " + (if (look.places.isEmpty()) "There are no files in it." else listOfNotNull("${files(look.added)} added now".takeIf { look.added > 0 }, "${files(look.waiting.size)} waiting for your answer".takeIf { look.waiting.isNotEmpty() })
            .joinToString(", ").ifEmpty { "Nothing new since the last time" } + "."), 15f).apply { setPadding(0, dp(10), 0, 0) })
        look.places.forEach { place ->
            view.addView(text("${place.name.ifEmpty { "Raw itself" }} · ${files(place.files)}", 18f, Brand.TEXT, bold = true).apply { setPadding(0, dp(14), 0, dp(4)) })
            place.ends.forEach { (end, n) ->
                view.addView(text("$n ${end.words}" + if (end != FolderImport.End.ADDED || place.now == 0) "" else if (place.now == n) " now" else ", ${place.now} of them now", 15f, when (end) {
                    FolderImport.End.ADDED, FolderImport.End.STORED -> Brand.GREEN
                    FolderImport.End.SEEN, FolderImport.End.LEFT, FolderImport.End.OTHER, FolderImport.End.EMPTY -> Brand.MUTED
                    else -> Brand.YELLOW
                }).apply { setPadding(0, 0, 0, dp(4)) })
            }
        }
        if (look.places.isNotEmpty()) view.addView(button("Import all unused files", true) { if (finding?.isActive != true) { news = null; find(every = true) } }.apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(18) })
        look.archives.firstOrNull()?.let { file -> view.addView(button("Add the workouts of the Strava archive", false) {
            imports.opened(file)
            activity.startActivity(Intent(activity, ExerciseActivity::class.java).setAction(Intent.ACTION_VIEW).setData(file.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }) }
    }

    private fun question(group: EarlierDays.Group) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL; background = frame(null, Brand.YELLOW); setPadding(dp(12), dp(10), dp(12), dp(12))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        val n = if (group.days.size == 1) "1 day" else "${group.days.size} days"
        addView(text("This phone also has $n from ${DayWords.range(ExportDates(group.first, group.last))}, saved before a setting was changed. " +
            if (group.match == FileOwner.Match.OTHER) "Their values do not match your other days: they may be another person's." else "Are they yours?", 16f, Brand.TEXT))
        fun answer(label: String, main: Boolean, act: () -> Unit) = addView(button(label, main) { if (finding?.isActive != true) act() })
        val doubt = group.match == FileOwner.Match.OTHER
        answer(if (doubt) "Mine, add them anyway" else "Yes, show them", !doubt) { find(mine = setOf(group)) }
        answer(if (doubt) "Leave them out" else "No, leave them out", doubt) { earlier.leave(group); find() }
    }

    private fun question(why: FolderImport.Why, waiting: List<FolderImport.Waiting>) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL; background = frame(null, Brand.YELLOW); setPadding(dp(12), dp(10), dp(12), dp(12))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        val new = "${waiting.size} new ${if (waiting.size == 1) "file" else "files"} in your GlucoPhone folder"
        addView(text(when (why) {
            FolderImport.Why.PERSON -> "$new. Are the files in this folder from the same person as the data on this phone?"
            FolderImport.Why.UNCLEAR -> "$new: too little of ${if (waiting.size == 1) "it" else "them"} matches the data on this phone to tell whose ${if (waiting.size == 1) "it is" else "they are"}. The same person?"
            FolderImport.Why.CONTRADICTS -> "$new: the values do not match the data on this phone. ${if (waiting.size == 1) "It" else "They"} may be another person's."
            FolderImport.Why.DATES -> "$new: is the first number of a date the day or the month?"
        }, 16f, Brand.TEXT))
        fun answer(label: String, main: Boolean, act: () -> Unit) = addView(button(label, main) { if (finding?.isActive != true) act() })
        when (why) {
            FolderImport.Why.PERSON -> { answer("Yes, add them", true) { imports.confirm(waiting); find() }; answer("No, leave them out", false) { imports.leave(waiting); find() } }
            FolderImport.Why.UNCLEAR -> { answer("Same person, add", true) { find(waiting.toSet()) }; answer("Leave out", false) { imports.leave(waiting); find() } }
            FolderImport.Why.CONTRADICTS -> { answer("Leave out", true) { imports.leave(waiting); find() }; answer("Same person, add anyway", false) { find(waiting.toSet()) } }
            FolderImport.Why.DATES -> { answer("Day first: 31/12", true) { find(orders = waiting.associateWith { HistoricalCsv.DateOrder.DAY_FIRST }) }
                answer("Month first: 12/31", false) { find(orders = waiting.associateWith { HistoricalCsv.DateOrder.MONTH_FIRST }) } }
        }
    }

    companion object {
        /** About → Files & storage, the one place where the folder is allowed. */
        fun open(activity: Activity) = activity.startActivity(Intent(activity, AboutDetailsActivity::class.java).putExtra("section", "storage"))
    }
}
