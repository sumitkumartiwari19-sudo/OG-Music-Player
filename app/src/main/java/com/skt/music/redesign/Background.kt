package com.skt.music.redesign

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.PowerManager
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * In-memory cache of pre-blurred downscaled album art bitmaps keyed by artUri.
 * Precomputed asynchronously when the playing song changes so the expanded player
 * renders its blurred backdrop on frame 1 with zero cold decode or RenderEffect blur stutter.
 */
object BlurredArtCache {
    private const val MAX_ENTRIES = 16
    private const val BLUR_DIM = 128
    private const val BLUR_RADIUS = 16

    private val lru = object : LinkedHashMap<String, ImageBitmap>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean {
            if (size > MAX_ENTRIES && eldest != null) {
                stateMap.remove(eldest.key)
                return true
            }
            return false
        }
    }
    private val stateMap = mutableStateMapOf<String, ImageBitmap>()
    private val mutex = Mutex()

    fun get(artUri: String?): ImageBitmap? {
        if (artUri.isNullOrBlank()) return null
        return stateMap[artUri]
    }

    suspend fun preload(context: Context, artUri: String?) {
        if (artUri.isNullOrBlank()) return
        if (stateMap.containsKey(artUri)) return
        mutex.withLock {
            if (stateMap.containsKey(artUri)) return
            val bmp = withContext(Dispatchers.IO) {
                try {
                    val req = ImageRequest.Builder(context)
                        .data(artUri)
                        .size(BLUR_DIM)
                        .allowHardware(false)
                        .crossfade(false)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .build()
                    val src = (context.imageLoader.execute(req).drawable as? BitmapDrawable)?.bitmap
                        ?: return@withContext null
                    val w = src.width.coerceIn(8, BLUR_DIM)
                    val h = src.height.coerceIn(8, BLUR_DIM)
                    val scaled = if (src.width == w && src.height == h && src.config == Bitmap.Config.ARGB_8888 && src.isMutable) {
                        src.copy(Bitmap.Config.ARGB_8888, true)
                    } else {
                        val tmp = Bitmap.createScaledBitmap(src, w, h, true)
                        if (tmp.config == Bitmap.Config.ARGB_8888 && tmp.isMutable) {
                            tmp
                        } else {
                            val copy = tmp.copy(Bitmap.Config.ARGB_8888, true)
                            if (tmp !== src) tmp.recycle()
                            copy
                        }
                    }
                    fastBlurInPlace(scaled, BLUR_RADIUS)
                    scaled.asImageBitmap()
                } catch (_: Exception) {
                    null
                }
            }
            if (bmp != null) {
                lru[artUri] = bmp
                stateMap[artUri] = bmp
            }
        }
    }

    private fun fastBlurInPlace(bitmap: Bitmap, radius: Int) {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 1 || h <= 1 || radius < 1) return
        val pix = IntArray(w * h)
        bitmap.getPixels(pix, 0, w, 0, 0, w, h)
        val wm = w - 1
        val hm = h - 1
        val wh = w * h
        val div = radius + radius + 1
        val r = IntArray(wh)
        val g = IntArray(wh)
        val b = IntArray(wh)
        val vmin = IntArray(maxOf(w, h))
        var divsum = (div + 1) shr 1
        divsum *= divsum
        val dv = IntArray(256 * divsum) { it / divsum }

        val stack = Array(div) { IntArray(3) }
        val r1 = radius + 1
        var yw = 0
        var yi = 0

        for (y in 0 until h) {
            var rinsum = 0; var ginsum = 0; var binsum = 0
            var routsum = 0; var goutsum = 0; var boutsum = 0
            var rsum = 0; var gsum = 0; var bsum = 0
            for (i in -radius..radius) {
                val p = pix[yi + i.coerceIn(0, wm)]
                val sir = stack[i + radius]
                sir[0] = (p and 0xff0000) shr 16
                sir[1] = (p and 0x00ff00) shr 8
                sir[2] = p and 0x0000ff
                val rbs = r1 - kotlin.math.abs(i)
                rsum += sir[0] * rbs; gsum += sir[1] * rbs; bsum += sir[2] * rbs
                if (i > 0) {
                    rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
                } else {
                    routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
                }
            }
            var stackpointer = radius
            for (x in 0 until w) {
                r[yi] = dv[rsum]; g[yi] = dv[gsum]; b[yi] = dv[bsum]
                rsum -= routsum; gsum -= goutsum; bsum -= boutsum
                val stackstart = stackpointer - radius + div
                val sir = stack[stackstart % div]
                routsum -= sir[0]; goutsum -= sir[1]; boutsum -= sir[2]
                if (y == 0) vmin[x] = minOf(x + radius + 1, wm)
                val p = pix[yw + vmin[x]]
                sir[0] = (p and 0xff0000) shr 16
                sir[1] = (p and 0x00ff00) shr 8
                sir[2] = p and 0x0000ff
                rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
                rsum += rinsum; gsum += ginsum; bsum += binsum
                stackpointer = (stackpointer + 1) % div
                val sirNext = stack[stackpointer % div]
                routsum += sirNext[0]; goutsum += sirNext[1]; boutsum += sirNext[2]
                rinsum -= sirNext[0]; ginsum -= sirNext[1]; binsum -= sirNext[2]
                yi++
            }
            yw += w
        }

        for (x in 0 until w) {
            var rinsum = 0; var ginsum = 0; var binsum = 0
            var routsum = 0; var goutsum = 0; var boutsum = 0
            var rsum = 0; var gsum = 0; var bsum = 0
            var yp = -radius * w
            for (i in -radius..radius) {
                val idx = maxOf(0, yp) + x
                val sir = stack[i + radius]
                sir[0] = r[idx]; sir[1] = g[idx]; sir[2] = b[idx]
                val rbs = r1 - kotlin.math.abs(i)
                rsum += sir[0] * rbs; gsum += sir[1] * rbs; bsum += sir[2] * rbs
                if (i > 0) {
                    rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
                } else {
                    routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
                }
                if (i < hm) yp += w
            }
            var yiCol = x
            var stackpointer = radius
            for (y in 0 until h) {
                pix[yiCol] = (0xff shl 24) or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum]
                rsum -= routsum; gsum -= goutsum; bsum -= boutsum
                val stackstart = stackpointer - radius + div
                val sir = stack[stackstart % div]
                routsum -= sir[0]; goutsum -= sir[1]; boutsum -= sir[2]
                if (x == 0) vmin[y] = minOf(y + r1, hm) * w
                val p = x + vmin[y]
                sir[0] = r[p]; sir[1] = g[p]; sir[2] = b[p]
                rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
                rsum += rinsum; gsum += ginsum; bsum += binsum
                stackpointer = (stackpointer + 1) % div
                val sirNext = stack[stackpointer % div]
                routsum += sirNext[0]; goutsum += sirNext[1]; boutsum += sirNext[2]
                rinsum -= sirNext[0]; ginsum -= sirNext[1]; binsum -= sirNext[2]
                yiCol += w
            }
        }
        bitmap.setPixels(pix, 0, w, 0, 0, w, h)
    }
}

/**
 * ONE of these lives at the very root of the app, behind everything.
 * Screens never draw their own full-screen blurred image and never use a transparent window;
 * they only add a scrim. That is what fixes "Settings becomes transparent".
 */
@Composable
fun FluidBackground(artUri: String?, darkness: Float, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val s = LocalSettings.current
    val pal = LocalPalette.current
    val motion = LocalMotion.current
    val lite = LocalLite.current
    val appBg = LocalAppBg.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val intensity = s.bgIntensity / 100f

    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val powerManager = remember(ctx) { ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    val isScreenOn = powerManager?.isInteractive ?: true

    LaunchedEffect(artUri, lite.blur) {
        if (lite.blur) BlurredArtCache.preload(ctx, artUri)
    }

    val animateDrift = lite.animBg && !motion.reduce && isResumed && isScreenOn
    val phase = if (animateDrift) {
        val drift = rememberInfiniteTransition(label = "drift")
        val t by drift.animateFloat(
            0f, 1f,
            infiniteRepeatable(tween(26000, easing = LinearEasing), RepeatMode.Reverse), label = "t"
        )
        t
    } else {
        0.5f
    }

    val dark by animateFloatAsState(
        darkness.coerceIn(0f, 0.95f),
        motion.tweenSpec(s.fadeMs.coerceAtLeast(1), SktEaseOut), label = "dark"
    )

    val flatFill = if (!lite.artTheme) {
        LiteThemeColors.Background
    } else {
        lerpColor(appBg, pal.muted, 0.45f).copy(alpha = 0.85f)
    }

    Box(modifier.fillMaxSize().background(if (!lite.artTheme) LiteThemeColors.Background else appBg)) {
        if (lite.blur) {
            // blurred art
            Crossfade(
                targetState = artUri,
                animationSpec = motion.tweenSpec(MotionTokens.PALETTE_MS, LinearEasing),
                label = "bgart"
            ) { uri ->
                if (uri != null) {
                    val cachedBlur = BlurredArtCache.get(uri)
                    if (cachedBlur != null) {
                        Image(
                            bitmap = cachedBlur,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.7f) }),
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { scaleX = 1.4f; scaleY = 1.4f; alpha = (0.35f + 0.65f * intensity).coerceIn(0.2f, 1f) }
                        )
                    } else {
                        AsyncImage(
                            model = ImageRequest.Builder(ctx)
                                .data(uri)
                                .size(if (lite.hdArt) 256 else 128)
                                .allowHardware(true)
                                .crossfade(false)
                                .build(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.7f) }),
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { scaleX = 1.6f; scaleY = 1.6f; alpha = (0.35f + 0.65f * intensity).coerceIn(0.2f, 1f) }
                                .then(if (Build.VERSION.SDK_INT >= 31) Modifier.blur(64.dp) else Modifier)
                        )
                    }
                }
            }
        } else if (lite.artTheme) {
            Box(Modifier.fillMaxSize().background(flatFill))
        }
        if (lite.artTheme && (lite.animBg || lite.blur)) {
            // several palette colours drifting = fluid look (not one flat colour)
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width; val h = size.height
                val r = maxOf(w, h) * 0.75f
                fun blob(c: Color, cx: Float, cy: Float, a: Float) = drawCircle(
                    Brush.radialGradient(listOf(c.copy(alpha = a), Color.Transparent), Offset(cx, cy), r), r, Offset(cx, cy)
                )
                val a = 0.60f * (0.5f + 0.5f * intensity)
                blob(pal.accent, w * (0.15f + 0.25f * phase), h * (0.12f + 0.10f * phase), a)
                blob(pal.light, w * (0.90f - 0.25f * phase), h * (0.55f + 0.12f * phase), a * 0.7f)
                blob(pal.muted, w * (0.30f + 0.2f * phase), h * (0.95f - 0.15f * phase), a * 1.2f)
                blob(pal.darkVibrant, w * 0.5f, h * 0.45f, a * 1.1f)
            }
        }
        // readability scrim (per screen darkness from Settings)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dark)))
    }
}
