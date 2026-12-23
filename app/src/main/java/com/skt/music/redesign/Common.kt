package com.skt.music.redesign

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage

val LocalSettings = staticCompositionLocalOf { SktSettings() }
val LocalLite = staticCompositionLocalOf { LiteFlags() }
val LocalSongsLoaded = staticCompositionLocalOf { true }

@Composable
fun rememberIsResumed(): Boolean {
    val lifecycleOwner = LocalLifecycleOwner.current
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
    return isResumed
}

/** Reliable vibrator-backed haptics independent of system touch-feedback toggle.
 *  level: -1 Off, 0 Low, 1 Medium, 2 High */
object SktHaptics {
    private var last = 0L
    fun perform(context: Context, view: View?, level: Int) {
        if (level < 0) return
        val now = SystemClock.uptimeMillis()
        if (now - last < 35L) return
        last = now
        val vib: Vibrator? = try {
            if (Build.VERSION.SDK_INT >= 31) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        } catch (_: Exception) {
            null
        }
        if (vib != null && vib.hasVibrator()) {
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    val effect = VibrationEffect.createPredefined(
                        when (level) {
                            0 -> VibrationEffect.EFFECT_TICK
                            1 -> VibrationEffect.EFFECT_CLICK
                            else -> VibrationEffect.EFFECT_HEAVY_CLICK
                        }
                    )
                    vib.vibrate(effect)
                } else if (Build.VERSION.SDK_INT >= 26) {
                    val dur = when (level) { 0 -> 8L; 1 -> 16L; else -> 32L }
                    vib.vibrate(VibrationEffect.createOneShot(dur, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    val dur = when (level) { 0 -> 8L; 1 -> 16L; else -> 32L }
                    @Suppress("DEPRECATION")
                    vib.vibrate(dur)
                }
            } catch (_: Exception) {
                view?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
        } else {
            view?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
    }
}

@Composable
fun ArtImage(
    uri: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
    alignment: Alignment = Alignment.Center,
    sizePx: Int = 0,
    seed: String = "",
    keepPrevious: Boolean = false
) {
    val lite = LocalLite.current
    val ctx = LocalContext.current
    val effectiveSeed = remember(seed, uri) { seed.ifBlank { uri.orEmpty() } }
    val effectiveSizePx = remember(sizePx, lite.hdArt) {
        when {
            sizePx > 0 && !lite.hdArt -> sizePx.coerceAtMost(512)
            sizePx > 0 -> sizePx
            !lite.hdArt -> 256
            else -> 384
        }
    }
    var lastLoadedUri by remember { mutableStateOf<String?>(null) }
    var lastLoadedSizePx by remember { mutableIntStateOf(effectiveSizePx) }
    Box(
        modifier.clip(shape),
        contentAlignment = Alignment.Center
    ) {
        if (!uri.isNullOrBlank()) {
            // Render themed DefaultAlbumArt underneath as instant placeholder & error fallback
            DefaultAlbumArt(
                modifier = Modifier.fillMaxSize(),
                seed = effectiveSeed,
                shape = shape
            )
            val prevUri = if (keepPrevious && lastLoadedUri != null && lastLoadedUri != uri) lastLoadedUri else null
            if (prevUri != null) {
                val prevModel = remember(ctx, prevUri, lastLoadedSizePx) {
                    coil.request.ImageRequest.Builder(ctx)
                        .data(prevUri)
                        .size(lastLoadedSizePx)
                        .allowHardware(true)
                        .crossfade(false)
                        .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                        .build()
                }
                AsyncImage(
                    model = prevModel,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = alignment,
                    modifier = Modifier.fillMaxSize()
                )
            }
            val model = remember(ctx, uri, effectiveSizePx) {
                coil.request.ImageRequest.Builder(ctx)
                    .data(uri)
                    .size(effectiveSizePx)
                    .allowHardware(true)
                    .crossfade(false)
                    .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                    .build()
            }
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = alignment,
                onSuccess = {
                    lastLoadedUri = uri
                    lastLoadedSizePx = effectiveSizePx
                },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            val prevUri = if (keepPrevious) lastLoadedUri else null
            if (prevUri != null) {
                val prevModel = remember(ctx, prevUri, lastLoadedSizePx) {
                    coil.request.ImageRequest.Builder(ctx)
                        .data(prevUri)
                        .size(lastLoadedSizePx)
                        .allowHardware(true)
                        .crossfade(false)
                        .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                        .build()
                }
                AsyncImage(
                    model = prevModel,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = alignment,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                DefaultAlbumArt(
                    modifier = Modifier.fillMaxSize(),
                    seed = effectiveSeed,
                    shape = shape
                )
            }
        }
    }
}

@Composable
fun rememberHaptic(): () -> Unit {
    val ctx = LocalContext.current
    val view = LocalView.current
    val level = LocalSettings.current.haptics
    return remember(ctx, view, level) {
        { SktHaptics.perform(ctx, view, level) }
    }
}

@Composable
fun TitleText(text: String, size: TextUnit = 16.sp, color: Color = TextPrimary, weight: FontWeight = FontWeight.SemiBold, modifier: Modifier = Modifier) =
    Text(text, color = color, fontSize = size, fontWeight = weight, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = modifier)

@Composable
fun SubText(text: String, size: TextUnit = 13.sp, modifier: Modifier = Modifier) =
    Text(text, color = TextSecondary, fontSize = size, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = modifier)

@Composable
fun CircleIconButton(onClick: () -> Unit, size: Dp = 44.dp, bg: Color = Color.White.copy(alpha = 0.12f), content: @Composable () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(bg).bounceClick(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

/** Space for floating mini player + nav so lists scroll under them. */
val BottomBarsInset = 150.dp

/** PaddingValues backed by a state-read lambda so animated bottom insets only re-measure lists without recomposing them. */
@Stable
class DynamicBottomPaddingValues(
    private val start: Dp = 0.dp,
    private val top: Dp = 0.dp,
    private val end: Dp = 0.dp,
    private val baseBottom: Dp = 0.dp,
    private val extraBottomProvider: () -> Dp = { 0.dp }
) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: androidx.compose.ui.unit.LayoutDirection): Dp = start
    override fun calculateTopPadding(): Dp = top
    override fun calculateRightPadding(layoutDirection: androidx.compose.ui.unit.LayoutDirection): Dp = end
    override fun calculateBottomPadding(): Dp = baseBottom + extraBottomProvider()
}
