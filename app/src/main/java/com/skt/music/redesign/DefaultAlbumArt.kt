package com.skt.music.redesign

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min

/**
 * Curated dark-toned gradient palettes anchored to SKT's warm-accent design language.
 * Each entry yields a cohesive diagonal gradient and matching [ArtPalette] roles.
 */
@Immutable
data class DefaultArtTheme(
    val start: Color,     // Upper-left primary tone
    val end: Color,       // Lower-right secondary deep tone
    val accent: Color,    // Bright readable accent for UI controls / player theme
    val light: Color      // Soft highlight tint
)

object DefaultAlbumArtThemes {
    val Palettes: List<DefaultArtTheme> = listOf(
        // 0. SKT Ember (signature app default)
        DefaultArtTheme(
            start = Color(0xFFB84E24),
            end = Color(0xFF2B1208),
            accent = Color(0xFFFF8542),
            light = Color(0xFFFFB28A)
        ),
        // 1. Midnight Indigo
        DefaultArtTheme(
            start = Color(0xFF4A429A),
            end = Color(0xFF151232),
            accent = Color(0xFF8B84FF),
            light = Color(0xFFB8B3FF)
        ),
        // 2. Deep Teal
        DefaultArtTheme(
            start = Color(0xFF1F6E72),
            end = Color(0xFF0A2429),
            accent = Color(0xFF4CD4C8),
            light = Color(0xFF91EBE2)
        ),
        // 3. Velvet Rose
        DefaultArtTheme(
            start = Color(0xFF962F55),
            end = Color(0xFF270B18),
            accent = Color(0xFFFF6E9C),
            light = Color(0xFFFFA6C2)
        ),
        // 4. Royal Plum
        DefaultArtTheme(
            start = Color(0xFF6B3686),
            end = Color(0xFF1D0E29),
            accent = Color(0xFFC27DFF),
            light = Color(0xFFDAB0FF)
        ),
        // 5. Ocean Sapphire
        DefaultArtTheme(
            start = Color(0xFF1E578E),
            end = Color(0xFF091B30),
            accent = Color(0xFF5CAEFF),
            light = Color(0xFF9BCEFF)
        ),
        // 6. Emerald Slate
        DefaultArtTheme(
            start = Color(0xFF24704E),
            end = Color(0xFF0A2419),
            accent = Color(0xFF52D69A),
            light = Color(0xFF94EAC2)
        ),
        // 7. Burnished Copper
        DefaultArtTheme(
            start = Color(0xFF8C5A28),
            end = Color(0xFF241509),
            accent = Color(0xFFFFB05C),
            light = Color(0xFFFFCF99)
        )
    )

    fun pickForSeed(seed: String?): DefaultArtTheme {
        val clean = seed?.trim().orEmpty()
        if (clean.isEmpty()) return Palettes[0]
        var h = 2166136261u
        for (ch in clean) {
            h = (h xor ch.code.toUInt()) * 16777619u
        }
        val idx = (h % Palettes.size.toUInt()).toInt()
        return Palettes[idx]
    }

    fun toArtPalette(theme: DefaultArtTheme): ArtPalette {
        val muted = lerpColor(theme.start, theme.end, 0.55f)
        val darkVibrant = lerpColor(theme.end, Color.Black, 0.18f)
        val dominant = lerpColor(theme.end, Color.Black, 0.35f)
        return ArtPalette(
            accent = ensureReadable(theme.accent),
            light = ensureReadable(theme.light),
            muted = muted,
            darkVibrant = darkVibrant,
            dominant = dominant
        )
    }

    fun paletteForSeed(seed: String?): ArtPalette = toArtPalette(pickForSeed(seed))
}

/**
 * Reusable app-themed default album art drawn purely with Canvas (zero image assets, zero blur).
 * Displays a deterministic dark-accent diagonal gradient, subtle decorative vinyl rings,
 * and the centered SKT launcher logo glyph (3 queue lines + rounded eighth note).
 */
@Composable
fun DefaultAlbumArt(
    modifier: Modifier = Modifier,
    seed: String = "",
    cornerRadius: Dp = 12.dp,
    shape: Shape? = null
) {
    val effectiveShape = shape ?: remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val theme = remember(seed) { DefaultAlbumArtThemes.pickForSeed(seed) }
    val accentGlowColor = remember(theme) { theme.light.copy(alpha = 0.22f) }
    val ringColor = remember { Color.White.copy(alpha = 0.085f) }
    val outerCircleColor = remember { Color.White.copy(alpha = 0.06f) }
    val shadowColor = remember { Color.Black.copy(alpha = 0.28f) }
    val glyphColor = remember { Color.White.copy(alpha = 0.90f) }
    val notePath = remember { Path() }

    Canvas(modifier = modifier.clip(effectiveShape)) {
        val w = size.width
        val h = size.height
        val minDim = min(w, h)
        if (minDim <= 0f) return@Canvas

        // 1. Diagonal gradient background (primary -> dark secondary)
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(theme.start, lerpColor(theme.start, theme.end, 0.55f), theme.end),
                start = Offset.Zero,
                end = Offset(w, h)
            )
        )

        // 2. Soft subtle radial glow behind center glyph (cheap, no blur)
        val cx = w * 0.5f
        val cy = h * 0.5f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(accentGlowColor, Color.Transparent),
                center = Offset(cx, cy),
                radius = minDim * 0.55f
            ),
            radius = minDim * 0.55f,
            center = Offset(cx, cy)
        )

        // 3. Subtle decorative circles & vinyl-groove ring (~8-10% alpha)
        drawCircle(
            color = outerCircleColor,
            radius = minDim * 0.44f,
            center = Offset(w * 0.86f, h * 0.16f)
        )
        drawCircle(
            color = outerCircleColor,
            radius = minDim * 0.36f,
            center = Offset(w * 0.12f, h * 0.88f)
        )
        if (minDim >= 64f) {
            val grooveStroke = (minDim * 0.012f).coerceIn(0.8f, 3.5f)
            drawCircle(
                color = ringColor,
                radius = minDim * 0.37f,
                center = Offset(cx, cy),
                style = Stroke(width = grooveStroke)
            )
            drawCircle(
                color = ringColor.copy(alpha = 0.055f),
                radius = minDim * 0.43f,
                center = Offset(cx, cy),
                style = Stroke(width = grooveStroke * 0.75f)
            )
        }

        // 4. Centered SKT logo glyph (~46% of box size) with subtle drop shadow
        val glyphSize = minDim * 0.46f
        val gx = cx - glyphSize * 0.5f
        val gy = cy - glyphSize * 0.5f
        val shadowOffset = (glyphSize * 0.045f).coerceAtLeast(1f)

        drawSktLogoGlyph(
            gx = gx,
            gy = gy + shadowOffset,
            glyphSize = glyphSize,
            color = shadowColor,
            reusablePath = notePath
        )
        drawSktLogoGlyph(
            gx = gx,
            gy = gy,
            glyphSize = glyphSize,
            color = glyphColor,
            reusablePath = notePath
        )
    }
}

/**
 * Draws the exact OG Music Player mark (matching ic_skt_icon_3_fg.webp):
 * three left-aligned rounded horizontal bars (long, medium, short) beside a bold rounded eighth note.
 * Normalized inside square `[gx, gy, gx + glyphSize, gy + glyphSize]`.
 */
private fun DrawScope.drawSktLogoGlyph(
    gx: Float,
    gy: Float,
    glyphSize: Float,
    color: Color,
    reusablePath: Path
) {
    // Left 3 horizontal pill bars
    val barX = gx + glyphSize * 0.02f
    val barH = glyphSize * 0.115f
    val barR = CornerRadius(barH * 0.5f, barH * 0.5f)
    drawRoundRect(color, Offset(barX, gy + glyphSize * 0.22f), Size(glyphSize * 0.48f, barH), barR)
    drawRoundRect(color, Offset(barX, gy + glyphSize * 0.415f), Size(glyphSize * 0.44f, barH), barR)
    drawRoundRect(color, Offset(barX, gy + glyphSize * 0.61f), Size(glyphSize * 0.27f, barH), barR)

    // Notehead circle
    val noteHeadR = glyphSize * 0.155f
    val noteHeadCx = gx + glyphSize * 0.625f
    val noteHeadCy = gy + glyphSize * 0.715f
    drawCircle(color = color, radius = noteHeadR, center = Offset(noteHeadCx, noteHeadCy))

    // Stem (straight vertical bar rising from right edge of notehead)
    val stemW = glyphSize * 0.115f
    val stemLeft = gx + glyphSize * 0.665f
    val stemTop = gy + glyphSize * 0.19f
    val stemBottom = noteHeadCy
    drawRect(
        color = color,
        topLeft = Offset(stemLeft, stemTop),
        size = Size(stemW, stemBottom - stemTop)
    )

    // Rounded D-shaped flag extending right from top of stem
    val flagH = glyphSize * 0.23f
    val flagRight = gx + glyphSize * 0.985f
    val flagRadius = flagH * 0.5f
    val flagBodyRight = (flagRight - flagRadius).coerceAtLeast(stemLeft + stemW * 0.5f)
    reusablePath.reset()
    reusablePath.moveTo(stemLeft, stemTop)
    reusablePath.lineTo(flagBodyRight, stemTop)
    reusablePath.arcTo(
        rect = androidx.compose.ui.geometry.Rect(
            left = flagRight - flagH,
            top = stemTop,
            right = flagRight,
            bottom = stemTop + flagH
        ),
        startAngleDegrees = -90f,
        sweepAngleDegrees = 180f,
        forceMoveTo = false
    )
    reusablePath.lineTo(stemLeft, stemTop + flagH)
    reusablePath.close()
    drawPath(path = reusablePath, color = color)
}

/**
 * Cached 512x512 Android [Bitmap] renderer for system surfaces (media notification,
 * MediaSession artwork, lock screen fallback, and home-screen widgets).
 */
object DefaultAlbumArtBitmaps {
    const val DEFAULT_SIZE_PX = 512
    private val cache = LruCache<String, Bitmap>(16)

    /** Returns a cached square [sizePx]x[sizePx] Bitmap (default 512x512) matching [DefaultAlbumArt]. */
    fun getOrCreate(seed: String?, sizePx: Int = DEFAULT_SIZE_PX): Bitmap {
        val safeSeed = seed?.trim().orEmpty().ifEmpty { "default" }
        val safeSize = sizePx.coerceIn(64, 1024)
        val key = "$safeSeed|$safeSize"
        synchronized(cache) {
            cache.get(key)?.takeIf { !it.isRecycled }?.let { return it }
        }
        val bmp = Bitmap.createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bmp)
        renderToCanvas(
            canvas = canvas,
            width = safeSize.toFloat(),
            height = safeSize.toFloat(),
            seed = safeSeed
        )
        synchronized(cache) {
            cache.put(key, bmp)
        }
        return bmp
    }

    /** Draws the exact [DefaultAlbumArt] design directly onto an [AndroidCanvas]. */
    fun renderToCanvas(
        canvas: AndroidCanvas,
        width: Float,
        height: Float,
        seed: String?,
        clipCircle: Boolean = false,
        cornerRadiusPx: Float = 0f
    ) {
        val theme = DefaultAlbumArtThemes.pickForSeed(seed)
        val startArgb = theme.start.toArgb()
        val midArgb = lerpColor(theme.start, theme.end, 0.55f).toArgb()
        val endArgb = theme.end.toArgb()
        val minDim = min(width, height)
        if (minDim <= 0f) return

        val saveCount = canvas.save()
        if (clipCircle) {
            val clipPath = AndroidPath().apply {
                addCircle(width * 0.5f, height * 0.5f, minDim * 0.5f, AndroidPath.Direction.CW)
            }
            canvas.clipPath(clipPath)
        } else if (cornerRadiusPx > 0f) {
            val clipPath = AndroidPath().apply {
                addRoundRect(RectF(0f, 0f, width, height), cornerRadiusPx, cornerRadiusPx, AndroidPath.Direction.CW)
            }
            canvas.clipPath(clipPath)
        }

        // 1. Diagonal gradient background
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width, height,
                intArrayOf(startArgb, midArgb, endArgb),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width, height, bgPaint)

        // 2. Soft subtle radial glow behind center glyph
        val cx = width * 0.5f
        val cy = height * 0.5f
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, minDim * 0.55f,
                theme.light.copy(alpha = 0.22f).toArgb(),
                0x00000000,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, minDim * 0.55f, glowPaint)

        // 3. Subtle decorative circles & vinyl-groove rings
        val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0x0F_FFFFFF
        }
        canvas.drawCircle(width * 0.86f, height * 0.16f, minDim * 0.44f, circlePaint)
        canvas.drawCircle(width * 0.12f, height * 0.88f, minDim * 0.36f, circlePaint)

        if (minDim >= 64f) {
            val grooveStroke = (minDim * 0.012f).coerceIn(0.8f, 4f)
            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = grooveStroke
                color = 0x16_FFFFFF
            }
            canvas.drawCircle(cx, cy, minDim * 0.37f, ringPaint)
            ringPaint.strokeWidth = grooveStroke * 0.75f
            ringPaint.color = 0x0E_FFFFFF
            canvas.drawCircle(cx, cy, minDim * 0.43f, ringPaint)
        }

        // 4. Centered SKT logo glyph (~46% of box size) with subtle drop shadow
        val glyphSize = minDim * 0.46f
        val gx = cx - glyphSize * 0.5f
        val gy = cy - glyphSize * 0.5f
        val shadowOffset = (glyphSize * 0.045f).coerceAtLeast(1f)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0x47_000000
        }
        drawSktLogoGlyphOnAndroidCanvas(canvas, gx, gy + shadowOffset, glyphSize, paint)

        paint.color = 0xE6_FFFFFF.toInt()
        drawSktLogoGlyphOnAndroidCanvas(canvas, gx, gy, glyphSize, paint)

        canvas.restoreToCount(saveCount)
    }

    private fun drawSktLogoGlyphOnAndroidCanvas(
        canvas: AndroidCanvas,
        gx: Float,
        gy: Float,
        glyphSize: Float,
        paint: Paint
    ) {
        val barX = gx + glyphSize * 0.02f
        val barH = glyphSize * 0.115f
        val barR = barH * 0.5f
        canvas.drawRoundRect(
            RectF(barX, gy + glyphSize * 0.22f, barX + glyphSize * 0.48f, gy + glyphSize * 0.22f + barH),
            barR, barR, paint
        )
        canvas.drawRoundRect(
            RectF(barX, gy + glyphSize * 0.415f, barX + glyphSize * 0.44f, gy + glyphSize * 0.415f + barH),
            barR, barR, paint
        )
        canvas.drawRoundRect(
            RectF(barX, gy + glyphSize * 0.61f, barX + glyphSize * 0.27f, gy + glyphSize * 0.61f + barH),
            barR, barR, paint
        )

        val noteHeadR = glyphSize * 0.155f
        val noteHeadCx = gx + glyphSize * 0.625f
        val noteHeadCy = gy + glyphSize * 0.715f
        canvas.drawCircle(noteHeadCx, noteHeadCy, noteHeadR, paint)

        val stemW = glyphSize * 0.115f
        val stemLeft = gx + glyphSize * 0.665f
        val stemTop = gy + glyphSize * 0.19f
        canvas.drawRect(stemLeft, stemTop, stemLeft + stemW, noteHeadCy, paint)

        val flagH = glyphSize * 0.23f
        val flagRight = gx + glyphSize * 0.985f
        val flagRadius = flagH * 0.5f
        val flagBodyRight = (flagRight - flagRadius).coerceAtLeast(stemLeft + stemW * 0.5f)
        val path = AndroidPath().apply {
            moveTo(stemLeft, stemTop)
            lineTo(flagBodyRight, stemTop)
            arcTo(
                RectF(flagRight - flagH, stemTop, flagRight, stemTop + flagH),
                -90f,
                180f,
                false
            )
            lineTo(stemLeft, stemTop + flagH)
            close()
        }
        canvas.drawPath(path, paint)
    }

    /** Clears cached bitmaps (safe to call on low memory). */
    fun evictAll() {
        synchronized(cache) { cache.evictAll() }
    }
}
