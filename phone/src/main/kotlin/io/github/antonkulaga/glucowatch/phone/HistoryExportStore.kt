package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.util.AtomicFile
import glucowatch.core.*
import glucowatch.core.link.LinkSource
import org.json.JSONObject
import java.time.LocalDate

/** A browser can evict the phone process. Keep only the active export in private, unbacked storage. */
class HistoryExportStore(context: Context) {
    /** [file] is read by whoever needs its rows, one at a time: all of a long export in memory at once can be too much. */
    data class NativeFile(val file: java.io.File, val order: HistoricalCsv.DateOrder, val index: Int)
    data class Saved(val window: ExportWindow, val pdf: Boolean, val createdAt: Long, val files: Map<ExportPortal, List<NativeFile>>,
        val includeActivities: Boolean = false, val eventWorkoutIds: List<String> = emptyList(), val csv: Boolean = true,
        val ranges:Map<ExportPortal,List<ExportDates>>?=null, val notes: String = "")
    private val folder = context.filesDir.resolve("pending-history-export")
    private var sessionId: String? = null
    /** The export begun or restored here; null without one. */
    val session: String? get() = sessionId
    private val metadata get() = folder.resolve("session.json")
    private val preferences = context.getSharedPreferences("export-date-format", Context.MODE_PRIVATE)
    private fun account(settings: PhoneSettings) = DebugDefaults.fingerprint(
        "${settings.configurationKey}|${settings.region}|${settings.username}|${settings.keyOf(LinkSource.CARELINK)}|${settings.carelinkCountry}")
    private fun write(file: java.io.File, bytes: ByteArray) {
        folder.mkdirs()
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try { output.write(bytes); atomic.finishWrite(output) }
        catch (e: Exception) { atomic.failWrite(output); throw e }
    }
    fun begin(window: ExportWindow, pdf: Boolean, settings: PhoneSettings, createdAt: Long,
              includeActivities: Boolean = false, eventWorkoutIds: List<String> = emptyList(), csv: Boolean = true) = synchronized(lock) {
        clear()
        sessionId = java.util.UUID.randomUUID().toString()
        val data = JSONObject().put("id", sessionId).put("account", account(settings)).put("person", settings.reportPerson).put("created", createdAt)
            .put("device", window.device.name).put("since", window.deviceSince.toString())
            .put("start", window.start.toString()).put("end", window.end.toString())
            .put("requestedStart", window.requestedStart.toString()).put("content", window.content.name)
            .put("incomplete", window.allowIncomplete).put("pdf", pdf).put("csv", csv).put("sources", JSONObject())
            .put("activities", includeActivities).put("workouts", org.json.JSONArray(eventWorkoutIds))
        write(metadata, data.toString().toByteArray(Charsets.UTF_8))
    }
    fun record(portal: ExportPortal, text: String, order: HistoricalCsv.DateOrder, index: Int = 0, notes: String = "") = synchronized(lock) {
        require(index in 0 until ExportWindow.MAX_DAYS)
        require(text.toByteArray(Charsets.UTF_8).size <= HistoricalCsv.MAX_BYTES)
        val data = JSONObject(metadata.readText())
        require(sessionId != null && data.getString("id") == sessionId) { "The export session changed. Start again." }
        val name = "${portal.name}-$index.csv"
        val sources = data.getJSONObject("sources")
        val entries = sources.optJSONArray(portal.name) ?: org.json.JSONArray().apply {
            if (sources.has(portal.name)) put(JSONObject().put("file", "${portal.name}.csv")
                .put("order", sources.getString(portal.name)).put("index", 0))
        }
        require((0 until entries.length()).none { entries.getJSONObject(it).getInt("index") == index }) { "This download interval is already saved." }
        write(folder.resolve(name), text.toByteArray(Charsets.UTF_8))
        entries.put(JSONObject().put("file", name).put("order", order.name).put("index", index))
        sources.put(portal.name, entries); data.put("notes", notes)
        write(metadata, data.toString().toByteArray(Charsets.UTF_8))
    }
    fun ranges(ranges:Map<ExportPortal,List<ExportDates>>,notes:String?=null) = synchronized(lock) {
        val data=JSONObject(metadata.readText())
        require(sessionId!=null&&data.getString("id")==sessionId){"The export session changed."}
        val saved=JSONObject()
        ExportPortal.entries.forEach {portal->saved.put(portal.name,org.json.JSONArray().apply {
            ranges[portal].orEmpty().forEach {put(JSONObject().put("start",it.start.toString()).put("end",it.end.toString()))}
        })}
        data.put("ranges",saved);notes?.let {data.put("notes",it)};write(metadata,data.toString().toByteArray(Charsets.UTF_8))
    }
    fun load(settings: PhoneSettings): Saved? = synchronized(lock) { runCatching {
        if (!metadata.isFile) return null
        val data = JSONObject(metadata.readText())
        require(data.getString("account") == account(settings))
        // An unfinished report is not finished under another CareLink login, nor under one that was saved only after it began.
        require(data.optString("person") == settings.reportPerson)
        require(System.currentTimeMillis() - data.getLong("created") in 0..86_400_000)
        val window = ExportWindow(LatestDevice.valueOf(data.getString("device")), LocalDate.parse(data.getString("since")),
            LocalDate.parse(data.getString("start")), LocalDate.parse(data.getString("end")),
            LocalDate.parse(data.getString("requestedStart")), ExportContent.valueOf(data.getString("content")), data.getBoolean("incomplete"))
        require(!window.start.isAfter(window.end) && java.time.temporal.ChronoUnit.DAYS.between(window.start,window.end) < ExportWindow.MAX_DAYS)
        sessionId = data.getString("id")
        val sources = data.getJSONObject("sources")
        val files = ExportPortal.entries.filter { sources.has(it.name) }.associateWith { portal ->
            val entries = sources.optJSONArray(portal.name) ?: org.json.JSONArray().put(JSONObject()
                .put("file", "${portal.name}.csv").put("order", sources.getString(portal.name)).put("index", 0))
            require(entries.length() in 1..ExportWindow.MAX_DAYS)
            (0 until entries.length()).map { i ->
                val entry = entries.getJSONObject(i); val index = entry.getInt("index")
                require(index in 0 until ExportWindow.MAX_DAYS)
                val name = entry.getString("file")
                require(name == "${portal.name}-$index.csv" || name == "${portal.name}.csv")
                val file = folder.resolve(name)
                require(file.length() in 1..HistoricalCsv.MAX_BYTES.toLong())
                NativeFile(file, HistoricalCsv.DateOrder.valueOf(entry.getString("order")), index)
            }.also { require(it.map { f -> f.index }.distinct().size == it.size) }
        }
        Saved(window, data.getBoolean("pdf"), data.getLong("created"), files,
            data.optBoolean("activities"), (data.optJSONArray("workouts")?.let { array -> (0 until array.length()).map { array.getString(it) } }
                ?: listOfNotNull(data.optString("workout").takeIf { it.isNotEmpty() })).also { ids ->
                    require(ids.size <= 50 && ids.distinct() == ids && ids.all { it.matches(Regex("[0-9a-f]{64}")) })
                }, data.optBoolean("csv", !data.getBoolean("pdf")),data.optJSONObject("ranges")?.let {ranges->
                    ExportPortal.entries.associateWith {portal->val a=ranges.getJSONArray(portal.name)
                        require(a.length()<=ExportWindow.MAX_DAYS)
                        (0 until a.length()).map {index->val item=a.getJSONObject(index)
                            ExportDates(LocalDate.parse(item.getString("start")),LocalDate.parse(item.getString("end"))).also {
                                require(it.start>=window.start&&it.end<=window.end&&it.start<=it.end)
                            }
                        }
                    }
                }, data.optString("notes"))
    }.getOrElse { if (it is OutOfMemoryError) throw it; clear(); null } }
    /** Set while the files are being made. Still set at a start, the app was ended in the middle: that try is not repeated by itself. */
    var making: Boolean
        get() = folder.resolve(MAKING).exists()
        set(on) { if (on) { folder.mkdirs(); folder.resolve(MAKING).writeText("") } else folder.resolve(MAKING).delete() }
    fun learnedOrder(settings: PhoneSettings): HistoricalCsv.DateOrder? = runCatching {
        HistoricalCsv.DateOrder.valueOf(preferences.getString(account(settings), "").orEmpty())
    }.getOrNull()
    fun learn(settings: PhoneSettings, order: HistoricalCsv.DateOrder) {
        preferences.edit().putString(account(settings), order.name).apply()
    }
    fun clear() = synchronized(lock) {
        sessionId = null; making = false
        (listOf("session.json", "CARELINK.csv", "CLARITY.csv") + ExportPortal.entries.flatMap { p -> (0 until ExportWindow.MAX_DAYS).map { "${p.name}-$it.csv" } }).forEach { name ->
            AtomicFile(folder.resolve(name)).delete()
        }
    }
    private companion object { val lock = Any(); const val MAKING = "making" }
}
