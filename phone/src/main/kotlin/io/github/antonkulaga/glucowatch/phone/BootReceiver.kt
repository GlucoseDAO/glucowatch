package io.github.antonkulaga.glucowatch.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** After a reboot or an update, listens for the watch again if one is paired, and for the G6 notification if that is the source. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) { PhoneZones.note(context, changed = true); return }
        LinkService.update(context)
        DexcomNotificationService.rebind(context)
        PhoneAlertReceiver.schedule(context)
        TrialRounds.schedule(context, fromBoot = true)
    }
}
