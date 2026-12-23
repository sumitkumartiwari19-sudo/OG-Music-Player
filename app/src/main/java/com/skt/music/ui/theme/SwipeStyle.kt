package com.skt.music.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf

enum class SwipeStyle(val key: String, val label: String, val description: String) {
    SLIDE("slide", "Slide", "The whole mini player follows your finger"),
    FADE_DRIFT("fade_drift", "Fade drift", "Gentle fade, the lightest on the phone"),
    CARD_STACK("card_stack", "Card stack", "The card tilts away, the next one rises from behind"),
    VINYL_FLICK("vinyl_flick", "Vinyl flick", "The card slides while the artwork spins like a record"),
    ELASTIC("elastic", "Elastic", "Rubber-band feel with a bouncy landing"),
    ZOOM_THROUGH("zoom_through", "Zoom through", "Shrinks away while the next one zooms in");

    companion object {
        fun fromKey(k: String?): SwipeStyle = entries.firstOrNull { it.key == k } ?: FADE_DRIFT
    }
}

val LocalSwipeStyle = staticCompositionLocalOf { SwipeStyle.FADE_DRIFT }
