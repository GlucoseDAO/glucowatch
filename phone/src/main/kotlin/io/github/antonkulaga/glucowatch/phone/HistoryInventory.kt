package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.*
import java.time.*

internal data class HistoryInventory(val glucose:Long,val boluses:Long,val basalRates:Long,val basalDoses:Long,val carbs:Long,
    val first:Long?,val last:Long?,val days:Int,val bytes:Long,val workouts:Int,val forecastChecks:Int)

internal fun historyInventory(context:Context,progress:(String)->Unit={}):HistoryInventory {
    val settings=PhoneSettingsStore(context).load();val store=ExerciseHistoryStore(context);val key=store.accountKey(settings)
    val days=store.days(settings)
    var glucose=0L;var bolus=0L;var basal=0L;var doses=0L;var carbs=0L;var first:Long?=null;var last:Long?=null
    days.forEachIndexed {i,date->
        progress("Counting stored health history: ${i+1} / ${days.size} days")
        val from=date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val rows=store.load(settings,from,from+86_400_000)
        glucose+=rows.mapNotNull {it.toReading()?.timeMillis}.distinct().size
        bolus+=BolusLedger.allRecords(rows).size
        basal+=rows.count {it.basalRateUPerH!=null||it.kind==ExportRow.KIND_TEMP_BASAL}
        doses+=rows.count {it.kind==ExportRow.KIND_BASAL_DELIVERY&&it.insulinU!=null}
        carbs+=rows.filter {it.carbsG!=null}.distinctBy {it.timeMillis to it.carbsG}.size
        rows.minOfOrNull {it.timeMillis}?.let {first=minOf(first?:it,it)}
        rows.maxOfOrNull {it.timeMillis}?.let {last=maxOf(last?:it,it)}
    }
    check(store.accountKey(PhoneSettingsStore(context).load())==key){"Source changed during inventory."}
    val forecasts=PhoneTracks(context).store.refresh().segments.filter {it.spec.owner==key&&it.spec.signal==glucowatch.core.store.Forecasts.SIGNAL}
        .map {it.spec.member to it.spec.source.removePrefix(glucowatch.core.store.TrackStore.DERIVED)}.toSet()
    val legacy=PredictionChecks.load(context.filesDir.resolve(PredictionChecks.FILE_NAME)).filter {it.accountKey==key}
        .map {it.savedAt.toString() to it.prediction.modelId}.toSet()
    return HistoryInventory(glucose,bolus,basal,doses,carbs,first,last,days.size,store.bytes(settings),WorkoutStore(context).entries().size,(forecasts+legacy).size)
}
