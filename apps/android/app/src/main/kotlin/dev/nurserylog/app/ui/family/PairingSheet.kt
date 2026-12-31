package dev.nurserylog.app.ui.family

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.viewModelScope
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.FormError
import dev.nurserylog.app.ui.FormRequest
import dev.nurserylog.app.ui.LocalFormats
import dev.nurserylog.app.ui.components.BottomSheet
import dev.nurserylog.app.ui.components.CopyValue
import dev.nurserylog.app.ui.components.Disclosure
import dev.nurserylog.app.ui.components.PrimaryButton
import dev.nurserylog.app.ui.components.SecondaryButton
import dev.nurserylog.core.Invite

/** A one-time code. Asks for it as soon as it exists, and once, however often the phone turns. */
private class PairingCode(private val app: AppModel, private val device: Boolean) {
    val request = FormRequest(app.viewModelScope)
    var invite by mutableStateOf<Invite?>(null)
        private set

    init {
        create()
    }

    fun create() = request.run {
        invite = null
        invite = app.session.invite(device)
    }
}

/** Signs in another caregiver, or another [device] of this one. */
@Composable
internal fun PairingSheet(app: AppModel, device: Boolean, onClose: () -> Unit) {
    val code = retain { PairingCode(app, device) }
    val invite = code.invite
    val expired by remember(invite) { derivedStateOf { invite != null && app.now >= invite.expiresAt } }
    BottomSheet(if (device) "Link my device" else "Invite a caregiver", onClose, secure = true) {
        Text(
            if (device) "Scan with your other device to sign in as you. Keep this QR code private."
            else "Ask the other caregiver to scan this QR code to view and edit the log, including photos.",
            color = palette.muted,
        )
        when {
            code.request.busy -> Text(
                "Creating your QR code…", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = palette.muted,
            )
            invite == null -> {
                FormError(code.request)
                SecondaryButton("Try again", code::create, Modifier.sheetAction())
            }
            expired -> {
                Text("This code has expired.", style = Type.strong)
                PrimaryButton("Create a new QR code", code::create, Modifier.sheetAction())
            }
            else -> Pairing(invite, if (device) "Device sign-in QR code" else "Caregiver invitation QR code")
        }
    }
}

@Composable
private fun Pairing(invite: Invite, description: String) {
    val context = LocalContext.current
    val formats = LocalFormats.current
    Column(
        Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.icon),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BrightScreen()
        QrCode(invite.link, description)
        Text(
            "One use · Expires ${formats.moment(invite.expiresAt)}", style = Type.help, color = palette.muted, textAlign = TextAlign.Center,
        )
    }
    Text(
        buildAnnotatedString {
            append("On your private network, use the phone’s camera or tap ")
            withStyle(strong) { append("Connect this device") }
            append(" in the app.")
        },
        color = palette.muted,
    )
    Column {
        HorizontalDivider(color = palette.line)
        Disclosure("Can’t scan? Use a code or link") {
            SecondaryButton(
                "Share private link",
                {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TITLE, "NurseryLog")
                        .putExtra(Intent.EXTRA_TEXT, "One-time link for NurseryLog ${invite.link}")
                    context.startActivity(Intent.createChooser(send, null))
                },
                Modifier.sheetAction(), icon = R.drawable.ic_share,
            )
            CopyValue("App address", invite.pairing.address.origin)
            CopyValue("One-time code", invite.pairing.code, Modifier.testTag("pairing-code"), sensitive = true)
            CopyValue("Private link with code", invite.link, sensitive = true)
        }
    }
}

private val hints = mapOf(EncodeHintType.MARGIN to 4, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M)

/** Dark on white in every theme, as cameras expect. */
@Composable
private fun QrCode(text: String, description: String) {
    val side = with(LocalDensity.current) { 264.dp.roundToPx() }
    val image = remember(text, side) {
        // It covers each square with a whole number of pixels, which keeps the edges sharp.
        val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, side, side, hints)
        val pixels = IntArray(side * side) { if (code[it % side, it / side]) Color.BLACK else Color.WHITE }
        Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Image(image, description, Modifier.size(264.dp).clip(RoundedCornerShape(Radius.button)))
}

/** Full brightness for as long as this is on screen. */
@Composable
private fun BrightScreen() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    DisposableEffect(window) {
        val usual = window.attributes.screenBrightness
        fun set(brightness: Float) {
            window.attributes = window.attributes.apply { screenBrightness = brightness }
        }
        set(1f)
        onDispose { set(usual) }
    }
}
