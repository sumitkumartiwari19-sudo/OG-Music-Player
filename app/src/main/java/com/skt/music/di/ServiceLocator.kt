package com.skt.music.di

import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.widget.Toast
import com.skt.music.redesign.LibraryActions
import com.skt.music.redesign.Media3PlayerBridge
import com.skt.music.redesign.PinOrderEntry
import com.skt.music.redesign.PlayerBridge
import com.skt.music.redesign.SktSettingsStore
import com.skt.music.redesign.SongActions
import com.skt.music.redesign.SongUi
import com.skt.music.redesign.networkAllowed
import com.skt.music.data.local.SettingsManager
import com.skt.music.data.local.database.MusicDatabase
import com.skt.music.data.local.entity.SongEntity
import com.skt.music.data.repository.MusicRepository
import com.skt.music.player.PlayerManager
import com.skt.music.data.remote.LrclibService
import com.skt.music.data.remote.LyricsOvhService
import com.skt.music.data.remote.NetEaseService
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.ConcurrentHashMap

object ServiceLocator {
    @Volatile
    private var database: MusicDatabase? = null

    @Volatile
    private var settingsManager: SettingsManager? = null

    @Volatile
    private var repository: MusicRepository? = null

    @Volatile
    private var playerManager: PlayerManager? = null

    @Volatile
    private var lrclibService: LrclibService? = null

    @Volatile
    private var lyricsOvhService: LyricsOvhService? = null

    @Volatile
    private var netEaseService: NetEaseService? = null

    @Volatile
    private var lyricsRepository: com.skt.music.data.repository.LyricsRepository? = null

    @Volatile
    private var boundAppContext: Context? = null

    private fun ensureAppContext(context: Context): Context {
        val appCtx = context.applicationContext ?: context
        if (boundAppContext !== appCtx) {
            synchronized(this) {
                if (boundAppContext !== appCtx) {
                    musicWidgetUpdater?.release()
                    musicWidgetUpdater = null
                    lockScreenLauncher?.release()
                    lockScreenLauncher = null
                    favoritesSyncJob?.cancel()
                    favoritesSyncJob = null
                    favoriteSongIds = emptySet()
                    songIdCache.clear()
                    playerBridge = null
                    songActions = null
                    libraryActions = null
                    settingsManager = null
                    appearanceRepository = null
                    appUpdateManager = null
                    storageMonitor?.release()
                    storageMonitor = null
                    boundAppContext = appCtx
                }
            }
        }
        return appCtx
    }

    fun provideDatabase(context: Context): MusicDatabase {
        val appCtx = ensureAppContext(context)
        return database ?: synchronized(this) {
            val db = MusicDatabase.getDatabase(appCtx)
            database = db
            db
        }
    }

    fun provideLrclibService(): LrclibService {
        return lrclibService ?: synchronized(this) {
            val moshi = Moshi.Builder()
                .add(KotlinJsonAdapterFactory())
                .build()
            val retrofit = Retrofit.Builder()
                .baseUrl("https://lrclib.net/")
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()
            val service = retrofit.create(LrclibService::class.java)
            lrclibService = service
            service
        }
    }

    fun provideLyricsOvhService(): LyricsOvhService {
        return lyricsOvhService ?: synchronized(this) {
            val moshi = Moshi.Builder()
                .add(KotlinJsonAdapterFactory())
                .build()
            val retrofit = Retrofit.Builder()
                .baseUrl("https://api.lyrics.ovh/")
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()
            val service = retrofit.create(LyricsOvhService::class.java)
            lyricsOvhService = service
            service
        }
    }

    fun provideNetEaseService(): NetEaseService {
        return netEaseService ?: synchronized(this) {
            val moshi = Moshi.Builder()
                .add(KotlinJsonAdapterFactory())
                .build()
            val retrofit = Retrofit.Builder()
                .baseUrl("https://music.163.com/")
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()
            val service = retrofit.create(NetEaseService::class.java)
            netEaseService = service
            service
        }
    }

    fun provideLyricsRepository(context: Context): com.skt.music.data.repository.LyricsRepository {
        return lyricsRepository ?: synchronized(this) {
            val repo = com.skt.music.data.repository.LyricsRepository(
                context = context.applicationContext,
                lyricsCacheDao = provideDatabase(context).lyricsCacheDao(),
                lrclibService = provideLrclibService(),
                lyricsOvhService = provideLyricsOvhService(),
                netEaseService = provideNetEaseService(),
                settingsManager = provideSettingsManager(context)
            )
            lyricsRepository = repo
            repo
        }
    }

    fun provideSettingsManager(context: Context): SettingsManager {
        val appCtx = ensureAppContext(context)
        return settingsManager ?: synchronized(this) {
            val sm = SettingsManager(appCtx)
            settingsManager = sm
            sm
        }
    }

    fun provideRepository(context: Context): MusicRepository {
        val appCtx = ensureAppContext(context)
        return repository ?: synchronized(this) {
            val db = provideDatabase(appCtx)
            val repo = MusicRepository(
                context = appCtx,
                songDao = db.songDao(),
                playlistDao = db.playlistDao(),
                playbackDao = db.playbackDao(),
                recycleBinDao = db.recycleBinDao()
            )
            repository = repo
            repo
        }
    }

    @Volatile
    private var appearanceRepository: com.skt.music.data.repository.AppearanceRepository? = null

    fun provideAppearanceRepository(context: Context): com.skt.music.data.repository.AppearanceRepository {
        val appCtx = ensureAppContext(context)
        return appearanceRepository ?: synchronized(this) {
            val repo = com.skt.music.data.repository.AppearanceRepository(appCtx)
            appearanceRepository = repo
            repo
        }
    }

    fun providePlayerManager(context: Context): PlayerManager {
        val appCtx = ensureAppContext(context)
        return playerManager ?: synchronized(this) {
            val pm = PlayerManager(
                context = appCtx,
                repository = provideRepository(appCtx)
            )
            playerManager = pm
            pm
        }
    }

    @Volatile
    private var appUpdateManager: com.skt.music.update.AppUpdateManager? = null

    @Volatile
    private var storageMonitor: com.skt.music.util.StorageMonitor? = null

    fun provideStorageMonitor(context: Context): com.skt.music.util.StorageMonitor {
        val appCtx = ensureAppContext(context)
        return storageMonitor ?: synchronized(this) {
            storageMonitor ?: com.skt.music.util.StorageMonitor(appCtx).also {
                storageMonitor = it
            }
        }
    }

    fun provideAppUpdateManager(context: Context): com.skt.music.update.AppUpdateManager {
        val appCtx = ensureAppContext(context)
        return appUpdateManager ?: synchronized(this) {
            val manager = com.skt.music.update.AppUpdateManager(
                context = appCtx,
                settingsManager = provideSettingsManager(appCtx)
            )
            appUpdateManager = manager
            manager
        }
    }

    @Volatile
    private var musicWidgetUpdater: com.skt.music.widget.MusicWidgetUpdater? = null

    fun provideMusicWidgetUpdater(context: Context): com.skt.music.widget.MusicWidgetUpdater {
        val appCtx = ensureAppContext(context)
        return musicWidgetUpdater ?: synchronized(this) {
            musicWidgetUpdater ?: run {
                val updater = com.skt.music.widget.MusicWidgetUpdater(
                    context = appCtx,
                    playerManager = providePlayerManager(appCtx),
                    repository = provideRepository(appCtx),
                    settingsManager = provideSettingsManager(appCtx),
                    appearanceRepository = provideAppearanceRepository(appCtx)
                )
                musicWidgetUpdater = updater
                updater
            }
        }
    }

    @Volatile
    private var lockScreenLauncher: com.skt.music.lockscreen.LockScreenLauncher? = null

    fun provideLockScreenLauncher(context: Context): com.skt.music.lockscreen.LockScreenLauncher {
        val appCtx = ensureAppContext(context)
        return lockScreenLauncher ?: synchronized(this) {
            lockScreenLauncher ?: run {
                val launcher = com.skt.music.lockscreen.LockScreenLauncher(
                    context = appCtx,
                    playerManager = providePlayerManager(appCtx),
                    settingsManager = provideSettingsManager(appCtx)
                )
                lockScreenLauncher = launcher
                launcher
            }
        }
    }

    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val songIdCache = ConcurrentHashMap<Long, String>()

    @Volatile
    private var favoriteSongIds: Set<Long> = emptySet()

    @Volatile
    private var favoritesSyncJob: Job? = null

    @Volatile
    private var playerBridge: PlayerBridge? = null

    @Volatile
    private var songActions: SongActions? = null

    @Volatile
    private var libraryActions: LibraryActions? = null

    @Volatile
    private var sharedLyricsLoader: com.skt.music.redesign.LyricsLoader? = null

    fun provideLyricsLoader(context: Context): com.skt.music.redesign.LyricsLoader {
        val appCtx = ensureAppContext(context)
        return sharedLyricsLoader ?: synchronized(this) {
            sharedLyricsLoader ?: com.skt.music.redesign.LyricsLoader(appCtx).also {
                sharedLyricsLoader = it
            }
        }
    }

    // Optional UI hooks that screens/RootShell can attach for navigation and sheets
    var onOpenQueue: (() -> Unit)? = null
    var onOpenSleepTimer: (() -> Unit)? = null
    var onOpenUpdateSheet: (() -> Unit)? = null
    var onAddToPlaylist: ((SongUi) -> Unit)? = null
    var onGoToAlbum: ((SongUi) -> Unit)? = null
    var onGoToArtist: ((SongUi) -> Unit)? = null
    var onOpenEqualizer: (() -> Unit)? = null
    var onRequestDelete: ((SongUi) -> Unit)? = null

    fun songUiId(songId: String): Long = songId.toLongOrNull() ?: songId.hashCode().toLong()

    fun rememberSongMapping(rawId: String): Long {
        val uid = songUiId(rawId)
        songIdCache[uid] = rawId
        return uid
    }

    private fun ensureFavoritesSynced(repository: MusicRepository) {
        if (favoritesSyncJob?.isActive == true) return
        favoritesSyncJob = mainScope.launch(Dispatchers.IO) {
            repository.favorites.collect { favs ->
                val ids = HashSet<Long>(favs.size)
                for (song in favs) {
                    val uid = songUiId(song.id)
                    songIdCache[uid] = song.id
                    ids.add(uid)
                }
                favoriteSongIds = ids
            }
        }
    }

    private suspend fun resolveSongId(
        songUiId: Long,
        repository: MusicRepository,
        playerManager: PlayerManager
    ): String {
        songIdCache[songUiId]?.let { return it }
        val raw = songUiId.toString()
        repository.getSongById(raw)?.let {
            songIdCache[songUiId] = it.id
            return it.id
        }
        playerManager.currentQueue.value.firstOrNull { songUiId(it.id) == songUiId }?.let {
            songIdCache[songUiId] = it.id
            return it.id
        }
        repository.allSongs.first().firstOrNull { songUiId(it.id) == songUiId }?.let {
            songIdCache[songUiId] = it.id
            return it.id
        }
        return raw
    }

    private suspend fun resolveSongEntity(
        song: SongUi,
        repository: MusicRepository,
        playerManager: PlayerManager
    ): SongEntity {
        val id = resolveSongId(song.id, repository, playerManager)
        repository.getSongById(id)?.let { return it }
        playerManager.currentQueue.value.firstOrNull { it.id == id }?.let { return it }
        return SongEntity(
            id = id,
            title = song.title,
            artist = song.artist,
            album = song.album,
            duration = song.durationMs,
            filePath = song.path,
            albumArtUri = song.artUri,
            dateAdded = System.currentTimeMillis(),
            trackNumber = 0
        )
    }

    fun providePlayerBridge(context: Context): PlayerBridge {
        val appCtx = ensureAppContext(context)
        return playerBridge ?: synchronized(this) {
            playerBridge ?: run {
                val pm = providePlayerManager(appCtx)
                val repo = provideRepository(appCtx)
                val sm = provideSettingsManager(appCtx)
                ensureFavoritesSynced(repo)
                val bridge = Media3PlayerBridge(
                    player = pm.exoPlayer,
                    scope = mainScope,
                    lyricsLoader = provideLyricsLoader(appCtx),
                    canUseNetwork = networkAllowed(appCtx, SktSettingsStore(appCtx)),
                    lyricsEnabledFlow = sm.lyricsEnabled,
                    isFavorite = { id -> id in favoriteSongIds },
                    onToggleFavorite = { songId ->
                        mainScope.launch {
                            val entityId = resolveSongId(songId, repo, pm)
                            repo.toggleFavorite(entityId)
                        }
                    },
                    onOpenQueue = { onOpenQueue?.invoke() },
                    onOpenSleepTimer = { onOpenSleepTimer?.invoke() },
                    onEnsureService = { pm.ensurePlaybackServiceStarted() },
                    onRemoveQueueItem = { index -> pm.removeQueueItemAt(index) },
                    onMoveQueueItem = { from, to -> pm.moveQueueItem(from, to) },
                    onClearUpNext = { pm.clearUpcomingQueue() },
                    onStopAndClear = { pm.clearQueue() },
                    onShuffleUpNext = { pm.shuffleUpcomingQueue() },
                    onPlayRelatedNow = { songUi ->
                        mainScope.launch {
                            val entity = resolveSongEntity(songUi, repo, pm)
                            pm.playRelatedNow(entity)
                        }
                    },
                    durationLookup = { id ->
                        pm.currentQueue.value.firstOrNull { songUiId(it.id) == id }?.duration ?: 0L
                    },
                    sleepTimerFlow = pm.sleepState,
                    onStartSleepTimerMinutes = { mins -> pm.startSleepTimerMinutes(mins) },
                    onStartSleepTimerSongs = { count -> pm.startSleepTimerSongs(count) },
                    onCancelSleepTimer = { pm.cancelSleepTimer() },
                    onAddSleepTime = { mins -> pm.addSleepTime(mins) }
                )
                playerBridge = bridge
                bridge
            }
        }
    }

    fun provideSongActions(context: Context): SongActions {
        val appCtx = ensureAppContext(context)
        return songActions ?: synchronized(this) {
            songActions ?: run {
                val pm = providePlayerManager(appCtx)
                val repo = provideRepository(appCtx)
                ensureFavoritesSynced(repo)
                val actions = object : SongActions {
                    override fun playNext(song: SongUi) {
                        mainScope.launch {
                            val entity = resolveSongEntity(song, repo, pm)
                            pm.playNext(entity)
                            Toast.makeText(appCtx, "Will play next", Toast.LENGTH_SHORT).show()
                        }
                    }

                    override fun addToQueue(song: SongUi) {
                        mainScope.launch {
                            val entity = resolveSongEntity(song, repo, pm)
                            pm.addToQueue(entity)
                            Toast.makeText(appCtx, "Added to queue", Toast.LENGTH_SHORT).show()
                        }
                    }

                    override fun toggleFavorite(song: SongUi) {
                        mainScope.launch {
                            val entityId = resolveSongId(song.id, repo, pm)
                            repo.toggleFavorite(entityId)
                        }
                    }

                    override fun addToPlaylist(song: SongUi) {
                        val hook = onAddToPlaylist
                        if (hook != null) {
                            hook(song)
                            return
                        }
                        mainScope.launch {
                            val entity = resolveSongEntity(song, repo, pm)
                            val playlists = repo.allPlaylists.first()
                            val targetId: Long
                            val targetName: String
                            if (playlists.isNotEmpty()) {
                                targetId = playlists.first().playlistId
                                targetName = playlists.first().playlistName
                            } else {
                                targetName = "SKT Playlist"
                                targetId = repo.createPlaylist(targetName)
                            }
                            repo.addSongToPlaylist(targetId, entity.id)
                            Toast.makeText(appCtx, "Added to $targetName", Toast.LENGTH_SHORT).show()
                        }
                    }

                    override fun share(song: SongUi) {
                        val path = song.path
                        try {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "audio/*"
                                putExtra(Intent.EXTRA_STREAM, Uri.parse(path))
                                putExtra(Intent.EXTRA_SUBJECT, song.title)
                                putExtra(Intent.EXTRA_TEXT, "Listening to ${song.title} by ${song.artist}")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            val chooser = Intent.createChooser(sendIntent, "Share Track").apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            appCtx.startActivity(chooser)
                        } catch (_: Exception) {
                            try {
                                val textIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, "Now playing: ${song.title} by ${song.artist}")
                                }
                                val chooser = Intent.createChooser(textIntent, "Share Track Info").apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                appCtx.startActivity(chooser)
                            } catch (_: Exception) {
                                Toast.makeText(appCtx, "Unable to share track", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }

                    override fun moveToRecycleBin(song: SongUi) {
                        mainScope.launch {
                            val songId = resolveSongId(song.id, repo, pm)
                            val currentPlaying = pm.currentSong.value
                            if (currentPlaying != null && currentPlaying.id == songId) {
                                if (pm.currentQueue.value.size > 1) {
                                    pm.next()
                                    pm.removeFromQueue(songId)
                                } else {
                                    pm.clearQueue()
                                }
                            } else {
                                pm.removeFromQueue(songId)
                            }
                            repo.moveToRecycleBin(listOf(songId))
                            Toast.makeText(appCtx, "Moved to Recycle Bin (stays for 30 days).", Toast.LENGTH_SHORT).show()
                        }
                    }

                    override fun requestDelete(song: SongUi) {
                        onRequestDelete?.invoke(song)
                    }

                    override fun goToAlbum(song: SongUi) {
                        onGoToAlbum?.invoke(song)
                    }

                    override fun goToArtist(song: SongUi) {
                        onGoToArtist?.invoke(song)
                    }

                    override fun openEqualizer() {
                        val hook = onOpenEqualizer
                        if (hook != null) {
                            hook()
                            return
                        }
                        try {
                            val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
                                putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            appCtx.startActivity(intent)
                        } catch (_: Exception) {
                            Toast.makeText(appCtx, "No system equalizer found", Toast.LENGTH_SHORT).show()
                        }
                    }

                    override fun playSongs(songs: List<SongUi>, startIndex: Int, shuffle: Boolean) {
                        if (songs.isEmpty()) return
                        mainScope.launch {
                            val allByUiId = kotlinx.coroutines.withContext(Dispatchers.IO) {
                                repo.allSongs.first().associateBy { rememberSongMapping(it.id) }
                            }
                            val entities = songs.map { ui ->
                                allByUiId[ui.id] ?: SongEntity(
                                    id = songIdCache[ui.id] ?: ui.id.toString(),
                                    title = ui.title,
                                    artist = ui.artist,
                                    album = ui.album,
                                    duration = ui.durationMs,
                                    filePath = ui.path,
                                    albumArtUri = ui.artUri,
                                    dateAdded = System.currentTimeMillis(),
                                    trackNumber = 0
                                )
                            }
                            val safeIndex = startIndex.coerceIn(0, entities.lastIndex)
                            if (pm.isShuffleEnabled.value != shuffle) {
                                pm.toggleShuffle()
                            }
                            pm.playSong(entities[safeIndex], entities)
                        }
                    }
                }
                songActions = actions
                actions
            }
        }
    }

    suspend fun resolveRawSongId(context: Context, songUiId: Long): String {
        val appCtx = ensureAppContext(context)
        val repo = provideRepository(appCtx)
        val pm = providePlayerManager(appCtx)
        return resolveSongId(songUiId, repo, pm)
    }

    suspend fun resolveSongContentUri(context: Context, song: SongUi): Uri? {
        val appCtx = ensureAppContext(context)
        val repo = provideRepository(appCtx)
        val pm = providePlayerManager(appCtx)
        val rawId = resolveSongId(song.id, repo, pm)
        val mediaId = rawId.toLongOrNull() ?: return null
        return android.content.ContentUris.withAppendedId(
            android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            mediaId
        )
    }

    suspend fun finalizeDeletedSong(context: Context, song: SongUi) {
        val appCtx = ensureAppContext(context)
        val repo = provideRepository(appCtx)
        val pm = providePlayerManager(appCtx)
        val sm = provideSettingsManager(appCtx)
        val songId = resolveSongId(song.id, repo, pm)
        kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
            val currentPlaying = pm.currentSong.value
            if (currentPlaying != null && currentPlaying.id == songId) {
                if (pm.currentQueue.value.size > 1) {
                    pm.next()
                    pm.removeFromQueue(songId)
                } else {
                    pm.clearQueue()
                }
            } else {
                pm.removeFromQueue(songId)
            }
        }
        repo.deleteSongsFromDatabase(listOf(songId))
        sm.removePlayCount(songId)
        try {
            provideMusicWidgetUpdater(appCtx).requestFull()
        } catch (_: Exception) {}
    }

    private fun copyUriToInternalCover(context: Context, uriStr: String, prefix: String): String? {
        return try {
            val uri = Uri.parse(uriStr)
            if (uri.scheme == "file") return uriStr
            val mime = context.contentResolver.getType(uri).orEmpty()
            val ext = when {
                mime.contains("gif", ignoreCase = true) -> "gif"
                mime.contains("webp", ignoreCase = true) -> "webp"
                mime.contains("png", ignoreCase = true) -> "png"
                else -> "jpg"
            }
            val dir = java.io.File(context.filesDir, "playlist_covers").apply { mkdirs() }
            val outFile = java.io.File(dir, "${prefix}_${System.currentTimeMillis()}.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return uriStr
            Uri.fromFile(outFile).toString()
        } catch (_: Exception) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    Uri.parse(uriStr),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {}
            uriStr
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        try {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = c.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
        } catch (_: Exception) {}
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Imported Playlist"
    }

    fun provideLibraryActions(context: Context): LibraryActions {
        val appCtx = ensureAppContext(context)
        return libraryActions ?: synchronized(this) {
            libraryActions ?: run {
                val repo = provideRepository(appCtx)
                val pm = providePlayerManager(appCtx)
                val store = SktSettingsStore(appCtx)
                ensureFavoritesSynced(repo)
                val impl = object : LibraryActions {
                    override fun createPlaylist(name: String, onCreated: (Long) -> Unit) {
                        val clean = name.trim()
                        if (clean.isEmpty()) return
                        mainScope.launch {
                            val id = repo.createPlaylist(clean)
                            if (id > 0L) {
                                onCreated(id)
                            } else {
                                Toast.makeText(appCtx, MusicRepository.DUPLICATE_PLAYLIST_ERROR, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }

                    override fun renamePlaylist(id: Long, name: String) {
                        val clean = name.trim()
                        if (clean.isEmpty()) return
                        mainScope.launch {
                            val renamed = repo.renamePlaylist(id, clean)
                            if (!renamed) {
                                Toast.makeText(appCtx, MusicRepository.DUPLICATE_PLAYLIST_ERROR, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }

                    override fun deletePlaylist(id: Long) {
                        mainScope.launch { repo.deletePlaylist(id) }
                    }

                    override fun setPlaylistCover(id: Long, uri: String?) {
                        mainScope.launch {
                            val persisted = if (uri.isNullOrBlank()) null else kotlinx.coroutines.withContext(Dispatchers.IO) {
                                copyUriToInternalCover(appCtx, uri, "pl_cover_$id")
                            }
                            repo.setPlaylistCover(id, persisted)
                        }
                    }

                    override fun setAnimatedCover(id: Long, uri: String?) {
                        mainScope.launch {
                            val persisted = if (uri.isNullOrBlank()) null else kotlinx.coroutines.withContext(Dispatchers.IO) {
                                copyUriToInternalCover(appCtx, uri, "pl_anim_$id")
                            }
                            repo.setPlaylistAnimatedCover(id, persisted)
                        }
                    }

                    override fun addSongsToPlaylist(id: Long, songIds: List<Long>) {
                        if (songIds.isEmpty()) return
                        mainScope.launch {
                            val rawIds = songIds.map { resolveSongId(it, repo, pm) }
                            repo.addSongsToPlaylist(id, rawIds)
                            Toast.makeText(
                                appCtx,
                                "Added ${rawIds.size} ${if (rawIds.size == 1) "song" else "songs"}",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }

                    override fun removeSongFromPlaylist(id: Long, songId: Long) {
                        mainScope.launch {
                            val rawId = resolveSongId(songId, repo, pm)
                            repo.removeSongFromPlaylist(id, rawId)
                        }
                    }

                    override fun reorderPlaylistSongs(id: Long, orderedSongIds: List<Long>) {
                        if (orderedSongIds.isEmpty()) return
                        mainScope.launch {
                            val rawIds = orderedSongIds.map { resolveSongId(it, repo, pm) }
                            repo.reorderPlaylistSongs(id, rawIds)
                        }
                    }

                    override fun pinPlaylist(id: Long, pinned: Boolean) {
                        mainScope.launch {
                            if (pinned) {
                                val existingPinned = repo.pinnedPlaylists.first()
                                val favPinned = store.pinFavoritesFlow.first()
                                val favOrder = store.pinFavoritesOrderFlow.first()
                                val maxOrder = maxOf(
                                    existingPinned.maxOfOrNull { it.pinOrder } ?: -1,
                                    if (favPinned) favOrder else -1
                                )
                                repo.setPlaylistPinned(id, true, maxOrder + 1)
                            } else {
                                repo.setPlaylistPinned(id, false, 0)
                            }
                        }
                    }

                    override fun pinFavorites(pinned: Boolean) {
                        mainScope.launch {
                            if (pinned) {
                                val existingPinned = repo.pinnedPlaylists.first()
                                val maxOrder = existingPinned.maxOfOrNull { it.pinOrder } ?: -1
                                store.setPinFavorites(true, maxOrder + 1)
                            } else {
                                store.setPinFavorites(false, 0)
                            }
                        }
                    }

                    override fun setPinOrder(ordered: List<PinOrderEntry>) {
                        mainScope.launch {
                            ordered.forEachIndexed { idx, entry ->
                                if (entry.isFavorites) {
                                    store.setPinFavoritesOrder(idx)
                                } else {
                                    repo.setPlaylistPinned(entry.playlistId, true, idx)
                                }
                            }
                        }
                    }

                    override fun importPlaylist(uri: Uri, onDone: (Long?) -> Unit) {
                        mainScope.launch {
                            val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                                try {
                                    val rawName = queryDisplayName(appCtx, uri)
                                    val playlistName = rawName
                                        .removeSuffix(".m3u8")
                                        .removeSuffix(".M3U8")
                                        .removeSuffix(".m3u")
                                        .removeSuffix(".M3U")
                                        .ifBlank { "Imported Playlist" }
                                    val lines = appCtx.contentResolver.openInputStream(uri)
                                        ?.bufferedReader()
                                        ?.useLines { seq ->
                                            seq.map { it.trim() }
                                                .filter { it.isNotEmpty() && !it.startsWith("#") }
                                                .toList()
                                        } ?: return@withContext Triple(null, 0, 0)

                                    val allSongs = repo.allSongs.first()
                                    val byExactPath = HashMap<String, SongEntity>(allSongs.size)
                                    val byFileName = HashMap<String, SongEntity>(allSongs.size)
                                    for (s in allSongs) {
                                        val norm = s.filePath.replace('\\', '/')
                                        byExactPath[norm.lowercase()] = s
                                        val fn = norm.substringAfterLast('/').lowercase()
                                        if (fn.isNotEmpty() && fn !in byFileName) {
                                            byFileName[fn] = s
                                        }
                                    }

                                    val matchedIds = LinkedHashSet<String>()
                                    for (entry in lines) {
                                        val normEntry = entry.replace('\\', '/')
                                        val exact = byExactPath[normEntry.lowercase()]
                                            ?: byFileName[normEntry.substringAfterLast('/').lowercase()]
                                        if (exact != null) matchedIds.add(exact.id)
                                    }

                                    val existingPlaylists = repo.allPlaylists.first()
                                    val normImport = MusicRepository.normalizePlaylistName(playlistName)
                                    if (existingPlaylists.any { MusicRepository.normalizePlaylistName(it.playlistName) == normImport }) {
                                        return@withContext Triple(-2L, 0, lines.size)
                                    }

                                    val newId = repo.createPlaylist(playlistName)
                                    if (newId <= 0L) {
                                        return@withContext Triple(-2L, 0, lines.size)
                                    }
                                    if (matchedIds.isNotEmpty()) {
                                        repo.addSongsToPlaylist(newId, matchedIds.toList())
                                    }
                                    Triple(newId, matchedIds.size, lines.size)
                                } catch (_: Exception) {
                                    Triple(null, 0, 0)
                                }
                            }
                            val (newId, matched, total) = result
                            when {
                                newId == -2L -> {
                                    Toast.makeText(appCtx, MusicRepository.DUPLICATE_PLAYLIST_ERROR, Toast.LENGTH_SHORT).show()
                                    onDone(null)
                                }
                                newId != null && newId > 0L -> {
                                    Toast.makeText(appCtx, "Imported $matched of $total songs", Toast.LENGTH_SHORT).show()
                                    onDone(newId)
                                }
                                else -> {
                                    Toast.makeText(appCtx, "Could not import playlist", Toast.LENGTH_SHORT).show()
                                    onDone(null)
                                }
                            }
                        }
                    }

                    override fun toggleFavorite(songId: Long) {
                        mainScope.launch {
                            val entityId = resolveSongId(songId, repo, pm)
                            repo.toggleFavorite(entityId)
                        }
                    }
                }
                libraryActions = impl
                impl
            }
        }
    }
}
