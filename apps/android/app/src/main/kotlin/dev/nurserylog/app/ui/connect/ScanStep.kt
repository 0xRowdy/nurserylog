package dev.nurserylog.app.ui.connect

import android.Manifest
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.FormError
import dev.nurserylog.app.ui.components.Disclosure
import dev.nurserylog.app.ui.components.PrimaryButton
import dev.nurserylog.app.ui.components.SecondaryButton
import dev.nurserylog.app.ui.components.TextAction
import dev.nurserylog.app.ui.components.rememberImagePicker

/** Reads a pairing QR code from the camera or from a picture. */
@Composable
internal fun ScanStep(flow: ConnectFlow) {
    val context = LocalContext.current.applicationContext
    val activity = LocalActivity.current
    val request = flow.request
    var scanning by retain { mutableStateOf(false) }
    var denied by retain { mutableStateOf(false) }

    val permission = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        scanning = granted
        denied = !granted
        if (denied) request.fail("Camera access is off. Allow it in Settings, choose an image or enter the code.")
    }
    val pickImage = rememberImagePicker { uri -> if (uri != null) flow.read { readQr(context, uri) } }
    fun clear() {
        flow.clearErrors()
        denied = false
    }
    // Turning the phone also stops the activity, but only to start it again.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) scanning = false }

    ConnectPage(
        flow, "Connect this device",
        "The first time, scan the setup QR code from your server. After that, open Family on a connected phone and choose " +
            "Invite caregiver or Link my device. Scan the QR code here.",
    ) {
        Column(
            Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.controls),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            FormError(flow.mismatch, request.attempt)
            if (scanning) {
                CameraScanner(
                    onRead = { text -> scanning = false; flow.read { text } },
                    onFail = {
                        scanning = false
                        request.fail("Camera unavailable. Choose an image or enter the code.")
                    },
                    Modifier
                        .widthIn(max = 340.dp)
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(Radius.panel))
                        .background(palette.nightSky)
                        .semantics { contentDescription = "QR code camera" },
                )
                SecondaryButton("Stop camera", { scanning = false }, Modifier.connectAction())
            } else {
                PrimaryButton(
                    "Scan QR code", { clear(); permission.launch(Manifest.permission.CAMERA) }, Modifier.connectAction(),
                    icon = R.drawable.ic_scan_qr_code, enabled = !request.busy,
                )
                SecondaryButton(
                    if (request.busy) "Reading…" else "Choose a QR image", { clear(); pickImage() }, Modifier.connectAction(),
                    icon = R.drawable.ic_image, enabled = !request.busy,
                )
            }
            FormError(request)
            if (denied) SettingsButton()
            TextAction("Enter a code instead", flow::enterCode, Modifier.testTag("connect-manual"), enabled = !request.busy)
        }
        PrivacyNote("Images stay on this device.")
        Disclosure("Where’s the setup QR code?") {
            Text(
                command("Use a private terminal on the server. For the Docker kit, run `docker exec nurserylog node server/index.ts pair`."),
            )
            Text(
                command(
                    "From a source checkout, run `docker compose exec app node server/index.ts pair` for Compose or `npm run pair` " +
                        "for a local install.",
                ),
            )
        }
    }
}

/** Sets what stands between backticks in a fixed-width font. */
@Composable
private fun command(text: String) = remember(text) {
    buildAnnotatedString {
        text.split('`').forEachIndexed { i, part ->
            if (i % 2 == 0) append(part) else withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(part) }
        }
    }
}
