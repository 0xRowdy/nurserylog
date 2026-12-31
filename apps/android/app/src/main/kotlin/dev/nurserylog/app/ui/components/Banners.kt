package dev.nurserylog.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.dangerBg
import dev.nurserylog.app.theme.palette

private val bannerShape = RoundedCornerShape(Radius.photo)

@Composable
fun DemoBanner(onExit: () -> Unit, modifier: Modifier = Modifier) = Banner(
    "Demo family · Changes are temporary", 13.3.sp, 11.dp, "Exit demo", onExit, "demo-exit", palette.diaper, palette.diaperBg,
    modifier,
)

/** Shown while a live log may be stale. */
@Composable
fun PausedBanner(onRetry: () -> Unit, modifier: Modifier = Modifier) =
    RetryBanner("Updates paused. Your log may be out of date.", onRetry, modifier.testTag("sync-error"), "sync-retry")

/** Something went wrong that another try may fix. */
@Composable
fun RetryBanner(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier, retryTag: String = "retry") = Banner(
    message, 14.4.sp, 15.dp, "Retry", onRetry, retryTag, palette.danger, palette.dangerBg, actionColor = palette.accent,
    modifier = modifier, announced = true,
    icon = R.drawable.ic_cloud_off, actionIcon = R.drawable.ic_refresh_cw,
)

/** A failed action. Give it the `form-error` tag inside a form. */
@Composable
fun ErrorBanner(message: String, modifier: Modifier = Modifier) {
    Text(
        message, style = Type.strong.copy(fontWeight = FontWeight(600)), color = palette.danger,
        modifier = modifier
            .semantics { liveRegion = LiveRegionMode.Assertive }
            .fillMaxWidth()
            .background(palette.dangerBg, bannerShape)
            .padding(horizontal = 15.dp, vertical = 12.dp),
    )
}

/** A short confirmation. `ToastHost` shows it. */
@Composable
fun Toast(message: String, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalContentColor provides palette.paper) {
        Row(
            modifier
                .testTag("toast")
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                .background(palette.ink, RoundedCornerShape(32.dp))
                .padding(horizontal = 22.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.icon), verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(R.drawable.ic_check, size = 17.dp)
            Text(message, style = Type.label.copy(fontSize = Type.body.fontSize))
        }
    }
}

/** The message wraps beside its action. Large text or a narrow window puts the action below instead. */
@Composable
private fun Banner(
    text: String, size: TextUnit, inset: Dp, action: String, onAction: () -> Unit, actionTag: String, color: Color, tint: Color, modifier: Modifier,
    @DrawableRes icon: Int? = null, @DrawableRes actionIcon: Int? = null, actionColor: Color = color, announced: Boolean = false,
) = CompositionLocalProvider(LocalContentColor provides color) {
    BoxWithConstraints(modifier.fillMaxWidth().background(tint, bannerShape).padding(horizontal = inset, vertical = 4.dp)) {
        val message = @Composable { width: Modifier ->
            Row(
                width.padding(vertical = Spacing.icon),
                horizontalArrangement = Arrangement.spacedBy(Spacing.icon), verticalAlignment = Alignment.CenterVertically,
            ) {
                icon?.let { Glyph(it) }
                Text(
                    text, if (announced) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
                    style = Type.label.copy(fontSize = size, fontWeight = FontWeight(600)),
                )
            }
        }
        val button = @Composable {
            Row(
                Modifier.testTag(actionTag).clickable(role = Role.Button, onClick = onAction).heightIn(min = 48.dp).widthIn(min = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.icon), verticalAlignment = Alignment.CenterVertically,
            ) {
                actionIcon?.let { CompositionLocalProvider(LocalContentColor provides actionColor) { Glyph(it, size = 15.dp) } }
                Text(
                    action, color = actionColor, textDecoration = TextDecoration.Underline,
                    style = Type.strong.copy(fontSize = size, fontWeight = FontWeight(750)),
                )
            }
        }
        if (isCramped) Column { message(Modifier); button() }
        else Row(horizontalArrangement = Arrangement.spacedBy(Spacing.icon), verticalAlignment = Alignment.CenterVertically) {
            message(Modifier.weight(1f))
            button()
        }
    }
}
