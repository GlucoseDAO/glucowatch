package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.*
import glucowatch.core.link.LinkSource
import glucowatch.core.store.*

/** Forecast tracks are durable; the old forty-check file remains a compatibility index, not the history limit. */
internal class PhonePredictionArchive(private val context:Context){
    private val tracks=PhoneTracks(context)
    private val legacy get()=context.filesDir.resolve(PredictionChecks.FILE_NAME)
    fun save(state:PhoneState,prediction:Prediction,now:Long=System.currentTimeMillis()):PredictionCheck? {
        val settings=state.settings;val owner=tracks.owner(settings)
        check(tracks.owner(PhoneSettingsStore(context).load())==owner){"Source changed before recording the forecast."}
        val revision=if(settings.predictorId==OnnxPredictor.ID)PhoneModelStore(context).contentRevision()?:"not recorded" else "builtin:${settings.predictorId}:${BuildConfig.VERSION_NAME}"
        val sequence=tracks.store.refresh().sequence
        if(settings.source!=LinkSource.DEMO)Forecasts.save(tracks.store,owner,Forecast(prediction.modelId,revision,now,sequence,
            prediction.points.map {it.timeMillis}.toLongArray(),prediction.points.map {it.mgdl}.toDoubleArray(),state.latest?.timeMillis,state.latest?.mgdl)) {
                tracks.owner(PhoneSettingsStore(context).load())==owner
            }
        return PredictionChecks.record(legacy,prediction,now,owner,state.latest)?.copy(modelRevision=revision,readSequence=sequence)
    }
    fun load(limit:Int=40,before:Long=Long.MAX_VALUE,at:Long?=null):List<PredictionCheck> {
        val settings=PhoneSettingsStore(context).load();val owner=tracks.owner(settings)
        val previous=PredictionChecks.load(legacy).filter {it.accountKey==null||it.accountKey==owner}
        if(settings.source==LinkSource.DEMO)return previous.filter {it.savedAt<before&&(at==null||it.savedAt==at)}.takeLast(limit)
        var generation=tracks.store.refresh()
        val known=generation.segments.filter {it.spec.owner==owner&&it.spec.signal==Forecasts.SIGNAL}
            .map {it.spec.source.removePrefix(TrackStore.DERIVED) to it.spec.member}.toSet()
        previous.filter {saved->saved.accountKey==owner&&(saved.prediction.modelId to saved.savedAt.toString()) !in known&&generation.tombstones.none {t->
            t.owner==owner&&saved.prediction.points.any {it.timeMillis in t.from until t.until}
        }}.forEach {saved->
            Forecasts.save(tracks.store,owner,Forecast(saved.prediction.modelId,"not recorded (legacy)",saved.savedAt,0,
                saved.prediction.points.map {it.timeMillis}.toLongArray(),saved.prediction.points.map {it.mgdl}.toDoubleArray(),saved.originAt,saved.originMgdl)){
                tracks.owner(PhoneSettingsStore(context).load())==owner
            }
        }
        generation=tracks.store.refresh()
        val times=generation.segments.filter {it.spec.owner==owner&&it.spec.signal==Forecasts.SIGNAL}.mapNotNull {it.spec.member.toLongOrNull()}
            .filter {it<before&&(at==null||it==at)}.distinct().sortedDescending().take(limit)
        val archived=if(times.isEmpty())emptyList()else Forecasts.load(tracks.store,generation,owner,times.min(),times.max()+1).map {f->
            PredictionCheck(f.madeAt,Prediction(f.model,f.times.indices.map {PredictedPoint(f.times[it],f.values[it])}),owner,f.originAt,f.originMgdl,f.modelCommit,f.readSequence)
        }
        check(tracks.owner(PhoneSettingsStore(context).load())==owner){"Source changed while reading forecasts."}
        return (archived+previous.filter {it.accountKey==null&&it.savedAt<before&&(at==null||it.savedAt==at)})
            .distinctBy {it.savedAt to it.prediction.modelId}.sortedBy {it.savedAt}.takeLast(limit)
    }
}
