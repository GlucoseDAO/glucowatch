package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Shared query boundary for workouts and forecast checks; no chart-specific data store. */
internal class HealthHistoryRepository(private val context:Context) {
    fun account()=ExerciseHistoryStore(context).accountKey(PhoneSettingsStore(context).load())
    suspend fun rows(from:Long,until:Long,keep:(ExportRow)->Boolean={true}):List<ExportRow> = withContext(Dispatchers.IO) {
        val settings=PhoneSettingsStore(context).load()
        val key=PhoneTracks(context).owner(settings)
        withContext(Dispatchers.IO){PhoneTracks(context).syncManual()}
        // A day more on both sides, for the rows of files that belong to another hour ([HistoryClock]).
        val a=from-HistoryClock.DAY;val b=until+HistoryClock.DAY
        val rows=PhoneRepository(context).historyRows(a,b,keep)
        val manual=manualRows(a,b)
        check(account()==key){"Source changed while reading history."}
        val result=HistoryClock(context,from,until).place(PhoneTracks(context).healthRows(settings,rows+manual,a,b)).filter {it.timeMillis in from until until}
        check(account()==key){"Source changed while reading history."}
        result
    }
    private suspend fun manualRows(from:Long,until:Long):List<ExportRow> = withContext(Dispatchers.IO) {FoodLog(context).all().filter {it.timeMillis in from until until}.flatMap {entry->buildList {
            if(entry.carbs>0)add(ExportRow(entry.timeMillis,"phone_log",ExportRow.KIND_MEAL,carbsG=entry.carbs,detail="Entered on this phone"))
            if(entry.insulin>0)add(ExportRow(entry.timeMillis,"phone_log",if(entry.insulinKind==InsulinKind.BASAL)ExportRow.KIND_BASAL_DELIVERY else ExportRow.KIND_BOLUS,
                insulinU=entry.insulin,insulinKind=entry.insulinKind.name,detail="Entered on this phone"))
        }}}

    /** The rows of [rows], for a caller that reads them day by day: a month of them does not fit into the app's memory (Livia, 2026-12-31). */
    inner class Days internal constructor(private val settings:PhoneSettings,private val key:String,private val live:List<ExportRow>,private val manual:List<ExportRow>,private val clock:HistoryClock) {
        private val history=ExerciseHistoryStore(context).Days(settings)
        private val tracks=PhoneTracks(context)
        /** What was moved in the days read so far. */
        val placed get()=clock.placed
        /** The days beside the one that is read: the next is held whole, since it is read next, and of the one before only what can move or tells where to. */
        private val beside=HashMap<Pair<Long,Long>,List<ExportRow>>()
        private fun tells(row:ExportRow)=glucowatch.core.FileClock.readIn(row)!=null||row.kind==ExportRow.KIND_BOLUS||row.kind==ExportRow.KIND_GLUCOSE&&row.glucoseMgdl!=null
        suspend fun read(from:Long,until:Long,extra:List<ExportRow> = emptyList()):List<ExportRow> {
            val before=(from-HistoryClock.DAY) to from;val day=from to until;val after=until to until+HistoryClock.DAY
            val a=beside[before]?:stored(before.first,before.second,extra).filter(::tells)
            val rows=beside[day]?:stored(from,until,extra)
            val b=beside[after]?:stored(after.first,after.second,extra)
            beside.clear();beside[day]=rows.filter(::tells);beside[after]=b
            return withContext(Dispatchers.IO) {clock.place(a.filter(::tells)+rows+b.filter(::tells)).filter {it.timeMillis in from until until}}
        }
        /** [extra] are rows a person has just downloaded: they win over nothing and are added where they are missing. */
        private suspend fun stored(from:Long,until:Long,extra:List<ExportRow>):List<ExportRow> = withContext(Dispatchers.IO) {
            fun List<ExportRow>.now()=filter {it.timeMillis in from until until}
            val rows=tracks.healthRows(settings,ExportLog.prefer(history.load(from,until),live.now())+manual.now(),from,until)
            val more=extra.now()
            val all=if(more.isEmpty())rows else tracks.healthRows(settings,rows+more,from,until)
            check(account()==key){"Source changed while reading history."}
            all.now()
        }
    }
    suspend fun days(from:Long,until:Long):Days = withContext(Dispatchers.IO) {
        val settings=PhoneSettingsStore(context).load();val key=ExerciseHistoryStore(context).accountKey(settings)
        PhoneTracks(context).syncManual()
        val a=from-HistoryClock.DAY;val b=until+HistoryClock.DAY
        Days(settings,key,PhoneRepository(context).liveRows(settings,a,b),manualRows(a,b),HistoryClock(context,from,until))
    }
    /**
     * The ISF and ICR the Bolus Wizard recorded in this time, and nothing else of those days. Until 0.1.48 Analysis read every
     * row of half a year for them, on top of the month it shows. With the owner they were read for.
     */
    suspend fun wizardSettings(from:Long,until:Long):Pair<String,List<ExportRow>> = withContext(Dispatchers.IO) {
        val settings=PhoneSettingsStore(context).load();val key=ExerciseHistoryStore(context).accountKey(settings)
        val removed=PhoneTracks(context).store.refresh().tombstones
        val rows=ExerciseHistoryStore(context).load(settings,from,until,setOf("pumpIsfMgdlPerU","pumpIcrGPerU")) {
            (it.pumpIsfMgdlPerU!=null||it.pumpIcrGPerU!=null)&&removed.none {t->t.hides(key,"",it.timeMillis)}
        }
        check(account()==key){"Source changed while reading history."}
        key to rows.map {ExportRow(it.timeMillis,it.source,it.kind,pumpIsfMgdlPerU=it.pumpIsfMgdlPerU,pumpIcrGPerU=it.pumpIcrGPerU)}
    }
    fun glucose(rows:List<ExportRow>):List<GlucoseReading> =
        rows.sortedBy {if(it.source==ExportRow.SOURCE_CARELINK)1 else 0}.mapNotNull(ExportRow::toReading).distinctBy {it.timeMillis}.sortedBy {it.timeMillis}
    suspend fun comparison(saved:PredictionCheck):ForecastComparisonData = withContext(Dispatchers.IO) {
        val key=account();val unit=PhoneSettingsStore(context).load().unit
        val from=saved.originAt?:saved.savedAt
        val end=saved.prediction.points.maxOfOrNull {it.timeMillis}?:from+1
        var rows=if(saved.accountKey==key)rows(from-86_400_000L,end+1)else emptyList()
        val observedAt=System.currentTimeMillis()
        if(saved.accountKey==key&&PhoneSettingsStore(context).load().source==glucowatch.core.link.LinkSource.DEMO){
            rows+=DemoData.readings(observedAt,PhoneRepository.HISTORY_HOURS).filter {it.timeMillis in from..end}.map {ExportRow.fromReading(it,"demo")}
        }
        rows=rows.filter {it.timeMillis<=observedAt}
        val glucose=glucose(rows)
        check(account()==key){"Source changed while reading the forecast."}
        ForecastComparisonData(saved,rows,glucose,ForecastReviewer.review(saved,glucose,observedAt),unit,key)
    }
}

internal data class ForecastComparisonData(val check:PredictionCheck,val rows:List<ExportRow>,val glucose:List<GlucoseReading>,
    val review:ForecastReview,val unit:GlucoseUnit,val account:String)
