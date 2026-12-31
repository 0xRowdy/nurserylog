package dev.nurserylog.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.icu.text.DateFormat
import android.icu.util.TimeZone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.nurserylog.core.DateFormats
import java.time.ZoneId
import java.util.Date

/** Dates and times in the phone's language, zone and 12 or 24-hour setting. `formats.zone` is the zone for core. */
val LocalFormats = staticCompositionLocalOf<DateFormats> { error("Provide LocalFormats") }

/** Follows the phone across time zones, also when that happens in the background. */
@Composable
fun rememberFormats(): DateFormats {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    fun read() = ZoneId.systemDefault() to if (android.text.format.DateFormat.is24HourFormat(context)) "Hm" else "hm"
    var settings by remember(context) { mutableStateOf(read()) }
    LifecycleStartEffect(context) {
        settings = read()
        val changes = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                settings = read()
            }
        }
        context.registerReceiver(changes, IntentFilter(Intent.ACTION_TIMEZONE_CHANGED))
        onStopOrDispose { context.unregisterReceiver(changes) }
    }
    val (zone, clock) = settings
    return remember(locale, clock, zone) {
        fun formatter(skeleton: String): (Long) -> String {
            val format = DateFormat.getInstanceForSkeleton(skeleton, locale).apply { timeZone = TimeZone.getTimeZone(zone.id) }
            // ICU formatters aren't thread-safe, and reports are written in the background.
            return { ms -> synchronized(format) { format.format(Date(ms)) } }
        }
        DateFormats(zone, formatter(clock), formatter("MMMd"), formatter("yMMMd"))
    }
}
