package dev.nurserylog.app.ui.family

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.FormError
import dev.nurserylog.app.ui.FormRequest
import dev.nurserylog.app.ui.LocalFormats
import dev.nurserylog.app.ui.components.BabyFields
import dev.nurserylog.app.ui.components.BabyForm
import dev.nurserylog.app.ui.components.BottomSheet
import dev.nurserylog.app.ui.components.DangerButton
import dev.nurserylog.app.ui.components.DialogAction
import dev.nurserylog.app.ui.components.ErrorBanner
import dev.nurserylog.app.ui.components.IconAction
import dev.nurserylog.app.ui.components.PrimaryButton
import dev.nurserylog.app.ui.components.SecondaryButton
import dev.nurserylog.core.Baby
import dev.nurserylog.core.BackupStatus
import dev.nurserylog.core.DateFormats
import dev.nurserylog.core.Member
import dev.nurserylog.core.NewbornMode
import dev.nurserylog.core.RequestError
import dev.nurserylog.core.duration
import dev.nurserylog.core.plural
import java.util.Locale

@Composable
internal fun ProfileSheet(app: AppModel, baby: Baby, onClose: () -> Unit) {
    val form = retain { BabyForm(baby) }
    val request = retain { FormRequest(app.viewModelScope) }
    val changed by remember(form, baby) {
        derivedStateOf {
            form.name.text.toString() != baby.name || form.birthDate?.toString() != baby.birthDate || form.units != baby.units
        }
    }
    DisposableEffect(changed) {
        app.unsaved = changed
        onDispose { app.unsaved = false }
    }
    var leaving by rememberSaveable { mutableStateOf(false) }
    BottomSheet("Edit baby profile", { if (changed) leaving = true else onClose() }, request.busy, held = changed, actions = {
        FormError(request)
        PrimaryButton(
            "Save profile", { request.run { app.updateBaby(form.toBaby()); onClose() } }, Modifier.sheetAction(),
            icon = R.drawable.ic_check, enabled = !request.busy,
        )
    }) { BabyFields(form, enabled = !request.busy) }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text("Discard changes?") },
        text = { Text("What you entered here hasn’t been saved.") },
        dismissButton = { DialogAction("Keep editing", { leaving = false }) },
        confirmButton = { DialogAction("Discard", onClose, color = palette.danger) },
    )
}

@Composable
internal fun NewbornSheet(app: AppModel, mode: NewbornMode, onClose: () -> Unit) {
    val request = retain { FormRequest(app.viewModelScope) }
    BottomSheet("Newborn mode", onClose, request.busy) {
        Text(
            buildAnnotatedString {
                append("Everyone shares one countdown on Today. It counts ")
                withStyle(strong) { append("${duration(mode.minutes * 60_000L)} from the ${mode.from}") }
                append(" of the latest feed. You can change both choices each time you log a feed.")
            },
            color = palette.muted,
        )
        Text(
            "If you’re tracking feeds while your baby regains birth weight, ask your clinician about the interval and when to stop. " +
                "Turn this mode off here when you’re ready. Weight entries won’t turn it off.",
            color = palette.muted,
        )
        if (!app.isDemo) Text(
            "Enable notifications on each phone for alerts. Delivery can be delayed, so use a separate alarm for time-sensitive care.",
            color = palette.muted,
        )
        FormError(request)
        PrimaryButton(
            "Turn ${if (mode.enabled) "off" else "on"} newborn mode", { request.run { app.setNewborn(!mode.enabled); onClose() } },
            Modifier.sheetAction(), enabled = !request.busy,
        )
        if (!app.isDemo) SecondaryButton(
            "Notification settings", { onClose(); app.notifications = true }, Modifier.sheetAction(), enabled = !request.busy,
        )
    }
}

@Composable
internal fun RemoveSheet(app: AppModel, member: Member, onClose: () -> Unit) {
    val request = retain { FormRequest(app.viewModelScope) }
    BottomSheet("Remove caregiver", onClose, request.busy) {
        Text(
            "Remove ${member.name} from every device and revoke their shortcut? Their past entries will stay in the log.",
            color = palette.muted,
        )
        FormError(request)
        DangerButton(
            "Remove caregiver", { request.run { app.session.revokeMember(member.id); onClose() } }, Modifier.sheetAction(),
            enabled = !request.busy,
        )
    }
}

@Composable
internal fun SignOutSheet(app: AppModel, onClose: () -> Unit) {
    val request = retain { FormRequest(app.viewModelScope) }
    BottomSheet("Sign out", onClose, request.busy) {
        Text(
            "To reconnect, scan a QR code from another signed-in device or ask the owner for a new invitation. " +
                "Owners can also recover access from the server.",
            color = palette.muted,
        )
        FormError(request)
        DangerButton(
            "Sign out", { request.run { app.signOut() } }, Modifier.testTag("signout-confirm").sheetAction(), enabled = !request.busy,
        )
    }
}

/** The status of the server's backups. Asks for it as soon as it exists. */
private class Backups(private val app: AppModel) {
    val request = FormRequest(app.viewModelScope)
    var status by mutableStateOf<BackupStatus?>(null)
        private set
    var running by mutableStateOf(false)
        private set

    init {
        load()
    }

    fun load() = request.run { status = app.session.backupStatus() }

    fun runNow() = request.run {
        running = true
        try {
            status = app.session.runBackup()
        } catch (e: RequestError) {
            try {
                status = app.session.backupStatus()
            } catch (_: RequestError) {
                // The first problem is the one to show.
            }
            throw e
        } finally {
            running = false
        }
    }
}

@Composable
internal fun BackupsSheet(app: AppModel, onClose: () -> Unit) {
    val backups = retain { Backups(app) }
    val formats = LocalFormats.current
    val status = backups.status
    val busy = backups.request.busy
    BottomSheet("Backups", onClose) {
        Text(
            "Verified SQLite snapshots include all care records and photos so you can recover after a drive failure.",
            color = palette.muted,
        )
        status?.let { BackupSummary(it, formats, busy, backups::load) }
        val failure = status?.lastError?.let { error -> error + status.lastFailureAt?.let { " (${formats.moment(it)})" }.orEmpty() }
        if (backups.request.error.isEmpty() && failure != null) ErrorBanner(failure)
        FormError(backups.request)
        if (status == null && backups.request.error.isNotEmpty()) SecondaryButton("Try again", backups::load, Modifier.sheetAction())
        PrimaryButton(
            if (backups.running) "Backing up…" else "Back up now", backups::runNow, Modifier.sheetAction(),
            enabled = status != null && !busy,
        )
        Text(
            "Snapshots remove sign-in sessions, invitations, shortcut and Home Assistant tokens, and push keys. " +
                "The database file is not encrypted — store copies on private, encrypted storage.",
            style = Type.small, color = palette.muted,
        )
    }
}

@Composable
private fun BackupSummary(status: BackupStatus, formats: DateFormats, busy: Boolean, onRefresh: () -> Unit) = Column(
    Modifier
        .fillMaxWidth()
        .background(palette.soft, RoundedCornerShape(Radius.button))
        .padding(start = 15.dp, end = Spacing.inset, top = 7.dp, bottom = 13.dp),
    verticalArrangement = Arrangement.spacedBy(7.dp),
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            status.lastSuccessAt?.let { "Last backup · " + formats.moment(it) } ?: "No backup saved yet",
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            style = Type.label.copy(fontSize = Type.body.fontSize), color = palette.accent,
        )
        IconAction(R.drawable.ic_refresh_cw, "Refresh backup status", onRefresh, color = palette.accent, enabled = !busy)
    }
    listOfNotNull(
        if (status.lastSizeBytes == null && status.snapshotCount == 0) null
        else status.lastSizeBytes?.let { size(it) + " · " }.orEmpty() +
            "${status.snapshotCount} ${if (status.snapshotCount == 1) "daily copy" else "daily copies"} kept",
        when {
            !status.configured ->
                "Saved on the same disk as the live journal. Mount a second disk or NAS with BACKUP_DIR for drive-failure recovery."
            !status.destinationReady -> "Configured backup folder is not mounted or writable."
            status.separateDevice -> "Saved to a separate disk or mount."
            else -> "Saved to BACKUP_DIR on the same disk as the live journal."
        },
        status.schedule?.let { "Runs nightly at $it server time · keeps ${plural(status.retentionDays, "day")}" }
            ?: "Automatic nightly backups are off on this server.",
    ).forEach { Text(it, Modifier.padding(end = 11.dp), style = Type.help, color = palette.muted) }
}

private fun size(bytes: Long) = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.ROOT, if (bytes < 10_240) "%.1f KB" else "%.0f KB", bytes / 1024.0)
    else -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024))
}

internal fun DateFormats.moment(ms: Long) = fullDate(ms) + ", " + time(ms)

internal val strong = SpanStyle(fontWeight = Type.strong.fontWeight)

/** The buttons in a sheet fill its width. */
internal fun Modifier.sheetAction() = fillMaxWidth().heightIn(min = 49.dp)
