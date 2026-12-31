package dev.nurserylog.app.alerts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.nurserylog.app.NurseryLogApplication
import dev.nurserylog.core.Alert

/** Wakes up for a reminder, and after a restart or an app update, which end every alarm. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val alerts = (context.applicationContext as NurseryLogApplication).alerts
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> alerts.restore()
            else -> Alert.entries.find { it.name == intent.action }?.let(alerts::deliver)
        }
    }
}
