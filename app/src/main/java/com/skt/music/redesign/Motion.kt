package com.skt.music.redesign

import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView

/** Central animation numbers (Looper-style). Change here, everything follows. */
object MotionTokens {
    const val SHEET_MS = 350
    const val PLAYER_EXPAND_MS = 380
    const val PALETTE_MS = 1400
    const val LYRICS_SCROLL_MS = 500
    const val PRESS_SCALE = 0.92f
    const val DEFAULT_FADE_MS = 150
}

val SktEaseOut: Easing = CubicBezierEasing(0.33f, 1f, 0.68f, 1f)      // easeOutCubic
val SktEaseInOut: Easing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)    // easeInOutCubic
val EmphasizedDecelerate: Easing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)

/** speed: animation speed multiplier (1 = normal, 2 = twice as fast). reduce: Reduce motion toggle. */
@Immutable
class MotionConfig(val speed: Float = 1f, val reduce: Boolean = false) {
    fun ms(base: Int): Int = if (reduce) 0 else (base / speed.coerceIn(0.25f, 4f)).toInt()
    fun <T> tweenSpec(base: Int, easing: Easing = SktEaseOut): FiniteAnimationSpec<T> =
        if (reduce) snap() else tween(ms(base), easing = easing)
    fun <T> sheetSpring(): FiniteAnimationSpec<T> =
        if (reduce) snap() else spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)
    fun <T> bounceSpring(): FiniteAnimationSpec<T> =
        if (reduce) snap() else spring(dampingRatio = 0.5f, stiffness = 500f)
}

val LocalMotion = staticCompositionLocalOf { MotionConfig() }

/** Press = scale 0.92 with a bouncy spring, release = bounce back. Fires haptic automatically unless haptic=false. */
fun Modifier.bounceClick(enabled: Boolean = true, haptic: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val motion = LocalMotion.current
    val ctx = LocalContext.current
    val view = LocalView.current
    val level = LocalSettings.current.haptics
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val s by animateFloatAsState(
        targetValue = if (pressed && !motion.reduce) MotionTokens.PRESS_SCALE else 1f,
        animationSpec = motion.bounceSpring(), label = "press"
    )
    this
        .graphicsLayer { scaleX = s; scaleY = s }
        .clickable(
            interactionSource = src,
            indication = null,
            enabled = enabled,
            onClick = {
                if (haptic) SktHaptics.perform(ctx, view, level)
                onClick()
            }
        )
}


