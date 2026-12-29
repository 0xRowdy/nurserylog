package dev.nurserylog.app.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween

private val arrive = CubicBezierEasing(.17f, .77f, .22f, 1f)

/** How dialogs arrive on the web. For what has to make room for something else. */
fun <T> glide() = tween<T>(durationMillis = 240, easing = arrive)
