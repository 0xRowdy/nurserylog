package dev.nurserylog.app.ui.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.FormError
import dev.nurserylog.app.ui.StorageBanner
import dev.nurserylog.app.ui.components.BabyFields
import dev.nurserylog.app.ui.components.Glyph
import dev.nurserylog.app.ui.components.IconAction
import dev.nurserylog.app.ui.components.Labelled
import dev.nurserylog.app.ui.components.PrimaryButton
import dev.nurserylog.app.ui.components.TextInput
import dev.nurserylog.app.ui.components.Wordmark
import dev.nurserylog.core.PairingKind
import dev.nurserylog.core.ServerAddress

/** The page of each step after Welcome, under a strip of its night sky with the way back. */
@Composable
internal fun ConnectPage(flow: ConnectFlow, title: String, text: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(palette.paper)) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(palette.nightSky)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .heightIn(min = 64.dp)
                .padding(horizontal = Spacing.inset),
            horizontalArrangement = Arrangement.spacedBy(Spacing.inset), verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(R.drawable.ic_chevron_left, "Back", flow::back, color = palette.white, enabled = flow.canGoBack)
            Wordmark(color = palette.white, framed = true)
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .verticalScroll(rememberScrollState()),
            Alignment.TopCenter,
        ) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = connectGutter).padding(top = 22.dp, bottom = 25.dp)) {
                Text(title, Modifier.semantics { heading() }, style = Type.display.copy(fontSize = 27.2.sp))
                Text(text, Modifier.padding(top = Spacing.controls), color = palette.muted)
                Column(Modifier.padding(top = 21.dp), Arrangement.spacedBy(Spacing.stack)) {
                    StorageBanner(flow.app)
                    content()
                }
            }
        }
    }
}

@Composable
internal fun AddressStep(flow: ConnectFlow) {
    val scanned = flow.scanned?.address
    val busy = flow.request.busy
    ConnectPage(
        flow, "Connect this device",
        if (scanned != null) "Only continue if this is your family’s server."
        else "Enter the address of your family’s server. A connected phone shows it in Family, above the one-time code.",
    ) {
        if (scanned != null) ServerName(scanned) else TextInput(
            "App address", flow.address, Modifier.testTag("field-address"), "https://", maxLength = 300, enabled = !busy,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            onKeyboardAction = { flow.checkServer() },
        )
        if (flow.networkDenied) {
            FormError(networkDenied, flow.request.attempt)
            SettingsButton()
        }
        StepAction(flow, "Continue", "connect-continue", flow::checkServer)
    }
    if (flow.asksForNetwork) LocalNetworkDialog(flow::answerNetwork)
}

/** Redeems the code: sets up a new server, joins as a new caregiver or links another device. */
@Composable
internal fun FormStep(flow: ConnectFlow, form: Step.Form) {
    val busy = flow.request.busy
    ConnectPage(
        flow,
        when {
            form.pairing?.kind == PairingKind.caregiver -> "Join the family log"
            form.setup -> "Set up your family"
            else -> "Connect this device"
        },
        when (form.pairing?.kind) {
            null ->
                if (form.setup) "Use the backup code shown below the setup QR code."
                else "Use the one-time code from Family or your server."
            PairingKind.device -> "Only continue if you requested this link. This device will use your existing caregiver account."
            PairingKind.setup -> "Add your name and your baby’s details to start your private log."
            PairingKind.caregiver, PairingKind.join -> "Use this invitation to share care updates with your family."
        },
    ) {
        ServerName(form.address)
        if (form.pairing == null) TextInput(
            if (form.setup) "Setup code" else "Invite or device code", form.code, Modifier.testTag("field-code"), "XXXX-XXXX-XXXX-XXXX",
            maxLength = 60, enabled = !busy,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Next),
        )
        if (form.pairing?.kind != PairingKind.device) TextInput(
            if (form.needsName) "Your name" else "Your name · New caregivers only", form.name, Modifier.testTag("field-name"),
            "What should we call you?", maxLength = 60, enabled = !busy,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words, imeAction = if (form.setup) ImeAction.Next else ImeAction.Done),
        )
        if (form.setup) BabyFields(form.baby, enabled = !busy)
        StepAction(flow, if (form.setup) "Create family log" else "Connect device", "connect-submit") { flow.connect(form) }
    }
}

/** The error of the last attempt and the button for the next one. */
@Composable
private fun StepAction(flow: ConnectFlow, label: String, tag: String, onClick: () -> Unit) {
    val request = flow.request
    FormError(request)
    PrimaryButton(
        if (request.busy) "Connecting…" else label, onClick, Modifier.testTag(tag).connectAction(),
        trailingIcon = R.drawable.ic_arrow_right, enabled = !request.busy,
    )
}

/** The one server that this step talks to. */
@Composable
private fun ServerName(address: ServerAddress) = Labelled("App address", Modifier.semantics(mergeDescendants = true) {}) {
    Text(address.host, Modifier.testTag("field-address"), style = Type.strong.copy(fontSize = Type.subheading.fontSize))
}

@Composable
internal fun PrivacyNote(text: String, modifier: Modifier = Modifier) = CompositionLocalProvider(LocalContentColor provides palette.muted) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(R.drawable.ic_lock_keyhole, size = 15.dp)
        Text(text, style = Type.help.copy(fontSize = Type.small.fontSize))
    }
}
