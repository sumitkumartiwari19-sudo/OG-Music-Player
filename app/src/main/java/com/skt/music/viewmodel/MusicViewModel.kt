package com.skt.music.viewmodel

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.skt.music.data.local.SettingsManager
import com.skt.music.data.local.entity.*
import com.skt.music.data.repository.MusicRepository
import com.skt.music.player.PlayerManager
import com.skt.music.service.MusicService
import com.skt.music.update.AppUpdateManager
import com.skt.music.update.UpdateState
import com.skt.music.util.UpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.skt.music.ui.theme.AnimationStyle
import com.skt.music.ui.theme.AppTheme
import com.skt.music.ui.theme.PlayerLayout
import com.skt.music.ui.theme.PlayerTransitionStyle
import com.skt.music.ui.theme.SwipeStyle
import com.skt.music.widget.WidgetTheme
import androidx.compose.ui.graphics.Color

enum class SortType {
    NAME, DATE_ADDED, DURATION, ARTIST, ALBUM
}

enum class LayoutType {
    LIST, GRID
}

data class MusicFolderInfo(
    val path: String,
    val displayName: String,
    val songCount: Int
)

sealed interface LyricsUiState {
    object Idle : LyricsUiState
    object Loading : LyricsUiState
    data class Success(
        val plainLyrics: String?,
        val syncedLyrics: String?,
        val isInstrumental: Boolean,
        val parsedLines: List<com.skt.music.data.local.entity.LyricLine>,
        val source: String? = null,
        val externalLink: String? = null,
        val isRefreshing: Boolean = false,
        val isFromCache: Boolean = false
    ) : LyricsUiState
    data class Error(val message: String) : LyricsUiState
}

class MusicViewModel(
    private val context: Context,
    private val repository: MusicRepository,
    private val settingsManager: SettingsManager,
    private val playerManager: PlayerManager,
    val appearanceRepository: com.skt.music.data.repository.AppearanceRepository =
        com.skt.music.di.ServiceLocator.provideAppearanceRepository(context)
) : ViewModel() {

    // Appearance StateFlows
    val accentColor = appearanceRepository.accentColor
    val artColorMode = appearanceRepository.artColorMode
    val customArtColor = appearanceRepository.customArtColor

    fun setAccentColor(color: androidx.compose.ui.graphics.Color) {
        viewModelScope.launch {
            appearanceRepository.setAccentColor(color)
        }
    }

    fun setAccentColor(hex: String) {
        viewModelScope.launch {
            appearanceRepository.setAccentColor(hex)
        }
    }

    fun setArtColorMode(mode: com.skt.music.data.repository.ArtColorMode) {
        viewModelScope.launch {
            appearanceRepository.setArtColorMode(mode)
        }
    }

    fun setCustomArtColor(color: androidx.compose.ui.graphics.Color) {
        viewModelScope.launch {
            appearanceRepository.setCustomArtColor(color)
        }
    }

    // Online Lyrics state & settings
    val lyricsUiState = MutableStateFlow<LyricsUiState>(LyricsUiState.Idle)

    val enabledLyricsProviders: StateFlow<Set<String>> = settingsManager.enabledLyricsProviders
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.skt.music.data.lyrics.DEFAULT_ENABLED_LYRICS_PROVIDER_IDS)

    val musixmatchToken: StateFlow<String> = settingsManager.musixmatchToken
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    fun setLyricsProviderEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setLyricsProviderEnabled(id, enabled)
        }
    }

    fun resetLyricsProvidersToDefault() {
        viewModelScope.launch {
            settingsManager.resetLyricsProvidersToDefault()
        }
    }

    fun setMusixmatchToken(token: String) {
        viewModelScope.launch {
            settingsManager.setMusixmatchToken(token)
        }
    }

    // App Update Manager & State
    val appUpdateManager: AppUpdateManager = com.skt.music.di.ServiceLocator.provideAppUpdateManager(context)
    val updateState: StateFlow<UpdateState> = appUpdateManager.updateState
    val autoDownloadUpdates: StateFlow<Boolean> = settingsManager.autoDownloadUpdates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val wifiOnlyUpdates: StateFlow<Boolean> = settingsManager.wifiOnlyUpdates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    fun checkForUpdates() {
        appUpdateManager.checkAndDownload(forceDownload = true)
    }

    fun downloadUpdate(info: UpdateInfo) {
        appUpdateManager.download(info)
    }

    fun installUpdate() {
        appUpdateManager.install()
    }

    fun setAutoDownloadUpdates(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setAutoDownloadUpdates(enabled)
        }
    }

    fun setWifiOnlyUpdates(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setWifiOnlyUpdates(enabled)
        }
    }

    fun clearLyricsCache() {
        viewModelScope.launch {
            repository.clearLyricsCache()
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(context, "Lyrics cache cleared", android.widget.Toast.LENGTH_SHORT).show()
            }
            val song = currentSong.value
            if (song != null) {
                fetchOnlineLyricsForSong(song, ignoreCache = true)
            }
        }
    }

    fun fetchOnlineLyricsForSong(song: SongEntity, ignoreCache: Boolean = false) {
        viewModelScope.launch {
            if (ignoreCache || lyricsUiState.value !is LyricsUiState.Success) {
                lyricsUiState.value = LyricsUiState.Loading
            }
            val cachedOrFetched = repository.getOnlineLyrics(
                songId = song.id,
                title = song.title,
                artist = song.artist,
                album = song.album,
                durationMs = song.duration,
                ignoreCache = ignoreCache,
                onBackgroundUpdate = { updatedEntity ->
                    val current = currentSong.value
                    if (current != null && current.id == song.id) {
                        applyLyricsEntityToUi(updatedEntity, isFromCache = false)
                    }
                }
            )
            if (cachedOrFetched != null) {
                applyLyricsEntityToUi(cachedOrFetched.entity, isFromCache = cachedOrFetched.isFromCache)
            } else {
                lyricsUiState.value = LyricsUiState.Error("Lyrics not found")
            }
        }
    }

    private fun applyLyricsEntityToUi(cachedOrFetched: LyricsCacheEntity, isFromCache: Boolean = false) {
        val hasPlain = !cachedOrFetched.plainLyrics.isNullOrBlank()
        val hasSynced = !cachedOrFetched.syncedLyrics.isNullOrBlank()
        val hasLink = !cachedOrFetched.externalLink.isNullOrBlank()

        if (!hasPlain && !hasSynced && !cachedOrFetched.isInstrumental && !hasLink) {
            lyricsUiState.value = LyricsUiState.Error("Lyrics not found")
        } else {
            val parsed = if (hasSynced) {
                com.skt.music.data.local.entity.parseLrcLyrics(cachedOrFetched.syncedLyrics!!)
            } else {
                emptyList()
            }
            lyricsUiState.value = LyricsUiState.Success(
                plainLyrics = cachedOrFetched.plainLyrics,
                syncedLyrics = cachedOrFetched.syncedLyrics,
                isInstrumental = cachedOrFetched.isInstrumental,
                parsedLines = parsed,
                source = cachedOrFetched.source,
                externalLink = cachedOrFetched.externalLink,
                isFromCache = isFromCache
            )
        }
    }

    fun retryFetchLyrics() {
        val song = currentSong.value ?: return
        viewModelScope.launch {
            val currentUi = lyricsUiState.value
            val hasExistingLyrics = currentUi is LyricsUiState.Success &&
                (!currentUi.syncedLyrics.isNullOrBlank() || !currentUi.plainLyrics.isNullOrBlank() || currentUi.isInstrumental)

            if (hasExistingLyrics) {
                val curr = currentUi as LyricsUiState.Success
                lyricsUiState.value = curr.copy(isRefreshing = true)
            } else {
                lyricsUiState.value = LyricsUiState.Loading
            }

            val better = repository.retryLyrics(
                songId = song.id,
                title = song.title,
                artist = song.artist,
                album = song.album,
                durationMs = song.duration
            )

            if (better != null) {
                applyLyricsEntityToUi(better, isFromCache = false)
            } else {
                if (hasExistingLyrics) {
                    val curr = lyricsUiState.value as? LyricsUiState.Success
                    if (curr != null) {
                        lyricsUiState.value = curr.copy(isRefreshing = false)
                    }
                } else {
                    lyricsUiState.value = LyricsUiState.Error("Lyrics not found")
                }
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(context, "No better lyrics found", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun resetLyrics() {
        val song = currentSong.value ?: return
        viewModelScope.launch {
            lyricsUiState.value = LyricsUiState.Loading
            withContext(Dispatchers.IO) {
                com.skt.music.di.ServiceLocator.provideDatabase(context).lyricsCacheDao().deleteLyrics(song.id)
            }
            fetchOnlineLyricsForSong(song, ignoreCache = true)
        }
    }

    // Filtering & Layout state
    private val _isPlayerExpanded = MutableStateFlow(false)
    val isPlayerExpanded: StateFlow<Boolean> = _isPlayerExpanded.asStateFlow()

    fun expandPlayer() {
        _isPlayerExpanded.value = true
        playerManager.setPlayerUiVisibility(
            isExpanded = true,
            isMiniVisible = false,
            isForeground = true
        )
    }

    fun collapsePlayer() {
        _isPlayerExpanded.value = false
        playerManager.setPlayerUiVisibility(
            isExpanded = false,
            isMiniVisible = currentSong.value != null,
            isForeground = true
        )
    }

    fun setAppForegroundState(isForeground: Boolean) {
        playerManager.setPlayerUiVisibility(
            isExpanded = _isPlayerExpanded.value,
            isMiniVisible = currentSong.value != null && !_isPlayerExpanded.value,
            isForeground = isForeground
        )
    }

    val searchQuery = MutableStateFlow("")
    val focusSearchKeyboard = MutableStateFlow(false)
    val sortingOption = MutableStateFlow(SortType.DATE_ADDED)
    fun setSortingOption(sort: SortType) {
        sortingOption.value = sort
    }
    val libraryLayout = MutableStateFlow(LayoutType.LIST)

    // Cache parsed folder rules to eliminate repeated URI deserialization
    private val folderRuleCache = java.util.concurrent.ConcurrentHashMap<String, ParsedFolderRule>()

    sealed interface SongsListState {
        data object Loading : SongsListState
        data class Loaded(val songs: List<SongEntity>) : SongsListState
    }

    // User favorites, items, playlists
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    val songsState: StateFlow<SongsListState> = run {
        val firstEmissionDone = java.util.concurrent.atomic.AtomicBoolean(false)
        combine(
            repository.allSongs.distinctUntilChanged().debounce {
                if (!firstEmissionDone.get()) 0L
                else if (repository.enrichProgress.value != null) 400L
                else 0L
            },
            settingsManager.skipFolders.distinctUntilChanged(),
            settingsManager.forceIncludeFolders.distinctUntilChanged(),
            settingsManager.excludedFolderPaths.distinctUntilChanged(),
            combine(
                settingsManager.minDuration.distinctUntilChanged(),
                settingsManager.maxDuration.distinctUntilChanged()
            ) { min, max -> Pair(min, max) }.distinctUntilChanged()
        ) { songs, skip, force, excludedFolders, range ->
            firstEmissionDone.set(true)
            val minDur = range.first
            val maxDur = range.second
            val skipRules = SettingsManager.deserializeFolders(skip).map {
                folderRuleCache.getOrPut(it.uri) { parseFolderRule(it.uri) }
            }
            val forceRules = SettingsManager.deserializeFolders(force).map {
                folderRuleCache.getOrPut(it.uri) { parseFolderRule(it.uri) }
            }
            val filtered = songs.filter { song ->
                val isForce = forceRules.any { matchesFolderRule(song.filePath, it) }
                if (isForce) {
                    true
                } else {
                    val isSkip = skipRules.any { matchesFolderRule(song.filePath, it) }
                    if (isSkip) {
                        false
                    } else {
                        val durationS = (song.duration / 1000).toInt()
                        val tooShort = minDur > 0 && durationS in 1 until minDur
                        val tooLong = maxDur > 0 && durationS > maxDur
                        if (tooShort || tooLong) {
                            false
                        } else {
                            val folder = song.filePath.substringBeforeLast('/', "")
                            val isExcluded = excludedFolders.any { p ->
                                folder == p || folder.startsWith("$p/")
                            }
                            !isExcluded
                        }
                    }
                }
            }
            SongsListState.Loaded(filtered) as SongsListState
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SongsListState.Loading)
    }

    val songsLoaded: StateFlow<Boolean> = songsState
        .map { it is SongsListState.Loaded }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val allSongs: StateFlow<List<SongEntity>> = songsState
        .map { (it as? SongsListState.Loaded)?.songs.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sortedSongs: StateFlow<List<SongEntity>> = combine(
        allSongs,
        sortingOption
    ) { songs, sort ->
        when (sort) {
            SortType.NAME -> songs.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
            SortType.DATE_ADDED -> songs.sortedByDescending { it.dateAdded }
            SortType.DURATION -> songs.sortedBy { it.duration }
            SortType.ARTIST -> songs.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.artist })
            SortType.ALBUM -> songs.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.album })
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private data class ParsedFolderRule(
        val storageType: String,
        val relativePath: String,
        val fallbackFolder: String
    )

    private fun parseFolderRule(treeUriStr: String): ParsedFolderRule {
        return try {
            val uri = android.net.Uri.parse(treeUriStr)
            val docId = android.provider.DocumentsContract.getTreeDocumentId(uri)
            val parts = docId.split(":")
            val storageType = parts.getOrNull(0) ?: ""
            val relativePath = parts.getOrNull(1) ?: ""
            ParsedFolderRule(storageType, relativePath, "")
        } catch (e: Exception) {
            try {
                val decoded = android.net.Uri.decode(treeUriStr)
                val folderName = decoded.substringAfterLast('/', "")
                ParsedFolderRule("", "", folderName)
            } catch (ex: Exception) {
                ParsedFolderRule("", "", "")
            }
        }
    }

    private fun matchesFolderRule(songPath: String, rule: ParsedFolderRule): Boolean {
        if (rule.fallbackFolder.isNotEmpty()) {
            return songPath.contains(rule.fallbackFolder, ignoreCase = true)
        }
        val storageType = rule.storageType
        val relativePath = rule.relativePath
        return if (storageType == "primary") {
            if (relativePath.isEmpty()) {
                songPath.startsWith("/storage/emulated/0") || songPath.contains("/sdcard")
            } else {
                val target = "/$relativePath/"
                val targetEnd = "/$relativePath"
                songPath.contains(target, ignoreCase = true) || songPath.endsWith(targetEnd, ignoreCase = true)
            }
        } else if (storageType.isNotEmpty()) {
            if (relativePath.isEmpty()) {
                songPath.contains("/$storageType", ignoreCase = true)
            } else {
                val target = "/$relativePath/"
                val targetEnd = "/$relativePath"
                val hasRelative = songPath.contains(target, ignoreCase = true) || songPath.endsWith(targetEnd, ignoreCase = true)
                val hasStorage = songPath.contains(storageType, ignoreCase = true)
                hasRelative && hasStorage
            }
        } else {
            false
        }
    }

    val allAlbums: StateFlow<List<AlbumEntity>> = repository.allAlbums
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allArtists: StateFlow<List<ArtistEntity>> = repository.allArtists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allPlaylists: StateFlow<List<PlaylistEntity>> = repository.allPlaylists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allPlaylistSongs: StateFlow<List<PlaylistSongEntity>> = repository.allPlaylistSongs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favorites: StateFlow<List<SongEntity>> = combine(repository.favorites, allSongs) { favs, songs ->
        val allowedIds = songs.map { it.id }.toSet()
        favs.filter { it.id in allowedIds }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentlyPlayed: StateFlow<List<SongEntity>> = combine(repository.recentlyPlayed, allSongs) { recents, songs ->
        val allowedIds = songs.map { it.id }.toSet()
        recents.filter { it.id in allowedIds }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentlyAdded: StateFlow<List<SongEntity>> = allSongs.map { songs ->
        val cutoff = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000L
        songs.filter { song ->
            val dateMs = if (song.dateAdded < 10_000_000_000L) song.dateAdded * 1000L else song.dateAdded
            dateMs >= cutoff
        }.sortedByDescending {
            if (it.dateAdded < 10_000_000_000L) it.dateAdded * 1000L else it.dateAdded
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val mostPlayed: StateFlow<List<SongEntity>> = combine(allSongs, settingsManager.playCounts) { songs, counts ->
        val songMap = songs.associateBy { it.id }
        counts.entries
            .filter { it.value > 0 && songMap.containsKey(it.key) }
            .sortedByDescending { it.value }
            .take(25)
            .mapNotNull { songMap[it.key] }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val folders: StateFlow<List<String>> = repository.folderPaths
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val musicFolders: StateFlow<List<MusicFolderInfo>> = repository.allSongs
        .distinctUntilChanged()
        .map { songs ->
            songs.asSequence()
                .map { it.filePath.substringBeforeLast('/', "") }
                .filter { it.isNotBlank() }
                .groupingBy { it }
                .eachCount()
                .map { (path, count) ->
                    val name = path.substringAfterLast('/').ifEmpty { path }
                    MusicFolderInfo(
                        path = path,
                        displayName = name,
                        songCount = count
                    )
                }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.displayName })
                .toList()
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val excludedFolderPaths: StateFlow<Set<String>> = settingsManager.excludedFolderPaths
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    fun setFolderExcluded(path: String, excluded: Boolean) {
        viewModelScope.launch {
            if (excluded) {
                settingsManager.excludeFolder(path)
            } else {
                settingsManager.includeFolder(path)
            }
        }
    }

    fun excludeFolder(path: String) {
        viewModelScope.launch {
            settingsManager.excludeFolder(path)
        }
    }

    fun includeFolder(path: String) {
        viewModelScope.launch {
            settingsManager.includeFolder(path)
        }
    }

    fun excludeFolders(paths: Collection<String>) {
        viewModelScope.launch {
            settingsManager.excludeMany(paths)
        }
    }

    fun includeFolders(paths: Collection<String>) {
        viewModelScope.launch {
            settingsManager.includeMany(paths)
        }
    }

    fun includeAllFolders() {
        viewModelScope.launch {
            settingsManager.includeAll()
        }
    }

    val recycleBinSongs: StateFlow<List<com.skt.music.data.local.entity.RecycleBinEntity>> = repository.recycleBinSongs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val skipFolders: StateFlow<String> = settingsManager.skipFolders
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val skipFoldersList: StateFlow<List<SelectedFolder>> = settingsManager.skipFolders
        .map { SettingsManager.deserializeFolders(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val forceIncludeFolders: StateFlow<String> = settingsManager.forceIncludeFolders
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val forceIncludeFoldersList: StateFlow<List<SelectedFolder>> = settingsManager.forceIncludeFolders
        .map { SettingsManager.deserializeFolders(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun addSkipFolder(uri: android.net.Uri, name: String, path: String) {
        viewModelScope.launch {
            if (settingsManager.addSkipFolder(SelectedFolder(uri.toString(), name, path))) {
                scanLocalFiles()
            }
        }
    }

    fun removeSkipFolder(folder: SelectedFolder) {
        viewModelScope.launch {
            if (settingsManager.removeSkipFolder(folder.uri)) {
                scanLocalFiles()
            }
        }
    }

    fun addForceIncludeFolder(uri: android.net.Uri, name: String, path: String) {
        viewModelScope.launch {
            if (settingsManager.addForceIncludeFolder(SelectedFolder(uri.toString(), name, path))) {
                scanLocalFiles()
            }
        }
    }

    fun removeForceIncludeFolder(folder: SelectedFolder) {
        viewModelScope.launch {
            if (settingsManager.removeForceIncludeFolder(folder.uri)) {
                scanLocalFiles()
            }
        }
    }

    val minDuration: StateFlow<Int> = settingsManager.minDuration
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val maxDuration: StateFlow<Int> = settingsManager.maxDuration
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1800)

    fun setSkipFolders(folders: String) {
        viewModelScope.launch {
            settingsManager.setSkipFolders(folders)
        }
    }

    fun setForceIncludeFolders(folders: String) {
        viewModelScope.launch {
            settingsManager.setForceIncludeFolders(folders)
        }
    }

    fun setMinDuration(seconds: Int) {
        viewModelScope.launch {
            settingsManager.setMinDuration(seconds)
        }
    }


    fun setPlaybackPitch(pitch: Float) {
        viewModelScope.launch {
            settingsManager.setPlaybackPitch(pitch)
        }
    }

    fun setReplayGainEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setReplayGainEnabled(enabled)
        }
    }

    fun setMaxDuration(seconds: Int) {
        viewModelScope.launch {
            settingsManager.setMaxDuration(seconds)
        }
    }

    // UI Preferences from DataStore
    val themeMode: StateFlow<String> = settingsManager.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "system")

    val lyricsEnabled: StateFlow<Boolean> = settingsManager.lyricsEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val currentPreset: StateFlow<String> = settingsManager.equalizerPreset
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "Normal")

    val appFont: StateFlow<String> = settingsManager.appFont
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "Default")

    val miniPlayerShape: StateFlow<String> = settingsManager.miniPlayerShape
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "Pill")

    val miniPlayerRadius: StateFlow<Int> = settingsManager.miniPlayerRadius
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 20)

    val bottomBarShape: StateFlow<String> = settingsManager.bottomBarShape
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "Box")

    val bottomBarRadius: StateFlow<Int> = settingsManager.bottomBarRadius
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val animationStyle: StateFlow<AnimationStyle> = settingsManager.animationStyle
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AnimationStyle.SHARED_AXIS)

    val appTheme: StateFlow<AppTheme> = settingsManager.appTheme
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppTheme.DARK)

    val artworkTint: StateFlow<Boolean> = settingsManager.artworkTint
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val miniSwipeStyle: StateFlow<SwipeStyle> = settingsManager.miniSwipeStyle
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SwipeStyle.FADE_DRIFT)

    val playerTransitionStyle: StateFlow<PlayerTransitionStyle> = settingsManager.playerTransitionStyle
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PlayerTransitionStyle.CONTAINER_MORPH)

    val widgetTheme: StateFlow<WidgetTheme> = settingsManager.widgetTheme
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), WidgetTheme.FOLLOW_APP)

    val glassBlur: StateFlow<Boolean> = settingsManager.glassBlur
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    fun setGlassBlur(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setGlassBlur(enabled)
        }
    }

    val lockScreenEnabled: StateFlow<Boolean> = settingsManager.lockScreenEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    fun setLockScreenEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setLockScreenEnabled(enabled)
        }
    }

    val homeRowsOrder: StateFlow<String> = settingsManager.homeRowsOrder
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    fun setHomeRowsOrder(order: String) {
        viewModelScope.launch { settingsManager.setHomeRowsOrder(order) }
    }

    val homeRowsHidden: StateFlow<Set<String>> = settingsManager.homeRowsHidden
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    fun setHomeRowsHidden(hidden: Set<String>) {
        viewModelScope.launch { settingsManager.setHomeRowsHidden(hidden) }
    }

    val librarySectionsOrder: StateFlow<String> = settingsManager.librarySectionsOrder
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    fun setLibrarySectionsOrder(order: String) {
        viewModelScope.launch { settingsManager.setLibrarySectionsOrder(order) }
    }

    val librarySectionsHidden: StateFlow<Set<String>> = settingsManager.librarySectionsHidden
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    fun setLibrarySectionsHidden(hidden: Set<String>) {
        viewModelScope.launch { settingsManager.setLibrarySectionsHidden(hidden) }
    }

    val librarySectionsPinned: StateFlow<Set<String>> = settingsManager.librarySectionsPinned
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    fun setLibrarySectionsPinned(pinned: Set<String>) {
        viewModelScope.launch { settingsManager.setLibrarySectionsPinned(pinned) }
    }

    val lockScreenSeekBar: StateFlow<Boolean> = settingsManager.lockScreenSeekBar
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    fun setLockScreenSeekBar(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setLockScreenSeekBar(enabled)
        }
    }

    val lockScreenExtraButtons: StateFlow<Boolean> = settingsManager.lockScreenExtraButtons
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    fun setLockScreenExtraButtons(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setLockScreenExtraButtons(enabled)
        }
    }

    val lockScreenLyrics: StateFlow<Boolean> = settingsManager.lockScreenLyrics
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    fun setLockScreenLyrics(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setLockScreenLyrics(enabled)
        }
    }

    val playerLayout: StateFlow<PlayerLayout> = settingsManager.playerLayout
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PlayerLayout.MINIMAL)

    fun setPlayerLayout(layout: PlayerLayout) {
        viewModelScope.launch {
            settingsManager.setPlayerLayout(layout)
        }
    }

    val lockScreenSetupShown: StateFlow<Boolean> = settingsManager.lockScreenSetupShown
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setLockScreenSetupShown(shown: Boolean) {
        viewModelScope.launch {
            settingsManager.setLockScreenSetupShown(shown)
        }
    }

    val audioQualityLabel: StateFlow<String> = playerManager.audioQualityLabel

    private val _currentSongTint = MutableStateFlow<Color?>(null)
    val currentSongTint: StateFlow<Color?> = _currentSongTint.asStateFlow()

    // Equalizer State linked with PlayerManager
    val eqEnabled = playerManager.eqEnabled
    val eqBands = playerManager.eqBands
    val bassBoost = playerManager.bassBoostLevel
    val virtualizer = playerManager.virtualizerLevel

    // Current player states
    val currentSong = playerManager.currentSong
    val isPlaying = playerManager.isPlaying
    val playbackPosition = playerManager.playbackPosition
    val duration = playerManager.duration
    val repeatMode = playerManager.repeatMode
    val isShuffleEnabled = playerManager.isShuffleEnabled
    val playbackSpeed = playerManager.playbackSpeed
    val playQueue = playerManager.currentQueue
    val currentQueueIndex = playerManager.currentIndex
    val previousSong: StateFlow<SongEntity?> = playerManager.previousSong
    val nextSong: StateFlow<SongEntity?> = playerManager.nextSong
    val sleepTimerRemaining = playerManager.sleepTimeRemaining
    val sleepTimerEndOfTrack = playerManager.sleepTimerEndOfTrack

    // Custom Home Title state & management
    val customHomeTitle: StateFlow<String> = settingsManager.customHomeTitle
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SettingsManager.DEFAULT_HOME_TITLE)

    fun setCustomHomeTitle(title: String) {
        viewModelScope.launch {
            val sanitized = title.trim().ifEmpty { SettingsManager.DEFAULT_HOME_TITLE }
            settingsManager.setCustomHomeTitle(sanitized)
        }
    }

    fun resetCustomHomeTitle() {
        viewModelScope.launch {
            settingsManager.setCustomHomeTitle(SettingsManager.DEFAULT_HOME_TITLE)
        }
    }

    // Username display state & management
    val username: StateFlow<String> = settingsManager.username
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SettingsManager.DEFAULT_USERNAME)

    fun setUsername(name: String) {
        viewModelScope.launch {
            val sanitized = name.trim().ifEmpty { SettingsManager.DEFAULT_USERNAME }
            settingsManager.setUsername(sanitized)
        }
    }

    fun resetUsername() {
        viewModelScope.launch {
            settingsManager.setUsername(SettingsManager.DEFAULT_USERNAME)
        }
    }

    // Recent search queries history
    val recentSearches: StateFlow<List<String>> = settingsManager.recentSearches
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun addRecentSearch(query: String) {
        viewModelScope.launch {
            settingsManager.addRecentSearch(query)
        }
    }

    fun removeRecentSearch(query: String) {
        viewModelScope.launch {
            settingsManager.removeRecentSearch(query)
        }
    }

    fun clearRecentSearches() {
        viewModelScope.launch {
            settingsManager.clearRecentSearches()
        }
    }

    // Centralized playback state observed by all screens (Home, MiniPlayer, ExpandedPlayer, etc.)
    // Note: playbackPosition is strictly decoupled to prevent recomposition of the whole UI every 100-250ms
    val centralPlaybackState: StateFlow<com.skt.music.player.CentralPlaybackState> = combine(
        currentSong,
        isPlaying,
        duration,
        favorites
    ) { song, playing, dur, favs ->
        com.skt.music.player.CentralPlaybackState(
            currentSong = song,
            isPlaying = playing,
            durationMs = dur,
            isShuffleEnabled = isShuffleEnabled.value,
            repeatMode = repeatMode.value,
            queue = playQueue.value,
            isFavorite = song != null && favs.any { it.id == song.id },
            playbackSpeed = playbackSpeed.value
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        com.skt.music.player.CentralPlaybackState()
    )

    // New player feature states
    val crossfadeDurationState = playerManager.crossfadeDuration
    val gaplessPlaybackState = playerManager.gaplessPlayback
    val playbackPitchState = playerManager.playbackPitch
    val replayGainEnabledState = playerManager.replayGainEnabled

    private val settingsStore = com.skt.music.redesign.SktSettingsStore(context)
    private val activeScanCount = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile
    private var startupImmediateScanHandled = false

    val selectedSongIds = MutableStateFlow<Set<String>>(emptySet())
    val isMultiSelectMode = MutableStateFlow(false)
    val isScanning = MutableStateFlow(false)
    val hasCompletedScan = MutableStateFlow(settingsStore.isFirstScanDoneSync())
    val enrichProgress: StateFlow<com.skt.music.data.repository.EnrichState?> = repository.enrichProgress

    fun consumeStartupImmediateScanFlag(): Boolean {
        val prev = startupImmediateScanHandled
        startupImmediateScanHandled = true
        return prev
    }

    private fun hasAudioPermission(): Boolean {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.READ_MEDIA_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.READ_EXTERNAL_STORAGE
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }

    init {
        val permGranted = hasAudioPermission()
        if (permGranted && !hasCompletedScan.value) {
            isScanning.value = true
            startupImmediateScanHandled = true
            scanLocalFiles()
        } else if (permGranted) {
            viewModelScope.launch(Dispatchers.IO) {
                val count = repository.getSongsCountOnce()
                if (count == 0) {
                    startupImmediateScanHandled = true
                    kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
                        isScanning.value = true
                    }
                    activeScanCount.incrementAndGet()
                    try {
                        val result = repository.scanDeviceFiles(silent = false)
                        if (result.completed) {
                            settingsStore.setFirstScanDoneSync(true)
                            hasCompletedScan.value = true
                        }
                    } finally {
                        if (activeScanCount.decrementAndGet() <= 0) {
                            activeScanCount.set(0)
                            isScanning.value = false
                        }
                    }
                }
            }
        }

        // Clear entries older than 30 days from Recycle Bin in background
        viewModelScope.launch(Dispatchers.IO) {
            repository.clearOldRecycleBinEntries()
        }

        // Collect current song and trigger online lyrics fetching
        viewModelScope.launch {
            currentSong.collect { song ->
                if (song != null) {
                    fetchOnlineLyricsForSong(song)
                } else {
                    lyricsUiState.value = LyricsUiState.Idle
                }
            }
        }

        // Collect current song to extract dominant artwork tint on Dispatchers.Default
        viewModelScope.launch {
            currentSong.collect { song ->
                if (song != null) {
                    val tint = com.skt.music.util.extractArtworkDominantColor(
                        context = context,
                        artUri = song.albumArtUri,
                        songId = song.id,
                        songTitle = song.title
                    )
                    _currentSongTint.value = tint
                } else {
                    _currentSongTint.value = null
                }
            }
        }

        // Sync DataStore playback configurations down to the player init config
        viewModelScope.launch {
            val speed = settingsManager.playbackSpeed.first()
            playerManager.setPlaybackSpeed(speed)

            val preset = settingsManager.equalizerPreset.first()
            applyEqualizerPreset(preset)
        }

        viewModelScope.launch {
            settingsManager.crossfadeDuration.collect { playerManager.setCrossfadeDuration(it) }
        }
        viewModelScope.launch {
            settingsManager.gaplessPlayback.collect { playerManager.setGaplessPlayback(it) }
        }
        viewModelScope.launch {
            settingsManager.playbackPitch.collect { playerManager.setPlaybackPitch(it) }
        }
        viewModelScope.launch {
            settingsManager.replayGainEnabled.collect { playerManager.setReplayGainEnabled(it) }
        }

        // Listen for debounced SD card / MediaStore changes and silently refresh library
        viewModelScope.launch {
            com.skt.music.di.ServiceLocator.provideStorageMonitor(context).mediaStoreChanges.collect {
                if (hasAudioPermission()) {
                    refreshLibrarySilently(userInitiated = false)
                }
            }
        }
    }

    fun scanLocalFiles() {
        isScanning.value = true
        activeScanCount.incrementAndGet()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val result = repository.scanDeviceFiles(silent = false)
                if (result.completed) {
                    settingsStore.setFirstScanDoneSync(true)
                    hasCompletedScan.value = true
                }
            } finally {
                if (activeScanCount.decrementAndGet() <= 0) {
                    activeScanCount.set(0)
                    isScanning.value = false
                }
            }
        }
    }

    fun refreshLibrarySilently(
        userInitiated: Boolean = false,
        onDone: (com.skt.music.data.repository.ScanResult) -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            var result = com.skt.music.data.repository.ScanResult()
            try {
                try {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                } catch (_: Throwable) {}
                result = repository.scanDeviceFiles(silent = true, waitForIdle = !userInitiated)
                if (result.completed && !hasCompletedScan.value) {
                    settingsStore.setFirstScanDoneSync(true)
                    hasCompletedScan.value = true
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                result = com.skt.music.data.repository.ScanResult()
            } finally {
                kotlinx.coroutines.withContext(Dispatchers.Main.immediate + kotlinx.coroutines.NonCancellable) {
                    onDone(result)
                }
            }
        }
    }

    // Playback proxies
    fun playSong(song: SongEntity, queue: List<SongEntity>) {
        playerManager.playSong(song, queue)
        startPlaybackService()
    }

    fun togglePlayPause() {
        playerManager.togglePlayPause()
        if (playerManager.isPlaying.value) {
            startPlaybackService()
        }
    }

    fun next() {
        playerManager.next()
        startPlaybackService()
    }

    fun previous() {
        playerManager.previous()
        startPlaybackService()
    }

    fun seekTo(positionMs: Long) {
        playerManager.seekTo(positionMs)
    }

    fun toggleShuffle() {
        playerManager.toggleShuffle()
    }

    fun shuffleAll(songs: List<SongEntity>) {
        if (songs.isEmpty()) return
        val shuffled = songs.shuffled()
        playSong(shuffled.first(), shuffled)
    }

    fun playNext(song: SongEntity) {
        playerManager.playNext(song)
    }

    fun setRepeatMode(mode: Int) {
        playerManager.setRepeatMode(mode)
    }

    fun toggleRepeat() {
        val nextMode = when (repeatMode.value) {
            androidx.media3.common.Player.REPEAT_MODE_OFF -> androidx.media3.common.Player.REPEAT_MODE_ALL
            androidx.media3.common.Player.REPEAT_MODE_ALL -> androidx.media3.common.Player.REPEAT_MODE_ONE
            else -> androidx.media3.common.Player.REPEAT_MODE_OFF
        }
        playerManager.setRepeatMode(nextMode)
    }

    fun setPlaybackSpeed(speed: Float) {
        viewModelScope.launch {
            playerManager.setPlaybackSpeed(speed)
            settingsManager.setPlaybackSpeed(speed)
        }
    }

    fun setGaplessPlayback(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setGaplessPlayback(enabled)
            playerManager.setGaplessPlayback(enabled)
        }
    }

    fun setCrossfadeDuration(seconds: Int) {
        viewModelScope.launch {
            settingsManager.setCrossfadeDuration(seconds)
            playerManager.setCrossfadeDuration(seconds)
        }
    }

    private fun startPlaybackService() {
        playerManager.ensurePlaybackServiceStarted()
    }

    // Favorites & Playlists operations
    fun toggleFavorite(songId: String) {
        viewModelScope.launch {
            repository.toggleFavorite(songId)
        }
    }

    fun clearFavorites() {
        viewModelScope.launch {
            repository.clearFavorites()
        }
    }

    fun removeFromRecentlyPlayed(songId: String) {
        viewModelScope.launch {
            repository.removeFromRecentlyPlayed(songId)
        }
    }

    fun addToRecentlyPlayed(songId: String) {
        viewModelScope.launch {
            repository.addToRecentlyPlayed(songId)
        }
    }

    fun clearRecentlyPlayed() {
        viewModelScope.launch {
            repository.clearRecentlyPlayed()
        }
    }

    fun createPlaylist(name: String, onResult: (Result<Long>) -> Unit = {}) {
        viewModelScope.launch {
            val id = repository.createPlaylist(name)
            if (id > 0L) {
                onResult(Result.success(id))
            } else {
                onResult(Result.failure(IllegalArgumentException(MusicRepository.DUPLICATE_PLAYLIST_ERROR)))
            }
        }
    }

    fun createPlaylistAndAddSong(name: String, songId: String, onResult: (Result<Long>) -> Unit = {}) {
        viewModelScope.launch {
            val newId = repository.createPlaylist(name)
            if (newId > 0L) {
                repository.addSongToPlaylist(newId, songId)
                onResult(Result.success(newId))
            } else {
                onResult(Result.failure(IllegalArgumentException(MusicRepository.DUPLICATE_PLAYLIST_ERROR)))
            }
        }
    }

    fun renamePlaylist(playlistId: Long, newName: String, onResult: (Result<Unit>) -> Unit = {}) {
        viewModelScope.launch {
            val renamed = repository.renamePlaylist(playlistId, newName)
            if (renamed) {
                onResult(Result.success(Unit))
            } else {
                onResult(Result.failure(IllegalArgumentException(MusicRepository.DUPLICATE_PLAYLIST_ERROR)))
            }
        }
    }

    fun deletePlaylist(playlistId: Long) {
        viewModelScope.launch {
            repository.deletePlaylist(playlistId)
        }
    }

    fun addSongToPlaylist(playlistId: Long, songId: String) {
        viewModelScope.launch {
            repository.addSongToPlaylist(playlistId, songId)
        }
    }

    fun removeSongFromPlaylist(playlistId: Long, songId: String) {
        viewModelScope.launch {
            repository.removeSongFromPlaylist(playlistId, songId)
        }
    }

    fun getSongsInPlaylist(playlistId: Long): Flow<List<SongEntity>> {
        return repository.getSongsInPlaylist(playlistId)
    }

    // Settings adjustments
    fun setThemeMode(mode: String) {
        viewModelScope.launch {
            settingsManager.setThemeMode(mode)
        }
    }

    fun setLyricsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setLyricsEnabled(enabled)
        }
    }

    fun setAppFont(font: String) {
        viewModelScope.launch {
            settingsManager.setAppFont(font)
        }
    }

    fun setMiniPlayerShape(shape: String) {
        viewModelScope.launch {
            settingsManager.setMiniPlayerShape(shape)
        }
    }

    fun setMiniPlayerRadius(radius: Int) {
        viewModelScope.launch {
            settingsManager.setMiniPlayerRadius(radius)
        }
    }

    fun setBottomBarShape(shape: String) {
        viewModelScope.launch {
            settingsManager.setBottomBarShape(shape)
        }
    }

    fun setBottomBarRadius(radius: Int) {
        viewModelScope.launch {
            settingsManager.setBottomBarRadius(radius)
        }
    }

    fun setAnimationStyle(style: AnimationStyle) {
        viewModelScope.launch {
            settingsManager.setAnimationStyle(style)
        }
    }

    fun setAppTheme(theme: AppTheme) {
        viewModelScope.launch {
            settingsManager.setAppTheme(theme)
        }
    }

    fun setArtworkTint(enabled: Boolean) {
        viewModelScope.launch {
            settingsManager.setArtworkTint(enabled)
        }
    }

    fun setMiniSwipeStyle(style: SwipeStyle) {
        viewModelScope.launch {
            settingsManager.setMiniSwipeStyle(style)
        }
    }

    fun setPlayerTransitionStyle(style: PlayerTransitionStyle) {
        viewModelScope.launch {
            settingsManager.setPlayerTransitionStyle(style)
        }
    }

    fun setWidgetTheme(theme: WidgetTheme) {
        viewModelScope.launch {
            settingsManager.setWidgetTheme(theme)
        }
    }

    // Equalizer controls & Custom profiles
    fun setEqEnabled(enabled: Boolean) {
        playerManager.setEqEnabled(enabled)
    }

    fun updateEqBands(bands: IntArray) {
        playerManager.updateEqBands(bands)
        viewModelScope.launch {
            settingsManager.setEqualizerPreset("Custom")
        }
    }

    fun setBassBoost(level: Int) {
        playerManager.setBassBoost(level)
    }

    fun setVirtualizer(level: Int) {
        playerManager.setVirtualizer(level)
    }

    fun applyEqualizerPreset(preset: String) {
        viewModelScope.launch {
            settingsManager.setEqualizerPreset(preset)
            val bands = PlayerManager.presetBands(preset) ?: return@launch
            playerManager.setEqEnabled(preset != "Normal")
            playerManager.updateEqBands(bands)
        }
    }

    fun isEqualizerSupported(): Boolean = playerManager.isEqualizerSupported()

    // Sleep Timer controls
    fun startSleepTimer(minutes: Int) {
        playerManager.startSleepTimer(minutes)
    }

    fun startSleepTimerEndOfTrack() {
        playerManager.startSleepTimerEndOfTrack()
    }

    fun stopSleepTimer() {
        playerManager.stopSleepTimer()
    }

    // Tag Editor
    fun editSongTags(songId: String, newTitle: String, newArtist: String, newAlbum: String) {
        viewModelScope.launch {
            val songs = allSongs.value
            val targetSong = songs.find { it.id == songId }
            if (targetSong != null) {
                val updated = targetSong.copy(
                    title = newTitle,
                    artist = newArtist,
                    album = newAlbum
                )
                // We mock writing metadata to file by saving it in our local Room DB
                // This is fully functional and edits the state live!
                com.skt.music.di.ServiceLocator.provideDatabase(context).songDao().updateSong(updated)
                playerManager.updateCurrentSongDirect(updated)
            }
        }
    }

    // Embedded Lyrics Updates
    fun updateLyrics(songId: String, lyrics: String?) {
        viewModelScope.launch {
            repository.setSongLyric(songId, lyrics)
            val current = playerManager.currentSong.value
            if (current != null && current.id == songId) {
                playerManager.updateCurrentSongDirect(current.copy(lyricText = lyrics))
            }
        }
    }

    // Multi-select management
    fun toggleSongSelected(songId: String) {
        val current = selectedSongIds.value.toMutableSet()
        if (current.contains(songId)) {
            current.remove(songId)
        } else {
            current.add(songId)
        }
        selectedSongIds.value = current
        if (current.isEmpty()) {
            isMultiSelectMode.value = false
        } else {
            isMultiSelectMode.value = true
        }
    }

    fun clearMultiSelect() {
        selectedSongIds.value = emptySet()
        isMultiSelectMode.value = false
    }

    fun addSelectedSongsToPlaylist(playlistId: Long) {
        viewModelScope.launch {
            selectedSongIds.value.forEach { songId ->
                repository.addSongToPlaylist(playlistId, songId)
            }
            clearMultiSelect()
        }
    }

    fun addSelectedSongsToQueue() {
        val songsToAdd = allSongs.value.filter { selectedSongIds.value.contains(it.id) }
        val updatedQueue = playQueue.value.toMutableList()
        updatedQueue.addAll(songsToAdd)
        playerManager.setQueue(updatedQueue)
        clearMultiSelect()
    }

    val deletePendingIntent = MutableStateFlow<android.app.PendingIntent?>(null)
    val pendingDeleteSongIds = MutableStateFlow<List<String>?>(null)

    fun requestDeleteSongs(songIds: List<String>) {
        if (songIds.isEmpty()) return
        
        viewModelScope.launch {
            val songsToDelete = songIds.mapNotNull { repository.getSongById(it) }
            if (songsToDelete.isEmpty()) return@launch
            
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                try {
                    val uris = songsToDelete.mapNotNull {
                        try {
                            android.content.ContentUris.withAppendedId(
                                android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                                it.id.toLong()
                            )
                        } catch (e: Exception) {
                            null
                        }
                    }
                    if (uris.isNotEmpty()) {
                        val pi = android.provider.MediaStore.createDeleteRequest(context.contentResolver, uris)
                        pendingDeleteSongIds.value = songIds
                        deletePendingIntent.value = pi
                    } else {
                        performDirectDeletion(songsToDelete)
                    }
                } catch (e: Exception) {
                    Log.e("MusicViewModel", "Error creating delete request", e)
                    performDirectDeletion(songsToDelete)
                }
            } else {
                performDirectDeletion(songsToDelete)
            }
        }
    }

    private fun performDirectDeletion(songs: List<SongEntity>) {
        viewModelScope.launch {
            var successCount = 0
            songs.forEach { song ->
                try {
                    val file = java.io.File(song.filePath)
                    if (file.exists()) {
                        file.delete()
                    }
                    val uri = android.content.ContentUris.withAppendedId(
                        android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        song.id.toLong()
                    )
                    context.contentResolver.delete(uri, null, null)
                    successCount++
                } catch (e: Exception) {
                    Log.e("MusicViewModel", "Failed to delete physical file: ${song.filePath}", e)
                }
            }
            
            val songIds = songs.map { it.id }
            finalizeDeletion(songIds)
            
            if (successCount > 0) {
                android.widget.Toast.makeText(context, "Song deleted successfully.", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                android.widget.Toast.makeText(context, "Failed to delete songs.", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun finalizeDeletion(songIds: List<String>) {
        viewModelScope.launch {
            repository.deleteSongsFromDatabase(songIds)
            
            songIds.forEach { songId ->
                val currentPlaying = playerManager.currentSong.value
                if (currentPlaying != null && currentPlaying.id == songId) {
                    val queue = playerManager.currentQueue.value
                    if (queue.size > 1) {
                        playerManager.next()
                        playerManager.removeFromQueue(songId)
                    } else {
                        playerManager.clearQueue()
                    }
                } else {
                    playerManager.removeFromQueue(songId)
                }
            }
            
            clearMultiSelect()
            pendingDeleteSongIds.value = null
            deletePendingIntent.value = null
            
            scanLocalFiles()
        }
    }

    fun removeFromQueue(songId: String) {
        playerManager.removeFromQueue(songId)
    }

    fun addToNext(song: SongEntity) {
        playerManager.addToNext(song)
    }

    fun addToQueue(song: SongEntity) {
        playerManager.addToQueue(song)
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        playerManager.moveQueueItem(fromIndex, toIndex)
    }

    fun playQueueIndex(index: Int) {
        playerManager.playQueueIndex(index)
        startPlaybackService()
    }

    fun removeQueueItemAt(index: Int) {
        playerManager.removeQueueItemAt(index)
    }

    fun clearUpcomingQueue() {
        playerManager.clearUpcomingQueue()
    }

    fun clearQueue() {
        playerManager.clearQueue()
    }

    fun playNextFromQueue(fromIndex: Int) {
        playerManager.playNextFromQueue(fromIndex)
    }

    // Backup & Restore settings simulation
    fun backupSettings(): String {
        // Serialize settings metadata to a nice string that can be restored!
        val favStr = favorites.value.joinToString(",") { it.id }
        val eqPreset = currentPreset.value
        val bassLevel = bassBoost.value
        val virtLevel = virtualizer.value
        return "FAVORITES:$favStr|PRESET:$eqPreset|BASS:$bassLevel|VIRT:$virtLevel"
    }

    fun restoreSettings(backupStr: String) {
        try {
            if (backupStr.isEmpty()) return
            val parts = backupStr.split("|")
            parts.forEach { part ->
                val eqIndex = part.indexOf(":")
                if (eqIndex != -1) {
                    val key = part.substring(0, eqIndex)
                    val value = part.substring(eqIndex + 1)
                    when (key) {
                        "FAVORITES" -> {
                            val idList = value.split(",").filter { it.isNotEmpty() }
                            viewModelScope.launch {
                                idList.forEach { id ->
                                    if (!repository.favorites.first().any { it.id == id }) {
                                        repository.toggleFavorite(id)
                                    }
                                }
                            }
                        }
                        "PRESET" -> {
                            applyEqualizerPreset(value)
                        }
                        "BASS" -> {
                            val level = value.toIntOrNull() ?: 0
                            setBassBoost(level)
                        }
                        "VIRT" -> {
                            val level = value.toIntOrNull() ?: 0
                            setVirtualizer(level)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            // failed to restore
        }
    }

    fun moveToRecycleBin(songIds: List<String>) {
        if (songIds.isEmpty()) return
        viewModelScope.launch {
            // First stop/skip playback if current playing song is being moved to recycle bin
            songIds.forEach { songId ->
                val currentPlaying = playerManager.currentSong.value
                if (currentPlaying != null && currentPlaying.id == songId) {
                    val queue = playerManager.currentQueue.value
                    if (queue.size > 1) {
                        playerManager.next()
                        playerManager.removeFromQueue(songId)
                    } else {
                        playerManager.clearQueue()
                    }
                } else {
                    playerManager.removeFromQueue(songId)
                }
            }
            
            repository.moveToRecycleBin(songIds)
            clearMultiSelect()
            android.widget.Toast.makeText(context, "Moved to Recycle Bin (stays for 30 days).", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun restoreFromRecycleBin(songIds: List<String>) {
        if (songIds.isEmpty()) return
        viewModelScope.launch {
            repository.restoreSongsFromRecycleBin(songIds)
            clearMultiSelect()
            android.widget.Toast.makeText(context, "Restored successfully.", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun permanentlyDeleteFromRecycleBin(songIds: List<String>) {
        if (songIds.isEmpty()) return
        // We can reuse requestDeleteSongs logic to handle physical file deletions and permission prompts!
        viewModelScope.launch {
            val recycleBinSongsList = repository.recycleBinSongs.first()
            val songsToPermanentlyDelete = recycleBinSongsList.filter { it.id in songIds }.map { it.toSong() }
            if (songsToPermanentlyDelete.isEmpty()) return@launch
            
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                try {
                    val uris = songsToPermanentlyDelete.mapNotNull {
                        try {
                            android.content.ContentUris.withAppendedId(
                                android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                                it.id.toLong()
                            )
                        } catch (e: Exception) {
                            null
                        }
                    }
                    if (uris.isNotEmpty()) {
                        val pi = android.provider.MediaStore.createDeleteRequest(context.contentResolver, uris)
                        pendingDeleteSongIds.value = songIds
                        deletePendingIntent.value = pi
                    } else {
                        performDirectDeletion(songsToPermanentlyDelete)
                    }
                } catch (e: Exception) {
                    Log.e("MusicViewModel", "Error creating delete request", e)
                    performDirectDeletion(songsToPermanentlyDelete)
                }
            } else {
                performDirectDeletion(songsToPermanentlyDelete)
            }
        }
    }

    fun emptyRecycleBin() {
        viewModelScope.launch {
            val recycleBinSongsList = repository.recycleBinSongs.first()
            if (recycleBinSongsList.isNotEmpty()) {
                permanentlyDeleteFromRecycleBin(recycleBinSongsList.map { it.id })
            } else {
                android.widget.Toast.makeText(context, "Recycle Bin is already empty.", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Factory Provider
    companion object {
        fun provideFactory(context: Context): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val db = com.skt.music.di.ServiceLocator.provideDatabase(context)
                val repo = com.skt.music.di.ServiceLocator.provideRepository(context)
                val sm = com.skt.music.di.ServiceLocator.provideSettingsManager(context)
                val pm = com.skt.music.di.ServiceLocator.providePlayerManager(context)
                return MusicViewModel(context.applicationContext, repo, sm, pm) as T
            }
        }
    }
}
