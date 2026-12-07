package glucowatch.alerts

import android.content.Context
import glucowatch.core.*

/** Reads the existing saved setup. Missing numbers stay missing; there are no default thresholds. */
class PredictiveAlarmPreferences(context:Context) {
    val prefs=context.getSharedPreferences("predictive-alarm-draft",Context.MODE_PRIVATE)
    val enabled get()=prefs.getBoolean("enabled",true)
    private fun number(key:String,fallback:String?=null)=
        (prefs.getString(key,null)?:fallback?.let {prefs.getString(it,null)})?.toDoubleOrNull()?.takeIf {it.isFinite()&&it>0}
    val rules get()=AlarmPattern.entries.map {pattern->
        val key=pattern.key
        val period=number(key+"Period")?.takeIf {it%1==0.0&&it<=1440}?.toInt()
        PredictiveRule(PredictiveKind.valueOf(pattern.name),prefs.getBoolean(key,pattern!=AlarmPattern.RISE),
            number(key+"LookAhead","lookAhead")?.takeIf {it%1==0.0&&it<=1440}?.toInt(),number(key+"Threshold"),
            number(key+"Change")?:if(pattern==AlarmPattern.FALL&&period!=null)number("fallRate")?.times(period)else null,
            period,prefs.getBoolean(key+"StartLimited",prefs.contains(key+"Threshold")))
    }
    val requested get()=enabled&&rules.any {it.enabled&&it.complete}
    val horizon get()=rules.filter {it.enabled&&it.complete}.maxOfOrNull {it.windowMinutes!!}?:0
}
