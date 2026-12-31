package dev.nurserylog.app.theme

import androidx.annotation.FontRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.nurserylog.app.R

private fun variable(@FontRes font: Int, vararg weights: Int) = FontFamily(
    weights.map { Font(font, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) },
)

/** Only the weights listed here exist. Add one before using it in a style. */
val Nunito = variable(R.font.nunito, 820, 840, 850)
val Figtree = variable(R.font.figtree, 400, 480, 500, 600, 650, 700, 720, 750, 760)

private fun style(family: FontFamily, size: Double, weight: Int, lineHeight: Double, tracking: Double) = TextStyle(
    fontFamily = family,
    fontSize = size.sp,
    fontWeight = FontWeight(weight),
    lineHeight = lineHeight.em,
    letterSpacing = tracking.em,
    // Nunito's digits already share one width. Figtree's need the feature.
    fontFeatureSettings = "tnum",
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

private fun nunito(size: Double, weight: Int = 820, lineHeight: Double = 1.2, tracking: Double = -0.025) =
    style(Nunito, size, weight, lineHeight, tracking)

private fun figtree(size: Double, weight: Int = 400, lineHeight: Double = 1.45) =
    style(Figtree, size, weight, lineHeight, 0.0)

/** The text roles in DESIGN.md at phone width. One CSS pixel is one sp. */
object Type {
    val display = nunito(41.0, 850, lineHeight = 1.04, tracking = -0.038)

    /** Welcome's heading. It grows with the window like the `clamp()` in the web app. */
    val welcome: TextStyle
        @Composable get() {
            val width = LocalWindowInfo.current.containerDpSize.width.value
            val size = if (width <= 720) (width * .105f).coerceIn(38.4f, 49.6f) else (width * .0515f).coerceIn(49.6f, 76.8f)
            return display.copy(fontSize = size.sp)
        }

    val wordmark = nunito(17.6, 850)
    val headline = nunito(29.6)
    val sheetTitle = nunito(23.2)
    val title = nunito(20.3)
    val subheading = nunito(17.3)
    val elapsed = nunito(17.0, 840, lineHeight = 1.15, tracking = -0.035)

    val body = figtree(16.0)
    val strong = figtree(16.0, 720)
    val label = figtree(14.9, 650)
    val action = figtree(15.4, 700, lineHeight = 1.25)
    val input = figtree(16.0, 480, lineHeight = 1.4)
    val small = figtree(13.6, 500)
    val subtitle = figtree(15.0, 500)
    val help = figtree(14.7)
    val navigation = figtree(12.3, 600, lineHeight = 1.25)
}
