package dev.nurserylog.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.animateFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.components.DemoBanner
import dev.nurserylog.app.ui.components.Glyph
import dev.nurserylog.app.ui.components.PausedBanner
import dev.nurserylog.app.ui.components.divided
import kotlin.math.abs

/**
 * The frame of every tab: title and sync status in the app bar, then [subtitle], the demo or
 * paused-updates banner and the screen's own [content] in one scrolling list. [showLog] adds the
 * Log activity button and room to scroll past it. The button makes way for the items with a key in
 * [logAvoids]. Side gutters are already applied to every item.
 */
@Composable
fun ScreenScaffold(
    app: AppModel, title: String, subtitle: String? = null, showLog: Boolean = false, logAvoids: Set<String> = emptySet(),
    listState: LazyListState = rememberLazyListState(), content: LazyListScope.() -> Unit,
) {
    val lifted by remember(listState) { derivedStateOf { listState.canScrollBackward } }
    val slack = with(LocalDensity.current) { 24.dp.toPx() }
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    val reading = remember(listState, slack) { Reading(listState, slack) { dragged } }
    LaunchedEffect(app, listState) { app.returns.collect { listState.animateScrollToItem(0) } }
    Scaffold(
        containerColor = palette.bg,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = { ScreenBar(title, lifted) { Status(app) } },
    ) { bars ->
        BoxWithConstraints(
            // Starts below the bar instead of behind it, where a pinned heading would be out of sight.
            Modifier
                .padding(top = bars.calculateTopPadding())
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .nestedScroll(reading),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(), listState,
                PaddingValues(
                    start = gutter, end = gutter,
                    bottom = bars.calculateBottomPadding() + if (showLog) logRoom else Spacing.section,
                ),
            ) {
                subtitle?.let {
                    item("subtitle") { Text(it, Modifier.padding(bottom = 18.dp), style = Type.subtitle, color = palette.muted) }
                }
                if (app.isDemo) item("demo") { DemoBanner(app::exitDemo, Modifier.padding(bottom = 14.dp)) }
                if (app.isPaused) item("paused") {
                    // TalkBack only announces a new banner, so every failed try gets one.
                    key(app.refreshAttempts) { PausedBanner(app::refresh, Modifier.padding(bottom = 14.dp)) }
                }
                if (app.snapshot.storageProblem != null) item("storage") { StorageBanner(app, Modifier.padding(bottom = 14.dp)) }
                content()
            }
            if (showLog) LogButton(
                { app.picker = true },
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = logMargin, bottom = bars.calculateBottomPadding() + logMargin)
                    .animateFloatingActionButton(
                        // Beside the content of a wide window only the keyboard leaves no room for it.
                        visible = !isKeyboardOpen() &&
                            (gutter >= logSize + logMargin || !isLogInTheWay(listState, reading, logAvoids)),
                        alignment = Alignment.Center,
                    ),
            )
        }
    }
}

private val logSize = 56.dp
private val logMargin = 16.dp

/** Room below the last item to scroll it clear of the button. */
private val logRoom = logSize + logMargin * 2

/** Before Android 11, `isImeVisible` can stay true after the keyboard has closed. Its height is right. */
@Composable
private fun isKeyboardOpen(): Boolean {
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    val isOpen by remember(keyboard, density) { derivedStateOf { keyboard.getBottom(density) > 0 } }
    return isOpen
}

/**
 * The button floats over the times at the end of each row. So it leaves while someone reads on and is back as
 * soon as they turn around or reach either end. It never covers a control in an item that it [avoids].
 * TalkBack, Switch Access and a keyboard scroll without a drag, and for them the button stays.
 */
@Composable
private fun isLogInTheWay(list: LazyListState, reading: Reading, avoids: Set<String>): Boolean {
    val density = LocalDensity.current
    val inTheWay by remember(list, reading, avoids, density) {
        derivedStateOf {
            val info = list.layoutInfo
            // It hovers in the room below the last item, one margin from either end.
            val top = info.viewportEndOffset - info.afterContentPadding + with(density) { logMargin.toPx() }
            val bottom = top + with(density) { logSize.toPx() }
            reading.isOnward && list.canScrollBackward && list.canScrollForward ||
                info.visibleItemsInfo.any { it.key in avoids && it.offset < bottom && it.offset + it.size > top }
        }
    }
    return inTheWay
}

/** Which way a finger moves through a [list]. A thumb that wavers as it lifts, less than [slack], isn't turning around. A flick is. */
private class Reading(
    private val list: LazyListState, private val slack: Float, private val isDragged: () -> Boolean,
) : NestedScrollConnection {
    var isOnward by mutableStateOf(false)
        private set
    private var travelled = 0f

    /** Leaving either end starts over, whichever way led there. */
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (!list.canScrollBackward || !list.canScrollForward) {
            isOnward = false
            travelled = 0f
        }
        return Offset.Zero
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (!isDragged()) return Offset.Zero
        if (consumed.y * travelled < 0) travelled = 0f
        travelled += consumed.y
        if (abs(travelled) > slack) isOnward = travelled < 0
        return Offset.Zero
    }

    /** Only a finger flings. The list goes on by itself, further than the finger went. */
    override suspend fun onPreFling(available: Velocity): Velocity {
        if (abs(available.y) > slack * 10) isOnward = available.y < 0
        return Velocity.Zero
    }
}

/**
 * The space on each side of the content, which is at most 720 dp wide. The bar and the list both measure
 * inside the system bars and cutouts, so the title lines up with the content on any screen.
 */
private val BoxWithConstraintsScope.gutter: Dp
    get() = maxOf(if (maxWidth <= 360.dp) Spacing.controls else Spacing.gutter, (maxWidth - 720.dp) / 2)

/** Grows with the text size. The status moves below a long title instead of cutting it off. */
@Composable
private fun ScreenBar(title: String, lifted: Boolean, status: @Composable () -> Unit) {
    val container by animateColorAsState(if (lifted) palette.paper else palette.bg, label = "bar")
    BoxWithConstraints(
        Modifier
            .background(container)
            .then(if (lifted) Modifier.divided() else Modifier)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        FlowRow(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = gutter, vertical = Spacing.icon),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.Center,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, Modifier.padding(end = Spacing.controls).semantics { heading() }, style = Type.headline)
            status()
        }
    }
}

@Composable
private fun Status(app: AppModel) {
    val (label, icon) = when {
        app.isDemo -> "Demo" to null
        app.snapshot.connected -> "Synced" to R.drawable.ic_check
        else -> "Reconnecting" to R.drawable.ic_cloud_off
    }
    CompositionLocalProvider(LocalContentColor provides palette.accent) {
        Row(
            Modifier.testTag("status").semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            icon?.let { Glyph(it, size = 15.dp) }
            Text(label, style = Type.label.copy(fontSize = Type.small.fontSize))
        }
    }
}

@Composable
private fun LogButton(onClick: () -> Unit, modifier: Modifier) {
    FloatingActionButton(
        onClick, modifier.testTag("log-activity"), CircleShape, containerColor = palette.accent, contentColor = palette.onAccent,
    ) { Icon(painterResource(R.drawable.ic_plus), "Log activity") }
}
