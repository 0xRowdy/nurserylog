package dev.nurserylog.app.ui.family

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.alerts.AlertChannel
import dev.nurserylog.app.platform.openAppSettings
import dev.nurserylog.app.platform.openChannelSettings
import dev.nurserylog.app.platform.openNotificationSettings
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.FormError
import dev.nurserylog.app.ui.FormRequest
import dev.nurserylog.app.ui.components.BottomSheet
import dev.nurserylog.app.ui.components.ErrorBanner
import dev.nurserylog.app.ui.components.EvenGrid
import dev.nurserylog.app.ui.components.SecondaryButton
import dev.nurserylog.app.ui.components.SelectInput
import dev.nurserylog.app.ui.components.TextAction
import dev.nurserylog.app.ui.components.ToggleRow
import dev.nurserylog.core.Preferences
import dev.nurserylog.core.UserError
import dev.nurserylog.core.reminderInterval
import dev.nurserylog.core.reminderMinutes
import kotlinx.coroutines.launch

private val intervals = reminderMinutes.map { it to reminderInterval(it) }

/** The alerts of this phone. Changes apply at once. */
@Composable
fun NotificationsSheet(app: AppModel, newborn: Boolean) {
    val alerts = app.alerts
    val preferences = alerts.preferences
    val context = LocalContext.current
    var asking by rememberSaveable { mutableStateOf(false) }
    // The name of Manifest.permission.POST_NOTIFICATIONS. Before Android 13 only Settings can change it.
    val permission = rememberLauncherForActivityResult(RequestPermission()) {
        app.viewModelScope.launch {
            alerts.check()
            asking = false
        }
    }
    BottomSheet("Notifications", onClose = { app.notifications = false }) {
        Text(
            "Get alerts here even when the app is closed. This phone schedules them itself. Alerts omit names, notes and photos.",
            color = palette.muted,
        )
        Text(
            "While the app is closed, another caregiver’s update, or a reminder it moves, can arrive late. " +
                "Use a separate alarm for time-sensitive care.",
            color = palette.muted,
        )
        ToggleRow(
            "Alerts on this phone", preferences.enabled,
            { on ->
                alerts.change(preferences.copy(enabled = on))
                if (on && !alerts.allowed) {
                    asking = true
                    permission.launch("android.permission.POST_NOTIFICATIONS")
                }
            },
            Modifier.testTag("alerts-switch"),
        )
        if (!preferences.enabled) return@BottomSheet
        if (alerts.isActive) {
            val needed = setOfNotNull(
                AlertChannel.feed.takeIf { newborn || preferences.feed > 0 }, AlertChannel.diaper.takeIf { preferences.diaper > 0 },
                AlertChannel.family.takeIf { preferences.updates },
            )
            needed.intersect(alerts.off).forEach { channel ->
                Blocked("${channel.label} are off in Settings.") { context.openChannelSettings(channel.name) }
            }
        } else if (!asking) {
            Blocked("Notifications are blocked. Allow them for NurseryLog in Settings.", context::openNotificationSettings)
        }
        if (alerts.failed) SchedulingFailed(app)
        ToggleRow("Other caregivers’ updates", preferences.updates, { alerts.change(preferences.copy(updates = it)) })
        Reminders(preferences, newborn, alerts::change)
        if (alerts.isActive && !alerts.punctual) BatteryNote()
        if (alerts.isActive) TestAlert(app)
    }
}

@Composable
private fun Reminders(preferences: Preferences, newborn: Boolean, onChange: (Preferences) -> Unit) = Column {
    HorizontalDivider(color = palette.line)
    Column(Modifier.padding(vertical = 15.dp), Arrangement.spacedBy(Spacing.controls)) {
        Text(
            if (newborn) "Newborn mode" else "Optional reminders", Modifier.semantics { heading() },
            style = Type.label.copy(fontSize = Type.body.fontSize),
        )
        Text(
            if (newborn) "Every phone with notifications on gets the shared feed reminder. " +
                "Your personal feed interval resumes when newborn mode is off."
            else "Get one alert after the latest feed or diaper change. Each timer resets with the next entry of that kind.",
            style = Type.subtitle.copy(fontWeight = Type.body.fontWeight), color = palette.muted,
        )
        EvenGrid(columns = 2, gap = 9.dp, rowGap = Spacing.stack) {
            if (!newborn) SelectInput("After a feed", intervals, preferences.feed, { onChange(preferences.copy(feed = it)) })
            SelectInput("After a diaper", intervals, preferences.diaper, { onChange(preferences.copy(diaper = it)) })
        }
        if (!newborn && !preferences.updates && preferences.feed == 0 && preferences.diaper == 0) {
            Text("This phone won’t get alerts until you choose one or newborn mode is on.")
        }
    }
    HorizontalDivider(color = palette.line)
}

/** Android delivers exact alarms without a permission only to apps with unrestricted battery use. */
@Composable
private fun BatteryNote() {
    val context = LocalContext.current
    Column {
        Text(
            "Android can hold a reminder back to save battery, sometimes for an hour. To avoid those delays, set NurseryLog’s battery " +
                "use to Unrestricted.",
            style = Type.small, color = palette.muted,
        )
        TextAction("Open Settings", context::openAppSettings)
    }
}

@Composable
private fun TestAlert(app: AppModel) {
    val request = retain { FormRequest(app.viewModelScope) }
    var sent by remember { mutableStateOf(false) }
    SecondaryButton(
        if (request.busy) "Sending…" else "Send a test notification",
        {
            sent = false
            request.run {
                if (!app.alerts.sendTest()) {
                    throw UserError("Android didn’t show the test. Check NurseryLog’s notifications in Settings.")
                }
                sent = true
            }
        },
        Modifier.testTag("alerts-test").sheetAction(), enabled = !request.busy,
    )
    if (sent) Text(
        "Test sent. Check notifications on this device.", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = palette.muted,
    )
    if (request.error.isNotEmpty()) {
        val context = LocalContext.current
        FormError(request)
        SecondaryButton("Open Settings", context::openNotificationSettings, Modifier.sheetAction())
    }
}

/** Why some alerts can't come although they are on, and where to change that. */
@Composable
private fun Blocked(reason: String, onSettings: () -> Unit) {
    ErrorBanner(reason)
    SecondaryButton("Open Settings", onSettings, Modifier.sheetAction())
}

@Composable
private fun SchedulingFailed(app: AppModel) {
    val retry = retain { FormRequest(app.viewModelScope) }
    // TalkBack only announces a new banner, so every failed try gets one.
    key(retry.attempt) { ErrorBanner("This phone couldn’t schedule your reminders.") }
    SecondaryButton("Try again", { retry.run { app.alerts.check() } }, Modifier.sheetAction(), enabled = !retry.busy)
}
