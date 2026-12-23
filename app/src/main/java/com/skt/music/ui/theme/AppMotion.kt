package com.skt.music.ui.theme

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

enum class AnimationStyle(val key: String, val label: String, val description: String) {
    FADE_THROUGH("fade_through", "Fade through", "A quick fade with a soft zoom"),
    SHARED_AXIS("shared_axis", "Shared axis", "Slides left or right in the direction you navigate"),
    ZOOM_RISE("zoom_rise", "Zoom and rise", "Zooms in with a little bounce and items rise one by one"),
    VERTICAL_LIFT("vertical_lift", "Vertical lift", "Rises from the bottom, pages open like sheets");

    companion object {
        fun fromKey(key: String?): AnimationStyle = entries.firstOrNull { it.key == key } ?: SHARED_AXIS
    }
}

val LocalAnimationStyle = staticCompositionLocalOf { AnimationStyle.SHARED_AXIS }

private val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private val Rise = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

object AppMotion {
    const val SPRING_DAMPING_RATIO = 0.8f
    val SPRING_STIFFNESS = Spring.StiffnessMedium

    const val PLAYER_MORPH_DURATION_MS = 350
    val PlayerMorphEasing = FastOutSlowInEasing

    fun <T> uiSpring(
        dampingRatio: Float = SPRING_DAMPING_RATIO,
        stiffness: Float = SPRING_STIFFNESS
    ): SpringSpec<T> = spring(
        dampingRatio = dampingRatio,
        stiffness = stiffness
    )

    fun <T> playerMorphTween(
        durationMillis: Int = PLAYER_MORPH_DURATION_MS
    ): TweenSpec<T> = tween(
        durationMillis = durationMillis,
        easing = PlayerMorphEasing
    )

    /** Switching between sibling screens/tabs. direction = +1 when moving to a later tab, -1 to an earlier one. */
    fun tab(style: AnimationStyle, direction: Int): ContentTransform = when (style) {
        AnimationStyle.FADE_THROUGH ->
            (fadeIn(tween(230, 70, Emphasized)) + scaleIn(tween(230, 70, Emphasized), initialScale = 0.94f))
                .togetherWith(fadeOut(tween(90, easing = LinearEasing)))
        AnimationStyle.SHARED_AXIS ->
            (fadeIn(tween(290, 60, Emphasized)) +
                slideInHorizontally(tween(290, 60, Emphasized)) { (it * 0.12f).toInt() * direction })
                .togetherWith(
                    fadeOut(tween(170, easing = LinearEasing)) +
                        slideOutHorizontally(tween(170, easing = Emphasized)) { -(it * 0.08f).toInt() * direction }
                )
        AnimationStyle.ZOOM_RISE ->
            (fadeIn(tween(300, easing = Emphasized)) +
                scaleIn(spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.9f))
                .togetherWith(fadeOut(tween(130, easing = LinearEasing)) + scaleOut(tween(130), targetScale = 1.05f))
        AnimationStyle.VERTICAL_LIFT ->
            (fadeIn(tween(330, easing = Rise)) + slideInVertically(tween(330, easing = Rise)) { (it * 0.05f).toInt() })
                .togetherWith(fadeOut(tween(120, easing = LinearEasing)) + slideOutVertically(tween(120)) { -(it * 0.012f).toInt() })
    }

    /** Opening (forward = true) or closing (false) a deeper page: Settings category, playlist, etc. */
    fun push(style: AnimationStyle, forward: Boolean): ContentTransform {
        val t: ContentTransform = when (style) {
            AnimationStyle.FADE_THROUGH ->
                if (forward) (fadeIn(tween(240, 60, Emphasized)) + scaleIn(tween(240, 60, Emphasized), initialScale = 0.94f))
                    .togetherWith(fadeOut(tween(120, easing = LinearEasing)))
                else fadeIn(tween(200, 40, Emphasized))
                    .togetherWith(fadeOut(tween(160, easing = LinearEasing)) + scaleOut(tween(160), targetScale = 0.94f))
            AnimationStyle.SHARED_AXIS ->
                if (forward) slideInHorizontally(tween(320, easing = Emphasized)) { it }
                    .togetherWith(
                        slideOutHorizontally(tween(320, easing = Emphasized)) { -(it * 0.28f).toInt() } +
                            fadeOut(tween(320, easing = LinearEasing))
                    )
                else (slideInHorizontally(tween(320, easing = Emphasized)) { -(it * 0.28f).toInt() } +
                    fadeIn(tween(320, easing = LinearEasing)))
                    .togetherWith(slideOutHorizontally(tween(320, easing = Emphasized)) { it })
            AnimationStyle.ZOOM_RISE ->
                if (forward) (fadeIn(tween(240)) +
                    scaleIn(spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.88f))
                    .togetherWith(fadeOut(tween(160)) + scaleOut(tween(160), targetScale = 0.96f))
                else (fadeIn(tween(200)) + scaleIn(tween(240), initialScale = 0.96f))
                    .togetherWith(fadeOut(tween(160)) + scaleOut(tween(200), targetScale = 0.88f))
            AnimationStyle.VERTICAL_LIFT ->
                if (forward) slideInVertically(tween(340, easing = Rise)) { it }
                    .togetherWith(fadeOut(tween(200)) + scaleOut(tween(340), targetScale = 0.94f))
                else (fadeIn(tween(240)) + scaleIn(tween(300), initialScale = 0.94f))
                    .togetherWith(slideOutVertically(tween(300, easing = Rise)) { it })
        }
        // the page that slides in/out must be drawn on top
        t.targetContentZIndex = if (forward) 1f else -1f
        return t
    }
}

/** Items rise one after another. Only for ZOOM_RISE and VERTICAL_LIFT, first 9 items. Read in graphicsLayer, so no recomposition. */
fun Modifier.staggerEntrance(index: Int, style: AnimationStyle): Modifier = composed {
    if ((style != AnimationStyle.ZOOM_RISE && style != AnimationStyle.VERTICAL_LIFT) || index > 8) {
        this
    } else {
        val progress = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            delay(60L + index * 45L)
            progress.animateTo(1f, tween(320, easing = Rise))
        }
        this.graphicsLayer {
            alpha = progress.value
            translationY = (1f - progress.value) * 16.dp.toPx()
        }
    }
}
