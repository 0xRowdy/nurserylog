package dev.nurserylog.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.R
import dev.nurserylog.app.Tab
import dev.nurserylog.app.alerts.AlertChannel
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.care.ActivityPicker
import dev.nurserylog.app.ui.care.EntryFormScreen
import dev.nurserylog.app.ui.care.JournalScreen
import dev.nurserylog.app.ui.care.TodayScreen
import dev.nurserylog.app.ui.components.Toast
import dev.nurserylog.app.ui.components.rememberFieldInView
import dev.nurserylog.app.ui.connect.ConnectScreen
import dev.nurserylog.app.ui.family.FamilyScreen
import dev.nurserylog.app.ui.family.NotificationsSheet
import dev.nurserylog.app.ui.insights.InsightsScreen
import dev.nurserylog.core.Phase
import dev.nurserylog.core.State
import kotlinx.coroutines.delay

@get:DrawableRes
private val Tab.icon
    get() = when (this) {
        Tab.Today -> R.drawable.ic_house
        Tab.Journal -> R.drawable.ic_book_open
        Tab.Trends -> R.drawable.ic_chart_column
        Tab.Family -> R.drawable.ic_users_round
    }

@Composable
fun AppRoot(app: AppModel) = CompositionLocalProvider(
    LocalFormats provides rememberFormats(), LocalBringIntoViewSpec provides rememberFieldInView(),
) {
    Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }, color = palette.bg) {
        val state = app.snapshot.state
        when {
            state == null -> Box {
                if (app.snapshot.phase == Phase.boot) BootScreen(app) else ConnectScreen(app)
                ToastHost(
                    app,
                    Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 16.dp, vertical = Spacing.section),
                )
            }
            else -> {
                Home(app, state)
                app.edit?.let { EntryFormScreen(app, state, it) }
            }
        }
    }
}

@Composable
private fun Home(app: AppModel, state: State) {
    val screens = rememberSaveableStateHolder()
    val window = LocalWindowInfo.current.containerDpSize
    val rail = window.width >= 600.dp && window.height >= 480.dp
    val navigation = when {
        rail -> NavigationSuiteType.WideNavigationRailCollapsed
        window.width >= 600.dp -> NavigationSuiteType.ShortNavigationBarMedium
        else -> NavigationSuiteType.ShortNavigationBarCompact
    }
    val labelStyle = rememberLabelStyle(barWidth = window.width)
    val timing = remember(state.entries) { state.entries.any { it.running } }

    Ticks(app, everySecond = state.newborn.enabled || timing)
    BackHandler(app.tab != Tab.Today && app.edit == null) { app.tab = Tab.Today }
    NavigationSuiteScaffold(
        navigationSuiteType = navigation,
        containerColor = palette.bg,
        contentColor = palette.ink,
        navigationItems = {
            Tab.entries.forEach { tab ->
                NavigationSuiteItem(
                    selected = app.tab == tab, onClick = { app.open(tab) },
                    icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                    label = {
                        Text(tab.name, maxLines = 1, softWrap = false, style = labelStyle)
                    },
                    modifier = Modifier.testTag("tab-" + tab.name.lowercase()),
                    navigationSuiteType = navigation,
                )
            }
        },
    ) {
        Box(Modifier.edge(besideRail = rail)) {
            screens.SaveableStateProvider(app.tab) {
                when (app.tab) {
                    Tab.Today -> TodayScreen(
                        app, state, setupAlerts = { app.notifications = true }.takeIf {
                            !app.isDemo && (!app.alerts.isActive || AlertChannel.feed in app.alerts.off)
                        },
                    )
                    Tab.Journal -> JournalScreen(app, state)
                    Tab.Trends -> InsightsScreen(app, state)
                    Tab.Family -> FamilyScreen(app, state)
                }
            }
            // Above the button that these two have.
            val room = if (app.tab == Tab.Today || app.tab == Tab.Journal) 84.dp else Spacing.gutter
            ToastHost(app, Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = room))
        }
    }
    if (app.picker) ActivityPicker(app)
    if (app.notifications) NotificationsSheet(app, state.newborn.enabled)
}

/**
 * The text of every tab. On a small phone with large text the labels shrink to their quarter of the bar
 * rather than break, all to the size at which the longest one fits.
 */
@Composable
private fun rememberLabelStyle(barWidth: Dp): TextStyle {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val room = with(LocalDensity.current) { (barWidth / Tab.entries.size - labelMargin * 2).roundToPx() }
    return remember(measurer, room) {
        val normal = Type.navigation
        fun fits(style: TextStyle) = Tab.entries.all { measurer.measure(it.name, style, softWrap = false).size.width <= room }
        generateSequence(normal.fontSize.value) { it - .25f }.map { normal.copy(fontSize = it.sp) }.first { it.fontSize.value <= 6 || fits(it) }
    }
}

private val labelMargin = 4.dp

/** The hairline between the content and the bar below it, or the rail before it. */
@Composable
private fun Modifier.edge(besideRail: Boolean): Modifier {
    val color = palette.line
    return drawWithContent {
        drawContent()
        val half = .5.dp.toPx()
        val x = if (layoutDirection == LayoutDirection.Ltr) half else size.width - half
        if (besideRail) drawLine(color, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
        else drawLine(color, Offset(0f, size.height - half), Offset(size.width, size.height - half), 1.dp.toPx())
    }
}

@Composable
private fun Ticks(app: AppModel, everySecond: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, everySecond) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                app.tick()
                delay(if (everySecond) 1_000 - app.now % 1_000 else 15_000)
            }
        }
    }
}

/** Confirms a change with a message and a short vibration. */
@Composable
private fun ToastHost(app: AppModel, modifier: Modifier = Modifier) {
    val toast = app.toast ?: return
    val haptics = LocalHapticFeedback.current
    val accessibility = LocalAccessibilityManager.current
    val visible = remember(toast) { MutableTransitionState(false).apply { targetState = true } }
    LaunchedEffect(toast) {
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        val shown = if (toast.text.length > 50) 6_000L else 2_700L
        delay(accessibility?.calculateRecommendedTimeoutMillis(shown, containsText = true) ?: shown)
        visible.targetState = false
        delay(200)
        if (app.toast === toast) app.toast = null
    }
    AnimatedVisibility(visible, modifier, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut()) { Toast(toast.text) }
}
