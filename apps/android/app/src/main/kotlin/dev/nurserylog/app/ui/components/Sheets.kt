package dev.nurserylog.app.ui.components

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.glide
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.theme.scrim
import kotlinx.coroutines.launch

private val sheetShape = RoundedCornerShape(topStart = Radius.dialog, topEnd = Radius.dialog)

/**
 * A bottom sheet as tall as its content, which keeps a short form within reach of a thumb. [busy] blocks every
 * way of closing it while a request runs. While it is [held], only its close button and Back call [onClose],
 * which can ask first. [secure] keeps it out of screenshots.
 */
@Composable
fun BottomSheet(
    title: String, onClose: () -> Unit, busy: Boolean = false, held: Boolean = false, secure: Boolean = false,
    notice: (@Composable () -> Unit)? = null, actions: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val loose = !busy && !held
    val state = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    val canClose by rememberUpdatedState(loose)
    fun slideAway() {
        scope.launch {
            state.hide()
            // A tap or a change on its way out counts.
            if (canClose) onClose() else state.show()
        }
    }
    // A search behind the sheet would get the keyboard back when it closes.
    val dismissKeyboard = rememberKeyboardDismissal()
    LaunchedEffect(Unit) { dismissKeyboard() }
    ModalBottomSheet(
        onDismissRequest = onClose,
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        sheetState = state,
        sheetGesturesEnabled = loose,
        shape = sheetShape,
        containerColor = palette.paper,
        contentColor = palette.ink,
        scrimColor = palette.scrim,
        // The heading and its close button do the handle's job.
        dragHandle = null,
        properties = ModalBottomSheetProperties(
            securePolicy = if (secure) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
            shouldDismissOnBackPress = loose, shouldDismissOnClickOutside = loose,
        ),
    ) {
        BackHandler(held, onClose)
        FadeOutWindow()
        SheetScaffold(title, if (loose) ::slideAway else onClose, busy, notice, actions, content)
    }
}

/**
 * Before Android 9 something in every new window gets the focus. Without this it is the first text field,
 * which opens the keyboard and scrolls past everything above it.
 */
private fun Modifier.takesFirstFocus() = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) focusable() else this

/** For a sheet that is done, such as a saved form, and would otherwise be gone from one frame to the next. */
@Composable
private fun FadeOutWindow() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect { window?.setWindowAnimations(R.style.Sheet) }
}

/**
 * Title, close button, scrolling body and actions pinned below it, for a [BottomSheet]. On a very short
 * window, such as landscape with the keyboard open, everything scrolls together so the focused field stays
 * visible. The [notice] stands above the actions, or at the top when they scroll away.
 */
@Composable
fun SheetScaffold(
    title: String, onClose: () -> Unit, busy: Boolean = false, notice: (@Composable () -> Unit)? = null,
    actions: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(busy) {}
    BoxWithConstraints(
        Modifier.semantics { testTagsAsResourceId = true }.fillMaxWidth().background(palette.paper), Alignment.TopCenter,
    ) {
        val pinned = maxHeight >= 360.dp
        val scroll = rememberScrollState()
        // It can arrive while someone types further down, where only the field would move.
        LaunchedEffect(notice != null) { if (notice != null && !pinned) scroll.animateScrollTo(0) }
        Column(Modifier.widthIn(max = 640.dp).then(if (pinned) Modifier else Modifier.verticalScroll(scroll))) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .divided(if (pinned && scroll.canScrollBackward) palette.line else Color.Transparent)
                    .padding(start = 20.dp, end = Spacing.icon, top = 10.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.controls), verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, Modifier.weight(1f).takesFirstFocus().semantics { heading() }, style = Type.sheetTitle)
                IconAction(R.drawable.ic_x, "Close", onClose, enabled = !busy)
            }
            Column(
                // Another choice can add or remove fields. The title above and the actions below glide along.
                (if (pinned) Modifier.weight(1f, fill = false).animateContentSize(glide()).verticalScroll(scroll) else Modifier)
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = if (actions == null) 20.dp else Spacing.stack),
                verticalArrangement = Arrangement.spacedBy(Spacing.stack),
            ) {
                if (!pinned) notice?.invoke()
                content()
            }
            actions?.let {
                HorizontalDivider(color = if (pinned && scroll.canScrollForward) palette.line else Color.Transparent)
                Column(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = Spacing.controls, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (pinned) notice?.invoke()
                    it()
                }
            }
        }
    }
}
