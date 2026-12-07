package glucowatch.core

/** Values are the user's saved rules, in mg/dL. No trigger thresholds are supplied by this engine. */
enum class PredictiveKind { LOW, FALL, HIGH, RISE }

data class PredictiveRule(val kind: PredictiveKind, val enabled: Boolean = true,
    val windowMinutes: Int? = null, val threshold: Double? = null,
    val change: Double? = null, val periodMinutes: Int? = null, val limitStart: Boolean = false) {
    val complete: Boolean get() {
        fun positive(v:Double?)=v!=null&&v.isFinite()&&v>0
        val window=windowMinutes?:return false
        if(window !in 1..1440)return false
        return when(kind){
            PredictiveKind.LOW,PredictiveKind.HIGH->positive(threshold)
            else->positive(change)&&periodMinutes!=null&&periodMinutes in 1..window&&(!limitStart||positive(threshold))
        }
    }
}

data class PredictiveEvent(val kind: PredictiveKind, val eventAt: Long, val value: Double, val startsAt: Long? = null)

object PredictiveRules {
    fun evaluate(latest: GlucoseReading?, prediction: Prediction?, rules: List<PredictiveRule>, now: Long): List<PredictiveEvent> {
        val reading=latest?:return emptyList()
        if(now-reading.timeMillis !in -120_000L..GlucoseHistory.FRESH_MS)return emptyList()
        val points=prediction?.points.orEmpty().filter {it.timeMillis>reading.timeMillis&&it.mgdl.isFinite()&&it.mgdl>0}
            .distinctBy {it.timeMillis}.sortedBy {it.timeMillis}
        if(points.isEmpty())return emptyList()
        return rules.filter {it.enabled&&it.complete}.sortedBy {it.kind.ordinal}.mapNotNull {rule->
            val end=reading.timeMillis+rule.windowMinutes!!*60_000L
            val available=points.filter {it.timeMillis<=end}
            if(rule.kind==PredictiveKind.LOW||rule.kind==PredictiveKind.HIGH){
                available.firstOrNull {it.timeMillis>now&&if(rule.kind==PredictiveKind.LOW)it.mgdl<rule.threshold!! else it.mgdl>rule.threshold!!}
                    ?.let {PredictiveEvent(rule.kind,it.timeMillis,it.mgdl)}
            }else{
                val track=listOf(PredictedPoint(reading.timeMillis,reading.mgdl.toDouble()))+available
                fun valueAt(t:Long):Double? {
                    track.firstOrNull {it.timeMillis==t}?.let {return it.mgdl}
                    val b=track.indexOfFirst {it.timeMillis>t};if(b<=0)return null
                    val a=track[b-1];val next=track[b]
                    if(next.timeMillis-a.timeMillis>GlucoseHistory.GAP_MS)return null
                    return a.mgdl+(next.mgdl-a.mgdl)*(t-a.timeMillis).toDouble()/(next.timeMillis-a.timeMillis)
                }
                track.firstNotNullOfOrNull {a->
                    val t=a.timeMillis+rule.periodMinutes!!*60_000L
                    val b=if(t>now&&t<=end)valueAt(t)else null
                    val falling=rule.kind==PredictiveKind.FALL
                    val allowed= !rule.limitStart || if(falling)a.mgdl<=rule.threshold!! else a.mgdl>=rule.threshold!!
                    if(b!=null&&allowed&&(if(falling)a.mgdl-b else b-a.mgdl)>=rule.change!!)
                        PredictiveEvent(rule.kind,t,b,a.timeMillis)else null
                }
            }
        }
    }
}
