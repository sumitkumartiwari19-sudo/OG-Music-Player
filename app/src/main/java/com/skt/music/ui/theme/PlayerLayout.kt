package com.skt.music.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 7 Looper-inspired selectable full-screen player layouts.
 * All layouts share the exact same player ViewModel state and work on both
 * the in-app NowPlayingScreen and LockScreenActivity.
 */
enum class PlayerLayout(
    val key: String,
    val title: String,
    val subtitle: String,
    val isFullScreenLockSupported: Boolean = true
) {
    MINIMAL(
        key = "minimal",
        title = "Minimal",
        subtitle = "Rounded art, thick seek bar, volume slider & bottom pill"
    ),
    CLASSIC(
        key = "classic",
        title = "Classic",
        subtitle = "Wavy seek bar, 1-line lyrics & 3 pill controls"
    ),
    SIDE_CONTROLS(
        key = "side_controls",
        title = "Side Controls",
        subtitle = "Squircle art, big title & vertical right controls"
    ),
    CIRCLE_ART(
        key = "circle_art",
        title = "Circle Art",
        subtitle = "Circular art, curved arc seek bar & large lyrics"
    ),
    FULL_BLEED(
        key = "full_bleed",
        title = "Full Bleed",
        subtitle = "Edge-to-edge art fade with large lyrics"
    ),
    BIG_CIRCLE(
        key = "big_circle",
        title = "Big Circle",
        subtitle = "Oversized top-cropped disc, arc slider & lyrics"
    ),
    SQUARE_ART(
        key = "square_art",
        title = "Square Art",
        subtitle = "Sharp square cover, seek bar, lyrics & side controls"
    );

    companion object {
        fun fromKey(key: String?): PlayerLayout =
            entries.firstOrNull { it.key == key } ?: MINIMAL
    }
}

val LocalPlayerLayout = staticCompositionLocalOf { PlayerLayout.MINIMAL }

val PlayerExpandEasing = CubicBezierEasing(0.33f, 1f, 0.68f, 1f) // easeOutCubic
val LyricsScrollEasing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f) // easeInOutCubic
const val PLAYER_EXPAND_DURATION_MS = 380
const val PALETTE_CROSSFADE_DURATION_MS = 1400
const val LYRICS_SCROLL_DURATION_MS = 500
