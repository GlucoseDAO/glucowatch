package io.github.antonkulaga.glucowatch.phone

import android.app.Activity
import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What takes space on this phone and which downloaded files the history no longer needs (Livia's approved drawing, 30 December 2026). It looks once when it opens. */
internal class StorageScreen(activity: Activity, private val scope: CoroutineScope) : ReportPage(activity, "Storage") {
    private val files = StoredFiles(activity)
    private val page = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private var work: Job? = null
    private var checking: TextView? = null

    init {
        body.addView(page); foot.addView(button("Back", false) { dialog.dismiss() })
        dialog.setOnDismissListener { work?.cancel() }
        look()
    }
    fun show() = dialog.show()

    private fun look(note: String? = null) {
        work?.cancel(); page.removeAllViews(); page.addView(text("Looking at the files…", 17f))
        work = scope.launch {
            try {
                val (items, space, verdicts) = withContext(Dispatchers.IO) { val all = files.items(); Triple(all, files.space(), files.verdicts(all)) }
                draw(items, space, verdicts, note)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { page.removeAllViews(); page.addView(text("The files could not be read: ${e.message ?: e.javaClass.simpleName}", 16f, Brand.TEXT)) }
        }
    }

    private fun size(bytes: Long) = android.text.format.Formatter.formatShortFileSize(activity, bytes)
    private fun count(n: Int) = if (n == 1) "1 file" else "$n files"
    private fun title(value: String) = text(value, 20f, Brand.TEXT, bold = true).apply { setPadding(0, dp(22), 0, dp(6)); if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }
    private fun line() = View(activity).apply { setBackgroundColor(Brand.ROW) }.also { it.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)) }
    private fun entry(label: String, value: String, color: Int? = null) = row().apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(48); setPadding(0, dp(6), 0, dp(6))
        if (color != null) addView(View(activity).apply { background = frame(color, Brand.MUTED, 3) }, LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(12) })
        addView(text(label, 17f, Brand.TEXT), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); addView(text(value, 17f, Brand.TEXT).apply { setPadding(dp(10), 0, 0, 0) })
    }

    private fun draw(items: List<StoredFiles.Item>, space: StoredFiles.Space, verdicts: Map<android.net.Uri, StoredFiles.Verdict>, note: String?) {
        page.removeAllViews()
        note?.let { page.addView(text(it, 16f, Brand.TEXT).apply { setPadding(0, 0, 0, dp(10)); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }) }
        val (originals, made) = items.partition { it.kind.original }
        val parts = listOf(Triple("Downloaded files", originals.sumOf { it.size }, Brand.TEXT), Triple("Meal photos", space.photos, Brand.MUTED),
            Triple("Reports and exports", made.sumOf { it.size }, 0xFF6B7276.toInt()), Triple("History the app reads", space.history, 0xFF454C50.toInt()),
            Triple("Models, logs and the rest", space.rest, 0xFF262B2E.toInt()))
        val total = parts.sumOf { it.second }
        page.addView(text("GlucoPhone uses ${size(total)} on this phone", 16f))
        page.addView(row().apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; background = frame(Brand.ROW, null, 8); clipToOutline = true
            if (total > 0) parts.filter { it.second > 0 }.forEach { (_, bytes, color) -> addView(View(activity).apply { setBackgroundColor(color) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, bytes.toFloat() / total)) }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(16)).apply { topMargin = dp(12); bottomMargin = dp(8) })
        parts.forEach { (label, bytes, color) -> page.addView(entry(label, size(bytes), color)); page.addView(line()) }

        page.addView(title("Downloaded files"))
        page.addView(text("These are the originals from Dexcom, CareLink and Strava. The app shows your history without them. It cannot make them again.", 15f))
        if (originals.isEmpty()) page.addView(text("There are none on this phone that the app can see.", 16f, Brand.TEXT).apply { setPadding(0, dp(10), 0, dp(10)) })
        originals.groupBy { it.kind }.toSortedMap().forEach { (kind, group) ->
            page.addView(entry("${kind.label} · ${count(group.size)}", size(group.sumOf { it.size })))
            val known = group.mapNotNull { verdicts[it.uri] }
            fun said(value: String, color: Int) = page.addView(text(value, 15f, color).apply { setPadding(0, 0, 0, dp(5)) })
            val whole = known.count { it.missing == 0 }; val lacking = known.filter { (it.missing ?: 0) > 0 }; val unsure = known.count { it.missing == null }; val open = group.size - known.size
            if (whole > 0) said("✓ ${count(whole)}: " + when (kind) {
                StoredFiles.Kind.DEXCOM -> "every reading and note the app reads is in the history"; StoredFiles.Kind.CARELINK -> "every pump entry the app reads is in the history"
                StoredFiles.Kind.STRAVA -> "the app keeps the same workout"; else -> "everything the app reads is in the history" }, Brand.GREEN)
            if (whole > 0 && kind == StoredFiles.Kind.CARELINK) said("That includes the pump's set ISF and ICR, basal rates and alarms, each with its date.", Brand.MUTED)
            if (lacking.isNotEmpty()) said("! ${count(lacking.size)}: " + if (kind == StoredFiles.Kind.STRAVA) "not in the app" else lacking.sumOf { it.missing ?: 0 }.let { if (it == 1) "1 row is not in the history" else "$it rows are not in the history" }, Brand.YELLOW)
            if (unsure > 0) said("? ${count(unsure)}: could not be compared", Brand.YELLOW)
            if (open > 0) said(if (open == group.size) "Not checked yet" else "${count(open)}: not checked yet", Brand.MUTED)
            page.addView(line())
        }
        if (originals.isNotEmpty()) {
            val check = button("Check the files now", true) { if (checking == null) check(items) }
            page.addView(check)
            val at = files.checkedAt()?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.getDefault())) }
            page.addView(text((if (at == null) "" else "Last checked $at. ") + "Checks run only when you tap.", 14f).apply { setPadding(0, dp(8), 0, 0) })
            checking = null; button = check
        }

        page.addView(title("Files the app made"))
        page.addView(text("Reports and exports. The app can make them again as long as the history is there.", 15f))
        if (made.isEmpty()) page.addView(text("None yet.", 16f, Brand.TEXT).apply { setPadding(0, dp(10), 0, dp(10)) })
        made.groupBy { it.kind }.toSortedMap().forEach { (kind, group) -> page.addView(entry("${kind.label} · ${count(group.size)}", size(group.sumOf { it.size }))); page.addView(line()) }
        if (items.isNotEmpty()) page.addView(button("Show the files, to delete them yourself", false) { FileList(activity, scope, files, items, verdicts) { look() }.dialog.show() })
        page.addView(text("The app never deletes a file by itself. A file you saved in a folder of your own is not counted here.", 14f).apply { setPadding(0, dp(8), 0, 0) })
    }

    private var button: TextView? = null
    private fun check(items: List<StoredFiles.Item>) {
        val label = button ?: return; checking = label; label.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        work = scope.launch {
            try {
                withContext(Dispatchers.IO) { files.check(items) { done, all -> ensureActive(); activity.runOnUiThread { label.text = if (done < all) "Checking ${done + 1} of $all…" else "Checking…" } } }
                checking = null; look()
            } catch (e: CancellationException) { checking = null; throw e }
            catch (e: Exception) { checking = null; look(e.message ?: "The files could not be checked.") }
        }
    }

    /** Each file with what is known of it. One tap asks, a second deletes that file only. */
    private class FileList(activity: Activity, private val scope: CoroutineScope, private val files: StoredFiles, private var items: List<StoredFiles.Item>,
        private val verdicts: Map<android.net.Uri, StoredFiles.Verdict>, private val changed: () -> Unit) : ReportPage(activity, "Files") {
        private val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        private val shown = mutableMapOf<StoredFiles.Kind, Int>()
        private var deleted = false
        init {
            body.addView(text("Largest first. A deleted file cannot be brought back.", 15f)); body.addView(list); draw()
            foot.addView(button("Back", false) { dialog.dismiss() }); dialog.setOnDismissListener { if (deleted) changed() }
        }
        private fun size(bytes: Long) = android.text.format.Formatter.formatShortFileSize(activity, bytes)
        private fun known(item: StoredFiles.Item): Pair<String, Int>? {
            if (!item.kind.original) return null
            val verdict = verdicts[item.uri] ?: return "Not checked yet" to Brand.MUTED
            return when (verdict.missing) {
                null -> "? Not compared: ${verdict.why}" to Brand.YELLOW
                0 -> "✓ In the history" to Brand.GREEN
                else -> (if (item.kind == StoredFiles.Kind.STRAVA) "! Not in the app" else "! ${verdict.missing} ${if (verdict.missing == 1) "row is" else "rows are"} not in the history; ${verdict.why}") to Brand.YELLOW
            }
        }
        private fun draw() {
            list.removeAllViews()
            if (items.isEmpty()) list.addView(text("No files are left.", 17f, Brand.TEXT).apply { setPadding(0, dp(16), 0, 0) })
            items.groupBy { it.kind }.toSortedMap().forEach { (kind, group) ->
                list.addView(text(kind.label, 20f, Brand.TEXT, bold = true).apply { setPadding(0, dp(20), 0, dp(4)) })
                val most = shown[kind] ?: 30
                group.sortedByDescending { it.size }.take(most).forEach { item ->
                    val state = known(item)
                    list.addView(row().apply {
                        gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(8))
                        addView(LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(text(item.name, 15f, Brand.TEXT))
                            addView(text("${size(item.size)} · ${Instant.ofEpochMilli(item.modified).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()))}", 14f))
                            state?.let { (words, color) -> addView(text(words, 14f, color)) }
                            if (!item.own) addView(text("Another app saved it: delete it in Android's Files app.", 14f))
                        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        if (item.own) addView(chip("Delete") { ask(item, state?.first) }.apply { background = frame(null, Brand.MUTED, 24); contentDescription = "Delete ${item.name}" },
                            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
                    })
                }
                if (group.size > most) list.addView(link("Show ${minOf(30, group.size - most)} more of ${group.size}") { shown[kind] = most + 30; draw() })
            }
        }
        private fun ask(item: StoredFiles.Item, state: String?) {
            val verdict = verdicts[item.uri]
            val warning = when {
                !item.kind.original -> "The app can make it again as long as the history is there."
                verdict == null -> "This file was not checked: the app does not know whether your history has everything in it."
                verdict.missing == 0 -> "Everything the app reads from it is in your history."
                else -> "${state.orEmpty().drop(2)}. What is only in this file would be gone."
            }
            AlertDialog.Builder(activity).setTitle("Delete this file?").setMessage("${item.name}\n\n$warning")
                .setPositiveButton("Delete") { _, _ ->
                    scope.launch {
                        val gone = withContext(Dispatchers.IO) { runCatching { files.delete(item) }.getOrDefault(false) }
                        if (gone) { deleted = true; items = items - item; draw(); android.widget.Toast.makeText(activity, "Deleted: ${item.name}", android.widget.Toast.LENGTH_LONG).show() }
                        else AlertDialog.Builder(activity).setMessage("Android did not delete the file. Try it in the Files app, under Download/GlucoPhone.").setPositiveButton("Close", null).show()
                    }
                }.setNegativeButton("Keep it", null).show()
        }
    }
}
