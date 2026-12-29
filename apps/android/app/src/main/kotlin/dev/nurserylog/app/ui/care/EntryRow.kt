package dev.nurserylog.app.ui.care

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.LocalFormats
import dev.nurserylog.app.ui.components.EmptyState
import dev.nurserylog.app.ui.components.Glyph
import dev.nurserylog.app.ui.components.SecondaryButton
import dev.nurserylog.app.ui.components.SymbolBadge
import dev.nurserylog.app.ui.components.divided
import dev.nurserylog.core.Entry
import dev.nurserylog.core.EntryLimits
import dev.nurserylog.core.State
import dev.nurserylog.core.dateKey
import dev.nurserylog.core.duration
import dev.nurserylog.core.elapsed
import dev.nurserylog.core.plannedKinds
import dev.nurserylog.core.summary
import kotlinx.coroutines.delay

private val detailStyle = Type.body.copy(fontSize = Type.label.fontSize)

/** One entry in a list, read aloud as one element. [showDate] adds the date when it isn't today. */
@Composable
internal fun EntryRow(
    app: AppModel, state: State, entry: Entry, thumbnails: Thumbnails, modifier: Modifier = Modifier, showDate: Boolean = false,
    enabled: Boolean = true,
) {
    val (title, detail) = summary(entry, state.baby.units)
    // Beside large text the time would leave no room for the words.
    val stacked = LocalDensity.current.fontScale >= 1.5f
    Row(
        modifier
            .testTag("entry-row")
            .fillMaxWidth()
            .divided()
            .clickable(enabled, onClickLabel = "Edit", role = Role.Button) { app.edit(entry) }
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (entry.hasPhoto) Thumbnail(app, entry, thumbnails) else SymbolBadge(entry.kind.icon, tone = entry.kind.tone)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = Type.strong)
            if (detail.isNotEmpty()) Text(detail, style = detailStyle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            entry.note?.let { Text(it, style = detailStyle, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            Text(authors(state, entry), style = Type.small, color = palette.muted)
            if (stacked) EntryTime(app, entry, showDate, Alignment.Start)
        }
        if (!stacked) EntryTime(app, entry, showDate, Alignment.End)
    }
}

internal fun authors(state: State, entry: Entry) =
    state.nameOf(entry.author) + if (entry.updatedBy == entry.author) "" else " · Edited by " + state.nameOf(entry.updatedBy)

internal fun State.nameOf(member: String) = members.find { it.id == member }?.name.orEmpty()

@Composable
private fun EntryTime(app: AppModel, entry: Entry, showDate: Boolean, alignment: Alignment.Horizontal) {
    val formats = LocalFormats.current
    Column(horizontalAlignment = alignment, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (showDate && dateKey(entry.start, formats.zone) != dateKey(app.minute, formats.zone)) {
            Text(formats.shortDate(entry.start), style = Type.small, color = palette.muted)
        }
        Text(formats.time(entry.start), style = Type.label, color = palette.muted)
        if (entry.running) CompositionLocalProvider(LocalContentColor provides palette.accent) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(R.drawable.ic_timer, size = 13.dp)
                Elapsed(app, entry.start, Type.small)
            }
        }
        if (entry.kind in plannedKinds) {
            val planned by remember(app, entry) { derivedStateOf { entry.start > app.now + EntryLimits.plannedThresholdMs } }
            if (planned) Text("Planned", style = Type.small, color = palette.muted)
        }
    }
}

@Composable
internal fun EmptyLog(app: AppModel, modifier: Modifier = Modifier) = EmptyState(
    R.drawable.ic_clipboard_list, "Your log is ready", "Record the first activity and everyone in your family will see it here.", modifier,
) { SecondaryButton("Log an activity", { app.picker = true }, icon = R.drawable.ic_plus) }

/** Fades results that are being replaced, once that takes long enough to notice. */
@Composable
internal fun Modifier.fadeWhile(replacing: Boolean): Modifier {
    // Not a delay of the animation, which a phone with animations turned off would skip.
    var isSlow by remember { mutableStateOf(false) }
    LaunchedEffect(replacing) {
        if (replacing) delay(150)
        isSlow = replacing
    }
    val fades = replacing && isSlow
    val alpha = animateFloatAsState(if (fades) .58f else 1f, if (fades) tween(durationMillis = 100) else snap(), label = "replacing")
    return if (replacing) graphicsLayer { this.alpha = alpha.value } else this
}

/** [text] of the current time. Its reader recomposes when the text changes, not on every tick. */
@Composable
internal fun AppModel.live(vararg keys: Any?, text: (now: Long) -> String): String =
    remember(this, *keys) { derivedStateOf { text(now) } }.value

/** A running timer. */
@Composable
internal fun Elapsed(app: AppModel, start: Long, style: TextStyle, color: Color = Color.Unspecified) =
    Clock(app.live(start) { elapsed(it - start) }, app.live(start) { duration(it - start) }, style, color)

/** Hours, minutes and seconds that never break. TalkBack hears [spoken] instead, which doesn't change every second. */
@Composable
internal fun Clock(text: String, spoken: String, style: TextStyle, color: Color = Color.Unspecified) =
    Text(text, Modifier.clearAndSetSemantics { contentDescription = spoken }, color, style = style, maxLines = 1, softWrap = false)
