package dev.nurserylog.app.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

private val LocalPalette = staticCompositionLocalOf { LightPalette }

/** The brand colors for the current theme. */
val palette: Palette
    @Composable @ReadOnlyComposable get() = LocalPalette.current

/** CSS `color-mix(in srgb, this amount, base)`. */
fun Color.mix(amount: Float, base: Color) = copy(alpha = amount).compositeOver(base)

/** Border of an input that is not focused. */
val Palette.outline get() = muted.mix(.51f, paper)
val Palette.dangerBg get() = danger.mix(.08f, paper)
val Palette.scrim get() = Color(0x7D052927)

/** Every Material role points at the brand palette, so pickers, menus and switches match. */
private fun Palette.colorScheme(dark: Boolean) = (if (dark) darkColorScheme() else lightColorScheme()).copy(
    primary = accent,
    onPrimary = onAccent,
    primaryContainer = soft,
    onPrimaryContainer = accent,
    inversePrimary = if (dark) LightPalette.accent else DarkPalette.accent,
    secondary = accent,
    onSecondary = onAccent,
    secondaryContainer = soft,
    onSecondaryContainer = accent,
    tertiary = sleep,
    onTertiary = paper,
    tertiaryContainer = sleepBg,
    onTertiaryContainer = sleep,
    background = bg,
    onBackground = ink,
    surface = paper,
    onSurface = ink,
    surfaceVariant = soft,
    onSurfaceVariant = muted,
    // Raised surfaces stay the paper color. Borders and shadows set them apart.
    surfaceTint = paper,
    inverseSurface = ink,
    inverseOnSurface = paper,
    error = danger,
    onError = paper,
    errorContainer = dangerBg,
    onErrorContainer = danger,
    outline = outline,
    outlineVariant = line,
    scrim = scrim,
    surfaceBright = paper,
    surfaceDim = bg,
    surfaceContainerLowest = paper,
    surfaceContainerLow = paper,
    surfaceContainer = paper,
    surfaceContainerHigh = paper,
    surfaceContainerHighest = soft,
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(Radius.segment),
    small = RoundedCornerShape(Radius.field),
    medium = RoundedCornerShape(Radius.button),
    large = RoundedCornerShape(Radius.panel),
    extraLarge = RoundedCornerShape(Radius.dialog),
)

@Composable
fun NurseryLogTheme(dark: Boolean, content: @Composable () -> Unit) {
    val colors = if (dark) DarkPalette else LightPalette
    MaterialTheme(colors.colorScheme(dark), shapes = shapes, typography = MaterialType) {
        CompositionLocalProvider(
            LocalPalette provides colors,
            LocalContentColor provides colors.ink,
            LocalTextSelectionColors provides TextSelectionColors(colors.accent, colors.diaperBg),
            content = content,
        )
    }
}

private val MaterialType = Typography(
    displayLarge = Type.display,
    displayMedium = Type.display,
    displaySmall = Type.display,
    headlineLarge = Type.headline,
    headlineMedium = Type.headline,
    headlineSmall = Type.sheetTitle,
    titleLarge = Type.title,
    titleMedium = Type.subheading,
    titleSmall = Type.label,
    bodyLarge = Type.body,
    bodyMedium = Type.body,
    bodySmall = Type.small,
    labelLarge = Type.action,
    labelMedium = Type.navigation,
    labelSmall = Type.navigation,
)
