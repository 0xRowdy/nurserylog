package dev.nurserylog.app.ui.insights

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.LocalFormats
import dev.nurserylog.app.ui.care.authors
import dev.nurserylog.app.ui.care.rememberNow
import dev.nurserylog.app.ui.care.tone
import dev.nurserylog.app.ui.components.Choices
import dev.nurserylog.app.ui.components.Glyph
import dev.nurserylog.app.ui.components.Panel
import dev.nurserylog.app.ui.components.PrimaryButton
import dev.nurserylog.app.ui.components.divided
import dev.nurserylog.core.Entry
import dev.nurserylog.core.Kind
import dev.nurserylog.core.State
import dev.nurserylog.core.Units
import dev.nurserylog.core.computeAxis
import dev.nurserylog.core.growthText
import dev.nurserylog.core.length
import dev.nurserylog.core.lengthToDisplay
import dev.nurserylog.core.lengthUnit
import dev.nurserylog.core.plural
import dev.nurserylog.core.weight
import dev.nurserylog.core.weightToChart
import dev.nurserylog.core.weightUnit

internal enum class Measure(val label: String, val segment: String) {
    weightG("Weight", "Weight"),
    lengthCm("Length", "Length"),
    headCm("Head circumference", "Head");

    fun of(entry: Entry) = when (this) {
        weightG -> entry.weightG
        lengthCm -> entry.lengthCm
        headCm -> entry.headCm
    }

    fun unit(units: Units) = if (this == weightG) weightUnit(units) else lengthUnit(units)
    fun text(value: Double, units: Units) = if (this == weightG) weight(value, units) else length(value, units)
    fun charted(value: Double, units: Units) =
        if (this == weightG) weightToChart(value, units) else lengthToDisplay(value, units, places = null)
}

private class Point(val date: Long, val value: Double)

@Composable
internal fun growth(app: AppModel, state: State): LazyListScope.() -> Unit {
    val now = rememberNow(app, state)
    val units = state.baby.units
    val history = remember(state.entries, now) { state.entries.filter { it.kind == Kind.growth && it.start <= now } }
    val memory = app.insights
    val latest = history.firstOrNull()
    val measure = memory.measure ?: Measure.entries.find { latest != null && it.of(latest) != null } ?: Measure.weightG

    return {
        item("log") {
            PrimaryButton("Log growth", { app.log(Kind.growth) }, Modifier.padding(bottom = 20.dp), icon = R.drawable.ic_plus)
        }
        item("chart") {
            Panel {
                Column(Modifier.padding(panelInset)) {
                    Choices(
                        "Growth measurement", Measure.entries.map { it to it.segment }, measure, { memory.measure = it },
                        tag = { "choice-" + it.name }, spoken = { it.label }, showTitle = false,
                    )
                    GrowthChart(measure, history, units)
                }
            }
        }
        if (history.isNotEmpty()) item("measurements") {
            InsightHeading("Measurements", Modifier.padding(top = 28.dp, bottom = 8.dp))
        }
        items(history, key = { it.id }, contentType = { "entry" }) { MeasurementRow(app, state, it) }
    }
}

/** [history] is newest first. */
@Composable
private fun GrowthChart(measure: Measure, history: List<Entry>, units: Units) {
    val points = remember(measure, history) {
        history.asReversed().mapNotNull { entry -> measure.of(entry)?.let { Point(entry.start, it) } }
    }
    if (points.isEmpty()) {
        NoChart(measure.label, "Log ${measure.label.lowercase()} to start this chart.")
        return
    }
    val last = points.last()
    Reading(
        measure.label + " · " + LocalFormats.current.fullDate(last.date), measure.text(last.value, units),
        Modifier.padding(top = Spacing.section),
    )
    if (points.first().date == last.date) {
        Text(
            "Log another measurement later to see the change over time.",
            Modifier.padding(top = 16.dp), style = note, color = palette.muted,
        )
    } else {
        val unit = measure.unit(units)
        val spoken = "${measure.label} in $unit. ${plural(points.size, "measurement")}, listed below."
        Text(
            "${measure.label} ($unit)",
            Modifier.padding(vertical = Spacing.section).clearAndSetSemantics { contentDescription = spoken },
            style = caption, color = palette.muted,
        )
        LineChart(measure, points, units)
    }
}

/** [points] are oldest first and span some time. */
@Composable
private fun LineChart(measure: Measure, points: List<Point>, units: Units) {
    val formats = LocalFormats.current
    val color = Kind.growth.tone.color
    val paper = palette.paper
    val first = points.first().date
    val last = points.last().date
    val values = points.map { measure.charted(it.value, units) }
    val axis = computeAxis(values)
    val across = points.map { ((it.date - first).toDouble() / (last - first)).toFloat() }
    ChartFrame(
        axis,
        labels = {
            Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, Arrangement.SpaceBetween) {
                Text(formats.shortDate(first), Modifier.weight(1f, fill = false).padding(end = 8.dp), palette.muted, style = caption)
                Text(formats.shortDate(last), Modifier.weight(1f, fill = false), palette.muted, style = caption)
            }
        },
    ) {
        Layout(
            content = {
                points.forEach { point ->
                    val description = "${formats.fullDate(point.date)}, ${measure.text(point.value, units)}"
                    Box(Modifier.semantics { contentDescription = description })
                }
            },
            modifier = Modifier.fillMaxSize().drawBehind {
                val places = across.zip(values) { x, value ->
                    Offset(size.width * x, size.height * (1 - axis.percent(value).toFloat() / 100))
                }
                drawPoints(places, PointMode.Polygon, color, 2.5.dp.toPx(), StrokeCap.Round)
                places.forEach {
                    drawCircle(color, 4.5.dp.toPx(), it)
                    drawCircle(paper, 4.5.dp.toPx(), it, style = Stroke(1.5.dp.toPx()))
                }
            },
        ) { targets, constraints ->
            val width = constraints.maxWidth
            val count = targets.size
            // A finger exploring the plot finds the nearest point, because each one reaches halfway to its neighbors.
            // Two on the same day still get some room each, or TalkBack would skip one.
            val least = minOf(width / count, 4.dp.roundToPx())
            val edges = IntArray(count + 1)
            for (i in 1..<count) {
                val middle = ((across[i - 1] + across[i]) / 2 * width).toInt()
                edges[i] = middle.coerceIn(edges[i - 1] + least, width - (count - i) * least)
            }
            edges[count] = width
            val placeables = targets.mapIndexed { i, target ->
                target.measure(Constraints.fixed(edges[i + 1] - edges[i], constraints.maxHeight))
            }
            layout(width, constraints.maxHeight) { placeables.forEachIndexed { i, target -> target.place(edges[i], 0) } }
        }
    }
}

@Composable
private fun MeasurementRow(app: AppModel, state: State, entry: Entry) {
    val formats = LocalFormats.current
    val date = formats.fullDate(entry.start) + " · " + formats.time(entry.start)
    val details = listOf(growthText(entry, state.baby.units), entry.note.orEmpty()).filter { it.isNotEmpty() }
    val spoken = (listOf(date) + details + authors(state, entry)).joinToString(", ")
    Row(
        Modifier
            .testTag("entry-row")
            .fillMaxWidth()
            .divided()
            .clickable(onClickLabel = "Edit", role = Role.Button) { app.edit(entry) }
            .padding(vertical = Spacing.stack),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f).clearAndSetSemantics { contentDescription = spoken }, verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(date, style = rowTitle)
            details.forEach { Text(it, style = rowText, color = palette.muted) }
        }
        CompositionLocalProvider(LocalContentColor provides palette.muted) { Glyph(R.drawable.ic_chevron_right, size = 19.dp) }
    }
}
