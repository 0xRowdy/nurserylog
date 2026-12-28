package dev.nurserylog.app.ui.insights

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.mix
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.LocalFormats
import dev.nurserylog.app.ui.care.rememberNow
import dev.nurserylog.app.ui.care.tone
import dev.nurserylog.app.ui.components.Disclosure
import dev.nurserylog.app.ui.components.Glyph
import dev.nurserylog.app.ui.components.IconAction
import dev.nurserylog.app.ui.components.Panel
import dev.nurserylog.app.ui.components.SecondaryButton
import dev.nurserylog.app.ui.components.SelectInput
import dev.nurserylog.app.ui.components.iconScale
import dev.nurserylog.app.ui.components.isCramped
import dev.nurserylog.core.DayTotals
import dev.nurserylog.core.Kind
import dev.nurserylog.core.SleepEstimate
import dev.nurserylog.core.State
import dev.nurserylog.core.Totals
import dev.nurserylog.core.Units
import dev.nurserylog.core.computeAxis
import dev.nurserylog.core.dailyTotals
import dev.nurserylog.core.dateKey
import dev.nurserylog.core.duration
import dev.nurserylog.core.localDay
import dev.nurserylog.core.plural
import dev.nurserylog.core.sleepEstimate
import dev.nurserylog.core.totalsText
import dev.nurserylog.core.volume
import dev.nurserylog.core.volumeToDisplay
import dev.nurserylog.core.volumeUnit
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class Metric(val label: String, val kind: Kind, val action: String) {
    Feeds("Feeds", Kind.feed, "Log feed"),
    BottleVolume("Bottle volume", Kind.feed, "Log feed"),
    Diapers("Diapers", Kind.diaper, "Log diaper"),
    Sleep("Sleep", Kind.sleep, "Log sleep"),
    PumpedMilk("Pumped milk", Kind.pump, "Log pumping"),
    TummyTime("Tummy time", Kind.tummy, "Log tummy time");

    val color: Color
        @Composable get() = kind.tone.color

    val isVolume get() = this == BottleVolume || this == PumpedMilk

    /** The unit of the chart's axis. Null for counts. */
    fun unit(units: Units) = when (this) {
        Feeds, Diapers -> null
        BottleVolume, PumpedMilk -> volumeUnit(units)
        Sleep -> "hours"
        TummyTime -> "minutes"
    }

    /** The value on the chart's axis. */
    fun charted(totals: Totals, units: Units): Double = when (this) {
        Feeds -> totals.feeds.toDouble()
        BottleVolume -> volumeToDisplay(totals.bottleMl, units, places = null)
        Diapers -> totals.diapers.toDouble()
        Sleep -> totals.sleepMs / 3_600_000.0
        PumpedMilk -> volumeToDisplay(totals.pumpedMl, units, places = null)
        TummyTime -> totals.tummyMs / 60_000.0
    }

    fun text(totals: Totals, units: Units) = when (this) {
        Feeds -> plural(totals.feeds, "feed")
        BottleVolume -> volume(totals.bottleMl, units)
        Diapers -> plural(totals.diapers, "diaper")
        Sleep -> duration(totals.sleepMs)
        PumpedMilk -> volume(totals.pumpedMl, units)
        TummyTime -> duration(totals.tummyMs)
    }

    /** What the value is made of. Null for durations. */
    fun detail(totals: Totals, units: Units): String? {
        val counts = totalsText(totals, units)
        return when (this) {
            Feeds -> counts.feeds
            BottleVolume -> counts.bottleMl
            Diapers -> counts.diapers
            PumpedMilk -> counts.pumpedMl
            Sleep, TummyTime -> null
        }
    }
}

private val metrics = Metric.entries.map { it to it.label }
private val ranges = listOf(7, 14, 30).map { it to "Last $it days" }
private val dayLabel = Type.body.copy(fontSize = 11.7.sp, lineHeight = 1.25.em)
private val selectedDayLabel = dayLabel.copy(fontWeight = FontWeight(760))

/** What a journal says about the last [range] days. A long one takes a while to read, so create it in the background. */
internal class Trends(private val state: State, private val range: Int, val now: Long, private val zone: ZoneId) {
    val totals = dailyTotals(state.entries, localDay(now, zone, 1 - range), now, now, zone)
    val estimate = sleepEstimate(state.entries, now, zone)

    /** Whether this is still about what the screen shows. Any change to the journal or the units makes another [state]. */
    fun matches(state: State, range: Int, now: Long, zone: ZoneId) =
        this.state === state && this.range == range && this.zone == zone && dateKey(this.now, zone) == dateKey(now, zone)
}

@Composable
internal fun trends(app: AppModel, state: State): LazyListScope.() -> Unit {
    val formats = LocalFormats.current
    val zone = formats.zone
    val now = rememberNow(app, state)
    val memory = app.insights
    val range = memory.range
    LaunchedEffect(memory, state, range, now, zone) {
        memory.trends = withContext(Dispatchers.Default) { Trends(state, range, now, zone) }
    }
    val metric = memory.metric
    val trends = memory.trends
    val current = trends?.matches(state, range, now, zone) == true

    return {
        item("range") {
            Box(Modifier.fillMaxWidth().padding(bottom = 20.dp), Alignment.CenterEnd) {
                Menu("Date range", ranges, range, { memory.range = it }, Modifier.testTag("trends-range"))
            }
        }
        if (trends != null) item("chart") {
            Panel {
                Column(Modifier.padding(panelInset)) {
                    MetricAndDates(metric, { memory.metric = it }, trends.totals.days, current)
                    Column(Modifier.showWhile(current)) {
                        TrendChart(metric, trends, state.baby.units, memory.day) { memory.day = it }
                    }
                    SecondaryButton(metric.action, { app.log(metric.kind) }, Modifier.padding(top = 16.dp), icon = R.drawable.ic_plus)
                }
            }
        }
        if (trends != null) item("estimate") { Estimate(trends.estimate, Modifier.showWhile(current)) }
    }
}

/** The menu and the [days] it covers. With large text on a small phone each gets the full width. */
@Composable
private fun MetricAndDates(metric: Metric, onChange: (Metric) -> Unit, days: List<DayTotals>, current: Boolean) = BoxWithConstraints {
    val formats = LocalFormats.current
    val menu = @Composable { modifier: Modifier ->
        Menu("Care metric", metrics, metric, onChange, modifier.testTag("trends-metric"))
    }
    val dates = @Composable { modifier: Modifier ->
        Text(
            formats.shortDate(days.first().date) + " – " + formats.shortDate(days.last().date), modifier.showWhile(current),
            style = caption.copy(fontSize = 12.8.sp), color = palette.muted, textAlign = TextAlign.End,
        )
    }
    if (isCramped) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { menu(Modifier.fillMaxWidth()); dates(Modifier) }
    else Row(horizontalArrangement = Arrangement.spacedBy(Spacing.icon), verticalAlignment = Alignment.CenterVertically) {
        menu(Modifier)
        dates(Modifier.weight(1f))
    }
}

/** A menu as wide as its longest option, like `select` on the web, unless [modifier] asks for more. */
@Composable
private fun <T> Menu(label: String, options: List<Pair<T, String>>, value: T, onChange: (T) -> Unit, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val longest = remember(options, measurer) { options.maxOf { (_, name) -> measurer.measure(name, Type.input).size.width } }
    // The rest is the field's padding, its arrow and the gap between them.
    val width = with(LocalDensity.current) { longest.toDp() } + 33.dp + 17.dp * iconScale
    SelectInput(label, options, value, onChange, modifier.width(width), showLabel = false)
}

/** [selected] is a day as YYYY-MM-DD. Today stands in for one that is out of range. */
@Composable
private fun TrendChart(metric: Metric, trends: Trends, units: Units, selected: String?, onSelect: (String) -> Unit) {
    val formats = LocalFormats.current
    val (days, total) = trends.totals
    val index = days.indexOfFirst { dateKey(it.date, formats.zone) == selected }.takeIf { it >= 0 } ?: days.lastIndex
    val day = days[index]
    val select = { i: Int -> onSelect(dateKey(days[i].date, formats.zone)) }

    if (metric.charted(total, units) == 0.0) {
        NoChart(
            "No ${metric.label.lowercase()} logged in this range",
            if (metric.isVolume) "Add a volume to a session to start this chart."
            else "Log care or select a longer date range to see a trend.",
        )
        return
    }
    BoxWithConstraints(Modifier.padding(top = Spacing.section)) {
        // Announced when the selection changes, not when a running timer adds another minute to it.
        val selectedAt = remember(metric, day.date) { trends.now }
        val reading = @Composable { modifier: Modifier ->
            Reading(
                if (index == days.lastIndex) "Today" else formats.fullDate(day.date), metric.text(day.totals, units), modifier,
                metric.detail(day.totals, units), announced = trends.now == selectedAt,
            )
        }
        val steps = @Composable {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.inset)) {
                IconAction(R.drawable.ic_chevron_left, "Previous day", { select(index - 1) }, enabled = index > 0)
                IconAction(R.drawable.ic_chevron_right, "Next day", { select(index + 1) }, enabled = index < days.lastIndex)
            }
        }
        if (isCramped) Column { reading(Modifier); steps() }
        else Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            reading(Modifier.weight(1f))
            steps()
        }
    }
    Text(
        metric.label + " per day" + metric.unit(units)?.let { " ($it)" }.orEmpty(),
        Modifier.padding(vertical = Spacing.section), style = caption, color = palette.muted,
    )
    DayChart(metric, days, units, index, select)
    Text(
        "${metric.text(total, units)} logged in ${days.size} days." +
            if (metric == Metric.Diapers) " A mixed diaper counts once and appears in both wet and dirty totals." else "",
        Modifier.padding(top = 16.dp), style = note, color = palette.muted,
    )
}

@Composable
private fun DayChart(metric: Metric, days: List<DayTotals>, units: Units, index: Int, onSelect: (Int) -> Unit) {
    val formats = LocalFormats.current
    val color = metric.color
    val values = days.map { metric.charted(it.totals, units) }
    val axis = computeAxis(values, zero = true, integer = metric.unit(units) == null)
    val select by rememberUpdatedState(onSelect)
    ChartFrame(axis, labels = { DayLabels(days, index, color) }) {
        Row(
            // Near the edge of the screen a drag would otherwise be the system's back gesture.
            Modifier.fillMaxSize().systemGestureExclusion().selectableGroup().pointerInput(days.size) {
                detectHorizontalDragGestures { change, _ ->
                    select((change.position.x / size.width * days.size).toInt().coerceIn(days.indices))
                }
            },
        ) {
            days.forEachIndexed { i, day ->
                DayBar(
                    "${formats.fullDate(day.date)}, ${metric.text(day.totals, units)}", axis.percent(values[i]).toFloat() / 100,
                    selected = i == index, color,
                ) { onSelect(i) }
            }
        }
    }
}

/** [height] is a fraction of the plot. The whole column is the target. */
@Composable
private fun RowScope.DayBar(description: String, height: Float, selected: Boolean, color: Color, onClick: () -> Unit) = Box(
    Modifier
        .weight(1f)
        .fillMaxHeight()
        .background(if (selected) color.copy(alpha = .06f) else Color.Transparent, RoundedCornerShape(5.dp))
        .selectable(selected, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = description },
    Alignment.BottomCenter,
) {
    Spacer(
        Modifier.fillMaxWidth(.64f).fillMaxHeight(height).background(
            if (selected) color else color.mix(.66f, palette.paper), RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp),
        ),
    )
}

/**
 * Weekdays for a week, and every second or fifth date for longer ranges. Where large text leaves too
 * little room, weekdays shrink to a letter and dates appear half as often.
 */
@Composable
private fun DayLabels(days: List<DayTotals>, index: Int, color: Color) = BoxWithConstraints(Modifier.clearAndSetSemantics {}) {
    val zone = LocalFormats.current.zone
    val locale = LocalConfiguration.current.locales[0]
    val measurer = rememberTextMeasurer()
    val column = constraints.maxWidth / days.size
    val gap = with(LocalDensity.current) { 4.dp.roundToPx() }
    val labels = remember(days, zone, locale, measurer, column) {
        val dates = days.map { Instant.ofEpochMilli(it.date).atZone(zone) }
        fun List<String>.fit(columns: Int) = all { measurer.measure(it, selectedDayLabel).size.width + gap <= column * columns }
        fun weekdays(style: TextStyle) = dates.map { it.dayOfWeek.getDisplayName(style, locale) }
        if (days.size == 7) weekdays(TextStyle.SHORT).takeIf { it.fit(1) } ?: weekdays(TextStyle.NARROW)
        else {
            val numbers = dates.map { "${it.dayOfMonth}" }
            val usual = if (days.size == 14) 2 else 5
            val step = if (numbers.fit(usual)) usual else usual * 2
            numbers.mapIndexed { i, number -> if (i % step == 0) number else "" }
        }
    }
    Row {
        labels.forEachIndexed { i, label ->
            Box(Modifier.weight(1f), Alignment.Center) {
                Text(
                    label, Modifier.wrapContentWidth(unbounded = true), softWrap = false,
                    style = if (i == index) selectedDayLabel else dayLabel, color = if (i == index) color else palette.muted,
                )
            }
        }
    }
}

@Composable
private fun Estimate(estimate: SleepEstimate, modifier: Modifier) = BoxWithConstraints(modifier.padding(top = 32.dp)) {
    val icon = @Composable {
        CompositionLocalProvider(LocalContentColor provides palette.sleep) { Glyph(R.drawable.ic_moon_star, size = 26.dp) }
    }
    if (isCramped) Column(verticalArrangement = Arrangement.spacedBy(Spacing.icon)) { icon(); EstimateText(estimate) }
    else Row(horizontalArrangement = Arrangement.spacedBy(Spacing.controls)) { icon(); EstimateText(estimate) }
}

@Composable
private fun EstimateText(estimate: SleepEstimate) {
    val formats = LocalFormats.current
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        InsightHeading(estimate.label)
        val times = listOfNotNull(estimate.time, estimate.end)
        if (times.size == 2) {
            Text(
                times.joinToString(" – ", transform = formats.time),
                style = Type.strong.copy(fontSize = 17.6.sp), color = palette.sleep,
            )
        }
        Text(estimate.detail, style = prose, color = palette.muted)
        Disclosure("How estimates work") {
            Text(
                "The estimate uses typical awake times from the past two weeks. It needs three recorded gaps between sleeps and " +
                    "favors similar times of day. Breaks of ten minutes or less stay part of one sleep.",
                style = prose,
            )
            Text(
                "Bedtime uses the first sleep lasting at least 90 minutes between 6 pm and 2 am on three or more nights. These " +
                    "windows describe past patterns. Follow your baby’s cues and your clinician’s advice.",
                style = prose,
            )
        }
    }
}
