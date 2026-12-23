package com.skt.music.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.Log
import android.util.LruCache
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import coil.size.Scale
import com.skt.music.redesign.LYRICS_BUILTIN_LEAD_MS
import com.skt.music.redesign.LiteFlags
import com.skt.music.redesign.LiteThemeColors
import com.skt.music.redesign.LyricLine
import com.skt.music.redesign.LyricsUi
import com.skt.music.redesign.SktSettingsStore
import com.skt.music.redesign.SongUi
import com.skt.music.redesign.binarySearchLyricLine
import com.skt.music.redesign.binarySearchLyricWord
import com.skt.music.MainActivity
import com.skt.music.R
import com.skt.music.data.local.SettingsManager
import com.skt.music.data.local.entity.SongEntity
import com.skt.music.data.repository.AppearanceRepository
import com.skt.music.data.repository.ArtColorMode
import com.skt.music.data.repository.MusicRepository
import com.skt.music.di.ServiceLocator
import com.skt.music.player.PlayerManager
import com.skt.music.ui.theme.AppTheme
import com.skt.music.ui.theme.DefaultAccent
import com.skt.music.ui.theme.getAlbumArtColorForSeed
import com.skt.music.util.extractArtworkDominantColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Single centralized controller responsible for rendering and updating all four home screen widget
 * sizes (4x2 main, 4x1 slim pill, 2x2 square, 4x3 lyrics) via one serialized Channel(CONFLATED) loop.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MusicWidgetUpdater(
    private val context: Context,
    private val playerManager: PlayerManager,
    private val repository: MusicRepository,
    private val settingsManager: SettingsManager,
    private val appearanceRepository: AppearanceRepository
) {
    private enum class WidgetKind { MAIN_42, SLIM_41, SQUARE_22, LYRICS_43 }

    companion object {
        private const val TAG = "MusicWidgetUpdater"
        private const val DEBOUNCE_MS = 300L
        private const val PROGRESS_TICK_MS = 1000L
        private const val WORD_TICK_MS = 500L

        private const val ART_ROUND_PX = 160
        private const val ART_SQUARE_MAX_PX = 640
        private const val CARD_MAX_W_PX = 640
        private const val CARD_MAX_H_PX = 400
        private const val BAR_MAX_W_PX = 420
    }

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val appWidgetManager: AppWidgetManager by lazy {
        AppWidgetManager.getInstance(context)
    }
    private val powerManager: PowerManager? by lazy {
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    private val sktSettingsStore: SktSettingsStore by lazy {
        SktSettingsStore(context)
    }

    private val started = AtomicBoolean(false)
    private val updateChannel = Channel<Unit>(Channel.CONFLATED)
    private val pendingFull = AtomicBoolean(false)
    private val pendingImmediate = AtomicBoolean(false)
    private val writeMutex = Mutex()
    private val initializedWidgetIds = Collections.synchronizedSet(mutableSetOf<Int>())

    private val tickTrigger = MutableStateFlow(0L)
    private val configNightFlow = MutableStateFlow(isNightMode(context.resources.configuration))

    // Cached theme/setting values for rendering
    @Volatile private var currentAppTheme: AppTheme = AppTheme.DARK
    @Volatile private var currentWidgetTheme: WidgetTheme = WidgetTheme.FOLLOW_APP
    @Volatile private var currentAccentColor: ComposeColor = DefaultAccent
    @Volatile private var currentArtworkTintEnabled: Boolean = false
    @Volatile private var currentArtColorMode: ArtColorMode = ArtColorMode.AUTO
    @Volatile private var currentCustomArtColor: ComposeColor = ComposeColor(0xFF5AA9FF)
    @Volatile private var currentIsFavorite: Boolean = false
    @Volatile private var currentSnapshot: WidgetSnapshot = WidgetSnapshot()
    @Volatile private var currentConfigNight: Boolean = isNightMode(context.resources.configuration)
    @Volatile private var currentLyricsWordsEnabled: Boolean = false
    @Volatile private var currentLyricsOffsetMs: Int = 0
    @Volatile private var currentLiteFlags: LiteFlags = try {
        sktSettingsStore.getLiteFlagsSync()
    } catch (_: Exception) {
        LiteFlags()
    }

    // Optimistic state overrides for instant button responsiveness
    @Volatile private var optimisticIsPlaying: Boolean? = null
    @Volatile private var optimisticPlayTimestamp: Long = 0L
    @Volatile private var optimisticFavoriteSongId: String? = null
    @Volatile private var optimisticFavoriteValue: Boolean? = null
    @Volatile private var optimisticFavoriteTimestamp: Long = 0L

    // Cached bitmaps (small LRU caches to avoid recycling active launcher bitmaps while capping RAM)
    private val artBitmapCache = LruCache<String, Bitmap>(8)
    private val bgBitmapCache = LruCache<String, Bitmap>(8)
    private val shadeBitmapCache = LruCache<String, Bitmap>(4)

    // Lyrics & per-widget diff state so unchanged views never re-push
    @Volatile private var currentLyricsSongId: String? = null
    @Volatile private var currentLyrics: LyricsUi? = null
    private var lyricsLoadJob: Job? = null
    private val optionsDebounceJobs = ConcurrentHashMap<Int, Job>()
    private val lastSongIdByWidget = ConcurrentHashMap<Int, String>()
    private val lastIsPlayingByWidget = ConcurrentHashMap<Int, Boolean>()
    private val lastFavByWidget = ConcurrentHashMap<Int, Boolean>()
    private val lastProgressSecondByWidget = ConcurrentHashMap<Int, Long>()
    private val lastDurationSecondByWidget = ConcurrentHashMap<Int, Long>()
    private val lastLyricTextByWidget = ConcurrentHashMap<Int, String>()
    private val lastLyricRenderKeyByWidget = ConcurrentHashMap<Int, String>()
    private val lastNextLineByWidget = ConcurrentHashMap<Int, String>()

    @Volatile private var lastObservedPositionMs: Long = 0L
    @Volatile private var lastObservedPositionTime: Long = 0L
    @Volatile private var lastPushElapsedMs: Long = 0L
    private var lastPersistedPositionMs: Long = -1L
    private var lastPersistedSongId: String? = null
    private var lastPersistedFav: Boolean? = null

    fun start() {
        if (!started.compareAndSet(false, true)) return

        // 1. Single serialized consumer loop with 300 ms debounce / spacing
        scope.launch {
            for (ignored in updateChannel) {
                val immediate = pendingImmediate.getAndSet(false)
                if (!immediate) {
                    delay(DEBOUNCE_MS)
                    updateChannel.tryReceive()
                    pendingImmediate.set(false)
                } else {
                    val sinceLast = SystemClock.elapsedRealtime() - lastPushElapsedMs
                    if (lastPushElapsedMs > 0L && sinceLast < DEBOUNCE_MS) {
                        delay(DEBOUNCE_MS - sinceLast)
                        updateChannel.tryReceive()
                        pendingImmediate.set(false)
                    }
                }
                val isFull = pendingFull.getAndSet(false)
                val pushed = performWidgetUpdate(isFull = isFull)
                if (pushed) {
                    lastPushElapsedMs = SystemClock.elapsedRealtime()
                }
            }
        }

        // 2. Load initial persisted snapshot once
        scope.launch {
            try {
                currentSnapshot = settingsManager.getWidgetSnapshot()
                if (hasWidgets()) {
                    requestUpdate(full = true, immediate = true)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load persisted widget snapshot", e)
            }
        }

        // 3. Collect currentSong + isPlaying + duration
        scope.launch {
            var prevSongId: String? = null
            var prevArtUri: String? = null
            var prevDuration: Long = -1L
            var prevPlaying: Boolean? = null
            var firstEmission = true

            combine(
                playerManager.currentSong,
                playerManager.isPlaying,
                playerManager.duration
            ) { song, playing, dur ->
                Triple(song, playing, dur)
            }.collect { (song, playing, dur) ->
                val songChanged = song?.id != prevSongId || song?.albumArtUri != prevArtUri
                val durationChanged = dur != prevDuration
                val playingChanged = playing != prevPlaying

                prevSongId = song?.id
                prevArtUri = song?.albumArtUri
                prevDuration = dur
                prevPlaying = playing

                if (playingChanged) {
                    optimisticIsPlaying = null
                }
                if (songChanged) {
                    lastLyricTextByWidget.clear()
                    lastLyricRenderKeyByWidget.clear()
                    lastNextLineByWidget.clear()
                    triggerLyricsLoadIfNeeded(song)
                }

                if (!hasWidgets()) return@collect

                if (firstEmission) {
                    firstEmission = false
                    requestUpdate(full = true, immediate = true)
                } else if (songChanged) {
                    requestUpdate(full = true, immediate = false)
                } else if (playingChanged) {
                    requestUpdate(full = false, immediate = true)
                } else if (durationChanged) {
                    requestUpdate(full = false, immediate = false)
                }
            }
        }

        // 4. Collect favorite status of the current song
        scope.launch {
            playerManager.currentSong
                .mapDistinctSongId()
                .flatMapLatest { songId ->
                    if (songId.isNullOrEmpty()) flowOf(false)
                    else repository.isFavorite(songId)
                }
                .distinctUntilChanged()
                .collect { fav ->
                    currentIsFavorite = fav
                    optimisticFavoriteValue = null
                    optimisticFavoriteSongId = null
                    if (hasWidgets()) {
                        requestUpdate(full = false, immediate = false)
                    }
                }
        }

        // 5. Collect seek discontinuities & position jumps
        scope.launch {
            var lastSeekVersion = playerManager.seekVersion.value
            playerManager.seekVersion.collect { version ->
                if (version != lastSeekVersion) {
                    lastSeekVersion = version
                    if (hasWidgets()) {
                        requestUpdate(full = false, immediate = true)
                    }
                }
            }
        }

        scope.launch {
            playerManager.playbackPosition.collect { pos ->
                val now = SystemClock.elapsedRealtime()
                val playing = playerManager.isPlaying.value
                val expectedPos = if (playing && lastObservedPositionTime > 0L) {
                    lastObservedPositionMs + (now - lastObservedPositionTime)
                } else {
                    lastObservedPositionMs
                }
                val isJump = abs(pos - expectedPos) > 1800L
                lastObservedPositionMs = pos
                lastObservedPositionTime = now

                if (isJump && hasWidgets()) {
                    requestUpdate(full = false, immediate = false)
                }
            }
        }

        // 6. Collect theme, accent, artwork-tint, widgetTheme, config night changes
        scope.launch {
            var firstThemeEmission = true
            combine(
                settingsManager.appTheme,
                settingsManager.artworkTint,
                settingsManager.widgetTheme,
                appearanceRepository.accentColor,
                appearanceRepository.artColorMode,
                appearanceRepository.customArtColor,
                configNightFlow
            ) { values ->
                ThemeConfigTuple(
                    appTheme = values[0] as AppTheme,
                    artworkTint = values[1] as Boolean,
                    widgetTheme = values[2] as WidgetTheme,
                    accentColor = values[3] as ComposeColor,
                    artColorMode = values[4] as ArtColorMode,
                    customArtColor = values[5] as ComposeColor,
                    isSystemDark = values[6] as Boolean
                )
            }.distinctUntilChanged().collect { tuple ->
                currentAppTheme = tuple.appTheme
                currentArtworkTintEnabled = tuple.artworkTint
                currentWidgetTheme = tuple.widgetTheme
                currentAccentColor = tuple.accentColor
                currentArtColorMode = tuple.artColorMode
                currentCustomArtColor = tuple.customArtColor
                currentConfigNight = tuple.isSystemDark

                if (firstThemeEmission) {
                    firstThemeEmission = false
                }
                if (hasWidgets()) {
                    requestUpdate(full = true, immediate = false)
                }
            }
        }

        // 6b. Collect "Highlight words in lyrics widget", "Lyrics sync offset", and low-end LiteFlags
        scope.launch {
            sktSettingsStore.flow
                .map { Triple(it.widgetLyricsWords, it.lyricsOffsetMs, it.liteFlags) }
                .distinctUntilChanged()
                .collect { (wordsEnabled, offsetMs, liteFlags) ->
                    val prevLite = currentLiteFlags
                    val liteChanged = prevLite != liteFlags
                    currentLyricsWordsEnabled = wordsEnabled
                    currentLyricsOffsetMs = offsetMs
                    currentLiteFlags = liteFlags
                    if (liteChanged) {
                        bgBitmapCache.evictAll()
                        if (prevLite.hdArt != liteFlags.hdArt) {
                            artBitmapCache.evictAll()
                        }
                    }
                    lastLyricRenderKeyByWidget.clear()
                    if (hasWidgets()) {
                        requestUpdate(full = liteChanged, immediate = liteChanged)
                    }
                }
        }

        // 7. Single shared progress + lyric ticker (1s normally; 500ms only when word highlight ON, widgetFx & wordSync ON & lyrics widget active)
        scope.launch {
            combine(
                playerManager.isPlaying,
                playerManager.currentSong,
                tickTrigger
            ) { playing, song, _ ->
                playing && song != null
            }.collectLatest { active ->
                if (!active) {
                    return@collectLatest
                }
                while (isActive) {
                    val ids = getWidgetIds()
                    if (ids.isEmpty()) {
                        break
                    }
                    val hasLyricsWidget = ids.any { widgetKind(it) == WidgetKind.LYRICS_43 }
                    val wordModeActive = hasLyricsWidget &&
                        currentLiteFlags.widgetFx &&
                        currentLiteFlags.wordSync &&
                        currentLyricsWordsEnabled &&
                        currentLyrics?.wordSynced == true
                    val tickDelay = if (wordModeActive) WORD_TICK_MS else PROGRESS_TICK_MS

                    delay(tickDelay)

                    if (!isInteractive()) {
                        continue
                    }
                    if (playerManager.isPlaying.value && playerManager.currentSong.value != null) {
                        requestUpdate(full = false, immediate = true)
                    }
                }
            }
        }
    }

    fun requestFull() {
        requestUpdate(full = true, immediate = true)
    }

    fun requestUpdate(full: Boolean, immediate: Boolean = false) {
        if (!hasWidgets()) return
        if (full) pendingFull.set(true)
        if (immediate) pendingImmediate.set(true)
        updateChannel.trySend(Unit)
    }

    fun onOptimisticPlayPause(targetIsPlaying: Boolean) {
        optimisticIsPlaying = targetIsPlaying
        optimisticPlayTimestamp = SystemClock.elapsedRealtime()
        requestUpdate(full = false, immediate = true)
    }

    fun onOptimisticFavoriteToggle(songId: String) {
        optimisticFavoriteSongId = songId
        optimisticFavoriteValue = !currentIsFavorite
        optimisticFavoriteTimestamp = SystemClock.elapsedRealtime()
        requestUpdate(full = false, immediate = true)
    }

    fun onScreenOn() {
        val ids = getWidgetIds()
        if (ids.isEmpty()) return
        tickTrigger.value = tickTrigger.value + 1L
        if (playerManager.currentSong.value != null) {
            requestUpdate(full = false, immediate = true)
        }
    }

    fun onConfigurationChanged(newConfig: Configuration) {
        val night = isNightMode(newConfig)
        if (night != configNightFlow.value) {
            currentConfigNight = night
            configNightFlow.value = night
            if (hasWidgets()) {
                requestUpdate(full = true, immediate = true)
            }
        }
    }

    fun onWidgetsAdded() {
        tickTrigger.value = tickTrigger.value + 1L
        triggerLyricsLoadIfNeeded(playerManager.currentSong.value)
        requestUpdate(full = true, immediate = true)
    }

    fun onWidgetOptionsChanged(appWidgetId: Int, onDone: (() -> Unit)? = null) {
        optionsDebounceJobs.remove(appWidgetId)?.cancel()
        val job = scope.launch {
            try {
                delay(250L)
                updateSpecificWidgetsFull(intArrayOf(appWidgetId))
            } finally {
                coroutineContext[Job]?.let { currentJob ->
                    optionsDebounceJobs.remove(appWidgetId, currentJob)
                }
                onDone?.invoke()
            }
        }
        optionsDebounceJobs[appWidgetId] = job
    }

    private fun clearWidgetRenderState(appWidgetId: Int) {
        lastSongIdByWidget.remove(appWidgetId)
        lastIsPlayingByWidget.remove(appWidgetId)
        lastFavByWidget.remove(appWidgetId)
        lastProgressSecondByWidget.remove(appWidgetId)
        lastDurationSecondByWidget.remove(appWidgetId)
        lastLyricTextByWidget.remove(appWidgetId)
        lastLyricRenderKeyByWidget.remove(appWidgetId)
        lastNextLineByWidget.remove(appWidgetId)
    }

    private fun clearAllWidgetRenderStates() {
        lastSongIdByWidget.clear()
        lastIsPlayingByWidget.clear()
        lastFavByWidget.clear()
        lastProgressSecondByWidget.clear()
        lastDurationSecondByWidget.clear()
        lastLyricTextByWidget.clear()
        lastLyricRenderKeyByWidget.clear()
        lastNextLineByWidget.clear()
    }

    fun onWidgetsDeleted(deletedIds: IntArray) {
        for (id in deletedIds) {
            optionsDebounceJobs.remove(id)?.cancel()
            initializedWidgetIds.remove(id)
            clearWidgetRenderState(id)
        }
    }

    fun onAllWidgetsRemovedIfNoneLeft() {
        if (getWidgetIds().isEmpty()) {
            onAllWidgetsRemoved()
        }
    }

    fun onAllWidgetsRemoved() {
        optionsDebounceJobs.values.forEach { it.cancel() }
        optionsDebounceJobs.clear()
        initializedWidgetIds.clear()
        clearAllWidgetRenderStates()
        artBitmapCache.evictAll()
        bgBitmapCache.evictAll()
        shadeBitmapCache.evictAll()
    }

    fun release() {
        lyricsLoadJob?.cancel()
        optionsDebounceJobs.values.forEach { it.cancel() }
        optionsDebounceJobs.clear()
        scope.cancel()
        started.set(false)
        initializedWidgetIds.clear()
        clearAllWidgetRenderStates()
        artBitmapCache.evictAll()
        bgBitmapCache.evictAll()
        shadeBitmapCache.evictAll()
    }

    /** Clears an in-memory demo snapshot and forces all active widgets to refresh immediately. */
    fun clearSnapshotAndRefresh() {
        currentSnapshot = WidgetSnapshot()
        currentLyricsSongId = null
        currentLyrics = null
        clearAllWidgetRenderStates()
        artBitmapCache.evictAll()
        bgBitmapCache.evictAll()
        shadeBitmapCache.evictAll()
        requestUpdate(full = true, immediate = true)
    }

    suspend fun updateSpecificWidgetsFull(widgetIds: IntArray) {
        if (widgetIds.isEmpty()) return
        if (playerManager.currentSong.value == null) {
            try {
                currentSnapshot = settingsManager.getWidgetSnapshot()
            } catch (e: Exception) {
                Log.e(TAG, "Error loading snapshot on updateSpecificWidgetsFull", e)
            }
        } else {
            triggerLyricsLoadIfNeeded(playerManager.currentSong.value)
        }
        writeMutex.withLock {
            performWidgetUpdateInternal(widgetIds, forceFullIds = widgetIds.toSet())
        }
    }

    private fun triggerLyricsLoadIfNeeded(song: SongEntity?) {
        val ids = getWidgetIds()
        if (ids.none { widgetKind(it) == WidgetKind.LYRICS_43 }) return
        if (song == null) {
            lyricsLoadJob?.cancel()
            currentLyricsSongId = null
            currentLyrics = null
            return
        }
        if (song.id == currentLyricsSongId && currentLyrics != null) return

        // Reuse the player bridge's already-loaded lyrics immediately if available
        val songUiId = ServiceLocator.songUiId(song.id)
        val bridgeLyrics = runCatching {
            val state = ServiceLocator.providePlayerBridge(context).state.value
            if (state.song?.id == songUiId) state.lyrics else null
        }.getOrNull()
        if (bridgeLyrics != null) {
            currentLyricsSongId = song.id
            currentLyrics = bridgeLyrics
            lastLyricRenderKeyByWidget.clear()
            lastNextLineByWidget.clear()
            requestUpdate(full = false, immediate = false)
            return
        }

        lyricsLoadJob?.cancel()
        currentLyricsSongId = song.id
        currentLyrics = null
        lyricsLoadJob = scope.launch(Dispatchers.IO) {
            try {
                val songUi = SongUi(
                    id = songUiId,
                    title = song.title,
                    artist = song.artist,
                    album = song.album,
                    durationMs = song.duration,
                    artUri = song.albumArtUri,
                    path = song.filePath,
                    isFavorite = currentIsFavorite,
                    hasEmbeddedArt = !song.albumArtUri.isNullOrBlank(),
                    dateAdded = song.dateAdded,
                    trackNumber = song.trackNumber,
                    genre = song.genre ?: "Unknown",
                    year = song.year
                )
                val loaded = ServiceLocator.provideLyricsLoader(context).load(songUi)
                if (currentLyricsSongId == song.id) {
                    currentLyrics = loaded
                    lastLyricRenderKeyByWidget.clear()
                    lastNextLineByWidget.clear()
                    if (hasWidgets()) requestUpdate(full = false, immediate = false)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Widget lyrics load failed: ${e.message}")
            }
        }
    }

    private suspend fun performWidgetUpdate(isFull: Boolean): Boolean {
        val widgetIds = getWidgetIds()
        if (widgetIds.isEmpty()) {
            initializedWidgetIds.clear()
            clearAllWidgetRenderStates()
            return false
        }
        return writeMutex.withLock {
            val forceFullIds = if (isFull) {
                widgetIds.toSet()
            } else {
                widgetIds.filter { it !in initializedWidgetIds }.toSet()
            }
            performWidgetUpdateInternal(widgetIds, forceFullIds)
        }
    }

    private fun computeExtrapolatedPositionMs(song: SongEntity?, fallbackPosMs: Long): Long {
        if (song == null) return fallbackPosMs.coerceAtLeast(0L)
        val observedPos = lastObservedPositionMs
        val observedAt = lastObservedPositionTime
        val speed = playerManager.playbackSpeed.value.coerceAtLeast(0.1f)
        if (playerManager.isPlaying.value && observedAt > 0L) {
            val elapsed = (SystemClock.elapsedRealtime() - observedAt).coerceIn(0L, 2500L)
            val extrapolated = (observedPos + (elapsed * speed).toLong()).coerceAtLeast(0L)
            if (abs(extrapolated - fallbackPosMs) <= 450L) {
                return extrapolated
            }
        }
        return fallbackPosMs.coerceAtLeast(0L)
    }

    private suspend fun performWidgetUpdateInternal(
        widgetIds: IntArray,
        forceFullIds: Set<Int>
    ): Boolean {
        if (widgetIds.isEmpty()) return false

        val song = playerManager.currentSong.value
        val now = SystemClock.elapsedRealtime()

        val effectivePlaying = if (song != null) {
            val optPlay = optimisticIsPlaying
            if (optPlay != null && (now - optimisticPlayTimestamp) < 2000L) {
                optPlay
            } else {
                playerManager.isPlaying.value
            }
        } else {
            false
        }

        val livePositionMs = if (song != null) {
            playerManager.queryCurrentPositionMs()
        } else {
            currentSnapshot.lastPositionMs
        }
        val extrapolatedPosMs = computeExtrapolatedPositionMs(song, livePositionMs)
        val lyricClockPosMs = (extrapolatedPosMs + LYRICS_BUILTIN_LEAD_MS + currentLyricsOffsetMs.toLong()).coerceAtLeast(0L)

        val effectiveFavorite = if (song != null) {
            val optFav = optimisticFavoriteValue
            if (optFav != null && optimisticFavoriteSongId == song.id && (now - optimisticFavoriteTimestamp) < 2500L) {
                optFav
            } else {
                currentIsFavorite
            }
        } else {
            currentSnapshot.isFavorite
        }

        val effectiveDuration = if (song != null) {
            playerManager.duration.value.takeIf { it > 0L } ?: song.duration.coerceAtLeast(0L)
        } else {
            currentSnapshot.durationMs
        }

        if (song != null) {
            maybePersistSnapshot(song, effectiveDuration, effectiveFavorite, livePositionMs, effectivePlaying)
        }

        val resolved = resolveWidgetColorsAndTint(song)
        val colors = resolved.first
        val artworkTint = resolved.second

        val activeSongId = song?.id ?: currentSnapshot.songId
        val activeTitle = song?.title ?: currentSnapshot.title
        val activeArtUri = song?.albumArtUri ?: currentSnapshot.artUri.takeIf { it.isNotBlank() }

        val displayTitle: String
        val displayArtist: String
        when {
            song != null -> {
                displayTitle = song.title.ifBlank { "Unknown Track" }
                displayArtist = song.artist.ifBlank { "Unknown Artist" }
            }
            currentSnapshot.hasSnapshot -> {
                displayTitle = currentSnapshot.title
                displayArtist = currentSnapshot.artist.ifBlank { "Tap to play" }
            }
            else -> {
                displayTitle = "OG Music Player"
                displayArtist = "Tap to play"
            }
        }

        // If 4x3 widget is present and lyrics not yet loaded for current song, kick it off
        if (song != null && currentLyricsSongId != song.id && widgetIds.any { widgetKind(it) == WidgetKind.LYRICS_43 }) {
            triggerLyricsLoadIfNeeded(song)
        }

        val effectiveFullIds = HashSet<Int>(forceFullIds)
        for (id in widgetIds) {
            if (lastSongIdByWidget[id] != activeSongId) {
                effectiveFullIds.add(id)
            }
        }

        val fullIds = widgetIds.filter { it in effectiveFullIds }
        val partialIds = widgetIds.filter { it !in effectiveFullIds }
        var pushedAny = false

        for (appWidgetId in fullIds) {
            val kind = widgetKind(appWidgetId)
            try {
                val dimsDp = getWidgetSizeDp(appWidgetId)
                val views = buildFullRemoteViews(
                    appWidgetId = appWidgetId,
                    kind = kind,
                    dimsDp = dimsDp,
                    song = song,
                    activeSongId = activeSongId,
                    activeTitle = activeTitle,
                    activeArtUri = activeArtUri,
                    displayTitle = displayTitle,
                    displayArtist = displayArtist,
                    isPlaying = effectivePlaying,
                    isFavorite = effectiveFavorite,
                    positionMs = livePositionMs,
                    lyricClockPosMs = lyricClockPosMs,
                    durationMs = effectiveDuration,
                    colors = colors,
                    artworkTint = artworkTint
                )
                appWidgetManager.updateAppWidget(appWidgetId, views)
                initializedWidgetIds.add(appWidgetId)
                pushedAny = true
            } catch (e: Exception) {
                Log.e("SktWidget", "Full widget render failed for id=$appWidgetId (kind=$kind)", e)
                applyFallbackWidget(appWidgetId)
                pushedAny = true
            }
        }

        for (appWidgetId in partialIds) {
            val kind = widgetKind(appWidgetId)
            try {
                val dimsDp = getWidgetSizeDp(appWidgetId)
                val views = buildPartialRemoteViews(
                    appWidgetId = appWidgetId,
                    kind = kind,
                    dimsDp = dimsDp,
                    displayTitle = displayTitle,
                    isPlaying = effectivePlaying,
                    isFavorite = effectiveFavorite,
                    positionMs = livePositionMs,
                    lyricClockPosMs = lyricClockPosMs,
                    durationMs = effectiveDuration,
                    colors = colors
                )
                if (views != null) {
                    appWidgetManager.partiallyUpdateAppWidget(appWidgetId, views)
                    pushedAny = true
                }
            } catch (e: Exception) {
                Log.e("SktWidget", "Partial widget render failed for id=$appWidgetId (kind=$kind)", e)
                applyFallbackWidget(appWidgetId)
                pushedAny = true
            }
        }
        return pushedAny
    }

    private fun applyFallbackWidget(appWidgetId: Int) {
        try {
            val fallback = RemoteViews(context.packageName, R.layout.widget_music_fallback)
            fallback.setOnClickPendingIntent(R.id.w_root, createOpenAppPendingIntent(openLyrics = false))
            appWidgetManager.updateAppWidget(appWidgetId, fallback)
        } catch (inner: Exception) {
            Log.e("SktWidget", "Fallback widget update also failed for id=$appWidgetId", inner)
        }
    }

    private suspend fun buildFullRemoteViews(
        appWidgetId: Int,
        kind: WidgetKind,
        dimsDp: Pair<Int, Int>,
        song: SongEntity?,
        activeSongId: String,
        activeTitle: String,
        activeArtUri: String?,
        displayTitle: String,
        displayArtist: String,
        isPlaying: Boolean,
        isFavorite: Boolean,
        positionMs: Long,
        lyricClockPosMs: Long,
        durationMs: Long,
        colors: WidgetColors,
        artworkTint: ComposeColor?
    ): RemoteViews {
        val layoutId = when (kind) {
            WidgetKind.MAIN_42 -> R.layout.widget_music
            WidgetKind.SLIM_41 -> R.layout.widget_music_slim
            WidgetKind.SQUARE_22 -> R.layout.widget_music_square
            WidgetKind.LYRICS_43 -> R.layout.widget_music_lyrics
        }
        val views = RemoteViews(context.packageName, layoutId)
        val hasLoadedSong = song != null

        if (lastSongIdByWidget[appWidgetId] != activeSongId) {
            clearWidgetRenderState(appWidgetId)
            lastSongIdByWidget[appWidgetId] = activeSongId
        }

        val safeDuration = durationMs.coerceAtLeast(0L)
        val safePosition = positionMs.coerceIn(0L, if (safeDuration > 0L) safeDuration else Long.MAX_VALUE)
        val fraction = if (safeDuration > 0L) (safePosition.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f) else 0f

        lastIsPlayingByWidget[appWidgetId] = isPlaying
        lastFavByWidget[appWidgetId] = isFavorite
        lastProgressSecondByWidget[appWidgetId] = safePosition / 1000L
        lastDurationSecondByWidget[appWidgetId] = safeDuration / 1000L

        val openPlayerIntent = createOpenAppPendingIntent(openLyrics = false)
        views.setOnClickPendingIntent(R.id.w_root, openPlayerIntent)
        views.setOnClickPendingIntent(R.id.w_art, openPlayerIntent)
        views.setOnClickPendingIntent(R.id.w_title, openPlayerIntent)

        when (kind) {
            WidgetKind.MAIN_42 -> {
                val bg = getOrCreateCardBackground(
                    songId = activeSongId,
                    widthDp = dimsDp.first,
                    heightDp = dimsDp.second,
                    colors = colors,
                    artworkTint = artworkTint
                )
                views.setImageViewBitmap(R.id.w_bg, bg)

                val heightDp = dimsDp.second
                val showTimeRow = heightDp >= 160
                val showProgress = heightDp >= 132
                val artCornerRatio = if (showTimeRow) 8f / 64f else 8f / 40f
                val art = loadOrCreateArtBitmap(
                    songId = activeSongId,
                    title = activeTitle,
                    artUri = activeArtUri,
                    widthPx = ART_ROUND_PX,
                    heightPx = ART_ROUND_PX,
                    circle = false,
                    radiusPx = ART_ROUND_PX * artCornerRatio
                )
                if (showTimeRow) {
                    views.setViewVisibility(R.id.w_art, View.VISIBLE)
                    views.setViewVisibility(R.id.w_art_small, View.GONE)
                    views.setImageViewBitmap(R.id.w_art, art)
                } else {
                    views.setViewVisibility(R.id.w_art, View.GONE)
                    views.setViewVisibility(R.id.w_art_small, View.VISIBLE)
                    views.setImageViewBitmap(R.id.w_art_small, art)
                    views.setOnClickPendingIntent(R.id.w_art_small, openPlayerIntent)
                }

                views.setTextViewText(R.id.w_title, displayTitle)
                views.setTextColor(R.id.w_title, colors.textArgb)
                views.setTextViewText(R.id.w_artist, displayArtist)
                views.setTextColor(R.id.w_artist, colors.mutedArgb)

                applyFavoriteStar(views, isFavorite, colors)
                views.setOnClickPendingIntent(
                    R.id.w_fav,
                    createButtonPendingIntent(104, WidgetActionReceiver.ACTION_TOGGLE_FAVOURITE, hasLoadedSong)
                )

                views.setViewVisibility(R.id.w_progress, if (showProgress) View.VISIBLE else View.GONE)
                if (showProgress) {
                    val barW = dpToPx((dimsDp.first - 28).coerceAtLeast(120)).coerceAtMost(BAR_MAX_W_PX)
                    val barH = dpToPx(6).coerceIn(6, 22)
                    views.setImageViewBitmap(R.id.w_progress, createProgressBarBitmap(barW, barH, fraction, colors))
                }

                views.setViewVisibility(R.id.w_time_row, if (showTimeRow) View.VISIBLE else View.GONE)
                if (showTimeRow) {
                    views.setTextViewText(R.id.w_time_now, formatDuration(safePosition))
                    views.setTextColor(R.id.w_time_now, colors.mutedArgb)
                    views.setTextViewText(R.id.w_time_total, formatDuration(safeDuration))
                    views.setTextColor(R.id.w_time_total, colors.mutedArgb)
                }

                applyThreeBlockControls(views, isPlaying, hasLoadedSong, colors)
            }

            WidgetKind.SLIM_41 -> {
                val bg = getOrCreateCardBackground(
                    songId = activeSongId,
                    widthDp = dimsDp.first,
                    heightDp = dimsDp.second,
                    colors = colors,
                    artworkTint = artworkTint
                )
                views.setImageViewBitmap(R.id.w_bg, bg)

                val barW = dpToPx((dimsDp.first - 28).coerceAtLeast(100)).coerceAtMost(BAR_MAX_W_PX)
                val barH = dpToPx(2).coerceIn(2, 8)
                views.setImageViewBitmap(
                    R.id.w_progress,
                    createProgressBarBitmap(barW, barH, fraction, colors, squareEnded = true)
                )

                val art = loadOrCreateArtBitmap(
                    songId = activeSongId,
                    title = activeTitle,
                    artUri = activeArtUri,
                    widthPx = ART_ROUND_PX,
                    heightPx = ART_ROUND_PX,
                    circle = false,
                    radiusPx = ART_ROUND_PX * (8f / 44f)
                )
                views.setImageViewBitmap(R.id.w_art, art)

                views.setTextViewText(R.id.w_title, displayTitle)
                views.setTextColor(R.id.w_title, colors.textArgb)
                views.setTextViewText(R.id.w_artist, displayArtist)
                views.setTextColor(R.id.w_artist, colors.mutedArgb)

                applyImageTint(views, R.id.w_divider, colors.borderArgb)

                views.setImageViewResource(R.id.w_play, if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)
                applyImageTint(views, R.id.w_play, colors.textArgb)
                applyImageTint(views, R.id.w_next, colors.textArgb)

                views.setOnClickPendingIntent(
                    R.id.w_play,
                    createButtonPendingIntent(102, WidgetActionReceiver.ACTION_PLAY_PAUSE, hasLoadedSong)
                )
                views.setOnClickPendingIntent(
                    R.id.w_next,
                    createButtonPendingIntent(103, WidgetActionReceiver.ACTION_NEXT, hasLoadedSong)
                )
            }

            WidgetKind.SQUARE_22 -> {
                val rawW = dpToPx(dimsDp.first.coerceAtLeast(110)).toFloat()
                val rawH = dpToPx(dimsDp.second.coerceAtLeast(110)).toFloat()
                val capScale = min(1f, min(ART_SQUARE_MAX_PX / rawW, ART_SQUARE_MAX_PX / rawH))
                val targetW = (rawW * capScale).roundToInt().coerceIn(110, ART_SQUARE_MAX_PX)
                val targetH = (rawH * capScale).roundToInt().coerceIn(110, ART_SQUARE_MAX_PX)
                val cornerPx = (dpToPx(12).toFloat() * capScale).coerceAtMost(min(targetW, targetH) / 2f)
                val themeKey = "${currentWidgetTheme.key}|${currentAppTheme.name}|$currentConfigNight"

                val art = loadOrCreateArtBitmap(
                    songId = activeSongId,
                    title = activeTitle,
                    artUri = activeArtUri,
                    widthPx = targetW,
                    heightPx = targetH,
                    circle = false,
                    radiusPx = cornerPx,
                    themeKey = themeKey
                )
                views.setImageViewBitmap(R.id.w_art, art)

                val shade = getOrCreateShadeBitmap(targetW, targetH, cornerPx, colors)
                views.setImageViewBitmap(R.id.w_shade, shade)

                views.setTextViewText(R.id.w_title, displayTitle)
                views.setTextColor(R.id.w_title, colors.textArgb)
                views.setTextViewText(R.id.w_artist, displayArtist)
                views.setTextColor(R.id.w_artist, colors.mutedArgb)

                applyImageTint(views, R.id.w_play_bg, colors.progressArgb)
                views.setImageViewResource(R.id.w_play, if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)
                applyImageTint(views, R.id.w_play, colors.onProgressArgb)

                views.setOnClickPendingIntent(
                    R.id.w_play_box,
                    createButtonPendingIntent(102, WidgetActionReceiver.ACTION_PLAY_PAUSE, hasLoadedSong)
                )
            }

            WidgetKind.LYRICS_43 -> {
                val bg = getOrCreateCardBackground(
                    songId = activeSongId,
                    widthDp = dimsDp.first,
                    heightDp = dimsDp.second,
                    colors = colors,
                    artworkTint = artworkTint
                )
                views.setImageViewBitmap(R.id.w_bg, bg)

                val art = loadOrCreateArtBitmap(
                    songId = activeSongId,
                    title = activeTitle,
                    artUri = activeArtUri,
                    widthPx = ART_ROUND_PX,
                    heightPx = ART_ROUND_PX,
                    circle = false,
                    radiusPx = ART_ROUND_PX * (8f / 44f)
                )
                views.setImageViewBitmap(R.id.w_art, art)

                views.setTextViewText(R.id.w_title, displayTitle)
                views.setTextColor(R.id.w_title, colors.textArgb)
                views.setTextViewText(R.id.w_artist, displayArtist)
                views.setTextColor(R.id.w_artist, colors.mutedArgb)

                applyFavoriteStar(views, isFavorite, colors)
                views.setOnClickPendingIntent(
                    R.id.w_fav,
                    createButtonPendingIntent(104, WidgetActionReceiver.ACTION_TOGGLE_FAVOURITE, hasLoadedSong)
                )

                val showProgress = dimsDp.second >= 172
                val showNextLine = dimsDp.second >= 205
                views.setViewVisibility(R.id.w_progress, if (showProgress) View.VISIBLE else View.GONE)
                if (showProgress) {
                    val barW = dpToPx((dimsDp.first - 28).coerceAtLeast(120)).coerceAtMost(BAR_MAX_W_PX)
                    val barH = dpToPx(6).coerceIn(6, 22)
                    views.setImageViewBitmap(R.id.w_progress, createProgressBarBitmap(barW, barH, fraction, colors))
                }

                // Set next-line visibility ONLY on full update; partial updates only change text so nothing blinks.
                views.setViewVisibility(R.id.w_lyric_next, if (showNextLine) View.VISIBLE else View.GONE)
                applyLyricsToViews(
                    appWidgetId = appWidgetId,
                    views = views,
                    displayTitle = displayTitle,
                    lyricClockPosMs = lyricClockPosMs,
                    colors = colors,
                    showNextLine = showNextLine,
                    isFullUpdate = true
                )

                val openLyricsIntent = createOpenAppPendingIntent(openLyrics = true)
                views.setOnClickPendingIntent(R.id.w_lyric_area, openLyricsIntent)

                applyThreeBlockControls(views, isPlaying, hasLoadedSong, colors)
            }
        }

        return views
    }

    /**
     * Builds a minimal [RemoteViews] containing ONLY the views that changed since the last push
     * for [appWidgetId]. Returns null if nothing changed so the IPC call is skipped completely.
     */
    private fun buildPartialRemoteViews(
        appWidgetId: Int,
        kind: WidgetKind,
        dimsDp: Pair<Int, Int>,
        displayTitle: String,
        isPlaying: Boolean,
        isFavorite: Boolean,
        positionMs: Long,
        lyricClockPosMs: Long,
        durationMs: Long,
        colors: WidgetColors
    ): RemoteViews? {
        val layoutId = when (kind) {
            WidgetKind.MAIN_42 -> R.layout.widget_music
            WidgetKind.SLIM_41 -> R.layout.widget_music_slim
            WidgetKind.SQUARE_22 -> R.layout.widget_music_square
            WidgetKind.LYRICS_43 -> R.layout.widget_music_lyrics
        }
        val views = RemoteViews(context.packageName, layoutId)
        var changed = false

        if (lastIsPlayingByWidget[appWidgetId] != isPlaying) {
            val playIcon = if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
            views.setImageViewResource(R.id.w_play, playIcon)
            if (kind == WidgetKind.SQUARE_22) {
                applyImageTint(views, R.id.w_play, colors.onProgressArgb)
            } else {
                applyImageTint(views, R.id.w_play, colors.textArgb)
            }
            lastIsPlayingByWidget[appWidgetId] = isPlaying
            changed = true
        }

        val safeDuration = durationMs.coerceAtLeast(0L)
        val safePosition = positionMs.coerceIn(0L, if (safeDuration > 0L) safeDuration else Long.MAX_VALUE)
        val progressSecond = safePosition / 1000L
        val durationSecond = safeDuration / 1000L
        val progressChanged = lastProgressSecondByWidget[appWidgetId] != progressSecond ||
            lastDurationSecondByWidget[appWidgetId] != durationSecond

        val fraction = if (safeDuration > 0L) {
            (safePosition.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

        when (kind) {
            WidgetKind.MAIN_42 -> {
                if (progressChanged) {
                    if (dimsDp.second >= 132) {
                        val barW = dpToPx((dimsDp.first - 28).coerceAtLeast(120)).coerceAtMost(BAR_MAX_W_PX)
                        val barH = dpToPx(6).coerceIn(6, 22)
                        views.setImageViewBitmap(R.id.w_progress, createProgressBarBitmap(barW, barH, fraction, colors))
                    }
                    if (dimsDp.second >= 160) {
                        views.setTextViewText(R.id.w_time_now, formatDuration(safePosition))
                        views.setTextViewText(R.id.w_time_total, formatDuration(safeDuration))
                    }
                    lastProgressSecondByWidget[appWidgetId] = progressSecond
                    lastDurationSecondByWidget[appWidgetId] = durationSecond
                    changed = true
                }
                if (lastFavByWidget[appWidgetId] != isFavorite) {
                    applyFavoriteStar(views, isFavorite, colors)
                    lastFavByWidget[appWidgetId] = isFavorite
                    changed = true
                }
            }

            WidgetKind.SLIM_41 -> {
                if (progressChanged) {
                    val barW = dpToPx((dimsDp.first - 28).coerceAtLeast(100)).coerceAtMost(BAR_MAX_W_PX)
                    val barH = dpToPx(2).coerceIn(2, 8)
                    views.setImageViewBitmap(
                        R.id.w_progress,
                        createProgressBarBitmap(barW, barH, fraction, colors, squareEnded = true)
                    )
                    lastProgressSecondByWidget[appWidgetId] = progressSecond
                    lastDurationSecondByWidget[appWidgetId] = durationSecond
                    changed = true
                }
            }

            WidgetKind.SQUARE_22 -> {
                // Only play/pause icon changes on partial tick
            }

            WidgetKind.LYRICS_43 -> {
                val showProgress = dimsDp.second >= 172
                val showNextLine = dimsDp.second >= 205
                if (progressChanged) {
                    lastProgressSecondByWidget[appWidgetId] = progressSecond
                    lastDurationSecondByWidget[appWidgetId] = durationSecond
                    if (showProgress) {
                        val barW = dpToPx((dimsDp.first - 28).coerceAtLeast(120)).coerceAtMost(BAR_MAX_W_PX)
                        val barH = dpToPx(6).coerceIn(6, 22)
                        views.setImageViewBitmap(R.id.w_progress, createProgressBarBitmap(barW, barH, fraction, colors))
                        changed = true
                    }
                }
                if (lastFavByWidget[appWidgetId] != isFavorite) {
                    applyFavoriteStar(views, isFavorite, colors)
                    lastFavByWidget[appWidgetId] = isFavorite
                    changed = true
                }
                if (applyLyricsToViews(
                        appWidgetId = appWidgetId,
                        views = views,
                        displayTitle = displayTitle,
                        lyricClockPosMs = lyricClockPosMs,
                        colors = colors,
                        showNextLine = showNextLine,
                        isFullUpdate = false
                    )
                ) {
                    changed = true
                }
            }
        }

        return if (changed) views else null
    }

    private fun applyFavoriteStar(views: RemoteViews, isFavorite: Boolean, colors: WidgetColors) {
        views.setImageViewResource(
            R.id.w_fav,
            if (isFavorite) R.drawable.ic_widget_star_filled else R.drawable.ic_widget_star_outline
        )
        applyImageTint(views, R.id.w_fav, if (isFavorite) colors.progressArgb else colors.mutedArgb)
    }

    private fun applyThreeBlockControls(
        views: RemoteViews,
        isPlaying: Boolean,
        hasLoadedSong: Boolean,
        colors: WidgetColors
    ) {
        val sideBlock = ColorUtils.setAlphaComponent(colors.textArgb, (0.09f * 255f).toInt())
        val midBlock = ColorUtils.setAlphaComponent(colors.textArgb, (0.17f * 255f).toInt())

        applyImageTint(views, R.id.w_prev_bg, sideBlock)
        applyImageTint(views, R.id.w_play_bg, midBlock)
        applyImageTint(views, R.id.w_next_bg, sideBlock)

        applyImageTint(views, R.id.w_prev, colors.textArgb)
        views.setImageViewResource(R.id.w_play, if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)
        applyImageTint(views, R.id.w_play, colors.textArgb)
        applyImageTint(views, R.id.w_next, colors.textArgb)

        views.setOnClickPendingIntent(
            R.id.w_prev_box,
            createButtonPendingIntent(101, WidgetActionReceiver.ACTION_PREVIOUS, hasLoadedSong)
        )
        views.setOnClickPendingIntent(
            R.id.w_play_box,
            createButtonPendingIntent(102, WidgetActionReceiver.ACTION_PLAY_PAUSE, hasLoadedSong)
        )
        views.setOnClickPendingIntent(
            R.id.w_next_box,
            createButtonPendingIntent(103, WidgetActionReceiver.ACTION_NEXT, hasLoadedSong)
        )
    }

    /**
     * Populates the steady lyric TextView ([R.id.w_lyric_0]) and optional next line ([R.id.w_lyric_next]).
     * Never publishes an empty string and never toggles visibility/alpha on partial updates:
     * when lyrics are unloaded, missing, before the first timestamp, or in a blank gap,
     * keeps [lastLyricTextByWidget] (or [displayTitle] until the first real line arrives).
     *
     * Returns true if any lyric text changed.
     */
    private fun applyLyricsToViews(
        appWidgetId: Int,
        views: RemoteViews,
        displayTitle: String,
        lyricClockPosMs: Long,
        colors: WidgetColors,
        showNextLine: Boolean,
        isFullUpdate: Boolean
    ): Boolean {
        val syncedLines = currentLyrics?.lines.orEmpty().filter { it.startMs >= 0L }
        val curIdx = if (syncedLines.isEmpty()) -1 else binarySearchLyricLine(syncedLines, lyricClockPosMs)
        val curLine = syncedLines.getOrNull(curIdx)
        val rawLineText = curLine?.text?.trim().orEmpty()

        // During unloaded/gap/pre-first states on partial updates, keep the existing steady lyric untouched.
        if (!isFullUpdate && rawLineText.isEmpty() && lastLyricRenderKeyByWidget.containsKey(appWidgetId)) {
            return false
        }

        val fallbackText = lastLyricTextByWidget[appWidgetId]?.takeIf { it.isNotBlank() }
            ?: displayTitle.ifBlank { "OG Music Player" }

        val plainText: String
        val wordMode: Boolean
        val activeWordIdx: Int
        val displayText: CharSequence
        val nextText: String

        if (rawLineText.isNotEmpty() && curLine != null) {
            lastLyricTextByWidget[appWidgetId] = rawLineText
            plainText = rawLineText
            wordMode = currentLiteFlags.widgetFx &&
                currentLiteFlags.wordSync &&
                currentLyricsWordsEnabled &&
                currentLyrics?.wordSynced == true &&
                curLine.words.isNotEmpty()
            activeWordIdx = if (wordMode) {
                binarySearchLyricWord(curLine.words, lyricClockPosMs)
            } else {
                -1
            }
            displayText = if (wordMode) {
                buildWordHighlightSpan(curLine, activeWordIdx, colors.textArgb, colors.mutedArgb)
            } else {
                rawLineText
            }
            nextText = syncedLines.drop(curIdx + 1)
                .firstOrNull { it.text.isNotBlank() }
                ?.text?.trim()
                .orEmpty()
        } else {
            plainText = fallbackText
            wordMode = false
            activeWordIdx = -1
            displayText = fallbackText
            nextText = if (lastLyricTextByWidget[appWidgetId].isNullOrBlank()) {
                syncedLines.firstOrNull { it.text.isNotBlank() }?.text?.trim().orEmpty()
            } else {
                lastNextLineByWidget[appWidgetId].orEmpty()
            }
        }

        val renderKey = "$plainText|$activeWordIdx|$wordMode|${colors.textArgb}|${colors.mutedArgb}"

        if (isFullUpdate) {
            views.setTextViewText(R.id.w_lyric_0, displayText)
            views.setTextColor(R.id.w_lyric_0, colors.textArgb)
            lastLyricRenderKeyByWidget[appWidgetId] = renderKey
            if (showNextLine) {
                views.setTextViewText(R.id.w_lyric_next, nextText)
                views.setTextColor(R.id.w_lyric_next, colors.mutedArgb)
                lastNextLineByWidget[appWidgetId] = nextText
            } else {
                lastNextLineByWidget.remove(appWidgetId)
            }
            return true
        }

        var changed = false
        if (lastLyricRenderKeyByWidget[appWidgetId] != renderKey) {
            views.setTextViewText(R.id.w_lyric_0, displayText)
            lastLyricRenderKeyByWidget[appWidgetId] = renderKey
            changed = true
        }
        if (showNextLine && lastNextLineByWidget[appWidgetId] != nextText) {
            views.setTextViewText(R.id.w_lyric_next, nextText)
            lastNextLineByWidget[appWidgetId] = nextText
            changed = true
        }
        return changed
    }

    private fun buildWordHighlightSpan(
        line: LyricLine,
        activeWordIdx: Int,
        activeColor: Int,
        mutedColor: Int
    ): CharSequence {
        val sb = StringBuilder()
        val ranges = ArrayList<IntRange>(line.words.size)
        for (i in line.words.indices) {
            val token = line.words[i].text
            if (i > 0 && sb.isNotEmpty() && !sb.last().isWhitespace() && !token.startsWith(" ")) {
                sb.append(' ')
            }
            val start = sb.length
            sb.append(token)
            ranges.add(start until sb.length)
        }
        val text = sb.toString()
        if (text.isEmpty()) return line.text.trim()
        val span = SpannableString(text)
        span.setSpan(ForegroundColorSpan(mutedColor), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (activeWordIdx >= 0) {
            val endPos = ranges.getOrNull(activeWordIdx)?.last?.plus(1)?.coerceAtMost(text.length) ?: 0
            if (endPos > 0) {
                span.setSpan(ForegroundColorSpan(activeColor), 0, endPos, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return span
    }

    private fun getOrCreateCardBackground(
        songId: String,
        widthDp: Int,
        heightDp: Int,
        colors: WidgetColors,
        artworkTint: ComposeColor?
    ): Bitmap {
        val rawW = dpToPx(widthDp.coerceAtLeast(100)).toFloat()
        val rawH = dpToPx(heightDp.coerceAtLeast(48)).toFloat()
        val capScale = min(1f, min(CARD_MAX_W_PX / rawW, CARD_MAX_H_PX / rawH))
        val w = (rawW * capScale).roundToInt().coerceIn(160, CARD_MAX_W_PX)
        val h = (rawH * capScale).roundToInt().coerceIn(64, CARD_MAX_H_PX)
        val tintRgb = artworkTint?.toArgb() ?: 0
        val key = "$songId|${currentWidgetTheme.key}|${currentAppTheme.name}|$w|$h|$currentConfigNight|$tintRgb|${colors.cardArgbWithAlpha}|fx=${currentLiteFlags.widgetFx}|at=${currentLiteFlags.artTheme}"
        bgBitmapCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val borderPx = (dpToPx(1).toFloat() * capScale).coerceAtLeast(1f)
        val rect = RectF(borderPx / 2f, borderPx / 2f, w - borderPx / 2f, h - borderPx / 2f)
        val radius = (dpToPx(12).toFloat() * capScale).coerceAtMost(min(w, h) / 2f)

        // Base fill
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.cardArgbWithAlpha
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(rect, radius, radius, fillPaint)

        if (currentLiteFlags.widgetFx) {
            // Diagonal 135-degree tint gradient (skipped for LIGHT / AMOLED -> subtle 0.03 white sheen)
            val skipTintGradient = currentWidgetTheme == WidgetTheme.LIGHT ||
                currentWidgetTheme == WidgetTheme.AMOLED ||
                (currentWidgetTheme == WidgetTheme.FOLLOW_APP &&
                    (currentAppTheme == AppTheme.LIGHT || currentAppTheme == AppTheme.AMOLED ||
                        (currentAppTheme == AppTheme.SYSTEM && !currentConfigNight)))

            val startColor = if (skipTintGradient || artworkTint == null) {
                ColorUtils.setAlphaComponent(Color.WHITE, (0.03f * 255f).toInt())
            } else {
                ColorUtils.setAlphaComponent(artworkTint.toArgb(), (0.80f * 255f).toInt())
            }

            val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f,
                    w * 0.70f, h * 0.70f,
                    startColor,
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(rect, radius, radius, gradPaint)
        }

        // 1dp border
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.borderArgb
            style = Paint.Style.STROKE
            strokeWidth = borderPx
        }
        canvas.drawRoundRect(rect, radius, radius, borderPaint)

        bgBitmapCache.put(key, bmp)
        return bmp
    }

    private fun getOrCreateShadeBitmap(
        targetW: Int,
        targetH: Int,
        radiusPx: Float,
        colors: WidgetColors
    ): Bitmap {
        val shadeScale = min(1f, 220f / max(targetW, targetH).coerceAtLeast(1).toFloat())
        val w = (targetW * shadeScale).roundToInt().coerceAtLeast(64)
        val h = (targetH * shadeScale).roundToInt().coerceAtLeast(64)
        val r = radiusPx * shadeScale
        val key = "${w}x${h}|$r|${colors.cardRgbArgb}"
        shadeBitmapCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, h * 0.28f,
                0f, h.toFloat(),
                intArrayOf(
                    Color.TRANSPARENT,
                    ColorUtils.setAlphaComponent(Color.BLACK, (0.60f * 255f).toInt()),
                    ColorUtils.setAlphaComponent(colors.cardRgbArgb, (0.95f * 255f).toInt())
                ),
                floatArrayOf(0f, 0.38f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, r, r, paint)
        shadeBitmapCache.put(key, bmp)
        return bmp
    }

    private fun createProgressBarBitmap(
        widthPx: Int,
        heightPx: Int,
        fraction: Float,
        colors: WidgetColors,
        squareEnded: Boolean = false
    ): Bitmap {
        val w = widthPx.coerceAtLeast(32)
        val h = heightPx.coerceAtLeast(2)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val radius = if (squareEnded) 0f else h / 2f

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.trackArgb
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), radius, radius, trackPaint)

        val clamped = fraction.coerceIn(0f, 1f)
        if (clamped > 0.005f) {
            val fillW = (w * clamped).coerceAtLeast(if (squareEnded) 2f else h.toFloat()).coerceAtMost(w.toFloat())
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = colors.progressArgb
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(RectF(0f, 0f, fillW, h.toFloat()), radius, radius, fillPaint)
        }
        return bmp
    }

    private suspend fun loadOrCreateArtBitmap(
        songId: String,
        title: String,
        artUri: String?,
        widthPx: Int,
        heightPx: Int,
        circle: Boolean,
        radiusPx: Float,
        themeKey: String = ""
    ): Bitmap {
        val key = "$songId|${artUri.orEmpty()}|${widthPx}x${heightPx}|$circle|$radiusPx|$themeKey"
        artBitmapCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        val bitmap = withContext(Dispatchers.IO) {
            if (!artUri.isNullOrBlank()) {
                try {
                    val dataModel: Any = if (artUri.startsWith("/")) File(artUri) else artUri
                    val rawMaxDim = max(widthPx, heightPx).coerceAtLeast(64)
                    val maxDim = if (!currentLiteFlags.hdArt) rawMaxDim.coerceAtMost(256) else rawMaxDim
                    val request = ImageRequest.Builder(context)
                        .data(dataModel)
                        .size(maxDim, maxDim)
                        .precision(Precision.INEXACT)
                        .scale(Scale.FILL)
                        .allowHardware(false)
                        .build()

                    val result = context.imageLoader.execute(request)
                    if (result is SuccessResult) {
                        val rawBitmap = result.drawable.toBitmap()
                        return@withContext if (circle) {
                            cropToCircleCenterCrop(rawBitmap, min(widthPx, heightPx))
                        } else {
                            cropToRoundedRectCenterCrop(rawBitmap, widthPx, heightPx, radiusPx)
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Coil artwork load failed for widget: ${e.message}")
                }
            }
            createPalettePlaceholderBitmap(
                seed = songId.ifEmpty { title.ifEmpty { "default" } },
                widthPx = widthPx,
                heightPx = heightPx,
                circle = circle,
                radiusPx = radiusPx
            )
        }

        artBitmapCache.put(key, bitmap)
        return bitmap
    }

    private fun cropToCircleCenterCrop(source: Bitmap, sizePx: Int): Bitmap {
        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val srcW = source.width.coerceAtLeast(1).toFloat()
        val srcH = source.height.coerceAtLeast(1).toFloat()
        val scale = max(sizePx / srcW, sizePx / srcH)
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate((sizePx - srcW * scale) * 0.5f, (sizePx - srcH * scale) * 0.5f)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(matrix)
            }
        }
        val radius = sizePx / 2f
        canvas.drawCircle(radius, radius, radius, paint)
        return output
    }

    private fun cropToRoundedRectCenterCrop(
        source: Bitmap,
        targetW: Int,
        targetH: Int,
        radiusPx: Float
    ): Bitmap {
        val output = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val srcW = source.width.coerceAtLeast(1).toFloat()
        val srcH = source.height.coerceAtLeast(1).toFloat()
        val scale = max(targetW / srcW, targetH / srcH)
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate((targetW - srcW * scale) * 0.5f, (targetH - srcH * scale) * 0.5f)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(matrix)
            }
        }
        canvas.drawRoundRect(RectF(0f, 0f, targetW.toFloat(), targetH.toFloat()), radiusPx, radiusPx, paint)
        return output
    }

    private fun createPalettePlaceholderBitmap(
        seed: String,
        widthPx: Int,
        heightPx: Int,
        circle: Boolean,
        radiusPx: Float
    ): Bitmap {
        val base = com.skt.music.redesign.DefaultAlbumArtBitmaps.getOrCreate(
            seed = seed,
            sizePx = com.skt.music.redesign.DefaultAlbumArtBitmaps.DEFAULT_SIZE_PX
        )
        return if (circle) {
            cropToCircleCenterCrop(base, min(widthPx, heightPx))
        } else {
            cropToRoundedRectCenterCrop(base, widthPx, heightPx, radiusPx)
        }
    }

    private fun applyImageTint(views: RemoteViews, viewId: Int, argb: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setInt(viewId, "setImageAlpha", 255)
            views.setColorStateList(viewId, "setImageTintList", ColorStateList.valueOf(argb))
        } else {
            views.setInt(viewId, "setColorFilter", ColorUtils.setAlphaComponent(argb, 255))
            views.setInt(viewId, "setImageAlpha", Color.alpha(argb))
        }
    }

    private fun createOpenAppPendingIntent(openLyrics: Boolean): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("open_player", true)
            if (openLyrics) putExtra("open_lyrics", true)
        }
        val reqCode = if (openLyrics) 105 else 100
        return PendingIntent.getActivity(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun createButtonPendingIntent(
        requestCode: Int,
        action: String,
        hasLoadedSong: Boolean
    ): PendingIntent {
        if (!hasLoadedSong) {
            return createOpenAppPendingIntent(openLyrics = false)
        }
        val intent = Intent(context, WidgetActionReceiver::class.java).apply {
            this.action = action
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private suspend fun resolveWidgetColorsAndTint(song: SongEntity?): Pair<WidgetColors, ComposeColor?> {
        if (!currentLiteFlags.artTheme) {
            val fixedColors = WidgetColors(
                cardColor = LiteThemeColors.Card,
                borderColor = ComposeColor.White.copy(alpha = 0.14f),
                textColor = ComposeColor.White,
                mutedColor = ComposeColor.White.copy(alpha = 0.70f),
                iconColor = ComposeColor.White,
                trackColor = ComposeColor.White.copy(alpha = 0.24f),
                progressColor = LiteThemeColors.Accent,
                badgeColor = ComposeColor.White.copy(alpha = 0.12f),
                cardAlpha = 1f
            )
            return fixedColors to null
        }

        val activeSongId = song?.id ?: currentSnapshot.songId.takeIf { it.isNotBlank() }
        val activeTitle = song?.title ?: currentSnapshot.title.takeIf { it.isNotBlank() }
        val activeArtUri = song?.albumArtUri ?: currentSnapshot.artUri.takeIf { it.isNotBlank() }

        val shouldExtractSongTint = when (currentWidgetTheme) {
            WidgetTheme.ALBUM_ART -> activeSongId != null || activeTitle != null || activeArtUri != null
            WidgetTheme.FOLLOW_APP -> currentArtworkTintEnabled && activeSongId != null
            else -> false
        }

        val extractedTint = if (shouldExtractSongTint) {
            try {
                extractArtworkDominantColor(context, activeArtUri, activeSongId, activeTitle)
            } catch (_: Exception) {
                null
            }
        } else null

        val colors = WidgetColors.resolve(
            context = context,
            widgetTheme = currentWidgetTheme,
            appTheme = currentAppTheme,
            accent = currentAccentColor,
            artworkTint = extractedTint,
            isSystemDark = currentConfigNight
        )
        return colors to extractedTint
    }

    private fun widgetKind(appWidgetId: Int): WidgetKind {
        val cls = runCatching { appWidgetManager.getAppWidgetInfo(appWidgetId)?.provider?.className }.getOrNull()
        return when (cls) {
            SktSlimWidgetProvider::class.java.name -> WidgetKind.SLIM_41
            SktSquareWidgetProvider::class.java.name -> WidgetKind.SQUARE_22
            SktLyricsWidgetProvider::class.java.name -> WidgetKind.LYRICS_43
            else -> WidgetKind.MAIN_42
        }
    }

    private fun getWidgetSizeDp(appWidgetId: Int): Pair<Int, Int> {
        val kind = widgetKind(appWidgetId)
        val defaultW = if (kind == WidgetKind.SQUARE_22) 168 else 320
        val defaultH = when (kind) {
            WidgetKind.MAIN_42 -> 182
            WidgetKind.SLIM_41 -> 72
            WidgetKind.SQUARE_22 -> 168
            WidgetKind.LYRICS_43 -> 236
        }
        val options = runCatching { appWidgetManager.getAppWidgetOptions(appWidgetId) }.getOrNull()
            ?: return defaultW to defaultH
        val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        val maxW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
        val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
        val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
        val w = if (isLandscape) {
            maxW.takeIf { it > 0 } ?: minW.takeIf { it > 0 } ?: defaultW
        } else {
            minW.takeIf { it > 0 } ?: maxW.takeIf { it > 0 } ?: defaultW
        }
        val h = if (isLandscape) {
            minH.takeIf { it > 0 } ?: maxH.takeIf { it > 0 } ?: defaultH
        } else {
            maxH.takeIf { it > 0 } ?: minH.takeIf { it > 0 } ?: defaultH
        }
        return w to h
    }

    private fun dpToPx(dp: Int): Int = (dp * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)

    private fun maybePersistSnapshot(
        song: SongEntity,
        durationMs: Long,
        isFavorite: Boolean,
        positionMs: Long,
        isPlaying: Boolean
    ) {
        val songChanged = song.id != lastPersistedSongId
        val favChanged = isFavorite != lastPersistedFav
        val posDelta = abs(positionMs - lastPersistedPositionMs)
        val shouldPersist = songChanged || favChanged || !isPlaying || posDelta >= 10_000L
        if (!shouldPersist) return

        lastPersistedSongId = song.id
        lastPersistedFav = isFavorite
        lastPersistedPositionMs = positionMs

        val snapshot = WidgetSnapshot(
            songId = song.id,
            title = song.title,
            artist = song.artist,
            durationMs = durationMs,
            isFavorite = isFavorite,
            lastPositionMs = positionMs,
            artUri = song.albumArtUri.orEmpty()
        )
        currentSnapshot = snapshot

        scope.launch(Dispatchers.IO) {
            try {
                settingsManager.saveWidgetSnapshot(snapshot)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to persist widget snapshot", e)
            }
        }
    }

    private fun getWidgetIds(): IntArray {
        val providers = arrayOf(
            MusicWidgetProvider::class.java,
            SktSlimWidgetProvider::class.java,
            SktSquareWidgetProvider::class.java,
            SktLyricsWidgetProvider::class.java
        )
        val list = ArrayList<Int>()
        for (p in providers) {
            try {
                val ids = appWidgetManager.getAppWidgetIds(ComponentName(context, p))
                for (id in ids) list.add(id)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to query appWidgetIds for ${p.simpleName}", e)
            }
        }
        return list.toIntArray()
    }

    private fun hasWidgets(): Boolean = getWidgetIds().isNotEmpty()

    private fun isInteractive(): Boolean = powerManager?.isInteractive ?: true

    private fun isNightMode(config: Configuration): Boolean {
        return (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    private fun formatDuration(durationMs: Long): String {
        val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%d:%02d", minutes, seconds)
        }
    }

    private fun kotlinx.coroutines.flow.Flow<SongEntity?>.mapDistinctSongId():
        kotlinx.coroutines.flow.Flow<String?> =
        kotlinx.coroutines.flow.flow {
            var lastId: String? = "__INIT__"
            collect { song ->
                val id = song?.id
                if (id != lastId) {
                    lastId = id
                    emit(id)
                }
            }
        }

    private data class ThemeConfigTuple(
        val appTheme: AppTheme,
        val artworkTint: Boolean,
        val widgetTheme: WidgetTheme,
        val accentColor: ComposeColor,
        val artColorMode: ArtColorMode,
        val customArtColor: ComposeColor,
        val isSystemDark: Boolean
    )
}
