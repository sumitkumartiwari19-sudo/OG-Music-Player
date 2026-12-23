package com.skt.music.player

import android.content.Context
import android.content.Intent
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.*
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import com.skt.music.redesign.SktSettingsStore
import com.skt.music.redesign.SleepState
import com.skt.music.redesign.applyAudioFlags
import com.skt.music.data.local.PlaybackSessionState
import com.skt.music.data.local.SettingsManager
import com.skt.music.data.local.entity.SongEntity
import com.skt.music.data.repository.MusicRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import java.io.File
import java.util.*

class PlayerManager(
    private val context: Context,
    private val repository: MusicRepository
) {
    private val settingsManager: SettingsManager = com.skt.music.di.ServiceLocator.provideSettingsManager(context)
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private val userAgent = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private val httpDataSourceFactory = DefaultHttpDataSource.Factory()
        .setUserAgent(userAgent)
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(20000)
        .setReadTimeoutMs(20000)
        .setDefaultRequestProperties(
            mapOf(
                "User-Agent" to userAgent,
                "Accept" to "*/*",
                "Accept-Encoding" to "gzip, deflate, br",
                "Connection" to "keep-alive"
            )
        )

    private val dataSourceFactory = DefaultDataSource.Factory(context, httpDataSourceFactory)
    private val renderersFactory = NextRenderersFactory(context)
        .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        .setEnableDecoderFallback(true)
    private val extractorsFactory = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
    private val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)

    @OptIn(androidx.media3.common.util.UnstableApi::class)
    private val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            /* minBufferMs = */ 15_000,
            /* maxBufferMs = */ 30_000,
            /* bufferForPlaybackMs = */ 1_000,
            /* bufferForPlaybackAfterRebufferMs = */ 2_000
        )
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()

    // ExoPlayer Instance
    val exoPlayer: ExoPlayer = ExoPlayer.Builder(context, renderersFactory)
        .setLoadControl(loadControl)
        .setMediaSourceFactory(mediaSourceFactory)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .setUsage(C.USAGE_MEDIA)
                .build(),
            true // Manage audio focus automatically
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_LOCAL)
        .build()

    // Observable states
    private val _currentSong = MutableStateFlow<SongEntity?>(null)
    val currentSong: StateFlow<SongEntity?> = _currentSong.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _currentQueue = MutableStateFlow<List<SongEntity>>(emptyList())
    val currentQueue: StateFlow<List<SongEntity>> = _currentQueue.asStateFlow()

    private val _currentIndex = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _previousSong = MutableStateFlow<SongEntity?>(null)
    val previousSong: StateFlow<SongEntity?> = _previousSong.asStateFlow()

    private val _nextSong = MutableStateFlow<SongEntity?>(null)
    val nextSong: StateFlow<SongEntity?> = _nextSong.asStateFlow()

    private val _repeatMode = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeatMode: StateFlow<Int> = _repeatMode.asStateFlow()

    private val _isShuffleEnabled = MutableStateFlow(false)
    val isShuffleEnabled: StateFlow<Boolean> = _isShuffleEnabled.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    // Screen progress updates
    private val _playbackPosition = MutableStateFlow(0L)
    val playbackPosition: StateFlow<Long> = _playbackPosition.asStateFlow()

    private val _seekVersion = MutableStateFlow(0L)
    val seekVersion: StateFlow<Long> = _seekVersion.asStateFlow()

    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration.asStateFlow()

    private val _audioQualityLabel = MutableStateFlow("SQ | AUDIO")
    val audioQualityLabel: StateFlow<String> = _audioQualityLabel.asStateFlow()

    private val powerManager: android.os.PowerManager? by lazy {
        context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
    }

    // Audio Effects
    private var androidEqualizer: Equalizer? = null
    private var androidBassBoost: BassBoost? = null
    private var androidVirtualizer: Virtualizer? = null

    private val _eqEnabled = MutableStateFlow(false)
    val eqEnabled: StateFlow<Boolean> = _eqEnabled.asStateFlow()

    // 10 bands simulated or physically mapped
    private val _eqBands = MutableStateFlow(IntArray(10) { 0 }) // values from -15 to +15 dB
    val eqBands: StateFlow<IntArray> = _eqBands.asStateFlow()

    private val _bassBoostLevel = MutableStateFlow(0) // 0 to 1000
    val bassBoostLevel: StateFlow<Int> = _bassBoostLevel.asStateFlow()

    private val _virtualizerLevel = MutableStateFlow(0) // 0 to 1000
    val virtualizerLevel: StateFlow<Int> = _virtualizerLevel.asStateFlow()

    // Sleep Timer
    private val _sleepTimeRemaining = MutableStateFlow(0L) // milliseconds left
    val sleepTimeRemaining: StateFlow<Long> = _sleepTimeRemaining.asStateFlow()
    private val _sleepTimerEndOfTrack = MutableStateFlow(false)
    val sleepTimerEndOfTrack: StateFlow<Boolean> = _sleepTimerEndOfTrack.asStateFlow()
    private val _sleepState = MutableStateFlow<SleepState>(SleepState.None)
    val sleepState: StateFlow<SleepState> = _sleepState.asStateFlow()
    private var sleepTimerJob: Job? = null
    private var sleepEndAtElapsedMs: Long = 0L
    private var sleepSongsLeft: Int = 0
    private var sleepFadeFactor: Float = 1.0f

    // Crossfade parameter (simulated via rapid volume sweeps)
    private var isCrossfading = false

    private val _crossfadeDuration = MutableStateFlow(0)
    val crossfadeDuration: StateFlow<Int> = _crossfadeDuration.asStateFlow()

    private val _gaplessPlayback = MutableStateFlow(true)
    val gaplessPlayback: StateFlow<Boolean> = _gaplessPlayback.asStateFlow()

    private val _playbackPitch = MutableStateFlow(1.0f)
    val playbackPitch: StateFlow<Float> = _playbackPitch.asStateFlow()

    private val _replayGainEnabled = MutableStateFlow(false)
    val replayGainEnabled: StateFlow<Boolean> = _replayGainEnabled.asStateFlow()

    private var currentReplayGainFactor = 1.0f
    private var isFadeInActive = false
    private var consecutivePlaybackErrors = 0
    private var unshuffledQueue: List<SongEntity> = emptyList()
    private var sessionRestored = false
    private var isRestoringSession = false
    private var saveSessionJob: Job? = null
    private var lastPeriodicSaveElapsedMs = 0L
    private val sessionWriteScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var trackedSongId: String? = null
    private var trackedSongDurationMs: Long = 0L
    private var maxPositionMs: Long = 0L
    private var lastFullPlayCountedId: String? = null
    private var lastFullPlayCountedElapsedMs: Long = 0L
    private var isSkippingMissing: Boolean = false
    private var togglePlayJob: Job? = null

    init {
        applyAudioFlags(exoPlayer, SktSettingsStore(context), scope)
        loadAndObserveAudioSettings()
        setupPlayerListener()
        startProgressUpdater()
        observeAndRestoreSession()
        observeStorageVolumes()
    }

    private fun observeStorageVolumes() {
        val monitor = com.skt.music.di.ServiceLocator.provideStorageMonitor(context)
        scope.launch {
            monitor.mountedVolumeRoots.collect { mountedRoots ->
                val queue = _currentQueue.value
                if (queue.isEmpty()) return@collect
                val unmountedFlags = withContext(Dispatchers.IO) {
                    queue.map { com.skt.music.util.StorageMonitor.isPathOnUnmountedVolume(it.filePath, mountedRoots) }
                }
                val removedCount = unmountedFlags.count { it }
                if (removedCount == 0) return@collect

                val oldIndex = _currentIndex.value
                val currentRemoved = oldIndex in unmountedFlags.indices && unmountedFlags[oldIndex]
                val keptQueue = queue.filterIndexed { idx, _ -> !unmountedFlags[idx] }
                val keptUnshuffled = unshuffledQueue.filterNot {
                    com.skt.music.util.StorageMonitor.isPathOnUnmountedVolume(it.filePath, mountedRoots)
                }

                if (keptQueue.isEmpty()) {
                    exoPlayer.pause()
                    exoPlayer.stop()
                    exoPlayer.clearMediaItems()
                    unshuffledQueue = emptyList()
                    _currentQueue.value = emptyList()
                    _currentIndex.value = -1
                    _currentSong.value = null
                    _previousSong.value = null
                    _nextSong.value = null
                    _isPlaying.value = false
                    repository.updatePlaybackActive(false)
                    showToast("SD card removed — $removedCount ${if (removedCount == 1) "song" else "songs"} unavailable", Toast.LENGTH_LONG)
                    return@collect
                }

                if (currentRemoved) {
                    // Pause and move to the next available song WITHOUT auto-playing
                    val keptBefore = if (oldIndex > 0) {
                        (0 until oldIndex.coerceAtMost(unmountedFlags.size)).count { !unmountedFlags[it] }
                    } else 0
                    val nextIdx = keptBefore.coerceIn(0, keptQueue.lastIndex)
                    val nextSong = keptQueue[nextIdx]
                    val mediaItems = withContext(Dispatchers.Default) {
                        keptQueue.map { buildMediaItem(it) }
                    }
                    exoPlayer.pause()
                    exoPlayer.playWhenReady = false
                    unshuffledQueue = keptUnshuffled.ifEmpty { keptQueue }
                    _currentQueue.value = keptQueue
                    _currentIndex.value = nextIdx
                    _currentSong.value = nextSong
                    _duration.value = nextSong.duration
                    _playbackPosition.value = 0L
                    exoPlayer.setMediaItems(mediaItems, nextIdx, 0L)
                    exoPlayer.prepare()
                    _isPlaying.value = false
                    repository.updatePlaybackActive(false)
                    refreshNeighbours()
                    scheduleSavePlaybackSession()
                    showToast("SD card removed — skipped $removedCount unavailable ${if (removedCount == 1) "song" else "songs"}", Toast.LENGTH_LONG)
                } else {
                    // Current song is still available; silently remove unavailable songs from queue
                    val currentId = _currentSong.value?.id
                    val newCurrentIdx = keptQueue.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
                    for (i in unmountedFlags.lastIndex downTo 0) {
                        if (unmountedFlags[i] && i < exoPlayer.mediaItemCount) {
                            exoPlayer.removeMediaItem(i)
                        }
                    }
                    unshuffledQueue = keptUnshuffled.ifEmpty { keptQueue }
                    _currentQueue.value = keptQueue
                    _currentIndex.value = newCurrentIdx
                    refreshNeighbours()
                    scheduleSavePlaybackSession()
                    showToast("SD card removed — $removedCount ${if (removedCount == 1) "song" else "songs"} removed from queue", Toast.LENGTH_SHORT)
                }
            }
        }
    }

    private fun songFileExists(song: SongEntity): Boolean {
        val path = song.filePath
        if (path.isBlank()) return false
        if (path.startsWith("http://") || path.startsWith("https://")) return true
        if (path.startsWith("content://")) {
            return try {
                context.contentResolver.openAssetFileDescriptor(Uri.parse(path), "r")?.use { true } ?: false
            } catch (_: Exception) {
                false
            }
        }
        val filePath = if (path.startsWith("file://")) Uri.parse(path).path.orEmpty() else path
        return try {
            filePath.isNotEmpty() && File(filePath).exists()
        } catch (_: Exception) {
            false
        }
    }

    private fun observeAndRestoreSession() {
        scope.launch {
            val saved = withContext(Dispatchers.IO) { settingsManager.loadPlaybackSession() }
                ?: return@launch
            if (saved.queueIds.isEmpty()) return@launch
            if (exoPlayer.mediaItemCount > 0 || _currentQueue.value.isNotEmpty()) {
                sessionRestored = true
                return@launch
            }
            var restoreJob: Job? = null
            restoreJob = scope.launch {
                repository.allSongs.collect { songs ->
                    if (sessionRestored) {
                        restoreJob?.cancel()
                        return@collect
                    }
                    if (exoPlayer.mediaItemCount > 0 || _currentQueue.value.isNotEmpty()) {
                        sessionRestored = true
                        restoreJob?.cancel()
                        return@collect
                    }
                    if (songs.isEmpty()) return@collect
                    sessionRestored = true
                    restoreSessionFromLibrary(saved, songs)
                    restoreJob?.cancel()
                }
            }
        }
    }

    private suspend fun restoreSessionFromLibrary(saved: PlaybackSessionState, librarySongs: List<SongEntity>) {
        val byId = librarySongs.associateBy { it.id }
        val filteredQueue = withContext(Dispatchers.IO) {
            saved.queueIds.mapNotNull { id -> byId[id]?.takeIf { songFileExists(it) } }
        }
        if (filteredQueue.isEmpty()) {
            sessionWriteScope.launch {
                try { settingsManager.clearPlaybackSession() } catch (_: Exception) {}
            }
            return
        }
        val filteredUnshuffled = if (saved.shuffleEnabled && saved.unshuffledQueueIds.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                saved.unshuffledQueueIds.mapNotNull { id -> byId[id]?.takeIf { songFileExists(it) } }
            }
        } else {
            emptyList()
        }

        val bySongIdIdx = if (saved.currentSongId.isNotEmpty()) {
            filteredQueue.indexOfFirst { it.id == saved.currentSongId }
        } else -1
        val targetIndex = if (bySongIdIdx >= 0) {
            bySongIdIdx
        } else {
            saved.currentIndex.coerceIn(0, filteredQueue.lastIndex)
        }
        val targetSong = filteredQueue[targetIndex]
        val safePosMs = if (bySongIdIdx >= 0) {
            val dur = targetSong.duration
            if (dur > 0L) saved.positionMs.coerceIn(0L, dur) else saved.positionMs.coerceAtLeast(0L)
        } else {
            0L
        }

        val mediaItems = withContext(Dispatchers.Default) {
            filteredQueue.map { buildMediaItem(it) }
        }

        if (exoPlayer.mediaItemCount > 0 || _currentQueue.value.isNotEmpty()) {
            return
        }

        isRestoringSession = true
        try {
            unshuffledQueue = if (filteredUnshuffled.isNotEmpty()) filteredUnshuffled else filteredQueue
            _currentQueue.value = filteredQueue
            _currentIndex.value = targetIndex
            _currentSong.value = targetSong
            _duration.value = targetSong.duration
            _playbackPosition.value = safePosMs
            _seekVersion.value = _seekVersion.value + 1L
            _isPlaying.value = false
            _repeatMode.value = saved.repeatMode
            _isShuffleEnabled.value = saved.shuffleEnabled

            exoPlayer.playWhenReady = false
            exoPlayer.repeatMode = saved.repeatMode
            exoPlayer.shuffleModeEnabled = saved.shuffleEnabled
            if (saved.playbackSpeed > 0f && saved.playbackSpeed != _playbackSpeed.value) {
                _playbackSpeed.value = saved.playbackSpeed
                exoPlayer.setPlaybackParameters(PlaybackParameters(saved.playbackSpeed, _playbackPitch.value))
            }
            trackedSongId = targetSong.id
            trackedSongDurationMs = targetSong.duration
            maxPositionMs = 0L
            exoPlayer.setMediaItems(mediaItems, targetIndex, safePosMs)
            exoPlayer.prepare()
            refreshNeighbours()
        } finally {
            Handler(Looper.getMainLooper()).post {
                isRestoringSession = false
            }
        }
    }

    private fun buildPlaybackSessionSnapshot(): PlaybackSessionState? {
        val queue = _currentQueue.value
        if (queue.isEmpty()) return null
        val curIdx = exoPlayer.currentMediaItemIndex.takeIf { it in queue.indices }
            ?: _currentIndex.value.coerceIn(0, queue.lastIndex)
        val curSongId = queue.getOrNull(curIdx)?.id ?: _currentSong.value?.id.orEmpty()
        val posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
        val shuffleOn = exoPlayer.shuffleModeEnabled
        val origIds = if (shuffleOn && unshuffledQueue.isNotEmpty()) {
            unshuffledQueue.map { it.id }
        } else {
            emptyList()
        }
        return PlaybackSessionState(
            queueIds = queue.map { it.id },
            unshuffledQueueIds = origIds,
            currentIndex = curIdx,
            currentSongId = curSongId,
            positionMs = posMs,
            shuffleEnabled = shuffleOn,
            repeatMode = exoPlayer.repeatMode,
            playbackSpeed = _playbackSpeed.value
        )
    }

    private fun scheduleSavePlaybackSession() {
        if (_currentQueue.value.isEmpty() || isRestoringSession) return
        saveSessionJob?.cancel()
        saveSessionJob = scope.launch {
            delay(250L)
            val snapshot = buildPlaybackSessionSnapshot() ?: return@launch
            sessionWriteScope.launch {
                try { settingsManager.savePlaybackSession(snapshot) } catch (_: Exception) {}
            }
        }
    }

    fun savePlaybackSessionAsync() {
        if (_currentQueue.value.isEmpty() || isRestoringSession) return
        val snapshot = if (Looper.myLooper() == Looper.getMainLooper()) {
            buildPlaybackSessionSnapshot()
        } else {
            null
        } ?: return
        saveSessionJob?.cancel()
        sessionWriteScope.launch {
            try { settingsManager.savePlaybackSession(snapshot) } catch (_: Exception) {}
        }
    }

    fun savePlaybackSessionBlocking() {
        if (_currentQueue.value.isEmpty() || isRestoringSession) return
        val snapshot = if (Looper.myLooper() == Looper.getMainLooper()) {
            buildPlaybackSessionSnapshot()
        } else {
            runBlocking(Dispatchers.Main.immediate) { buildPlaybackSessionSnapshot() }
        } ?: return
        saveSessionJob?.cancel()
        try {
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(350L) {
                    settingsManager.savePlaybackSession(snapshot)
                }
            }
        } catch (_: Exception) {}
    }

    private fun loadAndObserveAudioSettings() {
        scope.launch {
            settingsManager.playbackSpeed.collect { speed ->
                _playbackSpeed.value = speed
                exoPlayer.setPlaybackParameters(PlaybackParameters(speed, _playbackPitch.value))
            }
        }
        scope.launch {
            settingsManager.playbackPitch.collect { pitch ->
                _playbackPitch.value = pitch
                exoPlayer.setPlaybackParameters(PlaybackParameters(_playbackSpeed.value, pitch))
            }
        }
        scope.launch {
            settingsManager.crossfadeDuration.collect { _crossfadeDuration.value = it }
        }
        scope.launch {
            settingsManager.gaplessPlayback.collect { _gaplessPlayback.value = it }
        }
        scope.launch {
            settingsManager.replayGainEnabled.collect { enabled ->
                _replayGainEnabled.value = enabled
                _currentSong.value?.let { updateVolumeForReplayGain(it) }
            }
        }
        scope.launch {
            settingsManager.equalizerPreset.collect { preset ->
                val bands = presetBands(preset)
                if (bands != null) {
                    _eqBands.value = bands
                    val enable = preset != "Normal"
                    _eqEnabled.value = enable
                    if (enable && androidEqualizer == null) {
                        initializeAudioEffects()
                    }
                    try {
                        androidEqualizer?.enabled = enable
                        androidEqualizer?.let { applySoftwareBandsToHardware(it) }
                    } catch (_: Exception) {}
                }
            }
        }
    }

    fun isEqualizerSupported(): Boolean = try {
        androidEqualizer != null || run {
            val probe = Equalizer(0, 0)
            probe.release()
            true
        }
    } catch (_: Exception) {
        false
    }

    companion object {
        val EQ_PRESETS = listOf("Normal", "Pop", "Rock", "Classical", "Jazz", "Heavy Metal", "Dance")

        fun presetBands(preset: String): IntArray? = when (preset) {
            "Normal" -> intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
            "Pop" -> intArrayOf(2, 3, 4, 3, -1, -2, -1, 1, 3, 4)
            "Rock" -> intArrayOf(5, 4, -3, -5, -2, 1, 4, 6, 7, 7)
            "Classical" -> intArrayOf(4, 3, 2, 2, -1, -1, -2, -3, -3, -4)
            "Jazz" -> intArrayOf(3, 2, 1, 2, -2, -1, 0, 1, 2, 3)
            "Heavy Metal" -> intArrayOf(5, 4, 3, 0, -1, 2, 3, 0, 5, 5)
            "Dance" -> intArrayOf(4, 6, 5, 0, -1, -3, -4, 0, 3, 4)
            else -> null
        }
    }

    private var lastServiceStartMs = 0L

    fun ensurePlaybackServiceStarted() {
        if (com.skt.music.service.MusicService.isRunning) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastServiceStartMs < 2000L) return
        lastServiceStartMs = now
        val intent = Intent(context, com.skt.music.service.MusicService::class.java)
        try {
            context.startService(intent)
        } catch (_: IllegalStateException) {
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is android.app.ForegroundServiceStartNotAllowedException
                ) {
                    // Silently ignore when background foreground service start is disallowed
                } else {
                    Log.e("PlayerManager", "Error starting foreground MusicService", e)
                }
            }
        } catch (e: Exception) {
            Log.e("PlayerManager", "Error starting MusicService", e)
        }
    }

    private fun maybeRecordFullPlay(previousSong: SongEntity?, naturalCompletion: Boolean) {
        if (isRestoringSession || previousSong == null) return
        val dur = previousSong.duration.takeIf { it > 0L } ?: trackedSongDurationMs
        val reachedThreshold = dur > 0L && maxPositionMs >= (dur * 0.9).toLong()
        if (reachedThreshold || naturalCompletion) {
            val nowElapsed = SystemClock.elapsedRealtime()
            val isDuplicateShort = dur < 10_000L &&
                lastFullPlayCountedId == previousSong.id &&
                (nowElapsed - lastFullPlayCountedElapsedMs) < 10_000L
            val isSameImmediateDuplicate =
                lastFullPlayCountedId == previousSong.id &&
                (nowElapsed - lastFullPlayCountedElapsedMs) < 1500L
            if (!isDuplicateShort && !isSameImmediateDuplicate) {
                lastFullPlayCountedId = previousSong.id
                lastFullPlayCountedElapsedMs = nowElapsed
                val countedId = previousSong.id
                scope.launch(Dispatchers.IO) {
                    settingsManager.incrementFullPlayCount(countedId)
                }
            }
        }
    }

    private fun setupPlayerListener() {
        exoPlayer.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                super.onMediaItemTransition(mediaItem, reason)
                val previousSongSnapshot = _currentSong.value
                maybeRecordFullPlay(
                    previousSong = previousSongSnapshot,
                    naturalCompletion = (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
                )
                maxPositionMs = 0L

                if (sleepSongsLeft > 0 && (
                        reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                        reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT ||
                        reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
                    )
                ) {
                    sleepSongsLeft -= 1
                    if (sleepSongsLeft <= 0) {
                        finishSleepTimer()
                    } else {
                        _sleepTimerEndOfTrack.value = (sleepSongsLeft == 1)
                        _sleepState.value = SleepState.Songs(sleepSongsLeft)
                        exoPlayer.pauseAtEndOfMediaItems = (sleepSongsLeft == 1)
                    }
                }
                val itemIndex = exoPlayer.currentMediaItemIndex
                if (itemIndex >= 0 && itemIndex < _currentQueue.value.size) {
                    _currentIndex.value = itemIndex
                    val song = _currentQueue.value[itemIndex]
                    trackedSongId = song.id
                    trackedSongDurationMs = song.duration
                    _currentSong.value = song
                    _duration.value = song.duration

                    if (!isRestoringSession) {
                        // Record standard history tracking in background
                        scope.launch {
                            repository.addToRecentlyPlayed(song.id)
                        }

                        // Increment play count for smart playlists
                        scope.launch(Dispatchers.IO) {
                            settingsManager.incrementPlayCount(song.id)
                        }
                    }

                    // Re-initialize physical Equalizer effects on the new audio session
                    initializeAudioEffects()

                    // Trigger Crossfade Fade-In and ReplayGain calculation
                    if (_crossfadeDuration.value > 0) {
                        triggerCrossfadeFadeIn()
                    } else if (!_gaplessPlayback.value && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                        triggerNonGaplessPause()
                    } else {
                        updateVolumeForReplayGain(song)
                    }
                }
                refreshNeighbours()
                refreshAudioQualityLabel()
                if (!isRestoringSession) {
                    scheduleSavePlaybackSession()
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                super.onTracksChanged(tracks)
                refreshAudioQualityLabel()
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                super.onTimelineChanged(timeline, reason)
                refreshNeighbours()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                super.onIsPlayingChanged(isPlaying)
                _isPlaying.value = isPlaying
                repository.updatePlaybackActive(isPlaying)
                if (isPlaying) {
                    consecutivePlaybackErrors = 0
                    ensurePlaybackServiceStarted()
                } else if (!isRestoringSession) {
                    scheduleSavePlaybackSession()
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                super.onPlayWhenReadyChanged(playWhenReady, reason)
                if (!playWhenReady &&
                    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM &&
                    sleepSongsLeft > 0
                ) {
                    finishSleepTimer()
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                super.onPlaybackStateChanged(state)
                if (state == Player.STATE_READY) {
                    refreshAudioQualityLabel()
                }
                if (state == Player.STATE_ENDED) {
                    maybeRecordFullPlay(_currentSong.value, naturalCompletion = true)
                    maxPositionMs = 0L
                    _isPlaying.value = false
                    repository.updatePlaybackActive(false)
                    _playbackPosition.value = 0L
                    if (sleepSongsLeft > 0) {
                        finishSleepTimer()
                    }
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                super.onPositionDiscontinuity(oldPosition, newPosition, reason)
                if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                    _playbackPosition.value = newPosition.positionMs.coerceAtLeast(0L)
                    _seekVersion.value = _seekVersion.value + 1L
                    if (!isRestoringSession) {
                        scheduleSavePlaybackSession()
                    }
                }
            }

            override fun onRepeatModeChanged(mode: Int) {
                super.onRepeatModeChanged(mode)
                _repeatMode.value = mode
                refreshNeighbours()
                if (!isRestoringSession) {
                    scheduleSavePlaybackSession()
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                super.onShuffleModeEnabledChanged(shuffleModeEnabled)
                _isShuffleEnabled.value = shuffleModeEnabled
                if (!shuffleModeEnabled && _currentQueue.value.isNotEmpty()) {
                    unshuffledQueue = _currentQueue.value
                }
                refreshNeighbours()
                if (!isRestoringSession) {
                    scheduleSavePlaybackSession()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                super.onPlayerError(error)
                Log.e("PlayerManager", "ExoPlayer error: ${error.errorCodeName} (${error.errorCode}) - ${error.message}", error)
                if (isSkippingMissing) return

                val currentItemIndex = exoPlayer.currentMediaItemIndex
                val queueSnapshot = _currentQueue.value
                val song = if (currentItemIndex in queueSnapshot.indices) queueSnapshot[currentItemIndex] else _currentSong.value
                val title = song?.title ?: "track"
                val ext = song?.filePath?.substringAfterLast('.', "")?.lowercase().orEmpty()
                val isFileMissingError = error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION

                if (isFileMissingError && currentItemIndex in queueSnapshot.indices) {
                    isSkippingMissing = true
                    scope.launch {
                        try {
                            val nextPlayableIndex = withContext(Dispatchers.IO) {
                                var found = -1
                                for (idx in (currentItemIndex + 1)..queueSnapshot.lastIndex) {
                                    if (songFileExists(queueSnapshot[idx])) {
                                        found = idx
                                        break
                                    }
                                }
                                found
                            }
                            if (nextPlayableIndex >= 0 && nextPlayableIndex < exoPlayer.mediaItemCount) {
                                val skippedCount = nextPlayableIndex - currentItemIndex
                                exoPlayer.seekTo(nextPlayableIndex, 0L)
                                exoPlayer.prepare()
                                exoPlayer.play()
                                showToast(
                                    if (skippedCount == 1) "Skipped 1 missing file"
                                    else "Skipped $skippedCount missing files",
                                    Toast.LENGTH_SHORT
                                )
                            } else {
                                val skippedCount = (queueSnapshot.size - currentItemIndex).coerceAtLeast(1)
                                _isPlaying.value = exoPlayer.isPlaying
                                repository.updatePlaybackActive(exoPlayer.isPlaying)
                                showToast(
                                    if (skippedCount == 1) "File not found"
                                    else "No playable files remaining ($skippedCount missing)",
                                    Toast.LENGTH_LONG
                                )
                            }
                        } finally {
                            isSkippingMissing = false
                        }
                    }
                    return
                }

                consecutivePlaybackErrors++
                val reason = when (error.errorCode) {
                    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FAILED -> {
                        if (ext.isNotEmpty()) "unsupported audio format (.$ext)" else "unsupported audio format"
                    }
                    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "file not found"
                    PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "no permission to read the file"
                    else -> "file could not be played"
                }

                if (exoPlayer.hasNextMediaItem() && consecutivePlaybackErrors < 5) {
                    showToast("Skipped \"$title\": $reason", Toast.LENGTH_SHORT)
                    exoPlayer.seekToNextMediaItem()
                    exoPlayer.prepare()
                    exoPlayer.play()
                } else {
                    showToast("Can't play \"$title\": $reason", Toast.LENGTH_LONG)
                    _isPlaying.value = exoPlayer.isPlaying
                    repository.updatePlaybackActive(exoPlayer.isPlaying)
                }
            }
        })
    }

    private fun refreshNeighbours() {
        val queue = _currentQueue.value
        val prevIdx = exoPlayer.previousMediaItemIndex
        val nextIdx = exoPlayer.nextMediaItemIndex
        _previousSong.value = if (prevIdx != C.INDEX_UNSET && prevIdx in queue.indices) queue[prevIdx] else null
        _nextSong.value = if (nextIdx != C.INDEX_UNSET && nextIdx in queue.indices) queue[nextIdx] else null
    }

    @OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun refreshAudioQualityLabel() {
        val format = exoPlayer.audioFormat
        val filePath = _currentSong.value?.filePath
        _audioQualityLabel.value = AudioQualityFormatter.formatLabel(format, filePath)
    }

    private val _isExpandedPlayerVisible = MutableStateFlow(false)
    private val _isMiniPlayerVisible = MutableStateFlow(true)
    private val _isAppInForeground = MutableStateFlow(true)

    fun setPlayerUiVisibility(isExpanded: Boolean, isMiniVisible: Boolean, isForeground: Boolean) {
        _isExpandedPlayerVisible.value = isExpanded
        _isMiniPlayerVisible.value = isMiniVisible
        _isAppInForeground.value = isForeground
    }

    private var lastAppliedVolume = -1f
    private fun setVolumeIfChanged(volume: Float) {
        if (volume != lastAppliedVolume || exoPlayer.volume != volume) {
            lastAppliedVolume = volume
            exoPlayer.volume = volume
        }
    }

    private fun startProgressUpdater() {
        scope.launch {
            var lastEmittedPos = -1L
            kotlinx.coroutines.flow.combine(
                _isPlaying,
                _isAppInForeground,
                _isExpandedPlayerVisible,
                _isMiniPlayerVisible
            ) { playing, inFg, expanded, mini ->
                playing && inFg && (expanded || mini)
            }.collectLatest { active ->
                if (!active) return@collectLatest
                while (isActive) {
                    val isExpanded = _isExpandedPlayerVisible.value
                    val isScreenOn = powerManager?.isInteractive ?: true
                    if (!isScreenOn || !exoPlayer.isPlaying) {
                        delay(1000L)
                        continue
                    }

                    val pos = exoPlayer.currentPosition
                    if (pos != lastEmittedPos) {
                        _playbackPosition.value = pos
                        lastEmittedPos = pos
                    }
                    val curId = _currentSong.value?.id
                    if (curId != null && curId == trackedSongId && pos > maxPositionMs) {
                        maxPositionMs = pos
                    }
                    val nowElapsed = SystemClock.elapsedRealtime()
                    if (nowElapsed - lastPeriodicSaveElapsedMs >= 2000L) {
                        lastPeriodicSaveElapsedMs = nowElapsed
                        scheduleSavePlaybackSession()
                    }

                    // Crossfade fade-out logic + sleep fade coordination
                    val fadeSec = _crossfadeDuration.value
                    val baseTarget = if (_replayGainEnabled.value) currentReplayGainFactor else 1.0f
                    if (fadeSec > 0) {
                        val fadeMs = fadeSec * 1000L
                        val dur = _duration.value
                        if (dur > 0 && dur - pos <= fadeMs) {
                            val remaining = dur - pos
                            val volumeRatio = (remaining.toFloat() / fadeMs).coerceIn(0f, 1f)
                            setVolumeIfChanged((volumeRatio * baseTarget * sleepFadeFactor).coerceIn(0f, 1f))
                        } else if (!isFadeInActive && !isCrossfading) {
                            setVolumeIfChanged((baseTarget * sleepFadeFactor).coerceIn(0f, 1f))
                        }
                    } else if (!isFadeInActive && !isCrossfading) {
                        setVolumeIfChanged((baseTarget * sleepFadeFactor).coerceIn(0f, 1f))
                    }

                    // Rate: 250 ms for expanded player, 1000 ms for mini player
                    val pollDelay = if (isExpanded) 250L else 1000L
                    delay(pollDelay)
                }
            }
        }
    }

    @OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun initializeAudioEffects() {
        if (!_eqEnabled.value && _bassBoostLevel.value == 0 && _virtualizerLevel.value == 0) {
            releaseAudioEffects()
            return
        }
        try {
            val audioSessionId = exoPlayer.audioSessionId
            if (audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
                // Releases old effects
                releaseAudioEffects()

                androidEqualizer = Equalizer(0, audioSessionId).apply {
                    enabled = _eqEnabled.value
                    // Configure hardware equalization based on software presets
                    applySoftwareBandsToHardware(this)
                }

                androidBassBoost = BassBoost(0, audioSessionId).apply {
                    enabled = _eqEnabled.value
                    if (strengthSupported) {
                        setStrength(_bassBoostLevel.value.toShort())
                    }
                }

                androidVirtualizer = Virtualizer(0, audioSessionId).apply {
                    enabled = _eqEnabled.value
                    if (strengthSupported) {
                        setStrength(_virtualizerLevel.value.toShort())
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("PlayerManager", "Failed to initialize physical audio effects", e)
        }
    }

    private fun applySoftwareBandsToHardware(eq: Equalizer) {
        try {
            val numHardwareBands = eq.numberOfBands.toInt()
            val softwareBands = _eqBands.value
            // Map our 10 bands gracefully to physical bands (usually 5 bands)
            for (i in 0 until numHardwareBands) {
                val ratio = i.toFloat() / (numHardwareBands - 1).coerceAtLeast(1)
                val softIndex = (ratio * (softwareBands.size - 1)).toInt()
                val softwareGain = softwareBands[softIndex] // -15 to +15

                // Hardware level is inside milliBel (1 dB = 100 mB)
                val minLevel = eq.bandLevelRange[0] // e.g. -1500
                val maxLevel = eq.bandLevelRange[1] // e.g. 1500
                val milliBelVal = (softwareGain * 100).toShort()
                val clampedVal = milliBelVal.coerceIn(minLevel, maxLevel)

                eq.setBandLevel(i.toShort(), clampedVal)
            }
        } catch (e: Exception) {
            Log.e("PlayerManager", "Failed to set hardware band levels", e)
        }
    }

    private fun releaseAudioEffects() {
        androidEqualizer?.release()
        androidEqualizer = null
        androidBassBoost?.release()
        androidBassBoost = null
        androidVirtualizer?.release()
        androidVirtualizer = null
    }

    // Playback Interfaces
    private var playSongJob: Job? = null

    fun playSong(song: SongEntity, queue: List<SongEntity>) {
        playSongJob?.cancel()
        playSongJob = scope.launch {
            sessionRestored = true
            isRestoringSession = false
            unshuffledQueue = queue
            _currentQueue.value = queue
            val index = queue.indexOfFirst { it.id == song.id }
            val startingIndex = if (index != -1) index else 0
            _currentIndex.value = startingIndex

            if (startingIndex in queue.indices) {
                val target = queue[startingIndex]
                trackedSongId = target.id
                trackedSongDurationMs = target.duration
                maxPositionMs = 0L
                _currentSong.value = target
                _duration.value = target.duration
            }

            val mediaItems = withContext(Dispatchers.Default) {
                queue.map { qSong ->
                    MediaItem.Builder()
                        .setUri(songUri(qSong))
                        .setMediaId(qSong.id.toString())
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(qSong.title)
                                .setArtist(qSong.artist)
                                .setAlbumTitle(qSong.album)
                                .setArtworkUri(parseArtworkUri(qSong.albumArtUri))
                                .build()
                        )
                        .build()
                }
            }

            exoPlayer.setMediaItems(mediaItems, startingIndex, 0L)
            exoPlayer.prepare()
            exoPlayer.play()
            _isPlaying.value = exoPlayer.isPlaying
            ensurePlaybackServiceStarted()
            initializeAudioEffects()
            refreshNeighbours()
            scheduleSavePlaybackSession()
        }
    }

    fun playPlaylist(songs: List<SongEntity>) {
        if (songs.isNotEmpty()) {
            playSong(songs[0], songs)
        }
    }

    fun updateCurrentSongDirect(updated: SongEntity) {
        if (_currentSong.value?.id == updated.id) {
            _currentSong.value = updated
        }
        val queue = _currentQueue.value.toMutableList()
        val index = queue.indexOfFirst { it.id == updated.id }
        if (index != -1) {
            queue[index] = updated
            _currentQueue.value = queue
        }
    }

    fun togglePlayPause() {
        togglePlayJob?.cancel()
        if (exoPlayer.isPlaying) {
            exoPlayer.pause()
            _isPlaying.value = exoPlayer.isPlaying
            repository.updatePlaybackActive(exoPlayer.isPlaying)
            scheduleSavePlaybackSession()
            return
        }
        val song = _currentSong.value ?: return
        togglePlayJob = scope.launch {
            val exists = withContext(Dispatchers.IO) { songFileExists(song) }
            if (!exists) {
                _isPlaying.value = exoPlayer.isPlaying
                repository.updatePlaybackActive(exoPlayer.isPlaying)
                showToast("File not found", Toast.LENGTH_SHORT)
                return@launch
            }
            if (exoPlayer.mediaItemCount == 0 && _currentQueue.value.isNotEmpty()) {
                val queue = _currentQueue.value
                val startIdx = _currentIndex.value.coerceIn(0, queue.lastIndex)
                val items = withContext(Dispatchers.Default) { queue.map { buildMediaItem(it) } }
                exoPlayer.setMediaItems(items, startIdx, _playbackPosition.value.coerceAtLeast(0L))
            }
            when (exoPlayer.playbackState) {
                Player.STATE_IDLE -> exoPlayer.prepare()
                Player.STATE_ENDED -> exoPlayer.seekTo(0L)
            }
            exoPlayer.play()
            _isPlaying.value = exoPlayer.isPlaying
            ensurePlaybackServiceStarted()
        }
    }

    fun next() {
        if (exoPlayer.mediaItemCount == 0) return
        if (exoPlayer.hasNextMediaItem()) {
            exoPlayer.seekToNextMediaItem()
        } else {
            exoPlayer.seekTo(0, 0L)
        }
        if (exoPlayer.playbackState == Player.STATE_IDLE) exoPlayer.prepare()
        if (!exoPlayer.isPlaying) exoPlayer.play()
    }

    fun previous() {
        if (exoPlayer.mediaItemCount == 0) return
        when {
            exoPlayer.currentPosition > 3000L -> exoPlayer.seekTo(0L)
            exoPlayer.hasPreviousMediaItem() -> exoPlayer.seekToPreviousMediaItem()
            else -> exoPlayer.seekTo(exoPlayer.mediaItemCount - 1, 0L)
        }
        if (exoPlayer.playbackState == Player.STATE_IDLE) exoPlayer.prepare()
        if (!exoPlayer.isPlaying) exoPlayer.play()
    }

    fun seekTo(positionMs: Long) {
        exoPlayer.seekTo(positionMs)
        _playbackPosition.value = positionMs
        _seekVersion.value = _seekVersion.value + 1L
        scheduleSavePlaybackSession()
    }

    suspend fun queryCurrentPositionMs(): Long = withContext(Dispatchers.Main.immediate) {
        try {
            if (_currentSong.value != null) {
                exoPlayer.currentPosition.coerceAtLeast(0L)
            } else {
                0L
            }
        } catch (_: Exception) {
            _playbackPosition.value.coerceAtLeast(0L)
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        _playbackSpeed.value = speed
        exoPlayer.setPlaybackParameters(PlaybackParameters(speed, _playbackPitch.value))
        scheduleSavePlaybackSession()
    }

    fun setRepeatMode(mode: Int) {
        _repeatMode.value = mode
        exoPlayer.repeatMode = mode
        scheduleSavePlaybackSession()
    }

    fun toggleShuffle() {
        val enabled = !_isShuffleEnabled.value
        _isShuffleEnabled.value = enabled
        exoPlayer.shuffleModeEnabled = enabled
        if (!enabled && _currentQueue.value.isNotEmpty()) {
            unshuffledQueue = _currentQueue.value
        }
        scheduleSavePlaybackSession()
    }

    // Queue Control
    fun setQueue(queue: List<SongEntity>) {
        _currentQueue.value = queue
        // Rebuild ExoPlayer cache index if needed
    }

    fun removeFromQueue(songId: String) {
        val currentList = _currentQueue.value.toMutableList()
        val index = currentList.indexOfFirst { it.id == songId }
        if (index != -1) {
            currentList.removeAt(index)
            _currentQueue.value = currentList
            unshuffledQueue = if (!_isShuffleEnabled.value) currentList else unshuffledQueue.filterNot { it.id == songId }
            
            // Also remove from ExoPlayer
            if (index < exoPlayer.mediaItemCount) {
                exoPlayer.removeMediaItem(index)
            }
            
            // If we removed the currently playing song, let's seek or transition
            if (_currentIndex.value == index) {
                if (currentList.isNotEmpty()) {
                    val nextIndex = index.coerceAtMost(currentList.size - 1)
                    _currentIndex.value = nextIndex
                    _currentSong.value = currentList[nextIndex]
                    scheduleSavePlaybackSession()
                } else {
                    clearQueue()
                }
            } else {
                if (_currentIndex.value > index) {
                    _currentIndex.value = _currentIndex.value - 1
                }
                scheduleSavePlaybackSession()
            }
        }
    }

    fun removeQueueItemAt(index: Int) {
        val currentList = _currentQueue.value.toMutableList()
        if (index in currentList.indices) {
            val removedSong = currentList.removeAt(index)
            _currentQueue.value = currentList
            unshuffledQueue = if (!_isShuffleEnabled.value) currentList else unshuffledQueue.filterNot { it.id == removedSong.id }
            
            // Also remove from ExoPlayer
            if (index < exoPlayer.mediaItemCount) {
                exoPlayer.removeMediaItem(index)
            }
            
            // If we removed the currently playing song, let's seek or transition
            if (_currentIndex.value == index) {
                if (currentList.isNotEmpty()) {
                    val nextIndex = index.coerceAtMost(currentList.size - 1)
                    _currentIndex.value = nextIndex
                    _currentSong.value = currentList[nextIndex]
                    _duration.value = currentList[nextIndex].duration
                    scheduleSavePlaybackSession()
                } else {
                    clearQueue()
                }
            } else {
                if (_currentIndex.value > index) {
                    _currentIndex.value = _currentIndex.value - 1
                }
                scheduleSavePlaybackSession()
            }
        }
    }

    fun playQueueIndex(index: Int) {
        if (index in _currentQueue.value.indices) {
            _currentIndex.value = index
            val song = _currentQueue.value[index]
            _currentSong.value = song
            _duration.value = song.duration
            if (index < exoPlayer.mediaItemCount) {
                exoPlayer.seekTo(index, 0L)
                if (exoPlayer.playbackState == Player.STATE_IDLE) exoPlayer.prepare()
                exoPlayer.play()
                _isPlaying.value = exoPlayer.isPlaying
                scheduleSavePlaybackSession()
            } else {
                playSong(song, _currentQueue.value)
            }
        }
    }

    fun playNextFromQueue(fromIndex: Int) {
        val curIndex = _currentIndex.value
        val targetIndex = (curIndex + 1).coerceIn(0, (_currentQueue.value.size - 1).coerceAtLeast(0))
        if (fromIndex != targetIndex && fromIndex in _currentQueue.value.indices) {
            moveQueueItem(fromIndex, targetIndex)
        }
    }

    fun clearUpcomingQueue() {
        val currentList = _currentQueue.value
        val curIndex = _currentIndex.value
        if (curIndex in currentList.indices) {
            val newQueue = currentList.subList(0, curIndex + 1).toList()
            _currentQueue.value = newQueue
            if (!_isShuffleEnabled.value) unshuffledQueue = newQueue
            val countToRemove = exoPlayer.mediaItemCount - (curIndex + 1)
            if (countToRemove > 0) {
                exoPlayer.removeMediaItems(curIndex + 1, exoPlayer.mediaItemCount)
            }
            scheduleSavePlaybackSession()
        } else {
            clearQueue()
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val currentList = _currentQueue.value.toMutableList()
        if (fromIndex in currentList.indices && toIndex in currentList.indices) {
            val song = currentList.removeAt(fromIndex)
            currentList.add(toIndex, song)
            _currentQueue.value = currentList
            if (!_isShuffleEnabled.value) unshuffledQueue = currentList
            
            // Also move inside ExoPlayer
            exoPlayer.moveMediaItem(fromIndex, toIndex)
            
            // Adjust current index
            val curIndex = _currentIndex.value
            if (curIndex == fromIndex) {
                _currentIndex.value = toIndex
            } else if (fromIndex < curIndex && toIndex >= curIndex) {
                _currentIndex.value = curIndex - 1
            } else if (fromIndex > curIndex && toIndex <= curIndex) {
                _currentIndex.value = curIndex + 1
            }
            scheduleSavePlaybackSession()
        }
    }

    fun addToNext(song: SongEntity) {
        val currentList = _currentQueue.value.toMutableList()
        val nextIndex = (_currentIndex.value + 1).coerceIn(0, currentList.size)
        currentList.add(nextIndex, song)
        _currentQueue.value = currentList
        unshuffledQueue = if (!_isShuffleEnabled.value) currentList else unshuffledQueue + song
        
        val mediaItem = MediaItem.Builder()
            .setUri(songUri(song))
            .setMediaId(song.id.toString())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setAlbumTitle(song.album)
                    .setArtworkUri(parseArtworkUri(song.albumArtUri))
                    .build()
            )
            .build()
        if (nextIndex <= exoPlayer.mediaItemCount) {
            exoPlayer.addMediaItem(nextIndex, mediaItem)
        } else {
            exoPlayer.addMediaItem(mediaItem)
        }
        scheduleSavePlaybackSession()
    }

    fun playNext(song: SongEntity) {
        val currentList = _currentQueue.value.toMutableList()
        val curIndex = _currentIndex.value
        val insertIndex = if (curIndex in currentList.indices) curIndex + 1 else currentList.size
        currentList.add(insertIndex, song)
        _currentQueue.value = currentList
        unshuffledQueue = if (!_isShuffleEnabled.value) currentList else unshuffledQueue + song

        val mediaItem = MediaItem.Builder()
            .setUri(songUri(song))
            .setMediaId(song.id.toString())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setAlbumTitle(song.album)
                    .setArtworkUri(parseArtworkUri(song.albumArtUri))
                    .build()
            )
            .build()
        exoPlayer.addMediaItem(insertIndex, mediaItem)
        ensurePlaybackServiceStarted()
        scheduleSavePlaybackSession()
    }

    fun addToQueue(song: SongEntity) {
        val currentList = _currentQueue.value.toMutableList()
        currentList.add(song)
        _currentQueue.value = currentList
        unshuffledQueue = if (!_isShuffleEnabled.value) currentList else unshuffledQueue + song
        
        val mediaItem = MediaItem.Builder()
            .setUri(songUri(song))
            .setMediaId(song.id.toString())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setAlbumTitle(song.album)
                    .setArtworkUri(parseArtworkUri(song.albumArtUri))
                    .build()
            )
            .build()
        exoPlayer.addMediaItem(mediaItem)
        scheduleSavePlaybackSession()
    }

    fun clearQueue() {
        saveSessionJob?.cancel()
        trackedSongId = null
        trackedSongDurationMs = 0L
        maxPositionMs = 0L
        unshuffledQueue = emptyList()
        _currentQueue.value = emptyList()
        _currentIndex.value = -1
        _currentSong.value = null
        _previousSong.value = null
        _nextSong.value = null
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        sessionWriteScope.launch {
            try { settingsManager.clearPlaybackSession() } catch (_: Exception) {}
        }
    }

    private fun buildMediaItem(song: SongEntity): MediaItem =
        MediaItem.Builder()
            .setUri(songUri(song))
            .setMediaId(song.id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setAlbumTitle(song.album)
                    .setArtworkUri(parseArtworkUri(song.albumArtUri))
                    .build()
            )
            .build()

    fun shuffleUpcomingQueue() {
        val currentList = _currentQueue.value
        val curIndex = _currentIndex.value
        if (curIndex !in currentList.indices) return
        val start = curIndex + 1
        val upcomingCount = currentList.size - start
        if (upcomingCount <= 1) return

        val upcoming = currentList.subList(start, currentList.size).shuffled()
        val newList = currentList.subList(0, start).toList() + upcoming
        _currentQueue.value = newList
        if (!_isShuffleEnabled.value) unshuffledQueue = newList

        val exoCount = exoPlayer.mediaItemCount
        if (start < exoCount) {
            exoPlayer.replaceMediaItems(start, exoCount, upcoming.map { buildMediaItem(it) })
        }
        scheduleSavePlaybackSession()
    }

    fun playRelatedNow(song: SongEntity) {
        val currentList = _currentQueue.value.toMutableList()
        if (currentList.isEmpty()) {
            playSong(song, listOf(song))
            return
        }
        val curIndex = _currentIndex.value.coerceIn(0, currentList.lastIndex)
        val insertIndex = (curIndex + 1).coerceAtMost(currentList.size)
        currentList.add(insertIndex, song)
        _currentQueue.value = currentList
        if (!_isShuffleEnabled.value) unshuffledQueue = currentList

        val safeExoInsert = insertIndex.coerceAtMost(exoPlayer.mediaItemCount)
        exoPlayer.addMediaItem(safeExoInsert, buildMediaItem(song))
        _currentIndex.value = insertIndex
        _currentSong.value = song
        _duration.value = song.duration
        exoPlayer.seekTo(safeExoInsert, 0L)
        if (exoPlayer.playbackState == Player.STATE_IDLE) exoPlayer.prepare()
        exoPlayer.play()
        _isPlaying.value = exoPlayer.isPlaying
        ensurePlaybackServiceStarted()
        scheduleSavePlaybackSession()
    }

    // Audio effects operations
    fun setEqEnabled(enabled: Boolean) {
        _eqEnabled.value = enabled
        if (!enabled && _bassBoostLevel.value == 0 && _virtualizerLevel.value == 0) {
            releaseAudioEffects()
            return
        }
        if (enabled && androidEqualizer == null) { initializeAudioEffects() }
        try {
            androidEqualizer?.enabled = enabled
        } catch (e: Exception) {
            Log.e("PlayerManager", "Error updating equalizer state", e)
        }
        try {
            androidBassBoost?.enabled = enabled
        } catch (e: Exception) {
            Log.e("PlayerManager", "Error updating bass boost state", e)
        }
        try {
            androidVirtualizer?.enabled = enabled
        } catch (e: Exception) {
            Log.e("PlayerManager", "Error updating virtualizer state", e)
        }
    }

    fun updateEqBands(bands: IntArray) {
        _eqBands.value = bands
        androidEqualizer?.let { applySoftwareBandsToHardware(it) }
    }

    fun setBassBoost(level: Int) {
        _bassBoostLevel.value = level
        try {
            androidBassBoost?.setStrength(level.toShort())
        } catch (e: Exception) {
            Log.e("PlayerManager", "Error updating bassboost level", e)
        }
    }

    fun setVirtualizer(level: Int) {
        _virtualizerLevel.value = level
        try {
            androidVirtualizer?.setStrength(level.toShort())
        } catch (e: Exception) {
            Log.e("PlayerManager", "Error updating virtualizer level", e)
        }
    }

    // Sleep Timer Controls
    fun startSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        _sleepTimerEndOfTrack.value = false
        if (minutes <= 0) {
            _sleepTimeRemaining.value = 0L
            return
        }

        val durationMs = minutes * 60 * 1000L
        startSleepTimerMinutes(minutes)
    }

    fun startSleepTimerMinutes(minutes: Int) {
        if (minutes <= 0) {
            cancelSleepTimer()
            return
        }
        sleepTimerJob?.cancel()
        sleepSongsLeft = 0
        exoPlayer.pauseAtEndOfMediaItems = false
        _sleepTimerEndOfTrack.value = false
        sleepFadeFactor = 1.0f
        applyEffectiveVolume()

        val durationMs = minutes * 60_000L
        val endAt = SystemClock.elapsedRealtime() + durationMs
        sleepEndAtElapsedMs = endAt
        _sleepTimeRemaining.value = durationMs
        _sleepState.value = SleepState.Minutes(durationMs, endAt)

        sleepTimerJob = scope.launch {
            while (isActive && sleepEndAtElapsedMs > 0L) {
                val rem = (sleepEndAtElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                _sleepTimeRemaining.value = rem
                _sleepState.value = SleepState.Minutes(rem, sleepEndAtElapsedMs)

                if (rem <= 15_000L && exoPlayer.isPlaying) {
                    sleepFadeFactor = (rem / 15_000f).coerceIn(0f, 1f)
                    applyEffectiveVolume()
                } else if (sleepFadeFactor != 1.0f) {
                    sleepFadeFactor = 1.0f
                    applyEffectiveVolume()
                }

                if (rem <= 0L) {
                    finishSleepTimer()
                    break
                }
                delay(if (rem <= 15_500L) 200L else 1000L)
            }
        }
    }

    fun startSleepTimerSongs(count: Int) {
        if (count <= 0) {
            cancelSleepTimer()
            return
        }
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepEndAtElapsedMs = 0L
        sleepFadeFactor = 1.0f
        applyEffectiveVolume()
        _sleepTimeRemaining.value = 0L

        sleepSongsLeft = count
        _sleepTimerEndOfTrack.value = (count == 1)
        _sleepState.value = SleepState.Songs(count)
        exoPlayer.pauseAtEndOfMediaItems = (count == 1)
    }

    fun startSleepTimerEndOfTrack() {
        startSleepTimerSongs(1)
    }

    fun addSleepTime(amount: Int) {
        if (amount <= 0) return
        when (_sleepState.value) {
            is SleepState.Minutes -> {
                sleepEndAtElapsedMs += amount * 60_000L
                val rem = (sleepEndAtElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                _sleepTimeRemaining.value = rem
                _sleepState.value = SleepState.Minutes(rem, sleepEndAtElapsedMs)
                if (rem > 15_000L && sleepFadeFactor != 1.0f) {
                    sleepFadeFactor = 1.0f
                    applyEffectiveVolume()
                }
            }
            is SleepState.Songs -> {
                sleepSongsLeft += amount
                _sleepTimerEndOfTrack.value = (sleepSongsLeft == 1)
                _sleepState.value = SleepState.Songs(sleepSongsLeft)
                exoPlayer.pauseAtEndOfMediaItems = (sleepSongsLeft == 1)
            }
            SleepState.None -> {}
        }
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepEndAtElapsedMs = 0L
        sleepSongsLeft = 0
        sleepFadeFactor = 1.0f
        exoPlayer.pauseAtEndOfMediaItems = false
        _sleepTimerEndOfTrack.value = false
        _sleepTimeRemaining.value = 0L
        _sleepState.value = SleepState.None
        applyEffectiveVolume()
    }

    fun stopSleepTimer() {
        cancelSleepTimer()
    }

    private fun finishSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepEndAtElapsedMs = 0L
        sleepSongsLeft = 0
        exoPlayer.pauseAtEndOfMediaItems = false
        exoPlayer.pause()
        _isPlaying.value = false
        sleepFadeFactor = 1.0f
        val restoreVol = if (_replayGainEnabled.value) currentReplayGainFactor else 1.0f
        setVolumeIfChanged(restoreVol.coerceIn(0f, 1f))
        _sleepTimeRemaining.value = 0L
        _sleepTimerEndOfTrack.value = false
        _sleepState.value = SleepState.None
        if (_isAppInForeground.value) {
            showToast("Sleep timer finished", Toast.LENGTH_SHORT)
        }
    }

    private fun applyEffectiveVolume() {
        if (!isFadeInActive && !isCrossfading) {
            val baseTarget = if (_replayGainEnabled.value) currentReplayGainFactor else 1.0f
            setVolumeIfChanged((baseTarget * sleepFadeFactor).coerceIn(0f, 1f))
        }
    }

    fun setCrossfadeDuration(seconds: Int) {
        _crossfadeDuration.value = seconds
    }

    fun setGaplessPlayback(enabled: Boolean) {
        _gaplessPlayback.value = enabled
    }

    fun setPlaybackPitch(pitch: Float) {
        _playbackPitch.value = pitch
        exoPlayer.setPlaybackParameters(PlaybackParameters(_playbackSpeed.value, pitch))
    }

    fun setReplayGainEnabled(enabled: Boolean) {
        _replayGainEnabled.value = enabled
        _currentSong.value?.let { updateVolumeForReplayGain(it) }
    }

    private fun updateVolumeForReplayGain(song: SongEntity) {
        if (_replayGainEnabled.value) {
            scope.launch(Dispatchers.IO) {
                val factor = getReplayGainVolumeAdjustment(song.filePath)
                currentReplayGainFactor = factor
                withContext(Dispatchers.Main) {
                    applyEffectiveVolume()
                }
            }
        } else {
            currentReplayGainFactor = 1.0f
            applyEffectiveVolume()
        }
    }

    private fun triggerCrossfadeFadeIn() {
        val fadeSec = _crossfadeDuration.value
        if (fadeSec <= 0) {
            _currentSong.value?.let { updateVolumeForReplayGain(it) }
            return
        }
        
        scope.launch {
            isFadeInActive = true
            val fadeMs = fadeSec * 1000L
            val targetVol = if (_replayGainEnabled.value) currentReplayGainFactor else 1.0f
            val startTime = System.currentTimeMillis()
            while (System.currentTimeMillis() - startTime < fadeMs) {
                val elapsed = System.currentTimeMillis() - startTime
                val volumeRatio = (elapsed.toFloat() / fadeMs).coerceIn(0f, 1f)
                exoPlayer.volume = (volumeRatio * targetVol * sleepFadeFactor).coerceIn(0f, 1f)
                delay(50)
            }
            exoPlayer.volume = (targetVol * sleepFadeFactor).coerceIn(0f, 1f)
            isFadeInActive = false
        }
    }

    private fun triggerNonGaplessPause() {
        scope.launch {
            try {
                if (exoPlayer.isPlaying) {
                    exoPlayer.pause()
                    delay(280)
                    exoPlayer.play()
                }
            } catch (_: Exception) {}
        }
    }

    private fun getReplayGainVolumeAdjustment(filePath: String): Float {
        try {
            val file = java.io.File(filePath)
            if (!file.exists()) return 1.0f
            
            val headerBytes = ByteArray(16384)
            java.io.FileInputStream(file).use { fis ->
                fis.read(headerBytes)
            }
            val headerString = String(headerBytes, Charsets.UTF_8)
            val matchResult = Regex("replaygain_track_gain[\\s=]*([+-]?\\d+\\.?\\d*)\\s*dB", RegexOption.IGNORE_CASE)
                .find(headerString)
            
            val gainDb = if (matchResult != null) {
                matchResult.groupValues[1].toFloatOrNull()
            } else {
                null
            }
            
            if (gainDb != null) {
                val factor = Math.pow(10.0, (gainDb / 20.0)).toFloat()
                return factor.coerceIn(0.1f, 2.0f)
            }
        } catch (e: Exception) {
            Log.e("PlayerManager", "Error parsing ReplayGain for $filePath", e)
        }
        return 1.0f
    }

    private fun songUri(song: SongEntity): Uri {
        val path = song.filePath
        return when {
            path.startsWith("http://") || path.startsWith("https://") || path.startsWith("content://") || path.startsWith("file://") -> Uri.parse(path)
            path.startsWith("/") && song.id.isNotEmpty() && song.id.all { it.isDigit() } ->
                android.content.ContentUris.withAppendedId(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id.toLong())
            path.startsWith("/") -> Uri.fromFile(java.io.File(path))
            else -> Uri.parse(path)
        }
    }

    private fun showToast(message: String, duration: Int) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Toast.makeText(context, message, duration).show()
        } else {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(context, message, duration).show()
            }
        }
    }

    private fun parseArtworkUri(artUriStr: String?): Uri? {
        if (artUriStr.isNullOrBlank()) return null
        return try {
            if (artUriStr.startsWith("/")) {
                Uri.fromFile(java.io.File(artUriStr))
            } else {
                Uri.parse(artUriStr)
            }
        } catch (e: Exception) {
            null
        }
    }

    fun release() {
        savePlaybackSessionBlocking()
        scope.cancel()
        sessionWriteScope.cancel()
        releaseAudioEffects()
        exoPlayer.release()
    }
}
