package dev.nurserylog.app.ui.components

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.NurseryLogTheme
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.BootScreen
import dev.nurserylog.app.ui.LocalFormats
import dev.nurserylog.app.ui.rememberFormats
import dev.nurserylog.core.Baby
import dev.nurserylog.core.Units
import java.time.LocalDate

@Preview(name = "Light", widthDp = 412)
@Preview(name = "Dark", widthDp = 412, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Large text", widthDp = 412, fontScale = 2f)
@Preview(name = "Small phone, large text", widthDp = 320, fontScale = 2f)
private annotation class Themes

@Composable
private fun Sample(content: @Composable ColumnScope.() -> Unit) = NurseryLogTheme(isSystemInDarkTheme()) {
    CompositionLocalProvider(LocalFormats provides rememberFormats()) {
        Column(
            Modifier.background(palette.bg).padding(Spacing.gutter),
            verticalArrangement = Arrangement.spacedBy(Spacing.stack), content = content,
        )
    }
}

@Themes
@Composable
private fun ButtonsPreview() = Sample {
    PrimaryButton("Save feed", {}, icon = R.drawable.ic_check)
    SecondaryButton("Try a demo family", {}, icon = R.drawable.ic_users_round)
    DangerButton("Delete entry", {})
    PrimaryButton("Saving…", {}, enabled = false)
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextAction("See all", {}, trailingIcon = R.drawable.ic_chevron_right)
        IconAction(R.drawable.ic_pencil, "Edit", {})
        IconToggle(R.drawable.ic_image, "Photos only", true, {})
    }
}

@Themes
@Composable
private fun FieldsPreview() = Sample {
    Choices("Timing", listOf("timer" to "Timer", "manual" to "Start & end", "amount" to "Amount only"), "timer", {})
    TextInput("Notes", TextFieldState(), placeholder = "Anything to remember?", minLines = 2)
    Choices("Side", listOf("left" to "Left", "right" to "Right"), null, {})
    Choices("Side", listOf("left" to "Left", "right" to "Right"), "left", {}, enabled = false)
    TextInput("Search journal", TextFieldState("bath"), showLabel = false, icon = R.drawable.ic_search, clearable = true)
    EvenGrid(columns = 2, gap = 9.dp) {
        NumberInput("Head circumference (in)", TextFieldState())
        NumberInput("Length (in)", TextFieldState("21"), enabled = false)
    }
    EvenGrid(columns = 2, gap = 9.dp) {
        NumberInput("Weight (lb)", TextFieldState("8.5"))
        NumberInput("Plus ounces", TextFieldState())
    }
    SelectInput("Milk", listOf("breast" to "Breast milk", "formula" to "Formula"), "breast", {})
    SelectInput("Milk", listOf<Pair<String?, String>>("breast" to "Breast milk"), null, {})
    DateInput("Birth date", LocalDate.of(2026, 11, 15), {})
    DateTimeInput("Start", 1_798_000_000_000, {})
    DateTimeInput("End time · Optional", null, {}, onClear = {}, name = "End")
    ToggleRow("Newborn mode", true, {}, detail = "Share a countdown to the next feed.")
    ToggleRow("Other caregivers’ updates", false, {})
    ToggleRow("Other caregivers’ updates", true, {}, enabled = false)
}

@Themes
@Composable
private fun FormsPreview() = Sample {
    BabyFields(BabyForm(Baby("Riley", "2026-11-15", Units.us)))
    CopyValue("App address", "https://nursery.example")
    CopyValue("One-time code", "ABCD-EFGH-JKLM-NPQR", sensitive = true)
}

@Themes
@Composable
private fun SurfacesPreview() = Sample {
    Wordmark()
    Wordmark(Modifier.background(palette.nightSky).padding(Spacing.controls), palette.white, framed = true)
    DemoBanner({})
    PausedBanner({})
    ErrorBanner("Enter the amount of milk.")
    Panel {
        Column(Modifier.padding(horizontal = Spacing.gutter)) {
            StatRow("Bottle milk", "10.69 fl oz")
            MenuRow(R.drawable.ic_alarm_clock, "Newborn mode", {}, value = "On")
        }
    }
    EvenGrid(columns = 3, gap = 9.dp) {
        QuickTile("Feed", R.drawable.ic_care_feed, {}, tone = Tone(palette.feed, palette.feedBg))
        QuickTile("Milestone", R.drawable.ic_book_heart, {}, tone = Tone(palette.rose, palette.roseBg))
        QuickTile("More", R.drawable.ic_plus, {})
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.controls)) {
        SymbolBadge(R.drawable.ic_moon_star, tone = Tone(palette.sleep, palette.sleepBg))
        Avatar("Sam")
    }
    Disclosure("Can’t scan? Use a code or link") { Text("Help") }
    EmptyState(R.drawable.ic_clipboard_list, "Your log is ready", "Record the first activity and everyone in your family will see it here.") {
        SecondaryButton("Log an activity", {}, icon = R.drawable.ic_plus)
    }
    Toast("Entry saved")
}

@Themes
@Composable
private fun SheetPreview() = NurseryLogTheme(isSystemInDarkTheme()) {
    SheetScaffold("Log feed", {}, actions = { PrimaryButton("Save feed", {}, icon = R.drawable.ic_check) }) {
        Text("Everyone shares one countdown on Today.", style = Type.body)
    }
}

@Themes
@Composable
private fun BootPreview() = NurseryLogTheme(isSystemInDarkTheme()) {
    Surface(color = palette.bg) { 
        BootScreen("Can’t reach your family server. Check your connection and try again.", {}) { PrimaryButton("Retry connection", {}) }
    }
}
