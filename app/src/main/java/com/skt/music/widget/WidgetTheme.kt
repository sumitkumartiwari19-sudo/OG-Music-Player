package com.skt.music.widget

import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.skt.music.ui.theme.AppPalettes
import com.skt.music.ui.theme.AppTheme

enum class WidgetTheme(val key: String, val label: String) {
    FOLLOW_APP("follow_app", "Follow app theme"),
    DARK("dark", "Dark"),
    AMOLED("amoled", "AMOLED black"),
    LIGHT("light", "Light"),
    MIDNIGHT("midnight", "Midnight blue"),
    FROSTED("frosted", "Frosted glass"),
    ALBUM_ART("album_art", "Album art");

    companion object {
        fun fromKey(k: String?): WidgetTheme = entries.firstOrNull { it.key == k } ?: FOLLOW_APP
    }
}

data class WidgetColors(
    val cardColor: Color,
    val borderColor: Color,
    val textColor: Color,
    val mutedColor: Color,
    val iconColor: Color,
    val trackColor: Color,
    val progressColor: Color,
    val badgeColor: Color,
    val cardAlpha: Float = 1f
) {
    val cardRgbArgb: Int get() = cardColor.copy(alpha = 1f).toArgb()
    val cardAlphaInt: Int get() = (cardAlpha * 255f).toInt().coerceIn(0, 255)
    val cardArgbWithAlpha: Int get() = ColorUtils.setAlphaComponent(cardRgbArgb, cardAlphaInt)
    val borderArgb: Int get() = borderColor.toArgb()
    val textArgb: Int get() = textColor.toArgb()
    val mutedArgb: Int get() = mutedColor.toArgb()
    val iconArgb: Int get() = iconColor.toArgb()
    val trackArgb: Int get() = trackColor.toArgb()
    val progressArgb: Int get() = progressColor.toArgb()
    val badgeArgb: Int get() = badgeColor.toArgb()
    val onProgressArgb: Int
        get() = if (ColorUtils.calculateLuminance(progressColor.toArgb()) > 0.42) {
            0xFF101114.toInt()
        } else {
            android.graphics.Color.WHITE
        }

    companion object {
        private val FrostedCardBase = Color(0xFF141824)
        private val AlbumArtAnchor = Color(0xFF101114)
        private val AlbumArtText = Color(0xFFF4F4F2)

        fun isSystemDark(context: Context): Boolean {
            return (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        }

        fun resolve(
            context: Context,
            widgetTheme: WidgetTheme,
            appTheme: AppTheme,
            accent: Color,
            artworkTint: Color?,
            isSystemDark: Boolean = isSystemDark(context)
        ): WidgetColors {
            val raw = when (widgetTheme) {
                WidgetTheme.FOLLOW_APP -> resolveFollowApp(
                    appTheme = appTheme,
                    accent = accent,
                    artworkTint = artworkTint,
                    isSystemDark = isSystemDark
                )
                WidgetTheme.DARK -> fromPalette(AppPalettes.Dark, accent, tint = null)
                WidgetTheme.AMOLED -> fromPalette(AppPalettes.Amoled, accent, tint = null)
                WidgetTheme.LIGHT -> fromPalette(AppPalettes.Light, accent, tint = null)
                WidgetTheme.MIDNIGHT -> fromPalette(AppPalettes.Midnight, accent, tint = null)
                WidgetTheme.FROSTED -> resolveFrosted(accent = accent, tint = null)
                WidgetTheme.ALBUM_ART -> resolveAlbumArt(songColour = artworkTint ?: accent)
            }
            val readableProgress = ensureReadableContrast(raw.progressColor, raw.cardColor, 3.0)
            return raw.copy(progressColor = readableProgress)
        }

        private fun ensureReadableContrast(accent: Color, card: Color, minRatio: Double): Color {
            val cardOpaque = ColorUtils.setAlphaComponent(card.toArgb(), 255)
            val cardIsLight = ColorUtils.calculateLuminance(cardOpaque) > 0.5
            var candidate = ColorUtils.setAlphaComponent(accent.toArgb(), 255)
            if (ColorUtils.calculateContrast(candidate, cardOpaque) >= minRatio) {
                return Color(candidate)
            }
            val target = if (cardIsLight) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            var step = 0
            while (ColorUtils.calculateContrast(candidate, cardOpaque) < minRatio && step < 20) {
                candidate = ColorUtils.blendARGB(candidate, target, 0.10f)
                step++
            }
            return Color(candidate)
        }

        private fun resolveFollowApp(
            appTheme: AppTheme,
            accent: Color,
            artworkTint: Color?,
            isSystemDark: Boolean
        ): WidgetColors {
            val resolvedApp = when (appTheme) {
                AppTheme.SYSTEM -> if (isSystemDark) AppTheme.DARK else AppTheme.LIGHT
                else -> appTheme
            }
            return when (resolvedApp) {
                AppTheme.FROSTED -> resolveFrosted(accent = accent, tint = artworkTint)
                AppTheme.DARK -> fromPalette(AppPalettes.Dark, accent, tint = artworkTint)
                AppTheme.AMOLED -> fromPalette(AppPalettes.Amoled, accent, tint = artworkTint)
                AppTheme.LIGHT -> fromPalette(AppPalettes.Light, accent, tint = null)
                AppTheme.MIDNIGHT -> fromPalette(AppPalettes.Midnight, accent, tint = artworkTint)
                AppTheme.SYSTEM -> fromPalette(if (isSystemDark) AppPalettes.Dark else AppPalettes.Light, accent, tint = if (isSystemDark) artworkTint else null)
            }
        }

        private fun fromPalette(
            palette: com.skt.music.ui.theme.AppColors,
            accent: Color,
            tint: Color?
        ): WidgetColors {
            val activeTint = if (!palette.isLight) tint else null
            val card = if (activeTint != null) lerp(palette.surface, activeTint, 0.18f) else palette.surface
            val badge = if (activeTint != null) lerp(palette.surfaceHigh, activeTint, 0.26f) else palette.surfaceHigh
            val progress = when {
                activeTint != null -> activeTint
                palette.isLight -> lerp(accent, Color.Black, 0.5f)
                else -> accent
            }
            val track = lerp(card, palette.text, 0.2f)
            return WidgetColors(
                cardColor = card,
                borderColor = palette.outline,
                textColor = palette.text,
                mutedColor = palette.textMuted,
                iconColor = palette.text,
                trackColor = track,
                progressColor = progress,
                badgeColor = badge,
                cardAlpha = 1f
            )
        }

        private fun resolveFrosted(accent: Color, tint: Color?): WidgetColors {
            val card = if (tint != null) lerp(FrostedCardBase, tint, 0.18f) else FrostedCardBase
            val muted = Color.White.copy(alpha = 0.78f)
            return WidgetColors(
                cardColor = card,
                borderColor = Color.White.copy(alpha = 0.24f),
                textColor = Color.White,
                mutedColor = muted,
                iconColor = Color.White,
                trackColor = Color.White.copy(alpha = 0.24f),
                progressColor = tint ?: accent,
                badgeColor = Color.White.copy(alpha = 0.16f),
                cardAlpha = 0.52f
            )
        }

        private fun resolveAlbumArt(songColour: Color): WidgetColors {
            val card = lerp(songColour, AlbumArtAnchor, 0.82f)
            val badge = lerp(songColour, AlbumArtAnchor, 0.65f)
            val text = AlbumArtText
            return WidgetColors(
                cardColor = card,
                borderColor = songColour.copy(alpha = 0.28f),
                textColor = text,
                mutedColor = text.copy(alpha = 0.74f),
                iconColor = text,
                trackColor = lerp(card, text, 0.2f),
                progressColor = songColour,
                badgeColor = badge,
                cardAlpha = 1f
            )
        }
    }
}
