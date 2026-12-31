package dev.nurserylog.app.ui.family

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Appearance
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.LocalFormats
import dev.nurserylog.app.ui.ScreenScaffold
import dev.nurserylog.app.ui.components.Avatar
import dev.nurserylog.app.ui.components.Choices
import dev.nurserylog.app.ui.components.EvenGrid
import dev.nurserylog.app.ui.components.Glyph
import dev.nurserylog.app.ui.components.IconAction
import dev.nurserylog.app.ui.components.MenuRow
import dev.nurserylog.app.ui.components.PrimaryButton
import dev.nurserylog.app.ui.components.SecondaryButton
import dev.nurserylog.app.ui.components.SectionHeading
import dev.nurserylog.app.ui.components.SymbolBadge
import dev.nurserylog.app.ui.components.TextAction
import dev.nurserylog.app.ui.components.divided
import dev.nurserylog.app.ui.components.isCramped
import dev.nurserylog.app.ui.components.iconScale
import dev.nurserylog.core.Baby
import dev.nurserylog.core.Member
import dev.nurserylog.core.State
import dev.nurserylog.core.Units
import dev.nurserylog.core.age

private sealed interface Sheet {
    data class Profile(val baby: Baby) : Sheet
    data class Remove(val member: Member) : Sheet
    data class Pairing(val device: Boolean) : Sheet
    data object Newborn : Sheet
    data object Backups : Sheet
    data object SignOut : Sheet
    data object Licenses : Sheet
}

private val detail = Type.body.copy(fontSize = Type.help.fontSize)

@Composable
fun FamilyScreen(app: AppModel, state: State) {
    // Leaving the tab closes the sheet. Turning the phone doesn't.
    var sheet by retain { mutableStateOf<Sheet?>(null) }
    val close = { sheet = null }

    ScreenScaffold(app, "Family") {
        item("profile") { Section { Profile(app, state) { sheet = Sheet.Profile(state.baby) } } }
        item("caregivers") { Section("Caregivers") { Caregivers(app, state) { sheet = it } } }
        item("tools") { Section("Tools") { Tools(app, state) { sheet = it } } }
        item("appearance") {
            Section("Appearance") {
                Choices(
                    "Appearance", Appearance.entries.map { it to it.name }, app.appearance.value, { app.appearance.value = it },
                    Modifier.testTag("family-appearance"), showTitle = false,
                )
            }
        }
        item("privacy") { Section("Privacy", R.drawable.ic_shield_check) { Privacy(app) { sheet = it } } }
    }
    when (val open = sheet) {
        null -> Unit
        is Sheet.Profile -> ProfileSheet(app, open.baby, close)
        is Sheet.Remove -> RemoveSheet(app, open.member, close)
        is Sheet.Pairing -> PairingSheet(app, open.device, close)
        Sheet.Newborn -> NewbornSheet(app, state.newborn, close)
        Sheet.Backups -> BackupsSheet(app, close)
        Sheet.SignOut -> SignOutSheet(app, close)
        Sheet.Licenses -> LicensesSheet(close)
    }
}

@Composable
private fun Section(title: String? = null, @DrawableRes icon: Int? = null, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().divided().padding(vertical = 20.dp)) {
        title?.let {
            Row(
                Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                icon?.let { Glyph(it, size = 21.dp) }
                SectionHeading(it)
            }
        }
        content()
    }

@Composable
private fun Profile(app: AppModel, state: State, onEdit: () -> Unit) {
    val baby = state.baby
    val age = age(baby.birthDate, app.minute, LocalFormats.current.zone)
    Person(
        badge = { SymbolBadge(R.drawable.ic_baby, size = 44.dp) },
        name = { Text(baby.name, Modifier.semantics { heading() }, style = Type.title) },
        about = "$age · ${if (baby.units == Units.us) "US" else "Metric"} units",
    ) { below ->
        // Below the text its left edge lines up, not the edge of its touch target.
        val place = if (below) Modifier.offset(x = (20.dp * iconScale - 48.dp) / 2) else Modifier
        if (state.me.owner) IconAction(R.drawable.ic_pencil, "Edit baby profile", onEdit, place.testTag("family-profile"))
    }
}

/** Someone in the family. The [action] moves below the text when there is no room beside it, and hears about it. */
@Composable
private fun Person(badge: @Composable () -> Unit, name: @Composable () -> Unit, about: String, action: @Composable (below: Boolean) -> Unit) =
    BoxWithConstraints(Modifier.padding(vertical = 10.dp)) {
        val cramped = isCramped
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            badge()
            Column(Modifier.weight(1f)) {
                Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(3.dp)) {
                    name()
                    Text(about, style = detail, color = palette.muted)
                }
                if (cramped) action(true)
            }
            if (!cramped) action(false)
        }
    }

@Composable
private fun Caregivers(app: AppModel, state: State, open: (Sheet) -> Unit) {
    val me = state.me
    state.members.filter { !it.revoked }.forEach { member ->
        Person(
            badge = { Avatar(member.name) },
            name = { Text(member.name + if (member.id == me.id) " (you)" else "", style = Type.strong) },
            about = if (member.owner) "Owner" else "Caregiver",
        ) {
            if (me.owner && !member.owner && !app.isDemo) TextAction(
                "Remove", { open(Sheet.Remove(member)) }, color = palette.danger, spoken = "Remove ${member.name}",
            )
        }
    }
    if (app.isDemo) return Text("Invites and device pairing are available in your private family log.")
    EvenGrid(columns = 2, gap = 9.dp, modifier = Modifier.padding(top = Spacing.gutter)) {
        if (me.owner) PrimaryButton(
            "Invite caregiver", { open(Sheet.Pairing(device = false)) }, Modifier.testTag("family-invite"), icon = R.drawable.ic_user_plus,
        )
        SecondaryButton(
            "Link my device", { open(Sheet.Pairing(device = true)) }, Modifier.testTag("family-link"), icon = R.drawable.ic_link_2,
        )
    }
}

@Composable
private fun Tools(app: AppModel, state: State, open: (Sheet) -> Unit) {
    val owner = state.me.owner
    MenuRow(
        R.drawable.ic_alarm_clock, "Newborn mode", { open(Sheet.Newborn) }, Modifier.testTag("family-newborn"),
        value = if (state.newborn.enabled) "On" else "Off",
    )
    if (!app.isDemo) {
        MenuRow(R.drawable.ic_bell, "Notifications", { app.notifications = true }, Modifier.testTag("family-notifications"))
        if (owner) MenuRow(R.drawable.ic_hard_drive, "Backups", { open(Sheet.Backups) }, Modifier.testTag("family-backups"))
    }
    MenuRow(R.drawable.ic_file_text, "Pediatrician report", app::showReport)
    val address = app.snapshot.address ?: return
    val browser = LocalUriHandler.current
    MenuRow(
        R.drawable.ic_external_link, "More on the web",
        {
            try {
                browser.openUri(address.origin)
            } catch (_: IllegalArgumentException) {
                app.show("This phone has no browser to open it")
            }
        },
        Modifier.testTag("family-web"),
        detail = (if (owner) "Import from another app, Home Assistant, Siri & Apple Watch, backup downloads and the app tour."
        else "Import from another app, Siri & Apple Watch and the app tour.") + " Your browser signs in separately.",
    )
}

@Composable
private fun Privacy(app: AppModel, open: (Sheet) -> Unit) {
    Text(
        if (app.isDemo) "This demo lives only in this app. Leaving it clears all changes."
        else "Your server stores the shared log and photos. Connected caregivers can view, edit, delete and print records. " +
            "Only the owner can edit the baby profile or invite and remove other caregivers.",
        color = palette.muted,
    )
    MenuRow(R.drawable.ic_book_open, "Open-source licenses", { open(Sheet.Licenses) }, Modifier.padding(top = Spacing.icon))
    TextAction(
        if (app.isDemo) "Exit demo" else "Sign out of this device", { if (app.isDemo) app.exitDemo() else open(Sheet.SignOut) },
        Modifier.testTag("family-signout"), palette.danger, icon = R.drawable.ic_log_out,
    )
}
