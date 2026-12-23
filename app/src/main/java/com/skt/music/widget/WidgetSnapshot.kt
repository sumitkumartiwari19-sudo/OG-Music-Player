package com.skt.music.widget

/**
 * Persisted playback snapshot for rendering the home screen widget
 * immediately on cold start (e.g., after device reboot) before a song is actively loaded.
 */
data class WidgetSnapshot(
    val songId: String = "",
    val title: String = "",
    val artist: String = "",
    val durationMs: Long = 0L,
    val isFavorite: Boolean = false,
    val lastPositionMs: Long = 0L,
    val artUri: String = ""
) {
    val hasSnapshot: Boolean
        get() = title.isNotBlank()
}
