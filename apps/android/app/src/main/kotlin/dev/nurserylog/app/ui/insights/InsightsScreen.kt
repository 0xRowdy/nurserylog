package dev.nurserylog.app.ui.insights

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.InsightsPage
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.ScreenScaffold
import dev.nurserylog.app.ui.components.Choices
import dev.nurserylog.core.State
import kotlinx.coroutines.delay

internal val insightHeading = Type.title.copy(fontSize = 19.2.sp, lineHeight = 1.3.em)
internal val caption = Type.label.copy(fontSize = 14.sp, fontWeight = FontWeight(600))
internal val note = Type.body.copy(fontSize = 14.4.sp, lineHeight = 1.5.em)
internal val prose = Type.body.copy(lineHeight = 1.5.em)
internal val rowText = Type.body.copy(lineHeight = 1.4.em)
internal val rowTitle = Type.strong.copy(lineHeight = 1.4.em)
private val readingTitle = insightHeading.copy(fontSize = 15.2.sp)
private val readingValue = Type.strong.copy(fontSize = 25.6.sp, lineHeight = 1.35.em)

/** The inset of a panel's content on every page. */
internal val panelInset = 16.dp

/** Nothing was logged. */
internal const val NONE = "—"

/** How TalkBack reads a total. A dash on its own is easily missed. */
internal fun spokenTotal(text: String) = if (text == NONE) "not logged" else text

/**
 * Trends, Growth and Report. Each page only describes its list items, so the segments stay in place,
 * and keep TalkBack's focus, while the page below them changes.
 */
@Composable
fun InsightsScreen(app: AppModel, state: State) {
    val (title, page) = when (app.insightsPage) {
        InsightsPage.Trends -> "Trends" to trends(app, state)
        InsightsPage.Growth -> "Growth" to growth(app, state)
        InsightsPage.Report -> "Pediatrician report" to report(app, state)
    }
    // Another page starts at the top. The same one keeps its place when the phone turns.
    val list = key(app.insightsPage) { rememberLazyListState() }
    ScreenScaffold(app, title, listState = list) {
        item("pages") {
            Choices(
                "Insights", InsightsPage.entries.map { it to it.name }, app.insightsPage, { app.insightsPage = it },
                Modifier.padding(bottom = 22.dp), track = palette.line, tag = { "insights-" + it.name.lowercase() }, showTitle = false,
            )
        }
        page()
    }
}

@Composable
internal fun InsightHeading(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.semantics { heading() }, style = insightHeading)

/** How long an outdated result may stay. Its successor is usually ready before that, so nothing flickers. */
private const val GRACE_MS = 300L

/**
 * Holds the place of a result that no longer matches the screen, until its successor arrives. Without being
 * placed it can't be seen, touched or read by TalkBack.
 */
@Composable
internal fun Modifier.showWhile(current: Boolean): Modifier {
    var shown by remember { mutableStateOf(current) }
    LaunchedEffect(current) {
        if (!current) delay(GRACE_MS)
        shown = current
    }
    return layout { measurable, constraints ->
        val result = measurable.measure(constraints)
        layout(result.width, result.height) { if (current || shown) result.place(0, 0) }
    }
}

/** The value a chart is about. TalkBack reads it as one element, and unasked when it changes while [announced]. */
@Composable
internal fun Reading(title: String, value: String, modifier: Modifier = Modifier, detail: String? = null, announced: Boolean = false) {
    Column(
        modifier.clearAndSetSemantics {
            contentDescription = listOfNotNull(title, value, detail).joinToString(", ")
            if (announced) liveRegion = LiveRegionMode.Polite
        },
    ) {
        Text(title, style = readingTitle, color = palette.muted)
        Text(value, Modifier.padding(vertical = 2.dp), style = readingValue)
        detail?.let { Text(it, style = prose.copy(fontSize = readingTitle.fontSize), color = palette.muted) }
    }
}

/** What stands in for a chart without data. */
@Composable
internal fun NoChart(title: String, text: String) = Column(Modifier.padding(top = 28.dp, bottom = 6.dp)) {
    InsightHeading(title)
    Text(text, Modifier.padding(top = 7.dp), style = prose, color = palette.muted)
}
