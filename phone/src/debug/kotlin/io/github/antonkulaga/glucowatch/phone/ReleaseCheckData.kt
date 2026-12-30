package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import android.content.ContentUris
import android.provider.MediaStore
import glucowatch.core.*
import java.time.LocalDate
import java.time.ZoneOffset

/** Local deterministic QA, never packaged into release APKs. */
internal object ReleaseCheckData {
    fun verifyCollection(context: Context) {
        val settings = PhoneSettingsStore(context).load()
        val end = LocalDate.of(2026, 10, 19)
        val window = ExportWindow(LatestDevice.MINIMED_PUMP,end.minusDays(100),end.minusDays(89),end,end.minusDays(89),allowIncomplete=true)
        val collection = ExportCollection(window.content,window.device,window)
        val store = HistoryExportStore(context)
        store.begin(window,true,settings,System.currentTimeMillis(),csv=true)
        collection.ranges.getValue(ExportPortal.CARELINK).forEachIndexed { i, dates ->
            val text = "Date,Time,Bolus Volume Delivered (U)\n${dates.start},12:00:00,1.0\n${dates.end},12:00:00,2.0\n"
            store.record(ExportPortal.CARELINK,text,HistoricalCsv.DateOrder.DAY_FIRST,i)
            val resumed = HistoryExportStore(context).load(settings) ?: error("Missing saved session")
            check(resumed.csv && resumed.pdf && resumed.files.getValue(ExportPortal.CARELINK).size == i+1)
            check(resumed.files.getValue(ExportPortal.CARELINK).map {it.index} == (0..i).toList())
            check(resumed.files.getValue(ExportPortal.CARELINK).all { HistoricalCsv.parse(it.file.readText(),ExportPortal.CARELINK.source,ZoneOffset.UTC,it.order).isNotEmpty() })
        }
        store.clear()
        check(store.load(settings)==null)
    }
    fun verifyFolders(context: Context) {
        ReportFiles.ensureLayout(context)
        val folders=listOf(ReportFiles.raw(ExportPortal.CLARITY),ReportFiles.raw(ExportPortal.CARELINK),ReportFiles.STRAVA,ReportFiles.STRAVA_UNEDITED,ReportFiles.exports("application/pdf"),ReportFiles.exports("text/csv"))
        fun markers(folder: String): List<android.net.Uri> = context.contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads._ID),"relative_path = ? AND _display_name = ? AND owner_package_name = ?",
            arrayOf("Download/$folder/","README.txt",context.packageName),null)!!.use { c->buildList {while(c.moveToNext())add(ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI,c.getLong(0)))} }
        folders.forEach {check(markers(it).size==1)}
        ReportFiles.ensureLayout(context)
        folders.forEach {check(markers(it).size==1)}
        // Only our own folder note is deleted; original files and reports are untouched.
        context.contentResolver.delete(markers(folders.first()).single(),null,null)
        ReportFiles.ensureLayout(context)
        folders.forEach {check(markers(it).size==1)}
        val uri=ReportFiles.publish(context,"probe.txt","text/plain","directory probe".toByteArray(),"${ReportFiles.ROOT}/directory-check-${java.util.UUID.randomUUID()}/nested")
        check(context.contentResolver.openInputStream(uri)!!.use {it.readBytes().toString(Charsets.UTF_8)}=="directory probe")
        context.contentResolver.delete(uri,null,null)
    }
    fun fixture(): GlucoseReport {
        val zone=ZoneOffset.UTC;val day=LocalDate.of(2026,10,19)
        val start=day.atTime(6,0).toInstant(zone).toEpochMilli();val meal=start+8*InsulinResponse.HOUR
        val dayStart=day.atStartOfDay(zone).toInstant().toEpochMilli()
        val events=listOf(ExportRow(dayStart,ExportRow.SOURCE_CARELINK,ExportRow.KIND_REPORTED_BASAL,basalRateUPerH=1.0),
            ExportRow(dayStart+86_100_000,ExportRow.SOURCE_CARELINK,ExportRow.KIND_REPORTED_BASAL,basalRateUPerH=1.0),
            ExportRow(start,ExportRow.SOURCE_CARELINK,ExportRow.KIND_BOLUS,insulinU=2.0),
            ExportRow(meal,ExportRow.SOURCE_CARELINK,ExportRow.KIND_BOLUS,insulinU=6.0),
            ExportRow(meal,ExportRow.SOURCE_CARELINK,ExportRow.KIND_MEAL,carbsG=60.0),
            ExportRow(start,ExportRow.SOURCE_CARELINK,"pump_therapy_settings",pumpIsfMgdlPerU=55.0,pumpIcrGPerU=12.0))
        val readings=(-72..204).map { i->val t=start+i*300_000L
            val mgdl=if(t<meal)250-100*InsulinResponse.effect(i*5.0) else 150.0
            GlucoseReading(t,mgdl.toInt(),Trend.None) }
        val window=ExportWindow(LatestDevice.MINIMED_PUMP,day.minusDays(1),day,day,day,allowIncomplete=true)
        return GlucoseReport.build(readings,listOf(Treatment(start,insulin=2.0),Treatment(meal,insulin=6.0),Treatment(meal,carbs=60.0)),"Synthetic response fixture",zone,window=window,events=events).copy(pumpRecord=WHOLE)
    }
}

/** Made-up data has no file to come from: its record is unbroken by definition. */
internal val WHOLE=listOf(Long.MIN_VALUE..Long.MAX_VALUE)

class LiveAnalysisPreviewActivity : InsulinAnalysisActivity() {
    override fun owner() = ""
    override suspend fun olderSettings(now: Long) = "" to emptyList<ExportRow>()
    override suspend fun sample(now: Long, refresh: Boolean): Sample {
        // A record to look at on an emulator: export rows as JSON, put there by hand with adb.
        val file=getExternalFilesDir(null)?.resolve("analysis.json")
        if(file?.exists()==true) {
            val rows=ExportLog.decode(file.readText());val glucose=rows.mapNotNull(ExportRow::toReading)
            val record=DayCoverage.pumpRecord(rows,listOfNotNull(DayCoverage.fileSpan(rows.filter {it.source==ExportRow.SOURCE_CARELINK})));val response=InsulinResponse.analyse(rows,glucose,now,record);return Sample(response,glucose.maxOfOrNull {it.timeMillis},"Record from a file",null,rows,glucose,daily=daily(rows,response,now,record))
        }
        val f=ReleaseCheckData.fixture()
        return Sample(InsulinResponse.analyse(f.events,f.readings,record=WHOLE),f.readings.last().timeMillis,"Synthetic CGM and pump - not personal data",null,f.events,f.readings)
    }
}

/** Indexes the saved history as the app does when it stores a day: for a history put there by hand (adb). Extra "days". */
class IndexHistoryActivity : android.app.Activity() {
    override fun onCreate(state: android.os.Bundle?) {
        super.onCreate(state)
        val days=intent.getIntExtra("days",30);val now=System.currentTimeMillis()
        Thread {
            val done=runCatching {PhoneTracks(this).prepare(PhoneSettingsStore(this).load(),now-days*86_400_000L,now)}
            android.util.Log.i("IndexHistory","done ${done.exceptionOrNull()?:"ok"}")
        }.start()
    }
}

/**
 * The account behind the history changes while the Analysis page stays on screen, as when a paired watch takes the CareLink sign-in over.
 * Made-up settings and a made-up record; no login. The first account's refresh and its older settings answer late, after the change, and
 * the second account's answers wait until they are let go. Each line of the log (tag OwnerCheck) says what of the first account is shown.
 */
class AnalysisOwnerCheckActivity : InsulinAnalysisActivity() {
    private val first = "made-up-account"
    private val released = kotlinx.coroutines.CompletableDeferred<Unit>()
    private val fixture by lazy { ReleaseCheckData.fixture() }
    private fun log(text: String) { android.util.Log.i("OwnerCheck", text) }
    private fun save(account: String) = PhoneSettingsStore(this).let { it.save(it.load().copy(source = glucowatch.core.link.LinkSource.CARELINK, demoChosen = false, carelinkAccount = account)) }

    override fun onCreate(state: android.os.Bundle?) { save(first); super.onCreate(state); Thread(::check).start() }

    private suspend fun answer(late: Boolean): String {
        val of = owner(); val ofFirst = PhoneSettingsStore(this).load().carelinkAccount == first
        if (!ofFirst) released.await()
        // Not cancelled with the page's own work: the worst case of an old answer.
        else if (late) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { kotlinx.coroutines.delay(20_000); log("a late answer of the first account") }
        return of
    }
    override suspend fun sample(now: Long, refresh: Boolean): Sample {
        val ofFirst = PhoneSettingsStore(this).load().carelinkAccount == first; val of = answer(refresh)
        if (!ofFirst) return Sample(InsulinResponse.analyse(emptyList(), emptyList(), now), null, "Made-up second account", owner = of)
        // The fixture's day, moved to yesterday.
        val move = (now - fixture.readings.last().timeMillis) / 86_400_000L * 86_400_000L
        // The pump's ratios set for every hour, so the page shows one beside each point.
        val set = (0..23).map { ExportRow(now - it * 3_600_000L, ExportRow.SOURCE_CARELINK, "pump_therapy_settings", pumpIsfMgdlPerU = 55.0, pumpIcrGPerU = 12.0) }
        val rows = (fixture.events.map { it.copy(timeMillis = it.timeMillis + move) } + set).sortedBy { it.timeMillis }; val readings = fixture.readings.map { it.copy(timeMillis = it.timeMillis + move) }
        return Sample(InsulinResponse.analyse(rows, readings, now, WHOLE), readings.last().timeMillis, "Made-up first account", null, rows, readings, of)
    }
    override suspend fun olderSettings(now: Long) = answer(true) to emptyList<ExportRow>()

    private fun shown(): String {
        val out = java.util.concurrent.FutureTask { buildList {
            fun walk(v: android.view.View) { if (v is android.widget.TextView) add(v.text.toString()); if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i)) }
            walk(window.decorView)
        } }
        runOnUiThread(out); return out.get().joinToString(" | ")
    }
    private fun check() {
        fun ofFirst(text: String) = listOf("reading the sensor and pump now", "ISF: ", "ICR: ", "Set in the pump for this hour", "Observed insulin response").filter { it in text && "$it no point" !in text }
        Thread.sleep(8_000); var text = shown(); var good = ofFirst(text).size == 5; log("first account shown: ${ofFirst(text)}")
        // From a worker thread, as the link service saves it.
        save(""); val at = System.currentTimeMillis()
        for (wait in listOf(150L, 1_000L, 5_000L, 15_000L, 30_000L, 45_000L)) {
            Thread.sleep((at + wait - System.currentTimeMillis()).coerceAtLeast(0)); text = shown(); if (ofFirst(text).isNotEmpty()) good = false
            log("$wait ms after the change, second account's answers held back; of the first: ${ofFirst(text).ifEmpty { "nothing" }}; status: ${text.contains("Reading saved history")}")
        }
        released.complete(Unit); Thread.sleep(3_000); text = shown(); val second = "Made-up second account" in text; if (!second || "Set in the pump for this hour" in text) good = false
        log("let go: second account shown: $second"); log(if (good) "PASS" else "FAIL: $text")
    }
}
