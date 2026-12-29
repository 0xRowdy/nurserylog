package dev.nurserylog.app.ui.care

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.ui.components.BottomSheet
import dev.nurserylog.app.ui.components.EvenGrid
import dev.nurserylog.app.ui.components.SymbolBadge
import dev.nurserylog.core.Kind

/** Every activity, one tap away from its form. */
@Composable
fun ActivityPicker(app: AppModel) {
    // On its side a phone has room for two rows.
    val columns = if (LocalWindowInfo.current.containerDpSize.height < 480.dp) 6 else 3
    BottomSheet("Log an activity", onClose = { app.picker = false }) {
        EvenGrid(columns, gap = Spacing.inset, rowGap = 9.dp) {
            Kind.entries.forEach { kind ->
                Column(
                    Modifier
                        .testTag("pick-$kind")
                        .clip(RoundedCornerShape(Radius.shortcut))
                        .clickable(role = Role.Button) { app.log(kind) }
                        .heightIn(min = 90.dp)
                        .padding(vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SymbolBadge(kind.icon, tone = kind.tone, size = 46.dp)
                    Text(kind.label, style = Type.strong.copy(fontSize = Type.label.fontSize), textAlign = TextAlign.Center)
                }
            }
        }
    }
}
