package dev.nurserylog.app.ui.components

import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Equal cells in full rows. When a cell's longest word stops fitting, at a large text size or on a
 * small phone, it drops to the next column count that still fills every row. Cells in a row share a
 * height. Children must support intrinsic measurement, so no lazy lists inside.
 *
 * Use `gap = 1.dp` over a line-colored background to draw dividers that follow the reflow. Fields with a
 * label need more [rowGap], or below each other the label seems to belong to the field above it.
 */
@Composable
fun EvenGrid(columns: Int, modifier: Modifier = Modifier, gap: Dp = 0.dp, rowGap: Dp = gap, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val space = gap.roundToPx()
        val count = measurables.size
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else
            columns * (measurables.maxOfOrNull { it.maxIntrinsicWidth(Constraints.Infinity) } ?: 0) + space * (columns - 1)
        val needed = measurables.maxOfOrNull { it.minIntrinsicWidth(Constraints.Infinity) } ?: 0
        val fit = (minOf(columns, count) downTo 2).firstOrNull {
            count % it == 0 && (width - space * (it - 1)) / it >= needed
        } ?: 1

        fun left(column: Int) = (width + space) * column / fit
        fun cell(column: Int) = (left(column + 1) - space - left(column)).coerceAtLeast(0)
        val rows = measurables.chunked(fit).map { row ->
            val height = row.withIndex().maxOf { (column, item) -> item.maxIntrinsicHeight(cell(column)) }
            row.mapIndexed { column, item ->
                item.measure(Constraints(minWidth = cell(column), maxWidth = cell(column), minHeight = height))
            }
        }
        val between = rowGap.roundToPx()
        val height = rows.sumOf { row -> row.maxOf { it.height } } + between * (rows.size - 1).coerceAtLeast(0)
        layout(width, height.coerceAtLeast(constraints.minHeight)) {
            var y = 0
            rows.forEach { row ->
                row.forEachIndexed { column, item -> item.placeRelative(left(column), y) }
                y += row.maxOf { it.height } + between
            }
        }
    }
}

/** Too narrow for text beside a button, counting the text size. */
internal val BoxWithConstraintsScope.isCramped: Boolean
    @Composable get() = maxWidth / LocalDensity.current.fontScale < 250.dp
