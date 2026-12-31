package dev.nurserylog.app.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/** This app's page in Android's Settings, with its permissions and battery use. */
fun Context.openAppSettings() =
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

/** Where one [channel] of this app's notifications is turned on or off. */
fun Context.openChannelSettings(channel: String) = startActivity(
    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, channel),
)

fun Context.openNotificationSettings() =
    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
