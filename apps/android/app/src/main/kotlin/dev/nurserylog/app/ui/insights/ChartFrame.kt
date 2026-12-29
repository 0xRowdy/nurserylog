package dev.nurserylog.app.ui.insights

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nurserylog.app.theme.palette
import dev.nurserylog.core.Axis
import java.text.NumberFormat

private val plotHeight = 160.dp

/** Text inside a chart stops growing here, where its values and dates still fit beside each other. */
private const val MAX_TEXT_SCALE = 1.5f

/**
 * Grid lines with their values on the left, a [plot] drawn over them and [labels] below it. Time runs
 * from left to right in every language.
 */
@Composable
internal fun ChartFrame(axis: Axis, labels: @Composable () -> Unit, plot: @Composable () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val numbers = remember(locale) { NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 3 } }
    val line = palette.line
    val span = axis.ticks.size - 1
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalLayoutDirection provides LayoutDirection.Ltr,
        LocalDensity provides if (density.fontScale > MAX_TEXT_SCALE) Density(density.density, MAX_TEXT_SCALE) else density,
    ) {
        Row(
            // TalkBack goes through the plot from left to right before it moves on.
            Modifier.testTag("chart").semantics { isTraversalGroup = true }.padding(end = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.clearAndSetSemantics {}.widthIn(min = 32.dp).height(plotHeight)) {
                axis.ticks.forEachIndexed { i, tick ->
                    Text(
                        numbers.format(tick), Modifier.align(BiasAlignment(1f, 1 - 2f * i / span)).centeredOnLine(),
                        style = caption.copy(fontSize = 12.sp), color = palette.muted,
                    )
                }
            }
            val gap = 10.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) {
                Box(
                    Modifier.fillMaxWidth().height(plotHeight).drawBehind {
                        for (i in 0..span) {
                            val y = size.height * i / span
                            drawLine(line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                        }
                    },
                ) { plot() }
                labels()
            }
        }
    }
}

/** Takes up no height, which puts the middle of a text on its grid line. */
private fun Modifier.centeredOnLine() = layout { measurable, constraints ->
    val text = measurable.measure(constraints)
    layout(text.width, 0) { text.place(0, -text.height / 2) }
}
