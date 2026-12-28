package dev.nurserylog.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette

/** The web app fades a control that can't be used. Its colors stay the same. */
internal fun Modifier.available(enabled: Boolean) = if (enabled) this else alpha(.58f)

/** Lets the pressed state reach past a text whose edge lines up with the gutter. */
private fun Modifier.outset(amount: Dp) = layout { measurable, constraints ->
    val space = (amount * 2).roundToPx()
    val placeable = measurable.measure(constraints.offset(horizontal = space))
    layout((placeable.width - space).coerceAtLeast(0), placeable.height) { placeable.place(-space / 2, 0) }
}

/** Icons grow with the text beside them, and stop where they would take its room. */
internal val iconScale: Float
    @Composable get() = LocalDensity.current.fontScale.coerceIn(1f, 1.5f)

/** A decorative icon. Name the control around it instead. */
@Composable
fun Glyph(@DrawableRes icon: Int, modifier: Modifier = Modifier, size: Dp = 20.dp) {
    Icon(painterResource(icon), contentDescription = null, modifier.size(size * iconScale))
}

@Composable
fun PrimaryButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null, @DrawableRes trailingIcon: Int? = null, enabled: Boolean = true,
) = FilledAction(text, onClick, modifier, palette.accent, palette.onAccent, icon, trailingIcon, enabled)

@Composable
fun SecondaryButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null, @DrawableRes trailingIcon: Int? = null, enabled: Boolean = true, spoken: String = text,
) = FilledAction(text, onClick, modifier, palette.soft, palette.accent, icon, trailingIcon, enabled, spoken)

@Composable
fun DangerButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null, enabled: Boolean = true,
) = FilledAction(text, onClick, modifier, palette.delete, palette.white, icon, null, enabled)

/** An action without a background, flush with the text around it. Pass `palette.danger` for a destructive one. */
@Composable
fun TextAction(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = palette.accent,
    @DrawableRes icon: Int? = null, @DrawableRes trailingIcon: Int? = null, enabled: Boolean = true, spoken: String = text,
) {
    TextButton(
        onClick, modifier.outset(6.dp).available(enabled).widthIn(min = 48.dp), enabled,
        shape = RoundedCornerShape(Radius.button),
        colors = ButtonDefaults.textButtonColors(contentColor = color, disabledContentColor = color),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
    ) { ActionLabel(text, Type.action.copy(fontSize = Type.label.fontSize), icon, trailingIcon, 17.dp, spoken) }
}

/** A [TextAction] beside another one at the end of a dialog. */
@Composable
fun DialogAction(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = palette.accent, enabled: Boolean = true,
) = TextAction(text, onClick, modifier.padding(horizontal = 6.dp), color, enabled = enabled)

/** A round icon button. [label] is what TalkBack reads. */
@Composable
fun IconAction(
    @DrawableRes icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    color: Color = palette.ink, enabled: Boolean = true,
) {
    IconButton(
        onClick, modifier.size(48.dp).available(enabled), enabled,
        colors = IconButtonDefaults.iconButtonColors(contentColor = color, disabledContentColor = color),
    ) { Icon(painterResource(icon), label, Modifier.size(20.dp * iconScale)) }
}

@Composable
fun IconToggle(
    @DrawableRes icon: Int, label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val container = if (checked) palette.accent else Color.Transparent
    val content = if (checked) palette.onAccent else palette.ink
    IconToggleButton(
        checked, onCheckedChange, modifier.size(48.dp).available(enabled), enabled,
        colors = IconButtonDefaults.iconToggleButtonColors(container, content, container, content, container, content),
    ) { Icon(painterResource(icon), label, Modifier.size(20.dp * iconScale)) }
}

@Composable
private fun FilledAction(
    text: String, onClick: () -> Unit, modifier: Modifier, container: Color, content: Color,
    icon: Int?, trailingIcon: Int?, enabled: Boolean, spoken: String = text,
) {
    Button(
        onClick, modifier.heightIn(min = 46.dp).available(enabled), enabled,
        shape = RoundedCornerShape(Radius.button),
        colors = ButtonDefaults.buttonColors(container, content, container, content),
        elevation = null,
        contentPadding = PaddingValues(horizontal = 19.dp, vertical = 12.dp),
    ) { ActionLabel(text, Type.action, icon, trailingIcon, 18.dp, spoken) }
}

/** TalkBack reads what is [spoken] instead of the text, for one that only makes sense with what stands beside it. */
@Composable
private fun ActionLabel(text: String, style: TextStyle, icon: Int?, trailingIcon: Int?, iconSize: Dp, spoken: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.icon), verticalAlignment = Alignment.CenterVertically) {
        icon?.let { Glyph(it, size = iconSize) }
        val name = if (spoken == text) Modifier else Modifier.clearAndSetSemantics { contentDescription = spoken }
        Text(text, name.weight(1f, fill = false), style = style, textAlign = TextAlign.Center)
        trailingIcon?.let { Glyph(it, size = iconSize) }
    }
}
