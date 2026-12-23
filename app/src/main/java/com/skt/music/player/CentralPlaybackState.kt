package com.skt.music.player

import androidx.compose.runtime.Immutable
import com.skt.music.data.local.entity.SongEntity

/**
 * Single centralized playback state observed by all screens (Home, MiniPlayer,
 * ExpandedPlayer, Queue, Playlists, etc.). Avoids duplicating playback state across screens.
 */
@Immutable
data class CentralPlaybackState(
    val currentSong: SongEntity? = null,
    val isPlaying: Boolean = false,
    val durationMs: Long = 0L,
    val isShuffleEnabled: Boolean = false,
    val repeatMode: Int = 0, // 0 = OFF / SEQUENTIAL, 1 = ONE, 2 = ALL
    val queue: List<SongEntity> = emptyList(),
    val isFavorite: Boolean = false,
    val playbackSpeed: Float = 1.0f
) {
    val hasSong: Boolean get() = currentSong != null
    val title: String get() = currentSong?.title ?: ""
    val artist: String get() = currentSong?.artist ?: "Unknown Artist"
    val album: String get() = currentSong?.album ?: "Unknown Album"
    val albumArtUri: String? get() = currentSong?.albumArtUri
}
