package glucowatch.alerts

import android.app.*
import android.content.*
import android.os.*
import androidx.core.app.NotificationCompat
import glucowatch.core.*
import java.time.*
import java.time.format.DateTimeFormatter

/** Evaluates only fresh selected-model output. Delivery, acknowledgement and snooze are device-local. */
/** Whether this is the phone app, whose warnings a paired watch also shows (forwarded by the watch's companion app). */
object AlertBridge { fun onPhone(context:Context)=context.packageName.contains(".phone") }

object PredictiveAlarmMonitor {
    const val ID=37
    private fun runtime(c:Context)=c.getSharedPreferences("predictive-alarm-runtime",Context.MODE_PRIVATE)
    fun status(c:Context,message:String){runtime(c).edit().putString("status",message).putLong("evaluated",System.currentTimeMillis()).apply()}
    fun cancel(c:Context,message:String){c.getSystemService(NotificationManager::class.java).cancel(ID);c.stopService(Intent(c,PredictiveAlarmService::class.java));status(c,message)}
    @Synchronized fun evaluate(context:Context,account:String,modelSelected:Boolean,demo:Boolean,readings:List<GlucoseReading>,prediction:Prediction?,icon:Int,destination:Class<out Activity>){
        val prefs=PredictiveAlarmPreferences(context);val p=runtime(context);val manager=context.getSystemService(NotificationManager::class.java)
        val key=DebugDefaults.fingerprint(account)
        if(p.getString("account",null)!=key){cancel(context,"Source changed.");p.edit().clear().putString("account",key).apply()}
        val blocked=when {
            !prefs.enabled->"Off: predictive alarms disabled."
            demo->"Inactive: demo data never triggers live alarms."
            !modelSelected->"Inactive: no selected model is available."
            !prefs.requested->"Inactive: no complete enabled rules. Set values and forecast windows in Alarms."
            readings.lastOrNull()==null->"Waiting for live glucose."
            System.currentTimeMillis()-readings.last().timeMillis !in -120_000L..GlucoseHistory.FRESH_MS->"Waiting: glucose is stale or its timestamp is invalid."
            prediction==null->"Waiting: the selected model has no available forecast. No fallback model is used."
            else->null
        }
        if(blocked!=null){
            if(!prefs.enabled||!modelSelected||demo)p.edit().remove("episode").remove("ack").remove("sent").remove("snooze").remove("reminders").apply()
            cancel(context,blocked);return
        }
        val now=System.currentTimeMillis();val matches=PredictiveRules.evaluate(readings.lastOrNull(),prediction,prefs.rules,now)
        val event=matches.firstOrNull()
        if(event==null){p.edit().remove("episode").remove("ack").remove("snooze").remove("sent").remove("reminders").apply();cancel(context,"Monitoring: no saved rule matches the available forecast.");return}
        val pattern=AlarmPattern.valueOf(event.kind.name)
        val rule=prefs.rules.first {it.kind==event.kind}
        val episode=pattern.key+":"+prediction!!.modelId+":"+DebugDefaults.fingerprint(rule.toString())
        if(p.getString("episode",null)!=episode){
            context.stopService(Intent(context,PredictiveAlarmService::class.java))
            p.edit().putString("episode",episode).remove("ack").remove("snooze").remove("sent").remove("reminders").apply()
        }
        val style=AlarmDeliveryPreferences(context,pattern).load()
        if(p.getBoolean("ack",false)){status(context,"Acknowledged: ${pattern.title}. Waiting for this condition to clear.");return}
        if(p.getLong("snooze",0)>now){status(context,"Snoozed: ${pattern.title}.");return}
        val sent=p.getLong("sent",0)
        val snoozed=p.contains("snooze")
        if(sent>0&&!snoozed){
            if(style.repeatMinutes==0){status(context,"Delivered: ${pattern.title}; no extra reminders selected.");return}
            if(style.reminderLimit>0&&p.getInt("reminders",0)>=style.reminderLimit){status(context,"Reminder limit reached for ${pattern.title}.");return}
            if(now-sent<style.repeatMinutes*60_000L){status(context,"Waiting for the next ${pattern.title.lowercase()} reminder.");return}
        }
        val channel=try {AlarmChannels.channel(context,pattern,style)}catch(e:Exception){status(context,"Sound setup failed. Choose an accessible sound again (${e.javaClass.simpleName}).");return}
        if(!AlarmChannels.allowed(context,channel)){cancel(context,"Blocked: predictive notifications or this notification channel are disabled.");return}
        val clock=DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
        val message="${prediction.modelId}: ${event.value.toInt()} mg/dL predicted at ${clock.format(Instant.ofEpochMilli(event.eventAt))}. ${if(event.startsAt!=null)"Predicted change over the saved time span."else"Crosses your saved threshold."}"
        p.edit().putString("pattern",pattern.key).putString("channel",channel.id).putString("title",pattern.title).putString("message",message)
            .putInt("icon",icon).putString("destination",destination.name).putLong("reading",readings.last().timeMillis)
            .putLong("validUntil",readings.last().timeMillis+GlucoseHistory.FRESH_MS).putLong("sent",now).remove("snooze")
            .putInt("reminders",if(sent>0)p.getInt("reminders",0)+1 else 0).apply()
        if(!style.sound&&!style.vibration){post(context,false);status(context,"Matched ${pattern.title}; sound and vibration are off.");return}
        if(manager.currentInterruptionFilter!=NotificationManager.INTERRUPTION_FILTER_ALL){post(context,false);status(context,"Delivered ${pattern.title}; Do Not Disturb / channel policy controls sound.");return}
        try {
            context.startForegroundService(Intent(context,PredictiveAlarmService::class.java))
            status(context,"Triggered ${pattern.title} with the selected model.")
        }catch(_:RuntimeException){post(context,false);status(context,"Delivered ${pattern.title} through its Android channel; extended background playback was restricted.")}
    }
    fun notification(context:Context,silent:Boolean):Notification {
        val p=runtime(context)
        val target=Intent().setClassName(context,p.getString("destination","").orEmpty())
        val open=PendingIntent.getActivity(context,ID,target,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun action(name:String):PendingIntent {
            val episode=p.getString("episode","");val account=p.getString("account","")
            return PendingIntent.getBroadcast(context,(name+episode+account).hashCode(),Intent(context,PredictiveAlarmAction::class.java).setAction(name)
                .putExtra("episode",episode).putExtra("account",account),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        return NotificationCompat.Builder(context,p.getString("channel","").orEmpty()).setSmallIcon(p.getInt("icon",android.R.drawable.ic_lock_idle_alarm))
            .setContentTitle(p.getString("title","Predictive alarm")).setContentText(p.getString("message",""))
            .setStyle(NotificationCompat.BigTextStyle().bigText(p.getString("message",""))).setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setLocalOnly(!AlertBridge.onPhone(context)).setContentIntent(open).setDeleteIntent(action("ack"))
            .addAction(NotificationCompat.Action.Builder(0,"Acknowledge",action("ack")).build())
            .addAction(NotificationCompat.Action.Builder(0,"Snooze",action("snooze")).build()).setSilent(silent).setOnlyAlertOnce(silent).build()
    }
    fun post(context:Context,silent:Boolean){runCatching {context.getSystemService(NotificationManager::class.java).notify(ID,notification(context,silent))}}
}

class PredictiveAlarmAction:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        val p=context.getSharedPreferences("predictive-alarm-runtime",Context.MODE_PRIVATE)
        if(intent.getStringExtra("episode")!=p.getString("episode",null)||intent.getStringExtra("account")!=p.getString("account",null))return
        val pattern=AlarmPattern.fromKey(p.getString("pattern",null))?:return
        if(intent.action=="snooze")p.edit().putLong("snooze",System.currentTimeMillis()+AlarmDeliveryPreferences(context,pattern).load().snoozeMinutes*60_000L).apply()
        else p.edit().putBoolean("ack",true).apply()
        PredictiveAlarmMonitor.cancel(context,if(intent.action=="snooze")"Snoozed by user."else"Acknowledged by user.")
    }
}

class PredictiveAlarmService:Service(){
    private var player:AlarmDeliveryPreview?=null
    private val handler=Handler(Looper.getMainLooper())
    override fun onBind(intent:Intent?)=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        val p=getSharedPreferences("predictive-alarm-runtime",MODE_PRIVATE)
        val pattern=AlarmPattern.fromKey(p.getString("pattern",null))
        if(pattern==null||!PredictiveAlarmPreferences(this).requested||p.getBoolean("ack",false)||p.getLong("validUntil",0)<System.currentTimeMillis()) {stopSelf();return START_NOT_STICKY}
        try {startForeground(PredictiveAlarmMonitor.ID,PredictiveAlarmMonitor.notification(this,true))}
        catch(_:RuntimeException){PredictiveAlarmMonitor.post(this,false);stopSelf();return START_NOT_STICKY}
        val manager=getSystemService(NotificationManager::class.java)
        val channel=manager.getNotificationChannel(p.getString("channel",""))
        if(channel==null||!AlarmChannels.allowed(this,channel)){stopSelf();return START_NOT_STICKY}
        val style=AlarmDeliveryPreferences(this,pattern).load().let {it.copy(sound=it.sound&&channel.sound!=null&&channel.importance>=NotificationManager.IMPORTANCE_DEFAULT,
            vibration=it.vibration&&channel.shouldVibrate())}
        player?.stop();player=AlarmDeliveryPreview(this)
        player!!.deliver(style){message->
            if(message.startsWith("Could not")||message.contains("unavailable")){
                PredictiveAlarmMonitor.post(this,false)
                PredictiveAlarmMonitor.status(this,"Playback unavailable; Android notification channel used. $message")
            }
        }
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({stopForeground(STOP_FOREGROUND_DETACH);stopSelf()},style.durationSeconds*1000L+250)
        return START_NOT_STICKY
    }
    override fun onDestroy(){player?.stop();handler.removeCallbacksAndMessages(null);super.onDestroy()}
}
