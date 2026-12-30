package io.github.antonkulaga.glucowatch.phone

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import glucowatch.core.*
import kotlinx.coroutines.*
import java.time.ZoneId
import kotlin.coroutines.resume

/** Recover existing provider originals only after the user explicitly links them to this profile. */
internal object SavedHealthArchive {
    data class Source(val uri: Uri, val name: String)
    fun list(context: Context): List<Source> {
        val result=linkedMapOf<String,Source>()
        val paths=ExportPortal.entries.map { "${Environment.DIRECTORY_DOWNLOADS}/${ReportFiles.raw(it)}/" }
        context.contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads._ID,MediaStore.Downloads.DISPLAY_NAME),
            "${MediaStore.Downloads.OWNER_PACKAGE_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} IN (?, ?) AND ${MediaStore.Downloads.IS_PENDING} = 0",
            arrayOf(context.packageName,paths[0],paths[1]),"${MediaStore.Downloads.DATE_MODIFIED} DESC")?.use { cursor ->
            while(cursor.moveToNext()) {
                val name=cursor.getString(1).orEmpty()
                if(!name.endsWith(".csv",true)||name.startsWith("synthetic-"))continue
                val uri=ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI,cursor.getLong(0))
                result[uri.toString()]=Source(uri,name)
            }
        }
        // Existing SAF permission can also reach files retained across reinstall/update.
        runCatching { ExportDownloadFolder(context).csvFiles(0) }.getOrDefault(emptyList()).forEach { file ->
            val name=context.contentResolver.query(file.uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use { if(it.moveToFirst())it.getString(0)else null }?:return@forEach
            val key=runCatching {MediaStore.getMediaUri(context,file.uri)?.toString()}.getOrNull()?:file.uri.toString()
            if(!name.startsWith("synthetic-"))result.putIfAbsent(key,Source(file.uri,name))
        }
        return result.values.toList()
    }
    suspend fun order(activity: Activity, raw: String, name: String = "CSV"): HistoricalCsv.DateOrder = HistoricalCsv.inferDateOrder(raw)
        ?: suspendCancellableCoroutine { continuation ->
            val dialog=AlertDialog.Builder(activity).setTitle("Dates in $name")
                .setItems(arrayOf("Day / month / year","Month / day / year")){_,i->continuation.resume(if(i==0)HistoricalCsv.DateOrder.DAY_FIRST else HistoricalCsv.DateOrder.MONTH_FIRST)}
                .setOnCancelListener {continuation.cancel()}.show()
            continuation.invokeOnCancellation {dialog.dismiss()}
        }
    fun importRaw(context: Context, raw: String, settings: PhoneSettings, zone: ZoneId, order: HistoricalCsv.DateOrder): Int {
        val source=HistoricalCsv.source(raw)
        val rows=HistoricalCsv.parse(raw,source,zone,order)
        require(rows.isNotEmpty()) { "No usable sensor or pump events in this file." }
        val portal=ExportPortal.entries.first {it.source==source}
        check(ExerciseHistoryStore(context).accountKey(PhoneSettingsStore(context).load())==ExerciseHistoryStore(context).accountKey(settings)) {"Source changed during import."}
        ReportFiles.archiveCsv(context,portal,raw.toByteArray(Charsets.UTF_8),order=order)
        ExerciseHistoryStore(context).save(rows,settings)
        StoredDays(context).added(settings,portal,rows)
        HistoryImports.added()
        return rows.size
    }
    private suspend fun same(activity: Activity, settings: PhoneSettings, zone: ZoneId): Boolean =
        suspendCancellableCoroutine<Boolean> { continuation ->
            val dialog=AlertDialog.Builder(activity).setTitle("Link history to this profile?")
                .setMessage("Use files for the same person as ${settings.sourceLabel}. Their dates will be interpreted in ${zone.id}. This reuses the saved originals and does not download data or change live glucose readings.")
                .setPositiveButton("Link and load"){_,_->continuation.resume(true)}.setNegativeButton("Cancel"){_,_->continuation.resume(false)}
                .setOnCancelListener {continuation.cancel()}.show()
            continuation.invokeOnCancellation {dialog.dismiss()}
        }
    /** One file that the person chose, from any folder. */
    suspend fun pick(activity: Activity, uri: Uri, zone: ZoneId): Int {
        val settings=PhoneSettingsStore(activity).load()
        val raw=withContext(Dispatchers.IO){activity.contentResolver.openInputStream(uri)?.use {StravaArchive.bounded(it,HistoricalCsv.MAX_BYTES).toString(Charsets.UTF_8)}?:error("Could not read this file.")}
        withContext(Dispatchers.Default){runCatching{HistoricalCsv.source(raw)}.getOrNull()}?:error("This is neither a Dexcom Clarity nor a CareLink CSV file.")
        if(!same(activity,settings,zone))return 0
        val order=order(activity,raw)
        return withContext(Dispatchers.IO){importRaw(activity,raw,settings,zone,order)}.also {ExportDiagnostics.event(activity,"chosen_file_added",stage="$it rows")}
    }
    suspend fun recover(activity: Activity, zone: ZoneId): Int {
        val settings=PhoneSettingsStore(activity).load()
        val files=withContext(Dispatchers.IO){list(activity)}
        require(files.isNotEmpty()) {"No saved provider CSVs are accessible. In Workouts → Import, select your GlucoPhone/Raw folder or choose the saved CSV directly."}
        val selected=BooleanArray(files.size)
        val choices=suspendCancellableCoroutine<List<Source>> { continuation ->
            val dialog=AlertDialog.Builder(activity).setTitle("Use saved glucose / pump files")
                .setMultiChoiceItems(files.map {it.name}.toTypedArray(),selected){_,i,on->selected[i]=on}
                .setPositiveButton("Use selected files"){_,_->continuation.resume(files.filterIndexed {i,_->selected[i]})}
                .setNegativeButton("Cancel"){_,_->continuation.cancel()}.setOnCancelListener {continuation.cancel()}.show()
            continuation.invokeOnCancellation {dialog.dismiss()}
        }
        require(choices.isNotEmpty()) {"Choose at least one saved file."}
        val confirmed=same(activity,settings,zone)
        if(!confirmed)return 0
        var count=0
        for(file in choices){
            val raw=withContext(Dispatchers.IO){activity.contentResolver.openInputStream(file.uri)?.let {StravaArchive.bounded(it,HistoricalCsv.MAX_BYTES).toString(Charsets.UTF_8)}?:error("Cannot read ${file.name}")}
            val order=order(activity,raw,file.name)
            count+=withContext(Dispatchers.IO){importRaw(activity,raw,settings,zone,order)}
        }
        return count
    }
}
