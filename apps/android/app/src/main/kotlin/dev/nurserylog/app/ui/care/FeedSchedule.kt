package dev.nurserylog.app.ui.care

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.LocalFormats
import dev.nurserylog.app.ui.components.Choices
import dev.nurserylog.app.ui.components.EvenGrid
import dev.nurserylog.app.ui.components.Glyph
import dev.nurserylog.app.ui.components.NumberInput
import dev.nurserylog.app.ui.components.SelectInput
import dev.nurserylog.app.ui.components.ToggleRow
import dev.nurserylog.core.CountFrom
import dev.nurserylog.core.State

private const val CUSTOM = "custom"
private val anchors = listOf(CountFrom.start to "Start", CountFrom.end to "End")
private val intervals = (30..360 step 15).map { it.toString() to interval(it) }
internal val offeredIntervals = intervals.map { it.first }.toSet()

/** The shared countdown that this feed starts. */
@Composable
internal fun FeedSchedule(app: AppModel, state: State, form: EntryForm) {
    val draft = form.draft
    val enabled = !form.busy
    val isRepeat by remember(form) { derivedStateOf { form.isRepeat } }
    LaunchedEffect(form, state.newborn, form.busy, isRepeat) { form.follow(state.newborn) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HorizontalDivider(color = palette.line)
        ToggleRow(
            "Newborn mode", draft.newborn, { form.draft = draft.withNewborn(it) },
            detail = "Share a countdown to the next feed.".takeIf { !draft.newborn }, enabled = enabled,
        )
        if (form.newbornMoved && draft.newbornChoice == null) NewbornNotice(draft.newborn)
        if (draft.newborn) {
            EvenGrid(columns = 2, gap = 9.dp) {
                Choices(
                    "Count from", anchors, draft.countFrom,
                    { form.draft = draft.copy(countFrom = it) },
                    tag = { "choice-" + it.name }, enabled = enabled,
                )
                SelectInput(
                    "Next feed after", intervals + (CUSTOM to "Custom"),
                    if (form.customInterval) CUSTOM else form.interval.text.toString(),
                    {
                        form.customInterval = it == CUSTOM
                        if (it != CUSTOM) form.interval.setTextAndPlaceCursorAtEnd(it)
                    },
                    enabled = enabled, minHeight = 56.dp,
                )
            }
            if (form.customInterval) NumberInput("Interval in minutes", form.interval, decimal = false, enabled = enabled)
            Deadline(app, state, form)
            Text("All caregivers with notifications on get the reminder.", style = Type.small, color = palette.muted)
        }
        HorizontalDivider(Modifier.fillMaxWidth().padding(top = 5.dp), color = palette.line)
    }
}

@Composable
private fun NewbornNotice(on: Boolean) = CompositionLocalProvider(LocalContentColor provides palette.diaper) {
    Row(
        Modifier
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .fillMaxWidth()
            .background(palette.diaperBg, RoundedCornerShape(Radius.photo))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.icon), verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(R.drawable.ic_users_round, size = 18.dp)
        Text("Newborn mode was turned ${if (on) "on" else "off"} while this form was open.", style = Type.small)
    }
}

@Composable
private fun Deadline(app: AppModel, state: State, form: EntryForm) {
    val formats = LocalFormats.current
    val draft by remember(form) { derivedStateOf { form.filled } }
    val due = draft.nextFeedDue
    when {
        remember(state.entries, draft.startTime) { draft.isEarlierFeed(state.entries) } ->
            Text("An earlier feed won’t replace the latest countdown.", style = Type.small, color = palette.muted)
        draft.timing == null -> Unit
        else -> Text(
            if (due == null) "Countdown starts when this feed ends."
            else app.live(due, formats) { "Next feed ${if (due <= it) "was due" else "at"} ${formats.deadline(due, it)}" },
            style = Type.strong.copy(fontSize = Type.label.fontSize), color = palette.feed,
        )
    }
}
