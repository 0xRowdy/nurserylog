package dev.nurserylog.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.outline
import dev.nurserylog.app.theme.palette

private val fieldShape = RoundedCornerShape(Radius.field)

/**
 * Compose scrolls only the line with the cursor into view. This adds the room of another line and the
 * border on both sides, so the keyboard or a pinned button never cuts through the field or its label.
 */
@Composable
fun rememberFieldInView(): BringIntoViewSpec {
    val margin = with(LocalDensity.current) { 23.sp.toPx() + 18.dp.toPx() }
    return remember(margin) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) =
                super.calculateScrollDistance(offset - margin, size + 2 * margin, containerSize)
        }
    }
}

private val fieldHeight = 48.dp

/**
 * Puts the on-screen keyboard away once a finger is done typing. Without it the keyboard returns as soon as
 * a picker closes. Someone who moves through the screen with real keys keeps their place.
 */
@Composable
internal fun rememberKeyboardDismissal(): () -> Unit {
    val focus = LocalFocusManager.current
    val input = LocalInputModeManager.current
    return { if (input.inputMode == InputMode.Touch) focus.clearFocus() }
}

/**
 * A labelled text field, taller than one line when [minLines] is above one. With [showLabel] off the
 * label is still read aloud. A [readOnly] text can be selected but not changed, and [clearable] adds
 * a button that empties the field. Read the text from [state] when the form is submitted.
 */
@Composable
fun TextInput(
    label: String, state: TextFieldState, modifier: Modifier = Modifier,
    placeholder: String = "", showLabel: Boolean = true, @DrawableRes icon: Int? = null, minLines: Int = 1,
    maxLength: Int = Int.MAX_VALUE, enabled: Boolean = true, keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onKeyboardAction: KeyboardActionHandler? = null, readOnly: Boolean = false, clearable: Boolean = false,
) = TextInput(
    label, state, modifier, placeholder, showLabel, icon, minLines, InputTransformation.maxLengthTrim(maxLength),
    enabled, keyboardOptions, onKeyboardAction, readOnly, clearable,
)

/** Digits in any script and one decimal point. Core's `EntryDraft` reads the same digits and separators. */
@Composable
fun NumberInput(
    label: String, state: TextFieldState, modifier: Modifier = Modifier, placeholder: String = "0", decimal: Boolean = true,
    enabled: Boolean = true,
) = TextInput(
    label, state, modifier, placeholder, true, null, 1, if (decimal) Decimal else Whole, enabled,
    KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number, imeAction = ImeAction.Next), null,
    readOnly = false, clearable = false,
)

private val Decimal = InputTransformation {
    asCharSequence().forEachIndexed { i, char -> if (char in ",٫，．") replace(i, i + 1, ".") }
    val text = asCharSequence()
    if (!text.codePoints().allMatch { it.isDigit || it == '.'.code } || text.count { it == '.' } > 1) revertAllChanges()
}

private val Whole = InputTransformation { if (!asCharSequence().codePoints().allMatch { it.isDigit }) revertAllChanges() }

private val Int.isDigit get() = Character.digit(this, 10) >= 0

@Composable
private fun TextInput(
    label: String, state: TextFieldState, modifier: Modifier, placeholder: String, showLabel: Boolean, icon: Int?, minLines: Int,
    transformation: InputTransformation, enabled: Boolean, keyboardOptions: KeyboardOptions, onKeyboardAction: KeyboardActionHandler?,
    readOnly: Boolean, clearable: Boolean,
) {
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    BasicTextField(
        state,
        modifier.fillMaxWidth().available(enabled).then(if (showLabel) Modifier else Modifier.semantics { contentDescription = label }),
        enabled = enabled, readOnly = readOnly, inputTransformation = transformation,
        textStyle = Type.input.copy(color = palette.ink), cursorBrush = SolidColor(palette.accent),
        keyboardOptions = keyboardOptions, onKeyboardAction = onKeyboardAction,
        lineLimits = if (minLines == 1) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(minLines),
        interactionSource = interactions,
        // The label sits inside the decoration so TalkBack reads it with the field.
        decorator = { input ->
            Labelled(label.takeIf { showLabel }) {
                InputFrame(
                    focused, icon = icon, topAligned = minLines > 1,
                    trailing = if (!clearable || state.text.isEmpty()) null
                    else ({ IconAction(R.drawable.ic_x, "Clear ${label.lowercase()}", { state.clearText() }, color = palette.muted) }),
                ) {
                    if (state.text.isEmpty()) Text(placeholder, style = Type.input, color = palette.muted)
                    input()
                }
            }
        },
    )
}

/**
 * A field that opens a menu. It shows the [placeholder] while [value] is not one of the [options], muted
 * when there is no value at all. [minHeight] matches it to a taller control beside it.
 */
@Composable
fun <T> SelectInput(
    label: String, options: List<Pair<T, String>>, value: T, onChange: (T) -> Unit, modifier: Modifier = Modifier,
    showLabel: Boolean = true, enabled: Boolean = true, placeholder: String = "Not recorded", minHeight: Dp = fieldHeight,
) {
    var open by remember { mutableStateOf(false) }
    val current = options.find { it.first == value }
    PickerField(
        label, current?.second ?: placeholder, { open = true }, modifier, showLabel,
        trailingIcon = R.drawable.ic_chevron_right, trailingTurns = true, enabled = enabled, muted = current == null && value == null,
        unbreakable = true, minHeight = minHeight,
    ) {
        DropdownMenu(
            open, { open = false }, shape = RoundedCornerShape(Radius.button), containerColor = palette.paper,
            border = BorderStroke(1.dp, palette.line),
        ) {
            options.forEach { (option, text) ->
                val selected = option == value
                val color = if (selected) palette.accent else palette.ink
                DropdownMenuItem(
                    { Text(text, style = if (selected) Type.label.copy(fontSize = Type.input.fontSize) else Type.input) },
                    onClick = { open = false; onChange(option) },
                    modifier = Modifier.semantics { this.selected = selected },
                    trailingIcon = if (selected) ({ Glyph(R.drawable.ic_check, size = 18.dp) }) else null,
                    colors = MenuDefaults.itemColors(textColor = color, trailingIconColor = color),
                )
            }
        }
    }
}

/**
 * Looks like an input and opens a menu or a picker. An [unbreakable] value stays on one line and
 * shrinks when even a full row is too narrow for it. [menu] drops down from the field.
 */
@Composable
internal fun PickerField(
    label: String, value: String, onClick: () -> Unit, modifier: Modifier = Modifier, showLabel: Boolean = true,
    @DrawableRes trailingIcon: Int, trailingTurns: Boolean = false, enabled: Boolean = true, muted: Boolean = false,
    unbreakable: Boolean = false, minHeight: Dp = fieldHeight, menu: @Composable () -> Unit = {},
) {
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val dismissKeyboard = rememberKeyboardDismissal()
    Labelled(
        label.takeIf { showLabel },
        modifier
            .available(enabled)
            .clickable(interactions, indication = null, enabled, role = Role.DropdownList) { dismissKeyboard(); onClick() }
            .semantics(mergeDescendants = true) { if (!showLabel) contentDescription = "$label, $value" },
    ) {
        Box {
            // The description above already has the value, and TalkBack would read it twice.
            val silent = if (showLabel) Modifier else Modifier.clearAndSetSemantics {}
            InputFrame(focused, silent.clip(fieldShape).indication(interactions, ripple()), minHeight = minHeight) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.icon), verticalAlignment = Alignment.CenterVertically) {
                    val color = if (muted) palette.muted else palette.ink
                    // Without spaces to break at, a grid stacks its cells before the value has to shrink.
                    if (unbreakable) Text(
                        value.replace(' ', '\u00A0'), Modifier.weight(1f).clearAndSetSemantics { text = AnnotatedString(value) },
                        color, style = Type.input, maxLines = 1, softWrap = false,
                        autoSize = TextAutoSize.StepBased(8.sp, Type.input.fontSize),
                    ) else Text(value, Modifier.weight(1f), color, style = Type.input)
                    Glyph(trailingIcon, if (trailingTurns) Modifier.rotated() else Modifier, size = 17.dp)
                }
            }
            menu()
        }
    }
}

/** A switch with its label. The whole row is the target. */
@Composable
fun ToggleRow(
    label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier,
    detail: String? = null, enabled: Boolean = true,
) {
    Row(
        modifier
            .fillMaxWidth()
            .available(enabled)
            .toggleable(checked, enabled, Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.controls), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = Type.label.copy(fontSize = Type.body.fontSize))
            detail?.let { Text(it, style = Type.small, color = palette.muted) }
        }
        Switch(
            checked, onCheckedChange = null, enabled = enabled,
            // A thumb with content keeps one size in both positions, like the web switch.
            thumbContent = { Spacer(Modifier.size(SwitchDefaults.IconSize)) },
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.paper, checkedTrackColor = palette.accent,
                uncheckedThumbColor = palette.paper, uncheckedTrackColor = palette.muted, uncheckedBorderColor = Color.Transparent,
                disabledCheckedThumbColor = palette.paper, disabledCheckedTrackColor = palette.accent,
                disabledUncheckedThumbColor = palette.paper, disabledUncheckedTrackColor = palette.muted,
                disabledUncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

/** A label over its field. Beside a taller neighbor both move down, so the boxes of a row line up. */
@Composable
internal fun Labelled(label: String?, modifier: Modifier = Modifier, enabled: Boolean = true, field: @Composable () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom)) {
        label?.let { Text(it, Modifier.available(enabled), color = palette.ink, style = Type.label) }
        field()
    }
}

@Composable
internal fun InputFrame(
    focused: Boolean, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, topAligned: Boolean = false,
    trailing: (@Composable () -> Unit)? = null, minHeight: Dp = fieldHeight, content: @Composable () -> Unit,
) {
    val border: Pair<Dp, Color> = if (focused) 2.dp to palette.focus else 1.dp to palette.outline
    Row(
        modifier
            .fillMaxWidth()
            .background(palette.paper, fieldShape)
            .border(border.first, border.second, fieldShape)
            .heightIn(min = minHeight),
        verticalAlignment = if (topAligned) Alignment.Top else Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).padding(start = 12.dp, end = if (trailing == null) 12.dp else 0.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            icon?.let { CompositionLocalProvider(LocalContentColor provides palette.muted) { Glyph(it, size = 19.dp) } }
            Box(Modifier.weight(1f)) { content() }
        }
        trailing?.invoke()
    }
}
