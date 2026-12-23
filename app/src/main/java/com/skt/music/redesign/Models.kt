package com.skt.music.redesign

import kotlinx.coroutines.flow.StateFlow

/* ---------- Data the UI needs (adapt your existing models into these) ---------- */

data class SongUi(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artUri: String?,
    val path: String = "",
    val isFavorite: Boolean = false,
    val hasEmbeddedArt: Boolean = artUri != null,
    val dateAdded: Long = 0L,
    val trackNumber: Int = 0,
    val genre: String = "Unknown",
    val year: Int = 0
)

data class LyricWord(val startMs: Long, val endMs: Long, val text: String)

/** words is empty for line-synced lyrics. If words is not empty the UI highlights word by word. */
data class LyricLine(val startMs: Long, val text: String, val words: List<LyricWord> = emptyList())

enum class LyricSync { WORD, ESTIMATED_WORD, LINE }

data class LyricsUi(
    val lines: List<LyricLine>,
    val source: String,          // e.g. "Local .lrc", "LRCLIB", "NetEase", "ID3"
    val sync: LyricSync = if (lines.any { it.words.isNotEmpty() }) LyricSync.WORD else LyricSync.LINE
) {
    val wordSynced: Boolean get() = sync == LyricSync.WORD || sync == LyricSync.ESTIMATED_WORD
}

sealed interface SleepState {
    data object None : SleepState
    data class Minutes(val remainingMs: Long, val endAtMs: Long) : SleepState
    data class Songs(val songsLeft: Int) : SleepState
}

data class PlayerUiState(
    val song: SongUi? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeatMode: Int = 0,      // 0 = off, 1 = all, 2 = one
    val qualityLabel: String = "", // e.g. "SQ | AAC | 44.1 kHz | 132 kbps"
    val volume: Float = 0.5f,
    val lyrics: LyricsUi? = null,
    val queue: List<SongUi> = emptyList(),
    val queueIndex: Int = 0,
    val playbackSpeed: Float = 1f,
    val sleepTimer: SleepState = SleepState.None
)

interface PlayerActions {
    fun playPause()
    fun next()
    fun previous()
    fun skipToPreviousTrack()
    fun seekTo(ms: Long)
    fun toggleShuffle()
    fun cycleRepeat()
    fun toggleFavorite(songId: Long)
    fun setVolume(v: Float)
    fun openQueue()
    fun openSleepTimer()
    fun startSleepTimerMinutes(minutes: Int)
    fun startSleepTimerSongs(count: Int)
    fun cancelSleepTimer()
    fun addSleepTime(minutes: Int)
    fun playQueueIndex(index: Int)
    fun removeQueueIndex(index: Int)
    fun moveQueueItem(from: Int, to: Int)
    fun clearUpNext()
    fun stopAndClear()
    fun shuffleUpNext()
    fun playRelatedNow(song: SongUi)
}

/** Implement this once (see PlayerBridgeImpl.kt) and provide it with Hilt. */
interface PlayerBridge {
    val state: StateFlow<PlayerUiState>
    val actions: PlayerActions
}

interface SongActions {
    fun playNext(song: SongUi)
    fun addToQueue(song: SongUi)
    fun toggleFavorite(song: SongUi)
    fun addToPlaylist(song: SongUi)
    fun share(song: SongUi)
    fun moveToRecycleBin(song: SongUi)
    fun requestDelete(song: SongUi)
    fun goToAlbum(song: SongUi)
    fun goToArtist(song: SongUi)
    fun openEqualizer()
    fun playSongs(songs: List<SongUi>, startIndex: Int, shuffle: Boolean = false)
}

data class PlaylistUi(
    val id: Long,
    val name: String,
    val songCount: Int,
    val durationMs: Long,
    val coverUri: String?,
    val animatedCoverUri: String?,
    val pinned: Boolean,
    val pinOrder: Int,
    val arts: List<String?>,
    val createdAt: Long = 0L
)

/** Navigation routes for Library sub-pages (Artists, Albums, Folders, Genres). */
sealed interface LibraryRoute {
    data object Recent : LibraryRoute
    data object Favorites : LibraryRoute
    data object Playlists : LibraryRoute
    data class Playlist(val id: Long) : LibraryRoute
    data object Artists : LibraryRoute
    data class Artist(val name: String) : LibraryRoute
    data object Albums : LibraryRoute
    data class Album(val id: String) : LibraryRoute
    data object Folders : LibraryRoute
    data class Folder(val path: String) : LibraryRoute
    data object Genres : LibraryRoute
    data class Genre(val name: String) : LibraryRoute
}

/** Represents a pinnable entry on the Library root (either Favorites or a Playlist). */
data class PinOrderEntry(
    val isFavorites: Boolean,
    val playlistId: Long = -1L
)

interface LibraryActions {
    fun createPlaylist(name: String, onCreated: (Long) -> Unit = {})
    fun renamePlaylist(id: Long, name: String)
    fun deletePlaylist(id: Long)
    fun setPlaylistCover(id: Long, uri: String?)
    fun setAnimatedCover(id: Long, uri: String?)
    fun addSongsToPlaylist(id: Long, songIds: List<Long>)
    fun removeSongFromPlaylist(id: Long, songId: Long)
    fun reorderPlaylistSongs(id: Long, orderedSongIds: List<Long>)
    fun pinPlaylist(id: Long, pinned: Boolean)
    fun setPinOrder(ordered: List<PinOrderEntry>)
    fun pinFavorites(pinned: Boolean)
    fun importPlaylist(uri: android.net.Uri, onDone: (Long?) -> Unit = {})
    fun toggleFavorite(songId: Long)
}

data class LibraryUi(
    val recent: List<SongUi> = emptyList(),
    val favoriteArts: List<String?> = emptyList(),
    val playlistsCount: Int = 0,
    val artistsCount: Int = 0,
    val artistArts: List<String?> = emptyList(),
    val albumsCount: Int = 0,
    val albumArts: List<String?> = emptyList(),
    val foldersCount: Int = 0,
    val genresCount: Int = 0
)

data class ArtistUi(
    val name: String,
    val songCount: Int,
    val artUri: String?,
    val firstAddedAt: Long = 0L,
    val lastAddedAt: Long = 0L,
    val playCount: Int = 0,
    val lastPlayedRank: Int = Int.MAX_VALUE
)

data class AlbumUi(
    val id: String,
    val name: String,
    val artist: String,
    val artUri: String?,
    val songCount: Int,
    val year: Int = 0,
    val lastAddedAt: Long = 0L,
    val firstAddedAt: Long = 0L,
    val playCount: Int = 0,
    val lastPlayedRank: Int = Int.MAX_VALUE
)

data class FolderUi(
    val path: String,
    val name: String,
    val songCount: Int
)

data class GenreUi(
    val name: String,
    val songCount: Int,
    val artUri: String?,
    val artUris: List<String> = emptyList()
)

sealed interface SongsLoadState {
    data object Loading : SongsLoadState
    data class Loaded(val songs: List<SongUi>) : SongsLoadState
}

data class AppUiState(
    val songs: List<SongUi> = emptyList(),
    val songsLoaded: Boolean = false,
    val favorites: List<SongUi> = emptyList(),
    val playlists: List<PlaylistUi> = emptyList(),
    val playlistSongs: Map<Long, List<SongUi>> = emptyMap(),
    val artists: List<ArtistUi> = emptyList(),
    val albums: List<AlbumUi> = emptyList(),
    val folders: List<FolderUi> = emptyList(),
    val genres: List<GenreUi> = emptyList(),
    val playCounts: Map<Long, Int> = emptyMap(),
    val fullPlayCounts: Map<Long, Int> = emptyMap(),
    val favoritesPinned: Boolean = false,
    val favoritesPinOrder: Int = 0,
    val picks: List<SongUi> = emptyList(),
    val mixArts: List<String?> = emptyList(),
    val library: LibraryUi = LibraryUi()
) {
    val songsLoadState: SongsLoadState
        get() = if (songsLoaded) SongsLoadState.Loaded(songs) else SongsLoadState.Loading

    /** Returns filtered songs belonging to the given Library collection route. */
    fun songsFor(route: LibraryRoute): List<SongUi> = when (route) {
        is LibraryRoute.Artist -> songs.filter { it.artist == route.name }
        is LibraryRoute.Album -> {
            val target = albums.firstOrNull { it.id == route.id }
            if (target == null) emptyList()
            else songs.filter {
                it.album.equals(target.name, ignoreCase = true) &&
                    it.artist.equals(target.artist, ignoreCase = true)
            }
        }
        is LibraryRoute.Folder -> songs.filter { it.path.substringBeforeLast('/', "") == route.path }
        is LibraryRoute.Genre -> songs.filter { it.genre == route.name }
        else -> emptyList()
    }
}

/* ---------- Style enums (stored in DataStore by name) ---------- */

enum class PlayerLayout(val label: String) {
    CLASSIC("Classic"), IMMERSIVE("Immersive")
}

enum class LineAnim(val label: String) { CUBE("Cube"), SLIDE("Slide"), FADE("Fade") }
enum class ProgressStyle(val label: String) { WAVY("Wavy"), FLAT("Flat"), THICK("Thick") }

inline fun <reified E : Enum<E>> enumOr(name: String, default: E): E =
    enumValues<E>().firstOrNull { it.name == name } ?: default

fun formatTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(s / 60, s % 60)
}
