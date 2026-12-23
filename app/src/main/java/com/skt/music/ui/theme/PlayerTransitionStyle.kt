package com.skt.music.ui.theme

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.staticCompositionLocalOf

enum class PlayerTransitionStyle(val key: String, val label: String, val description: String) {
    CONTAINER_MORPH("container_morph", "Container morph", "The mini player grows into the full player"),
    SHEET_RISE("sheet_rise", "Sheet rise", "The player slides up like a sheet, the screen behind steps back"),
    ART_FLY("art_fly", "Art fly and stagger", "The vinyl flies up with a bounce, controls appear one by one");

    companion object {
        fun fromKey(k: String?): PlayerTransitionStyle = entries.firstOrNull { it.key == k } ?: CONTAINER_MORPH
    }
}

val LocalPlayerTransitionStyle = staticCompositionLocalOf { PlayerTransitionStyle.CONTAINER_MORPH }

val LocalMorphProgress = staticCompositionLocalOf<() -> Float> { { 1f } }

fun playerTransitionSpring(style: PlayerTransitionStyle): SpringSpec<Float> = when (style) {
    PlayerTransitionStyle.CONTAINER_MORPH -> spring(dampingRatio = 0.9f, stiffness = 280f)
    PlayerTransitionStyle.SHEET_RISE -> spring(dampingRatio = 1.0f, stiffness = 320f)
    PlayerTransitionStyle.ART_FLY -> spring(dampingRatio = 0.72f, stiffness = 280f)
}
