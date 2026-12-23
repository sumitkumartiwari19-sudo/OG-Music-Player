package com.skt.music.redesign

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils

const val LYRICS_SCALE = 0.9f

@Immutable
class LyricColors(
    val sung: Color,
    val active: Color,
    val upcoming: Color,
    val near: Color,
    val mid: Color,
    val far: Color
)

@Composable
fun rememberLyricColors(): LyricColors {
    val accent = LocalPalette.current.accent
    val bg = LocalAppBg.current
    return remember(accent, bg) {
        val active = readableAccentForLyrics(accent, bg)
        LyricColors(
            sung = active,
            active = active,
            upcoming = Color.White.copy(alpha = 0.50f),
            near = Color.White.copy(alpha = 0.48f),
            mid = Color.White.copy(alpha = 0.34f),
            far = Color.White.copy(alpha = 0.24f)
        )
    }
}

internal fun readableAccentForLyrics(accent: Color, bg: Color): Color {
    val bgOpaque = ColorUtils.compositeColors(bg.toArgb(), android.graphics.Color.BLACK)
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(accent.toArgb(), hsl)
    if (hsl[1] < 0.08f) return Color.White
    var l = hsl[2].coerceAtMost(0.86f)
    var candidate = ColorUtils.HSLToColor(floatArrayOf(hsl[0], hsl[1], l))
    while (ColorUtils.calculateContrast(candidate, bgOpaque) < 7.0 && l < 0.86f) {
        l = (l + 0.02f).coerceAtMost(0.86f)
        candidate = ColorUtils.HSLToColor(floatArrayOf(hsl[0], hsl[1], l))
    }
    return if (ColorUtils.calculateContrast(candidate, bgOpaque) >= 7.0) {
        Color(candidate)
    } else {
        Color.White
    }
}
