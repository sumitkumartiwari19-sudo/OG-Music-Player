package com.skt.music

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModelProvider
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.skt.music.redesign.AlbumUi
import com.skt.music.redesign.AppUiState
import com.skt.music.redesign.ArtistUi
import com.skt.music.redesign.FolderUi
import com.skt.music.redesign.GenreUi
import com.skt.music.redesign.LibraryUi
import com.skt.music.redesign.PlaylistUi
import com.skt.music.redesign.SktApp
import com.skt.music.redesign.SktSettingsStore
import com.skt.music.redesign.SongUi
import com.skt.music.data.local.entity.PlaylistEntity
import com.skt.music.data.local.entity.PlaylistSongEntity
import com.skt.music.data.local.entity.SongEntity
import com.skt.music.di.ServiceLocator
import com.skt.music.viewmodel.MusicViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val openPlayerRequest = androidx.compose.runtime.mutableIntStateOf(0)
    private val openLyricsRequest = androidx.compose.runtime.mutableIntStateOf(0)

    companion object {
        private val processSilentRefreshDone = java.util.concurrent.atomic.AtomicBoolean(false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // One-time v7 migration (lock screen ON), v8 minDuration migration, v12 genre/year UPDATE-only rescan, and v17 demo cleanup
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val store = SktSettingsStore(applicationContext)
                store.runLockScreenV7Migration()
                store.runDarknessDefaultsV23Migration()
                store.runPlayerLayoutV26Migration()
                val legacyHideShort = store.readLegacyHideShortFlag()
                val settingsManager = ServiceLocator.provideSettingsManager(applicationContext)
                settingsManager.migrateMinDurationIfNeeded(legacyHideShort)
                if (!store.isDemoCleanupV17Done()) {
                    val repo = ServiceLocator.provideRepository(applicationContext)
                    repo.purgeDemoData()
                    settingsManager.removePlayCountsWithPrefix("demo_")
                    val pm = ServiceLocator.providePlayerManager(applicationContext)
                    kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
                        val hasDemo = pm.currentSong.value?.id?.startsWith("demo_") == true ||
                            pm.currentQueue.value.any { it.id.startsWith("demo_") }
                        if (hasDemo) {
                            pm.clearQueue()
                        }
                    }
                    val snap = settingsManager.getWidgetSnapshot()
                    if (snap.songId.startsWith("demo_")) {
                        settingsManager.saveWidgetSnapshot(com.skt.music.widget.WidgetSnapshot())
                        try {
                            ServiceLocator.provideMusicWidgetUpdater(applicationContext).clearSnapshotAndRefresh()
                        } catch (_: Exception) {}
                    }
                    store.setDemoCleanupV17Done()
                }
                if (!store.isLibraryMetaV12Done()) {
                    val repo = ServiceLocator.provideRepository(applicationContext)
                    if (repo.getSongsCountOnce() > 0) {
                        repo.rescanGenreAndYearMetadata()
                    }
                    store.setLibraryMetaV12Done()
                }
                if (!store.isLyricsRankV31Done()) {
                    ServiceLocator.provideLyricsRepository(applicationContext).clearCache()
                    ServiceLocator.provideLyricsLoader(applicationContext).clearCache()
                    store.setLyricsRankV31Done()
                }
            } catch (_: Exception) {}
        }

        // Check for updates after the first frame on app start and every 6 hours while active
        window.decorView.post {
            lifecycleScope.launch(Dispatchers.IO) {
                val sixHours = 6 * 60 * 60 * 1000L
                val settingsManager = ServiceLocator.provideSettingsManager(applicationContext)
                val store = SktSettingsStore(applicationContext)
                val updateManager = ServiceLocator.provideAppUpdateManager(applicationContext)
                while (true) {
                    try {
                        val autoEnabled = store.boolFlow("auto_update", true).first()
                        val lastCheckTime = settingsManager.lastUpdateCheckTime.first()
                        val now = System.currentTimeMillis()
                        if (autoEnabled && now - lastCheckTime >= sixHours) {
                            updateManager.checkForUpdates(isManual = false)
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("MainActivity", "Automatic update check failed", e)
                    }
                    kotlinx.coroutines.delay(sixHours)
                }
            }
        }

        val appUiStateFlow: StateFlow<AppUiState> = buildAppUiStateFlow()

        setContent {
            val context = LocalContext.current
            val viewModel: MusicViewModel = viewModel(
                factory = MusicViewModel.provideFactory(context)
            )
            val bridge = remember(context) { ServiceLocator.providePlayerBridge(context.applicationContext) }
            val songActions = remember(context) { ServiceLocator.provideSongActions(context.applicationContext) }
            val libraryActions = remember(context) { ServiceLocator.provideLibraryActions(context.applicationContext) }
            val settingsStore = remember(context) { SktSettingsStore(context.applicationContext) }

            // Permissions handling for storage access
            val hasStoragePermissionInitial = remember(context) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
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
            var storagePermissionGranted by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(hasStoragePermissionInitial)
            }
            val missingPermissions = remember(context) {
                val list = mutableListOf<String>()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    if (androidx.core.content.ContextCompat.checkSelfPermission(
                            context,
                            android.Manifest.permission.READ_MEDIA_AUDIO
                        ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        list.add(android.Manifest.permission.READ_MEDIA_AUDIO)
                    }
                    if (androidx.core.content.ContextCompat.checkSelfPermission(
                            context,
                            android.Manifest.permission.POST_NOTIFICATIONS
                        ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        list.add(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                } else {
                    if (androidx.core.content.ContextCompat.checkSelfPermission(
                            context,
                            android.Manifest.permission.READ_EXTERNAL_STORAGE
                        ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        list.add(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                    }
                }
                list.toTypedArray()
            }

            val audioPermissionsToRequest = remember {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    arrayOf(android.Manifest.permission.READ_MEDIA_AUDIO)
                } else {
                    arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                }
            }

            val launcher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestMultiplePermissions()
            ) { results ->
                val storageGranted = results[android.Manifest.permission.READ_MEDIA_AUDIO] == true ||
                        results[android.Manifest.permission.READ_EXTERNAL_STORAGE] == true
                if (storageGranted) {
                    storagePermissionGranted = true
                    processSilentRefreshDone.set(true)
                    viewModel.scanLocalFiles()
                }
            }

            LaunchedEffect(Unit) {
                if (missingPermissions.isNotEmpty()) {
                    launcher.launch(missingPermissions)
                }
                // Warm initial Songs sort preference synchronously off main thread before user visits Songs
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    settingsStore.getSongsSortInitialSync()
                }
            }

            androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_START) {
                viewModel.setAppForegroundState(true)
            }
            androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                viewModel.setAppForegroundState(false)
            }

            val isScanning by viewModel.isScanning.collectAsState()
            val hasCompletedScan by viewModel.hasCompletedScan.collectAsState()
            val enrichProgress by viewModel.enrichProgress.collectAsState()

            SktApp(
                bridge = bridge,
                appState = appUiStateFlow,
                songActions = songActions,
                libraryActions = libraryActions,
                store = settingsStore,
                openPlayerRequest = openPlayerRequest.intValue,
                openLyricsRequest = openLyricsRequest.intValue,
                onRescan = { viewModel.scanLocalFiles() },
                onPullRefresh = { onDone ->
                    viewModel.refreshLibrarySilently(userInitiated = true, onDone = onDone)
                },
                storagePermissionGranted = storagePermissionGranted,
                isScanning = isScanning,
                hasCompletedScan = hasCompletedScan,
                enrichProgress = enrichProgress,
                onRequestStoragePermission = {
                    launcher.launch(audioPermissionsToRequest)
                },
                onStartupSilentRefresh = {
                    if (!viewModel.consumeStartupImmediateScanFlag() && processSilentRefreshDone.compareAndSet(false, true)) {
                        viewModel.refreshLibrarySilently()
                    }
                }
            )
        }

        // Handle external audio intent on launch
        handleIntent(intent)

        // Check and display last crash report if present
        checkAndShowCrashReport()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        try {
            ServiceLocator.provideRepository(applicationContext).appInForeground = true
        } catch (_: Exception) {}
    }

    override fun onStop() {
        super.onStop()
        try {
            ServiceLocator.provideRepository(applicationContext).appInForeground = false
            ServiceLocator.providePlayerManager(applicationContext).savePlaybackSessionAsync()
        } catch (_: Exception) {}
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        try {
            ServiceLocator.providePlayerManager(applicationContext).savePlaybackSessionAsync()
        } catch (_: Exception) {}
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        if (intent.getBooleanExtra("open_lyrics", false)) {
            openPlayerRequest.intValue = openPlayerRequest.intValue + 1
            openLyricsRequest.intValue = openLyricsRequest.intValue + 1
            intent.removeExtra("open_lyrics")
            intent.removeExtra("open_player")
        } else if (intent.getBooleanExtra("open_player", false)) {
            openPlayerRequest.intValue = openPlayerRequest.intValue + 1
            intent.removeExtra("open_player")
        }
        if (intent.action == Intent.ACTION_VIEW) {
            val uri = intent.data ?: return
            val viewModel = ViewModelProvider(this, MusicViewModel.provideFactory(this))[MusicViewModel::class.java]
            lifecycleScope.launch {
                val song = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    resolveUriToSong(this@MainActivity, uri)
                }
                viewModel.playSong(song, listOf(song))
            }
        }
    }

    private fun resolveUriToSong(context: Context, uri: android.net.Uri): SongEntity {
        var displayName = "External Audio File"
        var duration = 0L

        if (uri.scheme == "content") {
            var cursor: Cursor? = null
            try {
                cursor = context.contentResolver.query(uri, null, null, null, null)
                if (cursor != null && cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex != -1) {
                        displayName = cursor.getString(nameIndex) ?: "External Audio File"
                    }
                    val durationIndex = cursor.getColumnIndex(android.provider.MediaStore.Audio.Media.DURATION)
                    if (durationIndex != -1) {
                        duration = cursor.getLong(durationIndex)
                    }
                }
            } catch (_: Exception) {
            } finally {
                cursor?.close()
            }
        } else if (uri.scheme == "file") {
            displayName = uri.lastPathSegment ?: "Local Audio File"
        } else {
            val path = uri.path
            if (path != null) {
                displayName = path.substringAfterLast('/')
            }
        }

        val title = displayName.substringBeforeLast('.')

        return SongEntity(
            id = "external_${System.currentTimeMillis()}",
            title = title,
            artist = "Local Source",
            album = "File Manager",
            filePath = uri.toString(),
            duration = if (duration > 0) duration else 240000L,
            albumArtUri = null,
            dateAdded = System.currentTimeMillis(),
            trackNumber = 0,
            lyricText = null
        )
    }

    private fun checkAndShowCrashReport() {
        try {
            val prefs = getSharedPreferences("crash_reports", Context.MODE_PRIVATE)
            val crashData = prefs.getString("last_crash", null)
            if (!crashData.isNullOrBlank()) {
                prefs.edit().remove("last_crash").apply()

                val textView = android.widget.TextView(this).apply {
                    text = crashData
                    setTextIsSelectable(true)
                    setPadding(40, 30, 40, 30)
                    textSize = 13f
                }

                AlertDialog.Builder(this)
                    .setTitle("App Crash Log")
                    .setView(textView)
                    .setPositiveButton("Close") { dialog, _ -> dialog.dismiss() }
                    .setNeutralButton("Copy Log") { dialog, _ ->
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                        val clip = android.content.ClipData.newPlainText("Crash Log", crashData)
                        clipboard?.setPrimaryClip(clip)
                        Toast.makeText(this, "Crash log copied to clipboard", Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                    }
                    .setCancelable(true)
                    .show()
            }
        } catch (_: Exception) {
        }
    }

    private fun buildAppUiStateFlow(): StateFlow<AppUiState> {
        val repo = ServiceLocator.provideRepository(applicationContext)
        val settingsManager = ServiceLocator.provideSettingsManager(applicationContext)
        val settingsStore = SktSettingsStore(applicationContext)
        val libraryBaseFlow = combine(
            repo.recentlyPlayed,
            repo.allPlaylists,
            repo.allPlaylistSongs,
            repo.allArtists,
            repo.allAlbums,
            repo.folderPaths
        ) { args: Array<Any?> ->
            @Suppress("UNCHECKED_CAST")
            val recent = args[0] as List<SongEntity>
            @Suppress("UNCHECKED_CAST")
            val playlists = args[1] as List<PlaylistEntity>
            @Suppress("UNCHECKED_CAST")
            val playlistSongs = args[2] as List<PlaylistSongEntity>
            @Suppress("UNCHECKED_CAST")
            val artists = args[3] as List<com.skt.music.data.local.entity.ArtistEntity>
            @Suppress("UNCHECKED_CAST")
            val albums = args[4] as List<com.skt.music.data.local.entity.AlbumEntity>
            @Suppress("UNCHECKED_CAST")
            val folders = args[5] as List<String>
            LibrarySnapshot(
                recent = recent,
                playlists = playlists,
                playlistSongs = playlistSongs,
                artistsCount = artists.size,
                albumsCount = albums.size,
                albumArts = albums.map { it.albumArtUri },
                foldersCount = folders.size
            )
        }
        val extraFlow = combine(
            settingsManager.playCounts,
            settingsManager.fullPlayCounts,
            settingsStore.pinFavoritesFlow,
            settingsStore.pinFavoritesOrderFlow
        ) { counts, fullCounts, favPinned, favOrder ->
            ExtraSnapshot(counts, fullCounts, favPinned, favOrder)
        }
        val storageMonitor = ServiceLocator.provideStorageMonitor(applicationContext)
        val filterFlow = combine(
            settingsManager.minDuration,
            settingsManager.maxDuration,
            settingsManager.skipFolders,
            settingsManager.forceIncludeFolders,
            settingsManager.excludedFolderPaths,
            storageMonitor.mountedVolumeRoots
        ) { args: Array<Any?> ->
            @Suppress("UNCHECKED_CAST")
            FilterSnapshot(
                minDur = args[0] as Int,
                maxDur = args[1] as Int,
                skipFolders = args[2] as String,
                forceIncludeFolders = args[3] as String,
                excluded = args[4] as Set<String>,
                mountedRoots = args[5] as Set<String>
            )
        }
        val songUiCache = HashMap<String, Pair<SongEntity, SongUi>>()
        fun mappedSongUi(song: SongEntity, isFav: Boolean): SongUi {
            val cached = songUiCache[song.id]
            if (cached != null && cached.first == song && cached.second.isFavorite == isFav) {
                return cached.second
            }
            return song.toSongUi(isFav).also { songUiCache[song.id] = song to it }
        }
        val firstSongsEmissionSeen = java.util.concurrent.atomic.AtomicBoolean(false)
        @OptIn(FlowPreview::class)
        return combine(
            repo.allSongs.distinctUntilChanged().debounce {
                if (!firstSongsEmissionSeen.get()) 0L else 400L
            },
            repo.favorites,
            libraryBaseFlow,
            filterFlow,
            extraFlow
        ) { allSongsRaw, favoritesRaw, lib, filter, extra ->
            firstSongsEmissionSeen.set(true)
            val mountedRoots = filter.mountedRoots
            val allSongs = allSongsRaw.filterNot {
                com.skt.music.util.StorageMonitor.isPathOnUnmountedVolume(it.filePath, mountedRoots)
            }
            val favorites = favoritesRaw.filterNot {
                com.skt.music.util.StorageMonitor.isPathOnUnmountedVolume(it.filePath, mountedRoots)
            }
            val recentFiltered = lib.recent.filterNot {
                com.skt.music.util.StorageMonitor.isPathOnUnmountedVolume(it.filePath, mountedRoots)
            }
            val skipRules = com.skt.music.data.local.SettingsManager.deserializeFolders(filter.skipFolders).map { parseFolderRule(it.uri) }
            val forceRules = com.skt.music.data.local.SettingsManager.deserializeFolders(filter.forceIncludeFolders).map { parseFolderRule(it.uri) }
            val filteredSongs = allSongs.filter { song ->
                if (forceRules.any { matchesFolderRule(song.filePath, it) }) {
                    true
                } else if (skipRules.any { matchesFolderRule(song.filePath, it) }) {
                    false
                } else {
                    val durationS = (song.duration / 1000).toInt()
                    val tooShort = filter.minDur > 0 && durationS in 1 until filter.minDur
                    val tooLong = filter.maxDur > 0 && durationS > filter.maxDur
                    if (tooShort || tooLong) {
                        false
                    } else {
                        val folder = song.filePath.substringBeforeLast('/', "")
                        filter.excluded.none { p -> folder == p || folder.startsWith("$p/") }
                    }
                }
            }
            val favIds = favorites.mapTo(HashSet()) { it.id }
            val allSongUiByRawId = HashMap<String, SongUi>(allSongs.size)
            for (song in allSongs) {
                allSongUiByRawId[song.id] = mappedSongUi(song, song.id in favIds)
            }
            if (songUiCache.size > allSongs.size * 2 && allSongs.isNotEmpty()) {
                songUiCache.keys.retainAll(allSongUiByRawId.keys)
            }
            val songUis = filteredSongs.map { allSongUiByRawId[it.id] ?: mappedSongUi(it, it.id in favIds) }
            val favoriteUis = favorites.map { allSongUiByRawId[it.id] ?: mappedSongUi(it, true) }
            val recentUis = recentFiltered.map { allSongUiByRawId[it.id] ?: mappedSongUi(it, it.id in favIds) }

            val songsByPlaylistId = lib.playlistSongs.groupBy { it.playlistId }
            val playlistSongsMap = HashMap<Long, List<SongUi>>(lib.playlists.size)
            val playlistUis = lib.playlists.map { pl ->
                val ordered = songsByPlaylistId[pl.playlistId]
                    .orEmpty()
                    .sortedBy { it.position }
                    .mapNotNull { allSongUiByRawId[it.songId] }
                playlistSongsMap[pl.playlistId] = ordered
                val arts = ordered.mapNotNull { it.artUri }.distinct().take(4)
                PlaylistUi(
                    id = pl.playlistId,
                    name = pl.playlistName,
                    songCount = ordered.size,
                    durationMs = ordered.sumOf { it.durationMs },
                    coverUri = pl.coverUri,
                    animatedCoverUri = pl.animatedCoverUri,
                    pinned = pl.pinned,
                    pinOrder = pl.pinOrder,
                    arts = arts,
                    createdAt = pl.createdAt
                )
            }

            val uiPlayCounts = HashMap<Long, Int>(extra.playCounts.size)
            for ((rawId, count) in extra.playCounts) {
                uiPlayCounts[ServiceLocator.rememberSongMapping(rawId)] = count
            }
            val uiFullPlayCounts = HashMap<Long, Int>(extra.fullPlayCounts.size)
            for ((rawId, count) in extra.fullPlayCounts) {
                uiFullPlayCounts[ServiceLocator.rememberSongMapping(rawId)] = count
            }

            val recentRankById = HashMap<Long, Int>(recentUis.size)
            recentUis.forEachIndexed { idx, s -> recentRankById.putIfAbsent(s.id, idx) }

            val artists = songUis
                .groupBy { it.artist }
                .entries
                .map { (name, list) ->
                    ArtistUi(
                        name = name,
                        songCount = list.size,
                        artUri = list.firstOrNull { !it.artUri.isNullOrBlank() }?.artUri,
                        firstAddedAt = list.minOfOrNull { it.dateAdded } ?: 0L,
                        lastAddedAt = list.maxOfOrNull { it.dateAdded } ?: 0L,
                        playCount = list.sumOf { uiPlayCounts[it.id] ?: 0 },
                        lastPlayedRank = list.minOfOrNull { recentRankById[it.id] ?: Int.MAX_VALUE } ?: Int.MAX_VALUE
                    )
                }

            val albums = songUis
                .groupBy { it.album.lowercase() + "|" + it.artist.lowercase() }
                .entries
                .map { (key, list) ->
                    val first = list.first()
                    AlbumUi(
                        id = key,
                        name = first.album.ifBlank { "Unknown album" },
                        artist = first.artist,
                        artUri = list.firstOrNull { !it.artUri.isNullOrBlank() }?.artUri,
                        songCount = list.size,
                        year = list.maxOfOrNull { it.year } ?: 0,
                        lastAddedAt = list.maxOfOrNull { it.dateAdded } ?: 0L,
                        firstAddedAt = list.minOfOrNull { it.dateAdded } ?: 0L,
                        playCount = list.sumOf { uiPlayCounts[it.id] ?: 0 },
                        lastPlayedRank = list.minOfOrNull { recentRankById[it.id] ?: Int.MAX_VALUE } ?: Int.MAX_VALUE
                    )
                }

            val folders = songUis
                .groupBy { it.path.substringBeforeLast('/', "") }
                .entries
                .filter { it.key.isNotEmpty() }
                .map { (path, list) ->
                    FolderUi(
                        path = path,
                        name = path.substringAfterLast('/').ifBlank { path },
                        songCount = list.size
                    )
                }

            val genres = songUis
                .groupBy { it.genre }
                .entries
                .map { (name, list) ->
                    val arts = list.mapNotNull { it.artUri }.filter { it.isNotBlank() }.distinct().take(4)
                    GenreUi(
                        name = name,
                        songCount = list.size,
                        artUri = arts.firstOrNull(),
                        artUris = arts
                    )
                }

            val favArts = favorites.mapNotNull { it.albumArtUri }.distinct().take(3)
            val artistArts = artists.mapNotNull { it.artUri }.distinct().take(3)
            val albumArts = albums.mapNotNull { it.artUri }.distinct().take(3)
            val mixArts = songUis.mapNotNull { it.artUri }.distinct().take(16)
            val picks = (recentUis.take(4) + songUis.filter { s -> recentUis.none { it.id == s.id } })
                .distinctBy { it.id }
                .take(12)
            AppUiState(
                songs = songUis,
                songsLoaded = true,
                favorites = favoriteUis,
                playlists = playlistUis,
                playlistSongs = playlistSongsMap,
                artists = artists,
                albums = albums,
                folders = folders,
                genres = genres,
                playCounts = uiPlayCounts,
                fullPlayCounts = uiFullPlayCounts,
                favoritesPinned = extra.favPinned,
                favoritesPinOrder = extra.favOrder,
                picks = picks,
                mixArts = mixArts,
                library = LibraryUi(
                    recent = recentUis,
                    favoriteArts = favArts,
                    playlistsCount = playlistUis.size,
                    artistsCount = artists.size,
                    artistArts = artistArts,
                    albumsCount = albums.size,
                    albumArts = albumArts,
                    foldersCount = folders.size,
                    genresCount = genres.size
                )
            )
        }
            .flowOn(Dispatchers.Default)
            .stateIn(lifecycleScope, SharingStarted.WhileSubscribed(5_000), AppUiState())
    }

    private data class ExtraSnapshot(
        val playCounts: Map<String, Int>,
        val fullPlayCounts: Map<String, Int>,
        val favPinned: Boolean,
        val favOrder: Int
    )

    private data class FilterSnapshot(
        val minDur: Int,
        val maxDur: Int,
        val skipFolders: String,
        val forceIncludeFolders: String,
        val excluded: Set<String>,
        val mountedRoots: Set<String>
    )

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
            ParsedFolderRule(parts.getOrNull(0) ?: "", parts.getOrNull(1) ?: "", "")
        } catch (_: Exception) {
            try {
                val decoded = android.net.Uri.decode(treeUriStr)
                ParsedFolderRule("", "", decoded.substringAfterLast('/', ""))
            } catch (_: Exception) {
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
        return when {
            storageType == "primary" -> {
                if (relativePath.isEmpty()) {
                    songPath.startsWith("/storage/emulated/0") || songPath.contains("/sdcard")
                } else {
                    val target = "/$relativePath/"
                    val targetEnd = "/$relativePath"
                    songPath.contains(target, ignoreCase = true) || songPath.endsWith(targetEnd, ignoreCase = true)
                }
            }
            storageType.isNotEmpty() -> {
                if (relativePath.isEmpty()) {
                    songPath.contains("/$storageType", ignoreCase = true)
                } else {
                    val target = "/$relativePath/"
                    val targetEnd = "/$relativePath"
                    val hasRelative = songPath.contains(target, ignoreCase = true) || songPath.endsWith(targetEnd, ignoreCase = true)
                    hasRelative && songPath.contains(storageType, ignoreCase = true)
                }
            }
            else -> false
        }
    }

    private fun SongEntity.toSongUi(isFavorite: Boolean): SongUi {
        val cleanArtist = if (artist.isBlank() || artist.equals("<unknown>", ignoreCase = true)) {
            "Unknown artist"
        } else artist
        return SongUi(
            id = ServiceLocator.rememberSongMapping(id),
            title = title,
            artist = cleanArtist,
            album = album,
            durationMs = duration,
            artUri = albumArtUri,
            path = filePath,
            isFavorite = isFavorite,
            hasEmbeddedArt = !albumArtUri.isNullOrBlank(),
            dateAdded = dateAdded,
            trackNumber = trackNumber,
            genre = genre?.trim().takeUnless { it.isNullOrEmpty() } ?: "Unknown",
            year = year
        )
    }

    private data class LibrarySnapshot(
        val recent: List<SongEntity>,
        val playlists: List<PlaylistEntity>,
        val playlistSongs: List<PlaylistSongEntity>,
        val artistsCount: Int,
        val albumsCount: Int,
        val albumArts: List<String?>,
        val foldersCount: Int
    )
}
