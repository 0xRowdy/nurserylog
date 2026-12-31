package dev.nurserylog.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.R
import dev.nurserylog.app.platform.LocalNetwork
import dev.nurserylog.app.platform.openAppSettings
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.components.DialogAction
import dev.nurserylog.app.ui.components.PrimaryButton
import dev.nurserylog.app.ui.components.TextAction
import dev.nurserylog.app.ui.connect.networkDenied
import dev.nurserylog.app.ui.connect.networkReason

/** Shown until the saved family opens, and for as long as its server can't be reached. */
@Composable
fun BootScreen(app: AppModel) {
    val context = LocalContext.current
    var denied by rememberSaveable { mutableStateOf(false) }
    val network = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        denied = !granted
        if (granted) app.boot()
    }
    val problem = when {
        !app.networkBlocked -> app.snapshot.error
        denied -> networkDenied
        else -> networkReason
    }
    BootScreen(problem, app::forgetServer, notice = { StorageBanner(app, Modifier.widthIn(max = 420.dp)) }) {
        when {
            !app.networkBlocked -> PrimaryButton("Retry connection", app::boot, Modifier.testTag("boot-retry"))
            denied -> PrimaryButton("Open Settings", context::openAppSettings)
            else -> PrimaryButton("Allow access", { network.launch(LocalNetwork.PERMISSION) })
        }
    }
}

/** [problem] is what keeps the family from opening, and empty as long as there is none. [action] may solve it. */
@Composable
fun BootScreen(problem: String, onForget: () -> Unit, notice: @Composable () -> Unit = {}, action: @Composable () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).safeDrawingPadding().padding(Spacing.section),
        verticalArrangement = Arrangement.spacedBy(15.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(painterResource(R.drawable.mark), contentDescription = null, Modifier.size(72.dp))
        Text("NurseryLog", Modifier.semantics { heading() }, style = Type.headline)
        notice()
        Text(
            problem.ifEmpty { "Connecting…" }, textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (problem.isNotEmpty()) {
            action()
            TextAction("Use a different server", { confirming = true }, Modifier.testTag("boot-switch"))
        }
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text("Use a different server?") },
        text = { Text("This phone forgets its saved connection. To come back, you’ll need a new QR code or invitation.") },
        dismissButton = { DialogAction("Cancel", { confirming = false }) },
        confirmButton = {
            DialogAction(
                "Forget saved connection", { confirming = false; onForget() }, Modifier.testTag("boot-switch-confirm"), palette.danger,
            )
        },
    )
}
