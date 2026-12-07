package glucowatch.alerts

import android.app.*
import android.content.*
import android.media.*
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import glucowatch.core.*
import java.io.File
import java.nio.*

class AlarmFileProvider:FileProvider()

/** Android owns final channel policy. Carry user mute/importance/vibration choices across style edits. */
object AlarmChannels {
    const val GROUP="predictive_alarms"
    fun channel(context:Context,pattern:AlarmPattern,s:AlarmDeliverySettings):NotificationChannel {
        val manager=context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannelGroup(NotificationChannelGroup(GROUP,"Predictive alarms"))
        val prefs=context.getSharedPreferences("predictive-alarm-channels",Context.MODE_PRIVATE)
        val key="channel.${pattern.key}"
        val hash=Workout.digest(s.toString().toByteArray()).take(16)
        val id="predictive_${pattern.key}_$hash"
        manager.getNotificationChannel(id)?.let {grantSound(context,it.sound);prefs.edit().putString(key,id).apply();return it}
        val old=prefs.getString(key,null)?.let(manager::getNotificationChannel)
        val attributes=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        val desired=when {
            !s.sound->null
            s.tone==AlarmSound.CUSTOM->s.customUri?.let(Uri::parse)?:RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            s.tone==AlarmSound.SYSTEM->s.systemUri?.let(Uri::parse)?:RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            else->sound(context,s,hash)
        }
        val chosenSound=if(old!=null&&Build.VERSION.SDK_INT>=30&&old.hasUserSetSound())old.sound else desired
        val timings=vibration(s)
        val expected=prefs.getString("$key.vibration",null)
        val changedVibration=old!=null&&expected!=null&&("${old.shouldVibrate()}:"+old.vibrationPattern?.joinToString(",").orEmpty()!=expected)
        val result=NotificationChannel(id,pattern.title,old?.importance?:NotificationManager.IMPORTANCE_HIGH).apply {
            group=GROUP;description="Forecast-based warning using your saved ${pattern.title.lowercase()} rule"
            lockscreenVisibility=Notification.VISIBILITY_PRIVATE
            setSound(chosenSound,attributes)
            if(changedVibration){enableVibration(old!!.shouldVibrate());vibrationPattern=old.vibrationPattern}
            else {enableVibration(s.vibration);if(s.vibration)vibrationPattern=timings}
        }
        manager.createNotificationChannel(result)
        grantSound(context,result.sound)
        val managed=prefs.getStringSet("managed",emptySet()).orEmpty()+id
        prefs.edit().putString(key,id).putStringSet("managed",managed).putString("$key.vibration","${s.vibration}:"+if(s.vibration)timings.joinToString(",")else "").apply()
        val keep=prefs.all.filterKeys {it.startsWith("channel.")&&!it.endsWith(".vibration")}.values.filterIsInstance<String>().toSet()+manager.activeNotifications.map {it.notification.channelId}
        manager.notificationChannels.filter {it.id in managed&&it.id !in keep}.forEach {manager.deleteNotificationChannel(it.id)}
        prefs.edit().putStringSet("managed",managed.intersect(keep)).apply()
        val sounds=manager.notificationChannels.mapNotNull {it.sound?.takeIf {uri->uri.authority==context.packageName+".alarm-audio"}?.lastPathSegment}.toSet()
        context.filesDir.resolve("alarm-audio").listFiles().orEmpty().filter {it.name.endsWith(".wav")&&it.name !in sounds}.forEach {it.delete()}
        return manager.getNotificationChannel(id)
    }
    fun allowed(context:Context,channel:NotificationChannel):Boolean {
        val m=context.getSystemService(NotificationManager::class.java)
        return m.areNotificationsEnabled()&&channel.importance!=NotificationManager.IMPORTANCE_NONE&&
            (m.getNotificationChannelGroup(GROUP)?.isBlocked!=true)&&
            (Build.VERSION.SDK_INT<33||context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
    private fun vibration(s:AlarmDeliverySettings):LongArray {
        if(s.vibrateEverySeconds==0)return s.pattern.timings
        val unit=s.pattern.timings;val length=unit.sum();val values=mutableListOf<Long>()
        var time=0L
        while(time<s.durationSeconds*1000L){
            if(values.isEmpty())values+=unit.toList()else {values+=maxOf(1,s.vibrateEverySeconds*1000L-length);values+=unit.drop(1)}
            time+=maxOf(length,s.vibrateEverySeconds*1000L)
        }
        return values.toLongArray()
    }
    /** URI grants may disappear after a restart even though the channel survives. */
    private fun grantSound(context:Context,uri:Uri?){
        if(uri?.scheme!="content")return
        listOf("android","com.android.systemui").forEach {runCatching {context.grantUriPermission(it,uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}}
    }
    private fun sound(context:Context,s:AlarmDeliverySettings,hash:String):Uri {
        val folder=context.filesDir.resolve("alarm-audio").apply {mkdirs()}
        val file=File(folder,"$hash.wav")
        if(!file.isFile){
            val clip=AlarmDeliveryPreview(context).wave(s.tone).readBytes().drop(44).toByteArray()
            val count=s.durationSeconds*16000;val pcm=ByteArray(count*2)
            val source=ByteBuffer.wrap(clip).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val samples=ShortArray(source.remaining()).also {source.get(it)}
            val step=if(s.beepEverySeconds==0)count+1 else maxOf(samples.size,s.beepEverySeconds*16000)
            val out=ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
            for(i in 0 until count){
                val index=i%step
                val fade=if(s.fadeSeconds==0)1.0 else (.2+.8*i/(s.fadeSeconds*16000.0)).coerceAtMost(1.0)
                out.putShort(if(index<samples.size)(samples[index]*s.volume/100.0*fade).toInt().toShort()else 0)
            }
            val header=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(36+pcm.size).put("WAVEfmt ".toByteArray()).putInt(16)
                .putShort(1.toShort()).putShort(1.toShort()).putInt(16000).putInt(32000).putShort(2.toShort()).putShort(16.toShort())
                .put("data".toByteArray()).putInt(pcm.size).array()
            val temp=File(folder,"$hash.tmp");temp.outputStream().use {it.write(header);it.write(pcm)}
            check(temp.renameTo(file)){"Could not save alarm sound"}
        }
        return FileProvider.getUriForFile(context,context.packageName+".alarm-audio",file)
    }
}
