package com.skt.music.redesign

import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Several palette roles, so the UI is never a single colour. */
@Immutable
data class ArtPalette(
    val accent: Color,        // Vibrant: buttons, active line, sliders (guaranteed readable)
    val light: Color,         // LightVibrant: icons (guaranteed readable)
    val muted: Color,         // Muted: card tint (backgrounds only)
    val darkVibrant: Color,   // gradient end (backgrounds only)
    val dominant: Color       // base background (backgrounds only)
) {
    val onAccent: Color get() = if (accent.luminance() > 0.5f) Color.Black else Color.White
    companion object {
        val Default = ArtPalette(
            accent = Color(0xFFFF8542), light = Color(0xFFFFA57A), muted = Color(0xFF4A2E20),
            darkVibrant = Color(0xFF2A1608), dominant = Color(0xFF1A0D05)
        )
    }
}

val LocalPalette = staticCompositionLocalOf { ArtPalette.Default }
val LocalAppBg = staticCompositionLocalOf { lerpColor(ArtPalette.Default.darkVibrant, Color.Black, 0.35f) }

val TextPrimary = Color.White
val TextSecondary = Color.White.copy(alpha = 0.70f)

fun Color.luminance(): Float {
    val c = this.convert(ColorSpaces.Srgb)
    fun f(v: Float) = if (v <= 0.03928f) v / 12.92f else Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
    return 0.2126f * f(c.red) + 0.7152f * f(c.green) + 0.0722f * f(c.blue)
}

fun lerpColor(a: Color, b: Color, t: Float): Color = androidx.compose.ui.graphics.lerp(a, b, t)

/** Guarantees text/icon accent colours stay bright and legible on dark backgrounds. */
fun ensureReadable(color: Color): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(color.toArgb(), hsl)
    if (hsl[1] < 0.10f) return ArtPalette.Default.accent
    if (hsl[1] > 0.85f) hsl[1] = 0.85f
    if (hsl[2] < 0.62f) hsl[2] = 0.62f
    var out = Color(ColorUtils.HSLToColor(hsl))
    var guard = 0
    while (out.luminance() < 0.30f && guard < 40) {
        out = lerpColor(out, Color.White, 0.08f)
        guard++
    }
    return out
}

private fun vibrancy(c: Color, percent: Int): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(c.toArgb(), hsv)
    hsv[1] = (hsv[1] * (percent / 100f)).coerceIn(0f, 1f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

private val cache = object : LinkedHashMap<String, ArtPalette>(32, 0.75f, true) {
    override fun removeEldestEntry(e: MutableMap.MutableEntry<String, ArtPalette>?) = size > 40
}

suspend fun loadArtPalette(
    context: android.content.Context,
    artUri: String?,
    vibrancyPercent: Int,
    fallbackSeed: String? = null
): ArtPalette {
    val fallback = if (!fallbackSeed.isNullOrBlank()) {
        val raw = DefaultAlbumArtThemes.paletteForSeed(fallbackSeed)
        raw.copy(
            accent = ensureReadable(vibrancy(raw.accent, vibrancyPercent)),
            light = ensureReadable(vibrancy(raw.light, vibrancyPercent))
        )
    } else {
        ArtPalette.Default
    }
    if (artUri.isNullOrBlank()) return fallback
    val key = "v8|$artUri|$vibrancyPercent"
    synchronized(cache) { cache[key]?.let { return it } }
    return withContext(Dispatchers.Default) {
        try {
            val req = ImageRequest.Builder(context).data(artUri).size(64).allowHardware(false).build()
            val bmp = (context.imageLoader.execute(req).drawable as? BitmapDrawable)?.bitmap
                ?: return@withContext fallback
            val p = Palette.from(bmp).maximumColorCount(24).generate()
            fun sw(rgb: Int?, fb: Color) = rgb?.let { Color(it) } ?: fb
            val dom = sw(p.dominantSwatch?.rgb, fallback.dominant)
            val accent0 = sw(p.vibrantSwatch?.rgb ?: p.lightVibrantSwatch?.rgb ?: p.dominantSwatch?.rgb, fallback.accent)
            val rawAccent = vibrancy(accent0, vibrancyPercent)
            val rawLight = vibrancy(sw(p.lightVibrantSwatch?.rgb ?: p.lightMutedSwatch?.rgb, lerpColor(accent0, Color.White, 0.5f)), vibrancyPercent)
            val result = ArtPalette(
                accent = ensureReadable(rawAccent),
                light = ensureReadable(rawLight),
                muted = sw(p.mutedSwatch?.rgb ?: p.darkMutedSwatch?.rgb, lerpColor(dom, Color.Black, 0.4f)),
                darkVibrant = sw(p.darkVibrantSwatch?.rgb ?: p.darkMutedSwatch?.rgb, lerpColor(dom, Color.Black, 0.6f)),
                dominant = dom
            )
            synchronized(cache) { cache[key] = result }
            result
        } catch (e: Exception) { fallback }
    }
}

/** Auto-detects colours from the current art (or default art gradient for [fallbackSeed]) and cross-fades them. */
@Composable
fun rememberArtPalette(
    artUri: String?,
    vibrancyPercent: Int,
    enabled: Boolean = true,
    fallbackSeed: String? = null
): ArtPalette {
    if (!enabled) return LiteThemeColors.Palette
    val ctx = LocalContext.current
    val motion = LocalMotion.current
    val initial = remember(fallbackSeed) {
        if (!fallbackSeed.isNullOrBlank()) DefaultAlbumArtThemes.paletteForSeed(fallbackSeed)
        else ArtPalette.Default
    }
    val target by produceState(initial, artUri, vibrancyPercent, fallbackSeed) {
        value = loadArtPalette(ctx, artUri, vibrancyPercent, fallbackSeed)
    }
    val spec = motion.tweenSpec<Color>(MotionTokens.PALETTE_MS, SktEaseInOut)
    val a by animateColorAsState(target.accent, spec, label = "accent")
    val l by animateColorAsState(target.light, spec, label = "light")
    val m by animateColorAsState(target.muted, spec, label = "muted")
    val d by animateColorAsState(target.darkVibrant, spec, label = "dark")
    val dom by animateColorAsState(target.dominant, spec, label = "dom")
    return ArtPalette(a, l, m, d, dom)
}

/** Single app-wide background base colour derived from the cross-faded ArtPalette or fixed dark theme. */
@Composable
fun rememberAppBackground(palette: ArtPalette, artThemeEnabled: Boolean = true): Color =
    remember(palette.darkVibrant, artThemeEnabled) {
        if (!artThemeEnabled) LiteThemeColors.Background
        else lerpColor(palette.darkVibrant, Color.Black, 0.35f)
    }
