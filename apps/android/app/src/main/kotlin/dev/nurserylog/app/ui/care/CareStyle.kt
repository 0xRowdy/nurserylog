package dev.nurserylog.app.ui.care

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.components.Glyph
import dev.nurserylog.app.ui.components.Tone
import dev.nurserylog.app.ui.components.neutralTone
import dev.nurserylog.core.Kind

/** An activity keeps one color in shortcuts, journal symbols and charts. */
val Kind.tone: Tone
    @Composable get() = when (this) {
        Kind.feed -> Tone(palette.feed, palette.feedBg)
        Kind.diaper -> Tone(palette.diaper, palette.diaperBg)
        Kind.sleep -> Tone(palette.sleep, palette.sleepBg)
        Kind.pump, Kind.growth, Kind.tummy -> Tone(palette.pump, palette.pumpBg)
        Kind.milestone, Kind.medicine, Kind.vaccine, Kind.temperature, Kind.visit -> Tone(palette.rose, palette.roseBg)
        Kind.note -> neutralTone
    }

@get:DrawableRes
val Kind.icon: Int
    get() = when (this) {
        Kind.feed -> R.drawable.ic_care_feed
        Kind.diaper -> R.drawable.ic_care_diaper
        Kind.sleep -> R.drawable.ic_moon_star
        Kind.pump -> R.drawable.ic_droplets
        Kind.growth -> R.drawable.ic_ruler
        Kind.milestone -> R.drawable.ic_book_heart
        Kind.note -> R.drawable.ic_sticky_note
        Kind.tummy -> R.drawable.ic_footprints
        Kind.visit -> R.drawable.ic_heart_pulse
        Kind.vaccine -> R.drawable.ic_syringe
        Kind.medicine -> R.drawable.ic_pill
        Kind.temperature -> R.drawable.ic_thermometer
    }

@Composable
fun CareIcon(kind: Kind, modifier: Modifier = Modifier, size: Dp = 22.dp) = Glyph(kind.icon, modifier, size)
