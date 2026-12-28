package dev.nurserylog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette

private val segment = RoundedCornerShape(Radius.segment)
private val lift = Shadow(radius = 5.dp, color = Color(0x150B4336), offset = DpOffset(0.dp, 2.dp))

/**
 * A segmented group named by its [title], which TalkBack reads even when [showTitle] is off. Each option gets
 * the test tag from [tag]. Nothing is selected while [value] is not one of the [options], such as null for
 * something that was never recorded. TalkBack reads the [spoken] name of an option whose label is short for
 * something.
 */
@Composable
fun <T> Choices(
    title: String, options: List<Pair<T, String>>, value: T, onChange: (T) -> Unit, modifier: Modifier = Modifier,
    track: Color = palette.soft, tag: (T) -> String = { "choice-" + it.toString().lowercase() }, enabled: Boolean = true,
    spoken: (T) -> String? = { null }, showTitle: Boolean = true,
) {
    Column(modifier.available(enabled), verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.Bottom)) {
        // TalkBack hears the title as the name of the group instead.
        if (showTitle) Text(title, Modifier.clearAndSetSemantics {}, style = Type.label)
        EvenGrid(
            columns = options.size, gap = Spacing.inset,
            modifier = Modifier
                .selectableGroup()
                .semantics { contentDescription = title }
                .background(track, RoundedCornerShape(Radius.button))
                .padding(Spacing.inset),
        ) {
            options.forEach { (option, label) ->
                val selected = option == value
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .testTag(tag(option))
                        .then(if (selected) Modifier.dropShadow(segment, lift).background(palette.paper, segment) else Modifier)
                        .clip(segment)
                        .selectable(selected, enabled, Role.RadioButton) { onChange(option) }
                        .semantics { spoken(option)?.let { contentDescription = it } }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 3.dp, vertical = 8.dp),
                ) {
                    Text(
                        label, style = Type.label.copy(lineHeight = 1.25.em), textAlign = TextAlign.Center,
                        color = if (selected) palette.accent else palette.ink,
                    )
                }
            }
        }
    }
}
