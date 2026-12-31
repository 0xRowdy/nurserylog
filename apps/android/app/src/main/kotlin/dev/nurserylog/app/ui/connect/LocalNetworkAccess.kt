package dev.nurserylog.app.ui.connect

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.nurserylog.app.platform.LocalNetwork
import dev.nurserylog.app.platform.openAppSettings
import dev.nurserylog.app.ui.components.DialogAction
import dev.nurserylog.app.ui.components.SecondaryButton

internal const val networkDenied = "NurseryLog can’t connect, because access to nearby devices is off. Allow nearby devices in Settings."
internal const val networkReason = "Your family’s server is on your home network. Android asks before NurseryLog may connect to it, " +
    "and calls that access to nearby devices."

/** Says why before Android asks. Answers null when it doesn't come to that. */
@Composable
internal fun LocalNetworkDialog(onAnswer: (granted: Boolean?) -> Unit) {
    val permission = rememberLauncherForActivityResult(RequestPermission(), onAnswer)
    AlertDialog(
        onDismissRequest = { onAnswer(null) },
        title = { Text("Connect to your home network?") },
        text = { Text(networkReason) },
        dismissButton = { DialogAction("Not now", { onAnswer(null) }) },
        confirmButton = { DialogAction("Continue", { permission.launch(LocalNetwork.PERMISSION) }) },
    )
}

@Composable
internal fun SettingsButton() {
    val context = LocalContext.current
    SecondaryButton("Open Settings", context::openAppSettings, Modifier.connectAction())
}
