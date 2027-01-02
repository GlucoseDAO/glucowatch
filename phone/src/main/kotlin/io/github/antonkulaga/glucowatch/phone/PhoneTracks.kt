package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.*
import glucowatch.core.store.*
import java.time.*
import java.util.concurrent.ConcurrentHashMap

/** Phone boundary for the core store. Raw provider/workout originals retain their richer native fields. */
internal class PhoneTracks(private val context: Context) {
    data class Inventory(val signal:String,val source:String,val body:Boolean,val rows:Long,val bytes:Long,val from:Long,val until:Long,val unavailable:Int)
    val folder get() = context.filesDir.resolve("tracks")
    val store: TrackStore get() = stores.computeIfAbsent(folder.absolutePath) { TrackStore.open(folder.toPath()) }
    fun owner(settings: PhoneSettings) = ExerciseHistoryStore(context).accountKey(settings)
    fun owners(settings: PhoneSettings) = setOf(owner(settings), BODY)
    fun inventory(settings:PhoneSettings):List<Inventory> {
        syncManual()
        val generation=store.refresh()
        return generation.segments.filter {it.spec.owner in owners(settings)&&it.spec.kind==Kind.ROWS}
            .groupBy {Triple(it.spec.signal,it.spec.source,it.spec.owner==BODY)}.map { (key,segments) ->
                Inventory(key.first,key.second,key.third,segments.sumOf {it.rows},segments.sumOf {it.bytes},
                    segments.minOf {it.from},segments.maxOf {it.until},segments.count {it.file in generation.unavailable})
            }.sortedWith(compareBy({it.body},{it.signal},{it.source}))
    }
    private fun guard(settings: PhoneSettings) = owner(settings) == owner(PhoneSettingsStore(context).load())

    /** The sources that keep rows of [signal] for this account or the body, sorted, so a reader can keep each apart. */
    fun sourcesOf(settings:PhoneSettings,signal:String):List<String> =
        store.refresh().segments.filter {it.spec.owner in owners(settings)&&it.spec.signal==signal&&it.spec.kind==Kind.ROWS&&it.rows>0}
            .map {it.spec.source}.distinct().sorted()

    /** One source/day is replaceable; unchanged observations retain their original arrival times. The days of [rows] become visible together. */
    fun indexHealthDays(rows: List<ExportRow>, settings: PhoneSettings, arrived: Long = System.currentTimeMillis()) {
        check(guard(settings)) { "Source changed while storing tracks." }
        val days=rows.groupBy { Instant.ofEpochMilli(it.timeMillis).atZone(ZoneOffset.UTC).toLocalDate() }
        if(days.isEmpty())return
        fun LocalDate.start()=atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        // One look at the store and one commit for all the days given. Only this owner's files of those days are gone through for each signal.
        val generation=store.refresh();val first=days.keys.min().start();val last=days.keys.max().plusDays(1).start()
        val previous=StoreTracks(store,generation.copy(segments=generation.segments.filter {it.spec.owner==owner(settings)&&it.until>=first&&it.from<last}),setOf(owner(settings)))
        TrackImports(store).members(owner(settings),days.flatMap { (day, values) ->
            HealthTracks.provider(values,arrived).map { (source, tracks) ->
                val restored=tracks.map { track ->
                    val known=previous.read(track.signal,day.start(),day.plusDays(1).start(),source=source).rows.associateBy {it.recordId}
                    ImportedTrack(track.signal,track.rows.map { original ->
                        val row=if(arrived==Long.MIN_VALUE)original.copy(arrived=original.time)else original
                        known[row.recordId]?.takeIf { old -> old.copy(arrived=row.arrived)==row }?:row
                    })
                }
                val input=Workout.digest(tracks.sortedBy {it.signal}.joinToString("\n") {t->t.signal+":"+t.rows.sortedWith(compareBy({it.time},{it.recordId})).joinToString {it.copy(arrived=0).toString()}}.toByteArray(Charsets.UTF_8))
                TrackImports.Member(source,"health-$day",input,"health-$day",restored)
            }
        }) {guard(settings)}
    }

    fun indexWorkout(entry: WorkoutStore.Entry, workout: Workout) {
        TrackImports(store).member(BODY,WORKOUT,entry.id,entry.digest,"workout-${entry.id}",HealthTracks.workout(workout,System.currentTimeMillis()))
    }

    /**
     * Every meal and dose logged on the phone, with all its fields, mirrored into the store. Nothing here expires
     * (D19): an entry leaves the store only when the person removes it from the log. The photo stays a file in
     * the log's folder; the store keeps its name.
     */
    fun syncManual() = synchronized(FoodLog.lock) {
        val log=FoodLog(context)
        while(true){
            val entries=log.all();val guard={log.all()==entries}
            try {
                val imports=TrackImports(store)
                // The store is looked at once for the whole log. Asking it per entry replays its commits and checks
                // every stored file each time, which grew with both the log and the history (issue #51).
                val kept=store.refresh().segments.filter {it.spec.owner==BODY&&it.spec.source=="phone_log"}
                    .groupBy({it.spec.member},{it.spec.input}).toMutableMap()
                entries.forEach {entry->
                    val rows=buildList {
                        if(entry.carbs>0)add(ImportedTrack("carbs",listOf(TrackRow(entry.timeMillis,entry.timeMillis,entry.carbs,recordId=entry.timeMillis.toString()))))
                        if(entry.insulin>0)add(ImportedTrack(if(entry.insulinKind==InsulinKind.BASAL)"long_acting"else"bolus",
                            listOf(TrackRow(entry.timeMillis,entry.timeMillis,entry.insulin,recordId=entry.timeMillis.toString()))))
                        fun amount(signal:String,value:Double?){ if(value!=null&&value.isFinite())add(ImportedTrack(signal,listOf(TrackRow(entry.timeMillis,entry.timeMillis,value,recordId=entry.timeMillis.toString())))) }
                        amount("fat",entry.fat);amount("protein",entry.protein);amount("meal_weight",entry.mass);amount("energy",entry.kcal)
                        // What the numbers came from and the person's own words: 1 when a model's estimate began them.
                        if(entry.isMeal||entry.note.isNotEmpty())add(ImportedTrack("meal",listOf(TrackRow(entry.timeMillis,entry.timeMillis,
                            if(entry.estimated)1.0 else 0.0,label=entry.note.ifEmpty{null},recordId=entry.timeMillis.toString()))))
                        // The person's comment on how the meal went: theirs alone, kept beside the note and never read by a model.
                        if(entry.comment.isNotEmpty())add(ImportedTrack("meal_comment",listOf(TrackRow(entry.timeMillis,entry.timeMillis,label=entry.comment,recordId=entry.timeMillis.toString()))))
                        entry.photo?.let{add(ImportedTrack("meal_photo",listOf(TrackRow(entry.timeMillis,entry.timeMillis,label=it,recordId=entry.timeMillis.toString()))))}
                    }
                    val input=Workout.digest(rows.joinToString {it.signal+it.rows.toString()}.toByteArray(Charsets.UTF_8))
                    val member=entry.timeMillis.toString()
                    // Out of the map once looked at: a second entry of the same time is compared with the store as it then is.
                    if(kept.remove(member)?.all {it==input}!=true)imports.member(BODY,"phone_log",member,input,"phone-log",rows,guard)
                }
                break
            }catch(e:StoreConflict){if(guard())throw e}
        }
    }

    /** When heart rate was measured and the offset from UTC its record was written in, where Health Connect gave one. */
    fun offsets(from:Long,until:Long):List<Pair<Long,Int>> {
        val generation=store.refresh()
        return generation.segments.filter {it.spec.owner==BODY&&it.spec.signal=="heartrate"&&it.spec.source.startsWith("health_connect:")}.map {it.spec.source}.distinct().flatMap {source->
            StoreTracks(store,generation,setOf(BODY)).read("heartrate",from,until,source=source).rows.mapNotNull {row->row.offsetMinutes?.let {row.time to it}}}
    }

    /** One Health Connect record's samples, as [heartRecords] takes them. */
    class HeartRecord(val source:String,val id:String,val rows:List<TrackRow>,val covered:List<Span>)

    private fun heartInput(rows:List<TrackRow>)=Workout.digest(rows.joinToString {it.copy(arrived=0).toString()}.toByteArray(Charsets.UTF_8))

    /**
     * A page of Health Connect records. Home reads the last hours again every few minutes, and nearly every record
     * of such a page is kept already: the store is looked at once for the page, and a record kept from the same
     * samples is passed over before any of its old rows are read (the same test [TrackImports.member] ends on).
     * Until 0.1.38 each record looked the store up twice and read its old rows, changed or not. [records] is taken
     * one at a time, so the caller's sequence can stop between two records (a cancelled read).
     */
    fun heartRecords(records:Sequence<HeartRecord>) {
        // Read at the first record. A key leaves it as soon as that record is written here, so a second record of
        // the same source and id in one page is compared with the store as it then is, not as it was.
        var kept:MutableMap<Pair<String,String>,List<String>>?=null
        records.forEach {record->
            val index=kept?:store.refresh().segments.filter {it.spec.owner==BODY&&it.spec.member.isNotEmpty()}
                .groupBy({it.spec.source to it.spec.member},{it.spec.input}).toMutableMap().also {kept=it}
            val input=heartInput(record.rows)
            val key=record.source to record.id
            val older=index[key]
            if(older!=null&&older.all {it==input})return@forEach
            index.remove(key)
            heartRecord(record.source,record.id,record.rows,record.covered)
        }
    }

    fun heartRecord(source:String,id:String,rows:List<TrackRow>,covered:List<Span>) {
        val input=heartInput(rows)
        val from=minOf(rows.minOfOrNull {it.time}?:Long.MAX_VALUE,covered.minOfOrNull {it.from}?:Long.MAX_VALUE)
        val until=maxOf(rows.maxOfOrNull {it.time+1}?:Long.MIN_VALUE,covered.maxOfOrNull {it.until}?:Long.MIN_VALUE)
        val known=if(from<until)StoreTracks(store,store.refresh(),setOf(BODY)).read("heartrate",from,until,source=source).rows.associateBy {it.recordId}else emptyMap()
        val kept=rows.map {row->known[row.recordId]?.takeIf {it.copy(arrived=row.arrived)==row}?:row}
        TrackImports(store).member(BODY,source,id,input,"health-connect-$id",listOf(ImportedTrack("heartrate",kept,covered)))
    }

    /**
     * Body rows of one member of [source], replaced as a whole when it comes again with another [input]. Beat
     * intervals have no other way into the store yet; the debug build's synthetic nights come through here.
     * True when it wrote, false when the member was kept already from the same input.
     */
    fun keepBodyRows(source:String,member:String,input:String,tracks:List<ImportedTrack>):Boolean =
        TrackImports(store).member(BODY,source,member,input,source,tracks)

    /**
     * Heart rate by the minute. [live] keeps only what Health Connect or the paired watch measured: a trial sends
     * only that, never an import (a Samsung Health export, a workout file) or the debug build's nights.
     */
    fun heartSamples(from:Long,until:Long,live:Boolean=false):List<HeartSample> {
        val settings=PhoneSettingsStore(context).load()
        val tracks=source(settings,from,until)
        val asOf=System.currentTimeMillis()
        val sources=if(live)sourcesOf(settings,"heartrate").filter(glucowatch.core.hrv.BodySources::live) else listOf(null)
        // A week at a time, cut at whole minutes: 90 days hold 130,000 rows or more, and only the minutes are kept.
        val cuts=listOf(from)+generateSequence((Math.floorDiv(from,WEEK)+1)*WEEK) {it+WEEK}.takeWhile {it<until}+until
        return cuts.zipWithNext().flatMap {(a,b)->
            val parts=sources.map {tracks.read("heartrate",a,b,asOf,it)}
            val unavailable=Span.merge(parts.flatMap {it.unavailable})
            // A row that began before this week was read with the week before.
            parts.flatMap {it.rows}.filter {r->(a==from||r.time>=a)&&unavailable.none {r.time in it.from until it.until}}.groupBy {it.time/60_000L}
                .mapNotNull { (minute,rows)->rows.mapNotNull {it.value}.takeIf {it.isNotEmpty()}?.average()?.let {HeartSample(minute*60_000L,it.toInt())} }
        }.sortedBy {it.timeMillis}
    }

    /** Heart rate variability and resting heart rate kept from the watch, Health Connect and imports, for a report; one night's beats at a time. */
    fun bodyRows(from:Long,until:Long,zone:java.time.ZoneId=java.time.ZoneId.systemDefault()):List<ExportRow> {
        val settings=PhoneSettingsStore(context).load();val asOf=System.currentTimeMillis()
        val clock=glucowatch.core.hrv.NightClock()
        val tracks=source(settings,from-DAY,until+DAY)
        fun ready(kind:String)=sourcesOf(settings,kind).flatMap {src->
            glucowatch.core.BodyRows.ready(kind,src,tracks.read(kind,from,until,asOf,src).rows.mapNotNull {r->r.value?.let {r.time to it}})}
        // A Samsung export brings its own ready values beside its beats: only the watch's beats are worked out here.
        val beats=sourcesOf(settings,"beat_interval").filter {it==glucowatch.core.hrv.BodySources.WATCH||it==glucowatch.core.hrv.BodySources.DEBUG}.flatMap {src->
            val first=Instant.ofEpochMilli(from).atZone(zone).toLocalDate();val last=Instant.ofEpochMilli(until-1).atZone(zone).toLocalDate().plusDays(1)
            generateSequence(first) {it.plusDays(1)}.takeWhile {it<=last}.flatMap {morning->
                val night=tracks.read("beat_interval",clock.from(morning,zone),clock.until(morning,zone),asOf,src).rows.mapNotNull {r->r.value?.let {glucowatch.core.hrv.Beat(r.time,it)}}
                glucowatch.core.BodyRows.beats(src,night,morning,zone,clock)}.filter {it.timeMillis in from until until}.toList()}
        return ready(glucowatch.core.BodyRows.HRV)+ready(glucowatch.core.BodyRows.RESTING)+beats
    }

    /** Existing files stay intact. The small index makes repeated discovery a no-op per unchanged member. */
    fun prepare(settings: PhoneSettings, from: Long, until: Long, progress:(String)->Unit = {}) {
        syncManual()
        val history=ExerciseHistoryStore(context)
        history.days(settings).filter { day ->
            val start=day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();start<until&&start+DAY>from
        }.forEach {day->
            check(guard(settings)) {"Source changed while indexing saved history."}
            progress("Reading saved health history: $day")
            val start=day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val rows=history.load(settings,start,start+DAY)
            indexHealthDays(rows,settings,Long.MIN_VALUE)
        }
        val indexed=store.refresh().segments.filter {it.spec.owner==BODY&&it.spec.source==WORKOUT}.groupBy {it.spec.member}
        val workouts=WorkoutStore(context)
        workouts.catalog().filter {it.overlaps(from,until)}.forEach { entry ->
            progress("Reading saved activity: ${entry.name}")
            if(indexed[entry.id].orEmpty().none {it.spec.input==entry.digest})indexWorkout(entry,workouts.load(entry.id))
        }
        check(guard(settings)) {"Source changed while indexing saved history."}
    }

    fun source(settings: PhoneSettings, from: Long, until: Long): TrackSource {
        val generation=store.refresh()
        val primary=StoreTracks(store,generation,owners(settings))
        val history=ExerciseHistoryStore(context)
        // Only for a signal the pump or the sensor gives, and only its rows: a report's heart rate, steps and night values each loaded
        // every pump row of the month here, 270,000 on Livia's phone, and that is where it ran out of memory (2026-12-31).
        val raw by lazy {history.load(settings,from,until) {HealthTracks.signal(it)!=null}}
        val workouts=WorkoutStore(context)
        val activities=workouts.catalog().filter {it.overlaps(from,until)}.map {workouts.load(it.id)}
        val legacy=LegacyTracks({a,b->raw.filter {it.timeMillis in a until b}}, {a,b->activities.filter {it.startMillis<b&&it.endMillis>=a}})
        val stored=(generation.segments.filter {it.spec.owner in owners(settings)}.map {it.spec.source}+WORKOUT).distinct()
        val all by lazy {(stored+raw.map {it.source}).distinct()}
        return object:TrackSource {
            override fun read(signal:String,from:Long,until:Long,asOf:Long,source:String?):TrackRead {
                val parts=(source?.let(::listOf)?:if(signal in LegacyTracks.ROW_SIGNALS)all else stored).map {src->
                    val fresh=primary.read(signal,from,until,asOf,src)
                    val old=legacy.read(signal,from,until,asOf,src)
                    val existing=fresh.rows.map {it.time}.toSet()
                    val owner=if(src==WORKOUT||src.startsWith("health_connect:"))BODY else owner(settings)
                    val fallback=old.rows.filter {it.time !in existing&&fresh.unavailable.none {gap->it.time in gap.from until gap.until}&&
                        generation.tombstones.none {t->t.hides(owner,signal,it.time)}}
                    TrackRead((fresh.rows+fallback).sortedBy {it.time},fresh.covered,fresh.unavailable)
                }
                return TrackRead(parts.flatMap {it.rows}.sortedBy {it.time},Span.merge(parts.flatMap {it.covered}),Span.merge(parts.flatMap {it.unavailable}))
            }
        }
    }

    /** Rich original metadata survives; committed numeric corrections replace observations at the same source/time. */
    fun healthRows(settings:PhoneSettings,raw:List<ExportRow>,from:Long,until:Long):List<ExportRow> {
        val result=healthRowsOf(owner(settings),raw,from,until)
        check(guard(settings)) {"Source changed while reading tracks."}
        return result
    }
    /** [rows] without what the person deleted from the history [owner]. */
    internal fun without(rows:List<ExportRow>,owner:String):List<ExportRow> {
        val removed=store.refresh().tombstones
        return rows.filter {row->removed.none {it.hides(owner,HealthTracks.signal(row).orEmpty(),row.timeMillis)}}
    }
    internal fun healthRowsOf(owner:String,raw:List<ExportRow>,from:Long,until:Long):List<ExportRow> {
        val owners=setOf(owner,BODY)
        val generation=store.refresh();val tracks=StoreTracks(store,generation,owners)
        // Every row keeps its place, and is found by source, kind and time: until 0.1.38 each stored time went through
        // the whole list several times, which on two weeks of pump history kept Analysis on its first line for minutes.
        class Slot(val row:ExportRow){var live=true}
        val order=ArrayList<Slot>()
        val byTime=HashMap<Triple<String,String,Long>,MutableList<Slot>>()
        val byKind=HashMap<Pair<String,String>,MutableList<Slot>>()
        fun add(row:ExportRow){
            val slot=Slot(row);order+=slot
            byTime.getOrPut(Triple(row.source,row.kind,row.timeMillis)){ArrayList()}+=slot
            byKind.getOrPut(row.source to row.kind){ArrayList()}+=slot
        }
        fun take(source:String,kind:String,time:Long,remove:Boolean):List<ExportRow> {
            val slots=byTime[Triple(source,kind,time)]?.filter {it.live}.orEmpty()
            if(remove)slots.forEach {it.live=false}
            return slots.map {it.row}
        }
        raw.forEach {row->
            if(generation.tombstones.none {it.hides(if(row.source=="phone_log")BODY else owner,HealthTracks.signal(row).orEmpty(),row.timeMillis)})add(row)
        }
        val mappings=mapOf("glucose" to ExportRow.KIND_GLUCOSE,"basal" to ExportRow.KIND_REPORTED_BASAL,
            "temp_basal" to ExportRow.KIND_TEMP_BASAL,
            "bolus" to ExportRow.KIND_BOLUS,"carbs" to ExportRow.KIND_MEAL,"basal_delivered" to ExportRow.KIND_BASAL_DELIVERY,
            "long_acting" to ExportRow.KIND_BASAL_DELIVERY)
        generation.segments.filter {it.spec.owner in owners&&it.spec.signal in mappings}.map {it.spec.source}.distinct().forEach {src->
            mappings.forEach { (signal,kind) ->
                val read=tracks.read(signal,from,until,source=src)
                read.unavailable.forEach {gap->byKind[src to kind]?.forEach {if(it.row.timeMillis in gap.from until gap.until)it.live=false}}
                read.rows.groupBy {it.time}.forEach { (time,rows) ->
                    // A scheduled rate and a temporary basal of the same minute are separate records (issue #41).
                    val temps=if(signal=="basal")take(src,ExportRow.KIND_TEMP_BASAL,time,remove=false)else emptyList()
                    val originals=take(src,kind,time,remove=true)
                    HealthTracks.restore(signal,kind,time,src,originals,rows,temps).forEach(::add)
                }
            }
        }
        val result=order.filter {it.live}.map {it.row}
        return result.distinctRows().sortedBy {it.timeMillis}
    }

    /**
     * One result of a model in Any model (D19): each named number a phone model returned, or the text an online
     * model answered, kept for good under the model's id. The photo or words it was given are not kept here.
     */
    fun keepModelResult(model:String,at:Long,values:List<Pair<String,Double>> = emptyList(),text:String?=null,details:String?=null) {
        ModelResults.keep(store,model,at,values,text,details)
    }

    companion object {
        const val BODY="body"
        const val WORKOUT="workout"
        const val DAY=86_400_000L
        private const val WEEK=7*86_400_000L
        private val stores=ConcurrentHashMap<String,TrackStore>()
    }
}
