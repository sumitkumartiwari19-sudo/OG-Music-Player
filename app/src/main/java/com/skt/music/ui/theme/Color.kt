package com.skt.music.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

enum class AppTheme(val key: String, val label: String, val description: String) {
    SYSTEM("system", "System default", "Always dark with dynamic album palette"),
    DARK("dark", "Dark", "Deep dark translucent foundation"),
    AMOLED("amoled", "AMOLED black", "Pure black, saves battery on OLED screens"),
    LIGHT("light", "Light", "Mapped to dark in the redesigned UI"),
    MIDNIGHT("midnight", "Midnight blue", "Deep navy"),
    FROSTED("frosted", "Frosted glass", "Dark glass panels over a soft colour glow");

    companion object {
        fun fromKey(k: String?): AppTheme = entries.firstOrNull { it.key == k } ?: DARK
    }
}

data class AppColors(
    val background: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val floating: Color,   // mini player + bottom navigation
    val popup: Color,      // dialogs, bottom sheets, menus (opaque for readability)
    val text: Color,
    val textMuted: Color,
    val outline: Color,
    val isLight: Boolean,
    val glass: Boolean = false
)

val FrostedFloatingBlur = Color(0xB812141E)
val FrostedFloatingFallback = Color(0xE612141E)

object AppPalettes {
    // Primary dark translucent foundation palette (10-16% tint cards + 8% white border)
    val Dark = AppColors(
        background = Color(0xFF0A0B0F),
        surface = Color(0x1F1E2230),
        surfaceHigh = Color(0x2BFFFFFF),
        floating = Color(0xD9161820),
        popup = Color(0xEB13161F),
        text = Color(0xFFFFFFFF),
        textMuted = Color(0xB3FFFFFF), // 70% white
        outline = Color(0x14FFFFFF),   // 8% white
        isLight = false,
        glass = false
    )
    val Amoled = AppColors(
        background = Color(0xFF000000),
        surface = Color(0x1CFFFFFF),
        surfaceHigh = Color(0x26FFFFFF),
        floating = Color(0xE6101014),
        popup = Color(0xF0101116),
        text = Color(0xFFFFFFFF),
        textMuted = Color(0xB3FFFFFF),
        outline = Color(0x14FFFFFF),
        isLight = false,
        glass = false
    )
    // Kept for backward compatibility with widget preview / tests
    val Light = AppColors(
        background = Color(0xFFF6F5F1),
        surface = Color(0xFFFFFFFF),
        surfaceHigh = Color(0xFFECEAE4),
        floating = Color(0xFFFFFFFF),
        popup = Color(0xFFFFFFFF),
        text = Color(0xFF17181B),
        textMuted = Color(0xFF5E626B),
        outline = Color(0x1A000000),
        isLight = true,
        glass = false
    )
    val Midnight = AppColors(
        background = Color(0xFF080C18),
        surface = Color(0x218FA8FF),
        surfaceHigh = Color(0x2E8FA8FF),
        floating = Color(0xD912192D),
        popup = Color(0xEB11182C),
        text = Color(0xFFFFFFFF),
        textMuted = Color(0xB3FFFFFF),
        outline = Color(0x14FFFFFF),
        isLight = false,
        glass = false
    )
    val Frosted = AppColors(
        background = Color(0xFF0A0D14),
        surface = Color(0x21FFFFFF),
        surfaceHigh = Color(0x2DFFFFFF),
        floating = FrostedFloatingBlur,
        popup = Color(0xEB131824),
        text = Color(0xFFFFFFFF),
        textMuted = Color(0xB3FFFFFF),
        outline = Color(0x14FFFFFF),
        isLight = false,
        glass = true
    )
}

object ThemeState {
    var colors by mutableStateOf(AppPalettes.Dark)
    var glassGlows by mutableStateOf(listOf(Color(0xFF3B5BFF), Color(0xFF7C4DFF), Color(0xFF00B3A4)))
    var glassBlurEnabled by mutableStateOf(true)
}

val isGlassBlurSupported: Boolean
    get() = android.os.Build.VERSION.SDK_INT >= 31

val isGlassBlurActive: Boolean
    get() = ThemeState.colors.glass && isGlassBlurSupported && ThemeState.glassBlurEnabled

// Screens inside RootShell sit over the single root-level FluidBackground, so their own surface
// stays transparent while each screen applies its own darkness scrim (minimum 55% for Settings).
val AppBackground: Color get() = Color.Transparent
val AppSolidBackground: Color get() = ThemeState.colors.background
val AppSettingsBackdrop: Color get() = Color(0xB8080A10) // >= 72% dark backing, never exposes content behind
val AppSurface: Color get() = ThemeState.colors.surface
val AppSurfaceHigh: Color get() = ThemeState.colors.surfaceHigh
val AppFloating: Color
    get() = ThemeState.colors.let {
        if (it.glass && !isGlassBlurActive && it.floating == FrostedFloatingBlur) {
            FrostedFloatingFallback
        } else {
            it.floating
        }
    }
val AppFloatingBorder: Color get() = ThemeState.colors.let { if (it.glass) Color(0x28FFFFFF) else Color(0x14FFFFFF) }
val AppPopup: Color get() = ThemeState.colors.popup
val AppText: Color get() = ThemeState.colors.text
val AppTextMuted: Color get() = ThemeState.colors.textMuted
val AppTextDisabled: Color get() = Color.White.copy(alpha = 0.38f)
val AppOutline: Color get() = ThemeState.colors.outline

val MaterialTheme.accentText: Color
    @Composable
    get() = if (ThemeState.colors.isLight) lerp(accent, Color.Black, 0.5f) else accent

val AppOnAccent = Color(0xFF0D0F14)
val DefaultAccent = Color(0xFFFFD23F)

data class AccentOption(
    val id: String,
    val name: String,
    val hex: String,
    val color: Color
)

val AccentOptions = listOf(
    AccentOption(id = "yellow", name = "Sunburst Yellow", hex = "#FFD23F", color = Color(0xFFFFD23F)),
    AccentOption(id = "coral", name = "Warm Coral", hex = "#FF7A59", color = Color(0xFFFF7A59)),
    AccentOption(id = "teal", name = "Mint Teal", hex = "#5BD6C0", color = Color(0xFF5BD6C0)),
    AccentOption(id = "purple", name = "Lavender Purple", hex = "#9C8BFF", color = Color(0xFF9C8BFF)),
    AccentOption(id = "blue", name = "Sky Blue", hex = "#5AA9FF", color = Color(0xFF5AA9FF)),
    AccentOption(id = "pink", name = "Rose Pink", hex = "#FF6FAE", color = Color(0xFFFF6FAE))
)

val AlbumArtPalette = listOf(
    Color(0xFFFF7A59),
    Color(0xFF5BD6C0),
    Color(0xFF9C8BFF),
    Color(0xFFFFD23F),
    Color(0xFF5AA9FF),
    Color(0xFFFF6FAE)
)

/**
 * Returns a consistent album-art palette color for a given seed (e.g. song ID or title).
 */
fun getAlbumArtColorForSeed(seed: String): Color {
    if (seed.isEmpty()) return AlbumArtPalette[0]
    val hash = kotlin.math.abs(seed.hashCode())
    return AlbumArtPalette[hash % AlbumArtPalette.size]
}

// CompositionLocals for Runtime Accent Color
val LocalAccentColor = compositionLocalOf { DefaultAccent }
val LocalOnAccentColor = staticCompositionLocalOf { AppOnAccent }

// Extension properties for idiomatic MaterialTheme access
val MaterialTheme.accent: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalAccentColor.current

val MaterialTheme.onAccent: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalOnAccentColor.current
