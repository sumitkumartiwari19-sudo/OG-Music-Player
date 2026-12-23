package com.skt.music.data.repository

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.MediaStore
import android.util.Log
import androidx.room.withTransaction
import com.skt.music.BuildConfig
import com.skt.music.data.local.dao.*
import com.skt.music.data.local.database.MusicDatabase
import com.skt.music.data.local.entity.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class ScanResult(
    val added: Int = 0,
    val updated: Int = 0,
    val removed: Int = 0,
    val completed: Boolean = false
) {
    val hasChanges: Boolean get() = added > 0 || updated > 0 || removed > 0
}

data class EnrichState(
    val done: Int,
    val total: Int
)

class MusicRepository(
    private val context: Context,
    private val songDao: SongDao,
    private val playlistDao: PlaylistDao,
    private val playbackDao: PlaybackDao,
    private val recycleBinDao: RecycleBinDao
) {
    private val genreFallbackCache = ConcurrentHashMap<String, String>()
    private val scanMutex = Mutex()
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val enrichPrefs by lazy {
        context.applicationContext.getSharedPreferences("skt_enrich_cache", Context.MODE_PRIVATE)
    }

    @Volatile
    private var enrichJob: Job? = null

    @Volatile
    var playbackActive: Boolean = false

    @Volatile
    var appInForeground: Boolean = true

    @Volatile
    private var pendingEnrichAfterPlayback: Boolean? = null

    private val _enrichProgress = MutableStateFlow<EnrichState?>(null)
    val enrichProgress: StateFlow<EnrichState?> = _enrichProgress.asStateFlow()

    fun updatePlaybackActive(active: Boolean) {
        playbackActive = active
        if (!active) {
            val pending = pendingEnrichAfterPlayback
            if (pending != null && enrichJob?.isActive != true) {
                scheduleBackgroundEnrichment(onlyUnchecked = pending)
            }
        }
    }

    suspend fun getSongsCountOnce(): Int = withContext(Dispatchers.IO) {
        songDao.getSongsCountOnce()
    }

    suspend fun awaitEnrichment() {
        enrichJob?.join()
    }

    private fun extractGenreFallback(filePath: String): String? {
        if (filePath.isBlank() || filePath.startsWith("http", ignoreCase = true)) return null
        genreFallbackCache[filePath]?.let { cached -> return cached.ifEmpty { null } }
        var retriever: android.media.MediaMetadataRetriever? = null
        val extracted = try {
            retriever = android.media.MediaMetadataRetriever()
            if (filePath.startsWith("content://")) {
                retriever.setDataSource(context, Uri.parse(filePath))
            } else {
                retriever.setDataSource(filePath)
            }
            retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_GENRE)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        } finally {
            try { retriever?.release() } catch (_: Exception) {}
        }
        genreFallbackCache[filePath] = extracted ?: ""
        return extracted
    }

    suspend fun rescanGenreAndYearMetadata() = withContext(Dispatchers.IO) {
        val hasPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.checkSelfPermission(android.Manifest.permission.READ_MEDIA_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (!hasPermission) return@withContext

        try {
            val existingById = songDao.getAllSongsOnce().associateBy { it.id }
            if (existingById.isEmpty()) return@withContext

            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }
            val projList = mutableListOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.YEAR
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                projList.add(MediaStore.Audio.Media.GENRE)
            }
            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
            context.contentResolver.query(
                collection,
                projList.toTypedArray(),
                selection,
                null,
                null
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Audio.Media._ID)
                val dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                val yearCol = cursor.getColumnIndex(MediaStore.Audio.Media.YEAR)
                val genreCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    cursor.getColumnIndex(MediaStore.Audio.Media.GENRE)
                } else -1
                while (cursor.moveToNext()) {
                    if (idCol < 0) continue
                    val id = cursor.getLong(idCol).toString()
                    val existing = existingById[id] ?: continue
                    val filePath = if (dataCol >= 0) cursor.getString(dataCol) ?: existing.filePath else existing.filePath
                    val year = if (yearCol >= 0) cursor.getInt(yearCol).coerceAtLeast(0) else 0
                    val rawGenre = if (genreCol >= 0) cursor.getString(genreCol)?.trim() else null
                    val finalGenre = if (!rawGenre.isNullOrEmpty()) rawGenre else extractGenreFallback(filePath)
                    if (finalGenre != existing.genre || year != existing.year) {
                        songDao.updateSongMeta(id, finalGenre, year)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("MusicRepository", "Failed to rescan genre/year metadata", e)
        }
    }
    private val lyricsRepository by lazy {
        com.skt.music.di.ServiceLocator.provideLyricsRepository(context)
    }

    suspend fun getOnlineLyrics(
        songId: String,
        title: String,
        artist: String,
        album: String? = null,
        durationMs: Long? = null,
        ignoreCache: Boolean = false,
        onBackgroundUpdate: ((LyricsCacheEntity) -> Unit)? = null
    ): LyricsResolution? = withContext(Dispatchers.IO) {
        val filePath = songDao.getSongById(songId)?.filePath
        try {
            lyricsRepository.getLyricsResolution(
                songId = songId,
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                filePath = filePath,
                ignoreCache = ignoreCache,
                onBackgroundUpdate = onBackgroundUpdate
            )
        } catch (e: Exception) {
            Log.e("MusicRepository", "Failed to retrieve lyrics from fallback chain", e)
            null
        }
    }

    suspend fun retryLyrics(
        songId: String,
        title: String,
        artist: String,
        album: String? = null,
        durationMs: Long? = null
    ): LyricsCacheEntity? = withContext(Dispatchers.IO) {
        try {
            lyricsRepository.retryLyrics(
                songId = songId,
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs
            )
        } catch (e: Exception) {
            Log.e("MusicRepository", "Retry lyrics failed", e)
            null
        }
    }

    suspend fun clearLyricsCache() = withContext(Dispatchers.IO) {
        lyricsRepository.clearCache()
    }

    val allSongs: Flow<List<SongEntity>> = songDao.getAllSongs()
    val allAlbums: Flow<List<AlbumEntity>> = songDao.getAllAlbums()
    val allArtists: Flow<List<ArtistEntity>> = songDao.getAllArtists()
    val allPlaylists: Flow<List<PlaylistEntity>> = playlistDao.getAllPlaylists()
    val allPlaylistSongs: Flow<List<PlaylistSongEntity>> = playlistDao.getAllPlaylistSongs()
    val favorites: Flow<List<SongEntity>> = playbackDao.getFavorites()
    val recentlyPlayed: Flow<List<SongEntity>> = playbackDao.getRecentlyPlayedLimit(100)
    val folderPaths: Flow<List<String>> = songDao.getUniqueFolderPaths()
    val recycleBinSongs: Flow<List<RecycleBinEntity>> = recycleBinDao.getRecycleBinSongs()

    fun isFavorite(songId: String): Flow<Boolean> = playbackDao.isFavorite(songId)

    suspend fun toggleFavorite(songId: String) = withContext(Dispatchers.IO) {
        if (playbackDao.isFavoriteOneShot(songId)) {
            playbackDao.deleteFavorite(songId)
        } else {
            playbackDao.insertFavorite(FavoriteEntity(songId = songId))
        }
    }

    suspend fun clearFavorites() = withContext(Dispatchers.IO) {
        playbackDao.clearFavorites()
    }

    suspend fun getSongById(songId: String): SongEntity? = withContext(Dispatchers.IO) {
        songDao.getSongById(songId)
    }

    suspend fun setSongLyric(songId: String, text: String?) = withContext(Dispatchers.IO) {
        val song = songDao.getSongById(songId)
        if (song != null) {
            songDao.updateSong(song.copy(lyricText = text))
        }
    }

    suspend fun addSongToPlaylistIfAbsent(playlistId: Long, songId: String): Boolean = withContext(Dispatchers.IO) {
        val currentSongs = playlistDao.getSongsInPlaylist(playlistId).first()
        if (currentSongs.any { it.id == songId }) {
            return@withContext false
        }
        val position = currentSongs.size
        playlistDao.insertPlaylistSong(
            PlaylistSongEntity(playlistId = playlistId, songId = songId, position = position)
        )
        true
    }

    suspend fun addSongToPlaylist(playlistId: Long, songId: String) {
        addSongToPlaylistIfAbsent(playlistId, songId)
    }

    suspend fun removeSongFromPlaylist(playlistId: Long, songId: String) = withContext(Dispatchers.IO) {
        playlistDao.deleteSongFromPlaylist(playlistId, songId)
    }

    suspend fun createPlaylist(name: String): Long = withContext(Dispatchers.IO) {
        val clean = name.trim()
        val norm = normalizePlaylistName(clean)
        if (norm.isEmpty()) return@withContext -1L
        val existing = playlistDao.getAllPlaylists().first()
        if (existing.any { normalizePlaylistName(it.playlistName) == norm }) {
            return@withContext -1L
        }
        playlistDao.insertPlaylist(PlaylistEntity(playlistName = clean))
    }

    suspend fun renamePlaylist(playlistId: Long, newName: String): Boolean = withContext(Dispatchers.IO) {
        val clean = newName.trim()
        val normNew = normalizePlaylistName(clean)
        if (normNew.isEmpty()) return@withContext false
        val existing = playlistDao.getAllPlaylists().first()
        val current = existing.firstOrNull { it.playlistId == playlistId } ?: return@withContext false
        val normCurrent = normalizePlaylistName(current.playlistName)
        val hasOtherConflict = existing.any {
            it.playlistId != playlistId && normalizePlaylistName(it.playlistName) == normNew
        }
        if (hasOtherConflict && normNew != normCurrent) {
            return@withContext false
        }
        playlistDao.renamePlaylist(playlistId, clean)
        true
    }

    companion object {
        const val DUPLICATE_PLAYLIST_ERROR = "A playlist with this name already exists"
        private const val FIRST_BATCH_SIZE = 40
        private const val NEXT_BATCH_SIZE = 200
        private const val ENRICH_BATCH_SIZE = 150
        private const val KEY_CHECKED_ENRICH_IDS = "checked_enrich_ids"
        private val MULTI_SPACE_REGEX = Regex("\\s+")
        private val YEAR_4_DIGITS = Regex("\\b(19\\d{2}|20\\d{2}|2100)\\b")

        fun normalizePlaylistName(name: String): String =
            name.trim().replace(MULTI_SPACE_REGEX, " ").lowercase(java.util.Locale.ROOT)
    }

    suspend fun deletePlaylist(playlistId: Long) = withContext(Dispatchers.IO) {
        playlistDao.deletePlaylist(playlistId)
        playlistDao.clearPlaylistSongs(playlistId)
    }

    val pinnedPlaylists: Flow<List<PlaylistEntity>> = playlistDao.getPinned()

    suspend fun setPlaylistCover(playlistId: Long, coverUri: String?) = withContext(Dispatchers.IO) {
        playlistDao.setCover(playlistId, coverUri)
    }

    suspend fun setPlaylistAnimatedCover(playlistId: Long, animatedCoverUri: String?) = withContext(Dispatchers.IO) {
        playlistDao.setAnimatedCover(playlistId, animatedCoverUri)
    }

    suspend fun setPlaylistPinned(playlistId: Long, pinned: Boolean, order: Int) = withContext(Dispatchers.IO) {
        playlistDao.setPinned(playlistId, pinned, order)
    }

    suspend fun addSongsToPlaylist(playlistId: Long, songIds: List<String>) = withContext(Dispatchers.IO) {
        if (songIds.isEmpty()) return@withContext
        val existing = playlistDao.getSongsInPlaylist(playlistId).first().mapTo(HashSet()) { it.id }
        var nextPos = existing.size
        val toInsert = ArrayList<PlaylistSongEntity>()
        for (sid in songIds.distinct()) {
            if (sid !in existing) {
                toInsert.add(PlaylistSongEntity(playlistId = playlistId, songId = sid, position = nextPos++))
            }
        }
        if (toInsert.isNotEmpty()) {
            playlistDao.insertPlaylistSongs(toInsert)
        }
    }

    suspend fun reorderPlaylistSongs(playlistId: Long, orderedSongIds: List<String>) = withContext(Dispatchers.IO) {
        orderedSongIds.forEachIndexed { index, songId ->
            playlistDao.updatePlaylistSongPosition(playlistId, songId, index)
        }
    }

    suspend fun deleteSongsFromDatabase(songIds: List<String>) = withContext(Dispatchers.IO) {
        if (songIds.isEmpty()) return@withContext
        songIds.chunked(500).forEach { batch ->
            songDao.deleteSongsByIds(batch)
            playlistDao.deleteSongsFromAllPlaylists(batch)
            playbackDao.deleteFavoritesByIds(batch)
            playbackDao.deleteRecentlyPlayedByIds(batch)
        }
        removeCheckedEnrichIds(songIds)
    }

    fun getSongsInPlaylist(playlistId: Long): Flow<List<SongEntity>> =
        playlistDao.getSongsInPlaylist(playlistId)

    fun playlistIdsContaining(songId: String): Flow<Set<Long>> =
        playlistDao.playlistIdsContaining(songId).map { it.toHashSet() }

    suspend fun addToRecentlyPlayed(songId: String) = withContext(Dispatchers.IO) {
        playbackDao.insertRecentlyPlayed(RecentlyPlayedEntity(songId = songId, playedAt = System.currentTimeMillis()))
    }

    suspend fun removeFromRecentlyPlayed(songId: String) = withContext(Dispatchers.IO) {
        playbackDao.deleteRecentlyPlayed(songId)
    }

    suspend fun clearRecentlyPlayed() = withContext(Dispatchers.IO) {
        playbackDao.clearRecentlyPlayed()
    }

    private data class RawScannedSong(
        val id: String,
        val title: String,
        val artist: String,
        val album: String,
        val duration: Long,
        val filePath: String,
        val albumArtUri: String,
        val dateAddedRawMs: Long,
        val trackNumber: Int,
        val albumIdStr: String,
        val rawGenre: String?,
        val year: Int
    )

    suspend fun scanDeviceFiles(silent: Boolean = false, waitForIdle: Boolean = true): ScanResult = withContext(Dispatchers.IO) {
        if (silent) {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            } catch (_: Throwable) {}
            if (waitForIdle && playbackActive && appInForeground) {
                var pausedAtMs: Long? = null
                while (appInForeground) {
                    currentCoroutineContext().ensureActive()
                    if (playbackActive) {
                        pausedAtMs = null
                    } else {
                        val now = System.currentTimeMillis()
                        if (pausedAtMs == null) pausedAtMs = now
                        if (now - pausedAtMs >= 3000L) break
                    }
                    delay(500L)
                }
            }
        }
        val locked = if (!waitForIdle) {
            scanMutex.tryLock()
        } else {
            scanMutex.lock()
            true
        }
        if (!locked) {
            return@withContext ScanResult(completed = false)
        }
        var shouldScheduleEnrich = false
        val scanResult = try {
                val hasPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.checkSelfPermission(android.Manifest.permission.READ_MEDIA_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
                } else {
                    context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED
                }

                if (!hasPermission) {
                    return@withContext ScanResult(completed = false)
                }

                val deletedSongIds = recycleBinDao.getAllRecycleBinSongsOnce().mapTo(HashSet()) { it.id }
                val existingSongs = songDao.getAllSongsOnce()
                val existingById = existingSongs.associateBy { it.id }

                val scannedAllIds = HashSet<String>(maxOf(256, existingSongs.size * 2))
                val batchInsert = ArrayList<SongEntity>(FIRST_BATCH_SIZE)
                val batchUpdate = ArrayList<SongEntity>(FIRST_BATCH_SIZE)
                val albumsMap = LinkedHashMap<String, AlbumEntity>()
                val artistAlbums = HashMap<String, HashSet<String>>()
                val artistCounts = HashMap<String, Pair<String, Int>>()

                var firstBatchFlushed = false
                var totalAdded = 0
                var totalUpdated = 0
                var mediaStoreRowsCount = 0
                val fallbackNowMs = System.currentTimeMillis()

                val querySucceeded = streamMediaStoreRaw { rowIdx, r ->
                    mediaStoreRowsCount = rowIdx
                    scannedAllIds.add(r.id)
                    if (r.id in deletedSongIds) return@streamMediaStoreRaw

                    val prev = existingById[r.id]
                    val resolvedGenre = when {
                        !r.rawGenre.isNullOrBlank() -> r.rawGenre
                        prev != null && !prev.genre.isNullOrBlank() -> prev.genre
                        else -> "Unknown"
                    }
                    val resolvedDateAdded = when {
                        r.dateAddedRawMs > 0L -> r.dateAddedRawMs
                        prev != null && prev.dateAdded > 0L -> prev.dateAdded
                        else -> fallbackNowMs - (rowIdx - 1) * 1000L
                    }
                    val resolvedYear = when {
                        r.year > 0 -> r.year
                        prev != null && prev.year > 0 -> prev.year
                        else -> 0
                    }

                    if (prev == null) {
                        batchInsert.add(
                            SongEntity(
                                id = r.id,
                                title = r.title,
                                artist = r.artist,
                                album = r.album,
                                duration = r.duration,
                                filePath = r.filePath,
                                albumArtUri = r.albumArtUri,
                                dateAdded = resolvedDateAdded,
                                trackNumber = r.trackNumber,
                                lyricText = null,
                                genre = resolvedGenre,
                                year = resolvedYear
                            )
                        )
                    } else {
                        val changed = prev.title != r.title ||
                            prev.artist != r.artist ||
                            prev.album != r.album ||
                            prev.duration != r.duration ||
                            prev.albumArtUri != r.albumArtUri ||
                            prev.genre != resolvedGenre ||
                            prev.year != resolvedYear ||
                            prev.dateAdded != resolvedDateAdded ||
                            prev.filePath != r.filePath
                        if (changed) {
                            batchUpdate.add(
                                prev.copy(
                                    title = r.title,
                                    artist = r.artist,
                                    album = r.album,
                                    duration = r.duration,
                                    albumArtUri = r.albumArtUri,
                                    genre = resolvedGenre,
                                    year = resolvedYear,
                                    dateAdded = resolvedDateAdded,
                                    filePath = r.filePath
                                )
                            )
                        }
                    }

                    val albumKey = r.album.lowercase() + "_" + r.artist.lowercase()
                    val existingAlbum = albumsMap[albumKey]
                    if (existingAlbum == null) {
                        albumsMap[albumKey] = AlbumEntity(
                            id = r.albumIdStr,
                            albumName = r.album,
                            artist = r.artist,
                            albumArtUri = r.albumArtUri,
                            songCount = 1
                        )
                    } else {
                        albumsMap[albumKey] = existingAlbum.copy(songCount = existingAlbum.songCount + 1)
                    }

                    val artistKey = r.artist.lowercase()
                    artistAlbums.getOrPut(artistKey) { HashSet() }.add(albumKey)
                    val prevArtist = artistCounts[artistKey]
                    artistCounts[artistKey] = (prevArtist?.first ?: r.artist) to ((prevArtist?.second ?: 0) + 1)

                    val batchTarget = if (!firstBatchFlushed) FIRST_BATCH_SIZE else NEXT_BATCH_SIZE
                    if (batchInsert.size + batchUpdate.size >= batchTarget) {
                        songDao.applyScanDelta(batchInsert.toList(), batchUpdate.toList())
                        totalAdded += batchInsert.size
                        totalUpdated += batchUpdate.size
                        batchInsert.clear()
                        batchUpdate.clear()
                        firstBatchFlushed = true
                        yield()
                    }
                }

                if (!querySucceeded) {
                    return@withContext ScanResult(completed = false)
                }

                if (batchInsert.isNotEmpty() || batchUpdate.isNotEmpty()) {
                    songDao.applyScanDelta(batchInsert.toList(), batchUpdate.toList())
                    totalAdded += batchInsert.size
                    totalUpdated += batchUpdate.size
                    batchInsert.clear()
                    batchUpdate.clear()
                    yield()
                }

                // Stale removal only when MediaStore succeeded and returned at least 1 row
                val staleIds = if (mediaStoreRowsCount > 0) {
                    existingSongs.asSequence()
                        .filter { prev ->
                            prev.id !in scannedAllIds &&
                                prev.id !in deletedSongIds &&
                                !prev.id.startsWith("external_") &&
                                !prev.filePath.startsWith("content://") &&
                                !prev.filePath.startsWith("http")
                        }
                        .filter { prev ->
                            prev.filePath.isBlank() || try {
                                !File(prev.filePath).exists()
                            } catch (_: Exception) {
                                false
                            }
                        }
                        .map { it.id }
                        .toList()
                } else {
                    emptyList()
                }

                if (staleIds.isNotEmpty()) {
                    deleteSongsFromDatabase(staleIds)
                }

                val computedAlbums = albumsMap.values.sortedBy { it.id }
                val computedArtists = artistCounts.map { (key, pair) ->
                    ArtistEntity(
                        id = key,
                        artistName = pair.first,
                        albumCount = artistAlbums[key]?.size ?: 1,
                        songCount = pair.second
                    )
                }.sortedBy { it.id }

                val existingAlbums = songDao.getAllAlbumsOnce().sortedBy { it.id }
                val existingArtists = songDao.getAllArtistsOnce().sortedBy { it.id }
                val albumsDiffer = computedAlbums != existingAlbums
                val artistsDiffer = computedArtists != existingArtists

                if (albumsDiffer || artistsDiffer) {
                    songDao.syncAlbumsAndArtists(
                        albums = if (albumsDiffer) computedAlbums else null,
                        artists = if (artistsDiffer) computedArtists else null
                    )
                }

                shouldScheduleEnrich = true
                ScanResult(
                    added = totalAdded,
                    updated = totalUpdated,
                    removed = staleIds.size,
                    completed = true
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("MusicRepository", "Failed to scan device files", e)
                ScanResult(completed = false)
            } finally {
                scanMutex.unlock()
            }
        if (shouldScheduleEnrich) {
            if (!playbackActive) {
                scheduleBackgroundEnrichment(onlyUnchecked = silent)
            } else {
                pendingEnrichAfterPlayback = if (pendingEnrichAfterPlayback == false) false else silent
            }
        }
        scanResult
    }

    private fun readCheckedEnrichIds(): MutableSet<String> {
        return try {
            HashSet(enrichPrefs.getStringSet(KEY_CHECKED_ENRICH_IDS, emptySet()) ?: emptySet())
        } catch (_: Exception) {
            HashSet()
        }
    }

    private fun saveCheckedEnrichIds(ids: Set<String>) {
        try {
            enrichPrefs.edit().putStringSet(KEY_CHECKED_ENRICH_IDS, HashSet(ids)).apply()
        } catch (_: Exception) {}
    }

    private fun removeCheckedEnrichIds(removedIds: List<String>) {
        if (removedIds.isEmpty()) return
        val current = readCheckedEnrichIds()
        if (current.removeAll(removedIds.toSet())) {
            saveCheckedEnrichIds(current)
        }
    }

    private data class ExtractedMeta(val genre: String?, val year: Int)

    internal var metadataExtractorForTest: ((filePath: String, needGenre: Boolean, needYear: Boolean) -> Pair<String?, Int>)? = null

    private fun extractMetadataFallback(filePath: String, needGenre: Boolean, needYear: Boolean): ExtractedMeta {
        metadataExtractorForTest?.let { hook ->
            val (g, y) = hook(filePath, needGenre, needYear)
            return ExtractedMeta(g?.trim()?.takeIf { it.isNotEmpty() }, y.coerceAtLeast(0))
        }
        if (filePath.isBlank() || filePath.startsWith("http", ignoreCase = true)) {
            return ExtractedMeta(null, 0)
        }
        var retriever: android.media.MediaMetadataRetriever? = null
        return try {
            retriever = android.media.MediaMetadataRetriever()
            if (filePath.startsWith("content://")) {
                retriever.setDataSource(context, Uri.parse(filePath))
            } else {
                retriever.setDataSource(filePath)
            }
            val genre = if (needGenre) {
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_GENRE)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            } else null
            val year = if (needYear) {
                val rawYear = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_YEAR)
                    ?: retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DATE)
                parseYearInt(rawYear)
            } else 0
            ExtractedMeta(genre, year)
        } catch (_: Exception) {
            ExtractedMeta(null, 0)
        } finally {
            try { retriever?.release() } catch (_: Exception) {}
        }
    }

    private fun parseYearInt(raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        val match = YEAR_4_DIGITS.find(raw.trim()) ?: return 0
        val parsed = match.value.toIntOrNull() ?: return 0
        return if (parsed in 1900..2100) parsed else 0
    }

    fun scheduleBackgroundEnrichment(onlyUnchecked: Boolean = true) {
        if (playbackActive) {
            pendingEnrichAfterPlayback = if (pendingEnrichAfterPlayback == false) false else onlyUnchecked
            return
        }
        pendingEnrichAfterPlayback = null
        enrichJob?.cancel()
        enrichJob = repoScope.launch {
            enrichMissingMetadata(onlyUnchecked = onlyUnchecked)
        }
    }

    suspend fun enrichMissingMetadata(onlyUnchecked: Boolean = true) = withContext(Dispatchers.IO) {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        } catch (_: Throwable) {}

        val checkedSet = readCheckedEnrichIds()
        try {
            val allSongs = songDao.getAllSongsOnce()
            val targets = allSongs.filter { s ->
                val needsGenre = s.genre.isNullOrBlank() || s.genre.equals("Unknown", ignoreCase = true)
                val needsYear = s.year == 0
                (needsGenre || needsYear) && (!onlyUnchecked || s.id !in checkedSet)
            }
            if (targets.isEmpty()) {
                _enrichProgress.value = null
                return@withContext
            }

            val total = targets.size
            _enrichProgress.value = EnrichState(done = 0, total = total)

            val pendingUpdates = ArrayList<SongEntity>(ENRICH_BATCH_SIZE)
            var processed = 0
            val ctx = currentCoroutineContext()

            for (song in targets) {
                while (playbackActive) {
                    ctx.ensureActive()
                    delay(1500L)
                }
                ctx.ensureActive()
                val needGenre = song.genre.isNullOrBlank() || song.genre.equals("Unknown", ignoreCase = true)
                val needYear = song.year == 0
                val meta = extractMetadataFallback(song.filePath, needGenre = needGenre, needYear = needYear)

                val resolvedGenre = if (needGenre && !meta.genre.isNullOrBlank()) {
                    genreFallbackCache[song.filePath] = meta.genre
                    meta.genre
                } else {
                    song.genre
                }
                val resolvedYear = if (needYear && meta.year > 0) meta.year else song.year

                if (resolvedGenre != song.genre || resolvedYear != song.year) {
                    pendingUpdates.add(song.copy(genre = resolvedGenre, year = resolvedYear))
                }
                checkedSet.add(song.id)
                processed++

                if (pendingUpdates.size >= ENRICH_BATCH_SIZE) {
                    songDao.applyMetaUpdates(pendingUpdates.toList())
                    pendingUpdates.clear()
                    saveCheckedEnrichIds(checkedSet)
                }
                if (processed % 10 == 0 || total <= 40 || processed == total) {
                    _enrichProgress.value = EnrichState(done = processed, total = total)
                    yield()
                    if (processed % 10 == 0) {
                        delay(20L)
                    }
                }
            }

            if (pendingUpdates.isNotEmpty()) {
                songDao.applyMetaUpdates(pendingUpdates.toList())
                pendingUpdates.clear()
            }
            saveCheckedEnrichIds(checkedSet)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("MusicRepository", "Failed to enrich metadata in background", e)
        } finally {
            _enrichProgress.value = null
        }
    }

    /** Removes any legacy demo_ rows across all tables and recomputes album/artist rows from remaining songs. */
    suspend fun purgeDemoData(): List<String> = withContext(Dispatchers.IO) {
        val demoIds = try {
            songDao.getDemoSongIds()
        } catch (_: Exception) {
            emptyList()
        }
        try {
            playlistDao.deleteDemoSongsFromAllPlaylists()
            playbackDao.deleteDemoFavorites()
            playbackDao.deleteDemoRecentlyPlayed()
            recycleBinDao.deleteDemoRecycleBin()
            songDao.deleteDemoSongs()

            // Recompute albums and artists cleanly from remaining songs
            val remaining = songDao.getAllSongsOnce()
            val albums = HashMap<String, AlbumEntity>()
            val artistAlbums = HashMap<String, MutableSet<String>>()
            val artistCounts = HashMap<String, Pair<String, Int>>()
            for (s in remaining) {
                val albumName = s.album.ifBlank { "Unknown Album" }
                val artistName = s.artist.ifBlank { "Unknown Artist" }
                val albumKey = albumName.lowercase() + "_" + artistName.lowercase()
                val existingAlbum = albums[albumKey]
                if (existingAlbum == null) {
                    albums[albumKey] = AlbumEntity(
                        id = albumKey,
                        albumName = albumName,
                        artist = artistName,
                        albumArtUri = s.albumArtUri,
                        songCount = 1
                    )
                } else {
                    albums[albumKey] = existingAlbum.copy(
                        albumArtUri = existingAlbum.albumArtUri ?: s.albumArtUri,
                        songCount = existingAlbum.songCount + 1
                    )
                }
                val artistKey = artistName.lowercase()
                artistAlbums.getOrPut(artistKey) { HashSet() }.add(albumKey)
                val prev = artistCounts[artistKey]
                artistCounts[artistKey] = (prev?.first ?: artistName) to ((prev?.second ?: 0) + 1)
            }
            val artists = artistCounts.map { (key, pair) ->
                ArtistEntity(
                    id = key,
                    artistName = pair.first,
                    albumCount = artistAlbums[key]?.size ?: 1,
                    songCount = pair.second
                )
            }
            songDao.clearAllAlbums()
            songDao.clearAllArtists()
            if (albums.isNotEmpty()) songDao.insertAlbums(albums.values.toList())
            if (artists.isNotEmpty()) songDao.insertArtists(artists)
        } catch (e: Exception) {
            Log.e("MusicRepository", "Failed to purge demo data", e)
        }
        demoIds
    }

    private suspend inline fun streamMediaStoreRaw(
        onRow: (rowIdx: Int, row: RawScannedSong) -> Unit
    ): Boolean {
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

        val projList = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.YEAR
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            projList.add(MediaStore.Audio.Media.GENRE)
        }
        val projection = projList.toTypedArray()

        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC, ${MediaStore.Audio.Media.TITLE} ASC"

        val cursor = context.contentResolver.query(
            collection,
            projection,
            selection,
            null,
            sortOrder
        ) ?: return false

        cursor.use { c ->
            val idColumn = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleColumn = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistColumn = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumColumn = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val durationColumn = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val dataColumn = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val dateAddedColumn = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val trackColumn = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
            val albumIdColumn = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val yearColumn = c.getColumnIndex(MediaStore.Audio.Media.YEAR)
            val genreColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                c.getColumnIndex(MediaStore.Audio.Media.GENRE)
            } else -1

            var rowIdx = 0
            while (c.moveToNext()) {
                rowIdx++
                if (rowIdx % 200 == 0) yield()
                val id = c.getLong(idColumn).toString()
                val title = c.getString(titleColumn) ?: "Unknown Track"
                val artist = c.getString(artistColumn) ?: "Unknown Artist"
                val album = c.getString(albumColumn) ?: "Unknown Album"
                val duration = c.getLong(durationColumn)
                val filePath = c.getString(dataColumn) ?: ""
                val dateAddedVal = c.getLong(dateAddedColumn)
                val trackNumber = c.getInt(trackColumn)
                val albumId = c.getLong(albumIdColumn)
                val year = if (yearColumn >= 0) c.getInt(yearColumn).coerceAtLeast(0) else 0
                val rawGenre = if (genreColumn >= 0) c.getString(genreColumn)?.trim() else null

                var finalDateAdded = dateAddedVal
                if (finalDateAdded > 0L && finalDateAdded < 10_000_000_000L) {
                    finalDateAdded *= 1000L
                }

                val albumArtUri = ContentUris.withAppendedId(
                    Uri.parse("content://media/external/audio/albumart"),
                    albumId
                ).toString()

                onRow(
                    rowIdx,
                    RawScannedSong(
                        id = id,
                        title = title,
                        artist = artist,
                        album = album,
                        duration = duration,
                        filePath = filePath,
                        albumArtUri = albumArtUri,
                        dateAddedRawMs = finalDateAdded,
                        trackNumber = trackNumber,
                        albumIdStr = albumId.toString(),
                        rawGenre = rawGenre,
                        year = year
                    )
                )
            }
        }
        return true
    }

    suspend fun moveToRecycleBin(songIds: List<String>) = withContext(Dispatchers.IO) {
        val songs = songIds.mapNotNull { songDao.getSongById(it) }
        val recycleBinEntities = songs.map { it.toRecycleBin() }
        recycleBinDao.insertAllToRecycleBin(recycleBinEntities)
        
        songDao.deleteSongsByIds(songIds)
        playlistDao.deleteSongsFromAllPlaylists(songIds)
        playbackDao.deleteFavoritesByIds(songIds)
        playbackDao.deleteRecentlyPlayedByIds(songIds)
    }

    suspend fun restoreSongsFromRecycleBin(songIds: List<String>) = withContext(Dispatchers.IO) {
        val recycleBinEntries = recycleBinDao.getAllRecycleBinSongsOnce().filter { it.id in songIds }
        if (recycleBinEntries.isNotEmpty()) {
            val songsToRestore = recycleBinEntries.map { it.toSong() }
            songDao.insertSongs(songsToRestore)
            recycleBinDao.deleteFromRecycleBinByIds(songIds)
        }
    }

    suspend fun permanentlyDeleteFromRecycleBin(songIds: List<String>) = withContext(Dispatchers.IO) {
        recycleBinDao.deleteFromRecycleBinByIds(songIds)
    }

    suspend fun clearOldRecycleBinEntries() = withContext(Dispatchers.IO) {
        val thirtyDaysAgo = System.currentTimeMillis() - (30L * 24L * 60L * 60L * 1000L)
        val expired = recycleBinDao.getAllRecycleBinSongsOnce().filter { it.deletedAt < thirtyDaysAgo }
        if (expired.isNotEmpty()) {
            val expiredIds = expired.map { it.id }
            recycleBinDao.deleteFromRecycleBinByIds(expiredIds)
        }
    }
}
