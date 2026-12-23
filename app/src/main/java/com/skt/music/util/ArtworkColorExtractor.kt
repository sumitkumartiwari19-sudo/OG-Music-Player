package com.skt.music.util

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import com.skt.music.ui.theme.getAlbumArtColorForSeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * LRU Cache for extracted artwork dominant colors.
 * Keyed by artwork URI, or by song ID / seed for songs without artwork.
 */
private val tintLruCache = LruCache<String, Color>(100)
private val colorCache = mutableMapOf<String, Color>()
val DefaultPlayerBgColor = Color(0xFF14131D)

/**
 * Adjusts tint for legibility on dark-based themes:
 * - Caps saturation so it never becomes neon (max 0.70f)
 * - If luminance is below 0.35, lightens it with lerp(tint, Color.White, 0.25f)
 */
fun makeTintReadable(tint: Color): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(tint.toArgb(), hsv)
    if (hsv[1] > 0.70f) {
        hsv[1] = 0.70f
    }
    var adjusted = Color(android.graphics.Color.HSVToColor(hsv))
    if (adjusted.luminance() < 0.35f) {
        adjusted = lerp(adjusted, Color.White, 0.25f)
    }
    return adjusted
}

/**
 * Extracts the dominant color from a 64x64 downscaled artwork bitmap.
 * Computed ONCE per song on Dispatchers.Default and cached in an LruCache.
 * Songs without artwork use their consistent AlbumArtPalette placeholder color.
 */
suspend fun extractArtworkDominantColor(
    context: Context,
    artUri: String?,
    songId: String?,
    songTitle: String? = null
): Color {
    // 1. If song has no artwork, derive readable tint from placeholder color
    if (artUri.isNullOrBlank()) {
        val cacheKey = songId ?: songTitle ?: "default_seed"
        tintLruCache.get(cacheKey)?.let { return it }

        val placeholder = getAlbumArtColorForSeed(cacheKey)
        val readableTint = makeTintReadable(placeholder)
        tintLruCache.put(cacheKey, readableTint)
        return readableTint
    }

    // 2. Check LRU cache by URI
    tintLruCache.get(artUri)?.let { return it }

    // 3. Downscale to 64x64 and compute dominant color off the main thread
    return withContext(Dispatchers.IO) {
        try {
            val imageLoader = context.imageLoader
            val request = ImageRequest.Builder(context)
                .data(artUri)
                .size(64, 64)
                .scale(Scale.FIT)
                .allowHardware(false)
                .build()

            val result = imageLoader.execute(request)
            if (result is SuccessResult) {
                val bitmap = result.drawable.toBitmap(64, 64, Bitmap.Config.ARGB_8888)

                // Pixel sampling on Dispatchers.Default
                val rawDominant = withContext(Dispatchers.Default) {
                    var rSum = 0L
                    var gSum = 0L
                    var bSum = 0L
                    var count = 0

                    for (x in 0 until 64 step 2) {
                        for (y in 0 until 64 step 2) {
                            val pixel = bitmap.getPixel(x, y)
                            val r = (pixel shr 16) and 0xFF
                            val g = (pixel shr 8) and 0xFF
                            val b = pixel and 0xFF
                            val brightness = (r * 299 + g * 587 + b * 114) / 1000
                            // Filter out near black and blown-out highlights
                            if (brightness in 25..235) {
                                rSum += r
                                gSum += g
                                bSum += b
                                count++
                            }
                        }
                    }

                    if (count > 0) {
                        Color(
                            red = (rSum / count).toInt(),
                            green = (gSum / count).toInt(),
                            blue = (bSum / count).toInt()
                        )
                    } else {
                        getAlbumArtColorForSeed(songId ?: songTitle ?: artUri)
                    }
                }

                val readableTint = makeTintReadable(rawDominant)
                tintLruCache.put(artUri, readableTint)
                return@withContext readableTint
            }
        } catch (_: Exception) {
            // Fallback gracefully on exception
        }

        val fallback = makeTintReadable(getAlbumArtColorForSeed(songId ?: songTitle ?: artUri))
        tintLruCache.put(artUri, fallback)
        fallback
    }
}

/**
 * Backward-compatible helper for NowPlaying ambient blur.
 */
suspend fun extractDarkAmbientColor(context: Context, artUri: String?): Color {
    if (artUri.isNullOrBlank()) return DefaultPlayerBgColor

    colorCache[artUri]?.let { return it }

    return withContext(Dispatchers.IO) {
        try {
            val imageLoader = context.imageLoader
            val request = ImageRequest.Builder(context)
                .data(artUri)
                .size(32, 32)
                .scale(Scale.FIT)
                .allowHardware(false)
                .build()

            val result = imageLoader.execute(request)
            if (result is SuccessResult) {
                val bitmap = result.drawable.toBitmap(32, 32, Bitmap.Config.ARGB_8888)
                var rSum = 0L
                var gSum = 0L
                var bSum = 0L
                var validPixels = 0

                for (x in 0 until 32 step 2) {
                    for (y in 0 until 32 step 2) {
                        val pixel = bitmap.getPixel(x, y)
                        val r = (pixel shr 16) and 0xFF
                        val g = (pixel shr 8) and 0xFF
                        val b = pixel and 0xFF
                        val brightness = (r * 299 + g * 587 + b * 114) / 1000
                        if (brightness in 30..225) {
                            rSum += r
                            gSum += g
                            bSum += b
                            validPixels++
                        }
                    }
                }

                if (validPixels > 0) {
                    val avgR = (rSum / validPixels).toInt()
                    val avgG = (gSum / validPixels).toInt()
                    val avgB = (bSum / validPixels).toInt()

                    val hsv = FloatArray(3)
                    android.graphics.Color.RGBToHSV(avgR, avgG, avgB, hsv)
                    hsv[1] = hsv[1].coerceIn(0.4f, 0.75f)
                    hsv[2] = 0.18f

                    val darkColorInt = android.graphics.Color.HSVToColor(hsv)
                    val color = Color(darkColorInt)
                    colorCache[artUri] = color
                    return@withContext color
                }
            }
        } catch (_: Exception) {
            // Ignore error
        }
        DefaultPlayerBgColor
    }
}

@Composable
fun rememberArtworkDominantColor(artUri: String?): Color {
    val context = LocalContext.current
    var dominantColor by remember(artUri) {
        mutableStateOf(colorCache[artUri] ?: DefaultPlayerBgColor)
    }

    LaunchedEffect(artUri) {
        if (!artUri.isNullOrBlank()) {
            dominantColor = extractDarkAmbientColor(context, artUri)
        } else {
            dominantColor = DefaultPlayerBgColor
        }
    }

    return dominantColor
}
