package dev.nurserylog.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette

/** The foreground and background that identify an activity everywhere it appears. */
@Immutable
data class Tone(val color: Color, val tint: Color)

val neutralTone: Tone
    @Composable get() = Tone(palette.accent, palette.soft)

private val panelShape = RoundedCornerShape(Radius.panel)

/** A white card with a hairline border. Children clip to its corners. */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(panelShape).background(palette.paper).border(1.dp, palette.line, panelShape),
        content = content,
    )
}

/** The hairline under a row in a list. */
@Composable
fun Modifier.divided(color: Color = palette.line): Modifier = drawBehind {
    val y = size.height - .5.dp.toPx()
    drawLine(color, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
}

/** A section title with an optional action at the end. */
@Composable
fun SectionHeading(text: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f).semantics { heading() }, style = Type.title)
        action()
    }
}

/** A label and its value. TalkBack reads them together. */
@Composable
fun StatRow(label: String, value: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().divided().padding(vertical = 13.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(Spacing.icon),
    ) {
        Text(label, Modifier.weight(1f), color = palette.muted)
        Text(value, style = Type.strong, textAlign = TextAlign.End)
    }
}

/** A settings row that opens something. [detail] explains it on a second line. */
@Composable
fun MenuRow(
    @DrawableRes icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, value: String? = null,
    detail: String? = null, @DrawableRes trailingIcon: Int = R.drawable.ic_chevron_right,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(vertical = if (detail == null) Spacing.inset else Spacing.icon),
        horizontalArrangement = Arrangement.spacedBy(Spacing.controls), verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(icon)
        Column(Modifier.weight(1f)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.controls), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(label, style = Type.label.copy(fontSize = Type.body.fontSize))
                value?.let { Text(it, style = Type.small, color = palette.muted) }
            }
            detail?.let { Text(it, style = Type.small, color = palette.muted) }
        }
        CompositionLocalProvider(LocalContentColor provides palette.muted) { Glyph(trailingIcon, size = 17.dp) }
    }
}

/** An activity icon in its tinted circle. */
@Composable
fun SymbolBadge(@DrawableRes icon: Int, modifier: Modifier = Modifier, tone: Tone = neutralTone, size: Dp = 40.dp) {
    CompositionLocalProvider(LocalContentColor provides tone.color) {
        Box(modifier.size(size).background(tone.tint, CircleShape), Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, Modifier.size(22.dp))
        }
    }
}

/** A caregiver's initial. TalkBack skips it, because the name stands beside it. */
@Composable
fun Avatar(name: String, modifier: Modifier = Modifier) {
    Box(modifier.clearAndSetSemantics {}.size(44.dp).background(palette.soft, CircleShape), Alignment.Center) {
        Text(name.take(1).uppercase(), style = initial, color = palette.accent)
    }
}

/** One em high, so that large text still fits the circle. */
private val initial = Type.strong.copy(fontSize = 18.4.sp, fontWeight = FontWeight(760), lineHeight = 1.em)

/** A tinted shortcut that shrinks slightly while pressed. */
@Composable
fun QuickTile(label: String, @DrawableRes icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier, tone: Tone = neutralTone) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .96f else 1f, tween(170), label = "press")
    CompositionLocalProvider(LocalContentColor provides tone.color) {
        Column(
            modifier
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(RoundedCornerShape(Radius.button))
                .background(tone.tint)
                .clickable(interactions, ripple(), role = Role.Button, onClick = onClick)
                .heightIn(min = 76.dp)
                .padding(horizontal = Spacing.inset, vertical = Spacing.controls),
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Glyph(icon, size = 24.dp)
            Text(label, style = Type.strong.copy(fontSize = Type.label.fontSize), textAlign = TextAlign.Center)
        }
    }
}

/** What a list shows before it has anything in it. */
@Composable
fun EmptyState(
    @DrawableRes icon: Int, title: String, text: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {},
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = Spacing.gutter, vertical = 36.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.controls), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CompositionLocalProvider(LocalContentColor provides palette.muted) { Glyph(icon, size = 32.dp) }
        Text(title, Modifier.semantics { heading() }, style = Type.subheading)
        Text(text, Modifier.widthIn(max = 280.dp), color = palette.muted, textAlign = TextAlign.Center)
        action()
    }
}

/** Help that opens in place, like `details` on the web. Its text is small and muted. */
@Composable
fun Disclosure(summary: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) { open = !open }
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
                .heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.icon), verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalContentColor provides palette.accent) {
                Glyph(R.drawable.ic_chevron_right, if (open) Modifier.rotated() else Modifier, size = 16.dp)
                Text(summary, style = Type.action.copy(fontSize = Type.body.fontSize))
            }
        }
        AnimatedVisibility(open) {
            CompositionLocalProvider(LocalContentColor provides palette.muted, LocalTextStyle provides Type.help) {
                Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
            }
        }
    }
}

/** The mark and the name. On the welcome artwork it is [framed], so the mark stands out from the night sky. */
@Composable
fun Wordmark(modifier: Modifier = Modifier, color: Color = palette.ink, framed: Boolean = false) {
    val mark = if (framed) Modifier.size(30.dp).background(Color(0xFFFFF1CD), RoundedCornerShape(Radius.segment)).padding(1.dp)
    else Modifier.size(34.dp)
    Row(
        modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(painterResource(R.drawable.mark), contentDescription = null, mark)
        Text("NurseryLog", style = Type.wordmark, color = color)
    }
}

/** The generated set has one chevron. Pointing down is a quarter turn. */
internal fun Modifier.rotated() = rotate(90f)
