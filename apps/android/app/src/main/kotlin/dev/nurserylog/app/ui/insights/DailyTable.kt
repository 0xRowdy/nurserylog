package dev.nurserylog.app.ui.insights

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.snapping.SnapLayoutInfoProvider
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.components.divided
import dev.nurserylog.core.DateFormats
import dev.nurserylog.core.DayTotals
import dev.nurserylog.core.Units
import dev.nurserylog.core.duration
import dev.nurserylog.core.volume
import kotlin.math.abs
import kotlinx.coroutines.flow.collectLatest

private val titles = listOf("Date", "Feeds", "Bottle intake", "Diapers", "Wet", "Dirty", "Sleep")
private val titleStyle = Type.action.copy(fontSize = 15.2.sp, lineHeight = 1.45.em)
private val valueStyle = Type.body.copy(fontSize = 15.2.sp)
private val columnGap = 14.dp
private val digit = Regex("[0-9]")

/** The report's daily log as text. Create it in the background, because a long report has hundreds of days. */
internal class DailyTable(days: List<DayTotals>, units: Units, formats: DateFormats) {
    val rows: List<List<String>> = days.map { (date, day) ->
        listOf(
            formats.shortDate(date), count(day.feeds), if (day.bottleMl > 0) volume(day.bottleMl, units) else NONE,
            count(day.diapers), count(day.wet), count(day.dirty), if (day.sleepMs > 0) duration(day.sleepMs) else NONE,
        )
    }

    /** The shapes of each column's values. Digits are equally wide, so these few include the widest. */
    val shapes: List<Set<String>> = titles.indices.map { column -> rows.mapTo(mutableSetOf()) { it[column].replace(digit, "0") } }

    private fun count(value: Int) = if (value > 0) "$value" else NONE
}

/**
 * What the rows agree on, in pixels, because each one is a list item of its own. The dates stay in place
 * and the other columns share one [scroll].
 */
internal class TableColumns(val widths: List<Int>, val starts: List<Int>, val scroll: ScrollState, val fling: FlingBehavior) {
    /** The width of everything that scrolls. */
    val total get() = starts.last()
}

@Composable
internal fun rememberTableColumns(table: DailyTable): TableColumns {
    val measurer = rememberTextMeasurer()
    val widths = remember(table, measurer) {
        titles.mapIndexed { column, title ->
            val style = if (column == 0) titleStyle else valueStyle
            val values = table.shapes[column].maxOf { measurer.measure(it, style).size.width }
            maxOf(values, measurer.measure(title, titleStyle).size.width)
        }
    }
    val gap = with(LocalDensity.current) { columnGap.roundToPx() }
    val starts = remember(widths, gap) { widths.drop(1).runningFold(0) { start, width -> start + gap + width } }
    val scroll = rememberScrollState()
    val flick = LocalViewConfiguration.current.minimumFlingVelocity
    val stops = remember(scroll, starts, flick) { ColumnStops(scroll, starts.dropLast(1), flick) }
    LaunchedEffect(stops) { stops.settle() }
    val fling = rememberSnapFlingBehavior(stops)
    return remember(widths, starts, scroll, fling) { TableColumns(widths, starts, scroll, fling) }
}

/**
 * Comes to rest only where a column begins. Otherwise 10.85 could stay cut to 0.85 beside the date. A [flick]
 * or anything faster always moves on: to the column nearest to where it would coast, or at least to the next.
 */
private class ColumnStops(
    private val scroll: ScrollState, private val stops: List<Int>, private val flick: Float,
) : SnapLayoutInfoProvider {
    private var target = 0

    override fun calculateApproachOffset(velocity: Float, decayOffset: Float): Float {
        val here = scroll.value
        val flicked = abs(velocity) >= flick
        val ahead = if (flicked) stops.filter { if (velocity > 0) it > here else it < here } else stops
        target = ahead.ifEmpty { stops }.minBy { abs(it - here - decayOffset) }
        return if (flicked) (target - here).toFloat() else 0f
    }

    override fun calculateSnapOffset(velocity: Float) = (target - scroll.value).toFloat()

    /** Another period, a turn of the phone or a scroll that was cut short can leave the columns between two stops. */
    suspend fun settle() = snapshotFlow { scroll.isScrollInProgress to scroll.maxValue }.collectLatest { (moving) ->
        if (moving) return@collectLatest
        // A drag stops for a moment before it becomes a fling.
        repeat(2) { withFrameNanos {} }
        scroll.scrollTo(stops.minBy { abs(it - scroll.value) })
    }
}

/** TalkBack skips the titles here and reads them with each day's values instead. */
@Composable
internal fun TableTitles(columns: TableColumns) = TableRow(titles, columns, Modifier.clearAndSetSemantics {}, isTitle = true)

@Composable
internal fun TableDay(cells: List<String>, columns: TableColumns) = TableRow(cells, columns, Modifier.speak(cells), isTitle = false)

/** A day at large text sizes, where a table would show two columns at a time. */
@Composable
internal fun DayBlock(cells: List<String>) = Column(
    Modifier.speak(cells).fillMaxWidth().divided().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp),
) {
    Text(cells.first(), style = rowTitle.copy(fontWeight = FontWeight(700)))
    titles.zip(cells).drop(1).forEach { (title, value) -> Text("$title: $value", style = rowText) }
}

private fun Modifier.speak(cells: List<String>): Modifier {
    val totals = titles.zip(cells).drop(1).map { (title, value) -> "$title ${spokenTotal(value)}" }
    return clearAndSetSemantics { contentDescription = (cells.take(1) + totals).joinToString(", ") }
}

/** The table reads from left to right in every language, as on the web. One narrower than the page spreads out. */
@Composable
private fun TableRow(cells: List<String>, columns: TableColumns, modifier: Modifier, isTitle: Boolean) {
    val color = if (isTitle) palette.muted else palette.ink
    fun width(column: Int) = Modifier.layout { measurable, constraints ->
        val cell = measurable.measure(constraints.copy(minWidth = columns.widths[column], maxWidth = columns.widths[column]))
        layout(cell.width, cell.height) { cell.place(0, 0) }
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(modifier.fillMaxWidth().divided()) {
            Text(cells.first(), Modifier.padding(vertical = 9.dp).then(width(0)), color, style = titleStyle, softWrap = false)
            Row(
                Modifier
                    .weight(1f)
                    .fadeEnd(columns, palette.paper)
                    // Stretching at the end of the scroll would pull a single row out of line.
                    .horizontalScroll(columns.scroll, overscrollEffect = null, flingBehavior = columns.fling)
                    .padding(vertical = 9.dp)
                    .roomForLastStop(columns),
                SpaceBefore,
            ) {
                for (column in 1..cells.lastIndex) Text(
                    cells[column], Modifier.padding(start = columnGap).then(width(column)), color,
                    style = if (isTitle) titleStyle else valueStyle, textAlign = TextAlign.End, softWrap = false,
                )
            }
        }
    }
}

/** Shares spare width between all gaps, including the one after the dates, which stand outside this row. */
private val SpaceBefore = object : Arrangement.Horizontal {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, layoutDirection: LayoutDirection, outPositions: IntArray) {
        val spare = totalSize - sizes.sum()
        var used = 0
        sizes.forEachIndexed { i, size ->
            outPositions[i] = used + spare * (i + 1) / sizes.size
            used += size
        }
    }
}

/** Shows that more columns lie to the right. */
private fun Modifier.fadeEnd(columns: TableColumns, paper: Color) = drawWithContent {
    // A letter can reach past its column, and its last pixel would stay beside the dates.
    clipRect(left = 1.dp.toPx()) { this@drawWithContent.drawContent() }
    val hidden = columns.total - size.width - columns.scroll.value
    if (hidden > 0) {
        val fade = 24.dp.toPx()
        // The line below the row stays whole.
        val area = Size(fade, size.height - 1.dp.toPx())
        val start = size.width - fade
        drawRect(
            Brush.horizontalGradient(listOf(paper.copy(alpha = 0f), paper), start, size.width), Offset(start, 0f), area,
            alpha = minOf(hidden / fade, 1f),
        )
    }
}

/** Scrolled to the end, a column begins at the start here too. The space that takes stays empty. */
private fun Modifier.roomForLastStop(columns: TableColumns) = layout { measurable, constraints ->
    val visible = constraints.minWidth
    val row = measurable.measure(constraints)
    layout(visible + columns.starts.first { it >= row.width - visible }, row.height) { row.place(0, 0) }
}
