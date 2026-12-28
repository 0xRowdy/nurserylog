package dev.nurserylog.app.alerts

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.ui.graphics.toArgb
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dev.nurserylog.app.MainActivity
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.LightPalette
import dev.nurserylog.core.Alert
import java.util.concurrent.TimeUnit

/** The kinds of alerts that people can turn off one by one in Android's Settings. */
enum class AlertChannel(val label: String, internal val importance: Int) {
    feed("Feed reminders", NotificationManager.IMPORTANCE_HIGH),
    diaper("Diaper reminders", NotificationManager.IMPORTANCE_HIGH),
    family("Family updates", NotificationManager.IMPORTANCE_DEFAULT),
}

internal val Alert.channel
    get() = when (this) {
        Alert.feed, Alert.test -> AlertChannel.feed
        Alert.diaper -> AlertChannel.diaper
        Alert.update -> AlertChannel.family
    }

/** What [Alerts] needs from Android. Tests use one they can control. */
interface AlertPlatform {
    /** Android's permission to show notifications at all. */
    val isAllowed: Boolean
    fun isOn(channel: AlertChannel): Boolean

    /** False when Android won't show it. */
    fun post(alert: Alert): Boolean
    fun isShown(alert: Alert, since: Long): Boolean
    fun clear()

    /** Alarms come on time. Otherwise Android may hold them back to save battery. */
    val isExact: Boolean

    /** Wakes the app for [alert], instead of at the time that was set before. */
    fun wake(alert: Alert, at: Long)
    fun cancel(alert: Alert)

    /** Turns the periodic background refresh on or off. */
    fun refresh(on: Boolean)
}

class AndroidAlertPlatform(private val context: Context) : AlertPlatform {
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private var refreshing: Boolean? = null

    init {
        notifications.createNotificationChannels(AlertChannel.entries.map { NotificationChannel(it.name, it.label, it.importance) })
    }

    override val isAllowed get() = notifications.areNotificationsEnabled()

    override fun isOn(channel: AlertChannel) =
        notifications.getNotificationChannel(channel.name)?.importance != NotificationManager.IMPORTANCE_NONE

    override fun post(alert: Alert): Boolean {
        if (!isAllowed || !isOn(alert.channel)) return false
        val open = Intent(context, MainActivity::class.java).setAction(MainActivity.OPEN_TODAY)
        notifications.notify(
            alert.name, 0,
            Notification.Builder(context, alert.channel.name)
                .setSmallIcon(R.drawable.alert)
                .setColor(LightPalette.accent.toArgb())
                .setContentTitle("NurseryLog")
                .setContentText(alert.text)
                .setCategory(if (alert == Alert.update) Notification.CATEGORY_STATUS else Notification.CATEGORY_REMINDER)
                .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true)
                .build(),
        )
        return true
    }

    override fun isShown(alert: Alert, since: Long) =
        notifications.activeNotifications.any { it.tag == alert.name && it.postTime >= since }

    override fun clear() = notifications.cancelAll()

    /** After Android 11 only an app with unrestricted battery use may set exact alarms without a permission. */
    override val isExact get() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

    @SuppressLint("MissingPermission") // See isExact.
    override fun wake(alert: Alert, at: Long) =
        if (isExact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(alert))
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(alert))

    override fun cancel(alert: Alert) = alarms.cancel(alarm(alert))

    private fun alarm(alert: Alert) = PendingIntent.getBroadcast(
        context, 0, Intent(context, AlarmReceiver::class.java).setAction(alert.name), PendingIntent.FLAG_IMMUTABLE,
    )

    override fun refresh(on: Boolean) {
        if (on == refreshing) return
        val work = WorkManager.getInstance(context)
        if (on) work.enqueueUniquePeriodicWork(
            REFRESH, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES).build(),
        ) else work.cancelUniqueWork(REFRESH)
        refreshing = on
    }

    private companion object {
        const val REFRESH = "refresh"
    }
}
