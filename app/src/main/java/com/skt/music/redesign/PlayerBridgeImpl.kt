package com.skt.music.redesign

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Ready-made PlayerBridge for any Media3 Player (ExoPlayer in your service, or a MediaController in the UI).
 * It does NOT change your playback logic: it only reads state and forwards button presses.
 * scope MUST be on Dispatchers.Main (Player is main-thread only).
 */
class Media3PlayerBridge(
    private val player: Player,
    private val scope: CoroutineScope,
    private val lyricsLoader: LyricsLoader = LyricsLoader(),
    private val canUseNetwork: suspend () -> Boolean = { true },
    private val lyricsEnabledFlow: kotlinx.coroutines.flow.Flow<Boolean>? = null,
    private val isFavorite: (Long) -> Boolean = { false },
    private val onToggleFavorite: (Long) -> Unit = {},
    private val onOpenQueue: () -> Unit = {},
    private val onOpenSleepTimer: () -> Unit = {},
    private val onEnsureService: () -> Unit = {},
    private val onRemoveQueueItem: ((Int) -> Unit)? = null,
    private val onMoveQueueItem: ((Int, Int) -> Unit)? = null,
    private val onClearUpNext: (() -> Unit)? = null,
    private val onStopAndClear: (() -> Unit)? = null,
    private val onShuffleUpNext: (() -> Unit)? = null,
    private val onPlayRelatedNow: ((SongUi) -> Unit)? = null,
    private val durationLookup: ((Long) -> Long)? = null,
    private val sleepTimerFlow: StateFlow<SleepState>? = null,
    private val onStartSleepTimerMinutes: ((Int) -> Unit)? = null,
    private val onStartSleepTimerSongs: ((Int) -> Unit)? = null,
    private val onCancelSleepTimer: (() -> Unit)? = null,
    private val onAddSleepTime: ((Int) -> Unit)? = null
) : PlayerBridge {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(PlayerUiState())
    override val state: StateFlow<PlayerUiState> = _state.asStateFlow()
    @Volatile
    private var lyricsEnabled: Boolean = true
    private var cachedQueue: List<SongUi> = emptyList()
    private var cachedQueueIndex: Int = 0

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else mainHandler.post(block)
    }

    override val actions = object : PlayerActions {
        override fun playPause() = runOnMain {
            if (player.isPlaying) {
                player.pause()
            } else {
                player.play()
                onEnsureService()
            }
            refresh()
        }

        override fun next() = runOnMain {
            val count = player.mediaItemCount
            if (count > 0) {
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                } else {
                    player.seekTo(0, 0L)
                }
                if (player.playbackState == Player.STATE_IDLE) {
                    player.prepare()
                }
                if (!player.isPlaying) {
                    player.play()
                }
                onEnsureService()
            }
            rebuildQueue()
            refresh()
        }

        override fun previous() = runOnMain {
            val count = player.mediaItemCount
            if (count > 0) {
                when {
                    player.currentPosition > 3000L -> player.seekTo(0L)
                    player.hasPreviousMediaItem() -> player.seekToPreviousMediaItem()
                    else -> player.seekTo(count - 1, 0L)
                }
                if (player.playbackState == Player.STATE_IDLE) {
                    player.prepare()
                }
                if (!player.isPlaying) {
                    player.play()
                }
                onEnsureService()
            }
            rebuildQueue()
            refresh()
        }

        override fun skipToPreviousTrack() = runOnMain {
            val count = player.mediaItemCount
            if (count > 0) {
                if (player.hasPreviousMediaItem()) {
                    player.seekToPreviousMediaItem()
                } else {
                    player.seekTo(count - 1, 0L)
                }
                if (player.playbackState == Player.STATE_IDLE) {
                    player.prepare()
                }
                if (!player.isPlaying) {
                    player.play()
                }
                onEnsureService()
            }
            rebuildQueue()
            refresh()
        }

        override fun seekTo(ms: Long) = runOnMain { player.seekTo(ms); refresh() }
        override fun toggleShuffle() = runOnMain { player.shuffleModeEnabled = !player.shuffleModeEnabled; refresh() }
        override fun cycleRepeat() = runOnMain {
            player.repeatMode = when (player.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            refresh()
        }
        override fun toggleFavorite(songId: Long) { onToggleFavorite(songId) }
        override fun setVolume(v: Float) = runOnMain { player.volume = v.coerceIn(0f, 1f); refresh() }
        override fun openQueue() { onOpenQueue() }
        override fun openSleepTimer() { onOpenSleepTimer() }
        override fun startSleepTimerMinutes(minutes: Int) { onStartSleepTimerMinutes?.invoke(minutes) }
        override fun startSleepTimerSongs(count: Int) { onStartSleepTimerSongs?.invoke(count) }
        override fun cancelSleepTimer() { onCancelSleepTimer?.invoke() }
        override fun addSleepTime(minutes: Int) { onAddSleepTime?.invoke(minutes) }

        override fun playQueueIndex(index: Int) = runOnMain {
            val count = player.mediaItemCount
            if (index in 0 until count) {
                player.seekTo(index, 0L)
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
                onEnsureService()
                rebuildQueue()
                refresh()
            }
        }

        override fun removeQueueIndex(index: Int) = runOnMain {
            val cur = player.currentMediaItemIndex
            if (index == cur || index !in 0 until player.mediaItemCount) return@runOnMain
            if (onRemoveQueueItem != null) {
                onRemoveQueueItem.invoke(index)
            } else {
                player.removeMediaItem(index)
            }
            rebuildQueue()
            refresh()
        }

        override fun moveQueueItem(from: Int, to: Int) = runOnMain {
            val count = player.mediaItemCount
            if (from == to || from !in 0 until count || to !in 0 until count) return@runOnMain
            if (onMoveQueueItem != null) {
                onMoveQueueItem.invoke(from, to)
            } else {
                player.moveMediaItem(from, to)
            }
            rebuildQueue()
            refresh()
        }

        override fun clearUpNext() = runOnMain {
            if (onClearUpNext != null) {
                onClearUpNext.invoke()
            } else {
                val cur = player.currentMediaItemIndex
                for (i in player.mediaItemCount - 1 downTo (cur + 1).coerceAtLeast(0)) {
                    player.removeMediaItem(i)
                }
            }
            rebuildQueue()
            refresh()
        }

        override fun stopAndClear() = runOnMain {
            if (onStopAndClear != null) {
                onStopAndClear.invoke()
            } else {
                player.pause()
                player.stop()
                player.clearMediaItems()
            }
            lyricsJob?.cancel()
            lyricsForId = Long.MIN_VALUE
            cachedQueue = emptyList()
            cachedQueueIndex = 0
            _state.update {
                it.copy(
                    song = null,
                    isPlaying = false,
                    positionMs = 0L,
                    durationMs = 0L,
                    lyrics = null,
                    queue = emptyList(),
                    queueIndex = 0
                )
            }
        }

        override fun shuffleUpNext() = runOnMain {
            if (onShuffleUpNext != null) {
                onShuffleUpNext.invoke()
            }
            rebuildQueue()
            refresh()
        }

        override fun playRelatedNow(song: SongUi) = runOnMain {
            onPlayRelatedNow?.invoke(song)
            rebuildQueue()
            refresh()
        }
    }

    private var lyricsJob: Job? = null
    private var lyricsForId: Long = Long.MIN_VALUE

    init {
        player.addListener(object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) { refresh() }
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                rebuildQueue()
                refresh()
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                rebuildQueue()
                refresh()
            }
        })
        if (lyricsEnabledFlow != null) {
            scope.launch {
                lyricsEnabledFlow.collect { enabled ->
                    val changed = enabled != lyricsEnabled
                    lyricsEnabled = enabled
                    if (!enabled) {
                        lyricsJob?.cancel()
                        lyricsForId = Long.MIN_VALUE
                        _state.update { it.copy(lyrics = null) }
                    } else if (changed) {
                        lyricsForId = Long.MIN_VALUE
                        refresh()
                    }
                }
            }
        }
        if (sleepTimerFlow != null) {
            scope.launch {
                sleepTimerFlow.collect { st ->
                    _state.update { it.copy(sleepTimer = st) }
                }
            }
        }
        rebuildQueue()
        scope.launch { while (isActive) { refresh(); delay(250) } }
        refresh()
    }

    private fun mapMediaItem(item: MediaItem, durationOverride: Long? = null): SongUi {
        val md = item.mediaMetadata
        val id = item.mediaId.toLongOrNull() ?: item.mediaId.hashCode().toLong()
        val dur = durationOverride ?: durationLookup?.invoke(id) ?: 0L
        return SongUi(
            id = id,
            title = md.title?.toString() ?: "Unknown",
            artist = md.artist?.toString() ?: "Unknown artist",
            album = md.albumTitle?.toString() ?: "",
            durationMs = dur.coerceAtLeast(0L),
            artUri = md.artworkUri?.toString(),
            path = item.localConfiguration?.uri?.path ?: "",
            isFavorite = isFavorite(id)
        )
    }

    private fun currentSong(): SongUi? {
        val item = player.currentMediaItem ?: return null
        val dur = player.duration.takeIf { it > 0 }
        return mapMediaItem(item, dur)
    }

    private fun rebuildQueue() {
        val count = player.mediaItemCount
        if (count <= 0) {
            cachedQueue = emptyList()
            cachedQueueIndex = 0
            return
        }
        val list = ArrayList<SongUi>(count)
        for (i in 0 until count) {
            val item = player.getMediaItemAt(i)
            val dur = if (i == player.currentMediaItemIndex) player.duration.takeIf { it > 0 } else null
            list.add(mapMediaItem(item, dur))
        }
        cachedQueue = list
        cachedQueueIndex = player.currentMediaItemIndex.coerceIn(0, list.lastIndex)
    }

    @kotlin.OptIn(UnstableApi::class)
    private fun quality(): String {
        val f = (player as? ExoPlayer)?.audioFormat ?: return ""
        val mime = f.sampleMimeType ?: return ""
        val codec = when (mime) {
            "audio/mp4a-latm" -> "AAC"; "audio/mpeg" -> "MP3"; "audio/flac" -> "FLAC"
            "audio/opus" -> "OPUS"; "audio/vorbis" -> "OGG"; else -> mime.substringAfter('/').uppercase()
        }
        val lossless = codec == "FLAC" || mime.contains("alac") || mime.contains("wav")
        val parts = ArrayList<String>()
        parts += if (lossless) "HQ" else "SQ"
        parts += codec
        if (f.sampleRate > 0) parts += "%.1f kHz".format(f.sampleRate / 1000.0)
        if (f.bitrate > 0) parts += "${f.bitrate / 1000} kbps"
        return parts.joinToString(" | ")
    }

    private fun refresh() {
        val song = currentSong()
        if (!lyricsEnabled) {
            if (_state.value.lyrics != null) _state.update { it.copy(lyrics = null) }
            lyricsForId = Long.MIN_VALUE
        } else if (song?.id != lyricsForId) {
            lyricsForId = song?.id ?: Long.MIN_VALUE
            lyricsJob?.cancel()
            _state.update { it.copy(lyrics = null) }
            if (song != null) lyricsJob = scope.launch {
                val l = lyricsLoader.load(song, canUseNetwork)
                if (lyricsEnabled && lyricsForId == song.id) _state.update { it.copy(lyrics = l) }
            }
        }
        _state.update {
            it.copy(
                song = song,
                isPlaying = player.isPlaying,
                positionMs = player.currentPosition.coerceAtLeast(0),
                durationMs = song?.durationMs ?: 0L,
                shuffle = player.shuffleModeEnabled,
                repeatMode = when (player.repeatMode) { Player.REPEAT_MODE_ALL -> 1; Player.REPEAT_MODE_ONE -> 2; else -> 0 },
                qualityLabel = quality(),
                volume = player.volume,
                queue = cachedQueue,
                queueIndex = cachedQueueIndex,
                playbackSpeed = player.playbackParameters.speed.coerceAtLeast(0.1f),
                sleepTimer = sleepTimerFlow?.value ?: it.sleepTimer
            )
        }
    }
}

/**
 * Makes the Playback & Audio switches real. Call once where you build your ExoPlayer:
 *   applyAudioFlags(exoPlayer, SktSettingsStore(this), mainScope)
 */
fun applyAudioFlags(player: ExoPlayer, store: SktSettingsStore, scope: CoroutineScope) {
    scope.launch {
        kotlinx.coroutines.flow.combine(
            store.boolFlow("audio_focus", true), store.boolFlow("pause_unplug", true)
        ) { focus, noisy -> focus to noisy }.collect { (focus, noisy) ->
            player.setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                    .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                focus
            )
            player.setHandleAudioBecomingNoisy(noisy)
        }
    }
}
