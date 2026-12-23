package com.skt.music.data.local.dao

import androidx.room.*
import com.skt.music.data.local.entity.*
import kotlinx.coroutines.flow.Flow

@Dao
interface SongDao {
    @Query("SELECT * FROM songs ORDER BY title ASC")
    fun getAllSongs(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs WHERE id = :id")
    suspend fun getSongById(id: String): SongEntity?

    @Query("SELECT * FROM songs")
    suspend fun getAllSongsOnce(): List<SongEntity>

    @Query("UPDATE songs SET genre = :genre, year = :year WHERE id = :id")
    suspend fun updateSongMeta(id: String, genre: String?, year: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSongs(songs: List<SongEntity>)

    @Update
    suspend fun updateSong(song: SongEntity)

    @Update
    suspend fun updateSongs(songs: List<SongEntity>)

    @Query("SELECT COUNT(*) FROM songs")
    suspend fun getSongsCountOnce(): Int

    @Transaction
    suspend fun applyScanDelta(toInsert: List<SongEntity>, toUpdate: List<SongEntity>) {
        if (toInsert.isNotEmpty()) insertSongs(toInsert)
        if (toUpdate.isNotEmpty()) updateSongs(toUpdate)
    }

    @Transaction
    suspend fun applyMetaUpdates(songs: List<SongEntity>) {
        if (songs.isNotEmpty()) updateSongs(songs)
    }

    @Query("DELETE FROM songs WHERE id = :id")
    suspend fun deleteSongById(id: String)

    @Query("DELETE FROM songs WHERE id IN (:ids)")
    suspend fun deleteSongsByIds(ids: List<String>)

    @Query("DELETE FROM songs")
    suspend fun clearAllSongs()

    @Query("SELECT id FROM songs WHERE id LIKE 'demo_%'")
    suspend fun getDemoSongIds(): List<String>

    @Query("DELETE FROM songs WHERE id LIKE 'demo_%'")
    suspend fun deleteDemoSongs()

    // Browse folders
    @Query("SELECT DISTINCT filePath FROM songs")
    fun getUniqueFolderPaths(): Flow<List<String>>

    // Albums
    @Query("SELECT * FROM albums ORDER BY albumName ASC")
    fun getAllAlbums(): Flow<List<AlbumEntity>>

    @Query("SELECT * FROM albums")
    suspend fun getAllAlbumsOnce(): List<AlbumEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAlbums(albums: List<AlbumEntity>)

    @Query("DELETE FROM albums")
    suspend fun clearAllAlbums()

    // Artists
    @Query("SELECT * FROM artists ORDER BY artistName ASC")
    fun getAllArtists(): Flow<List<ArtistEntity>>

    @Query("SELECT * FROM artists")
    suspend fun getAllArtistsOnce(): List<ArtistEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertArtists(artists: List<ArtistEntity>)

    @Query("DELETE FROM artists")
    suspend fun clearAllArtists()

    @Transaction
    suspend fun syncAlbumsAndArtists(albums: List<AlbumEntity>?, artists: List<ArtistEntity>?) {
        if (albums != null) {
            clearAllAlbums()
            if (albums.isNotEmpty()) insertAlbums(albums)
        }
        if (artists != null) {
            clearAllArtists()
            if (artists.isNotEmpty()) insertArtists(artists)
        }
    }
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY playlistName ASC")
    fun getAllPlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlist_songs ORDER BY position ASC")
    fun getAllPlaylistSongs(): Flow<List<PlaylistSongEntity>>

    @Query("UPDATE playlists SET playlistName = :newName WHERE playlistId = :playlistId")
    suspend fun renamePlaylist(playlistId: Long, newName: String)

    @Query("SELECT * FROM playlists WHERE playlistId = :id")
    suspend fun getPlaylistById(id: Long): PlaylistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Query("DELETE FROM playlists WHERE playlistId = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistSong(playlistSong: PlaylistSongEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistSongs(playlistSongs: List<PlaylistSongEntity>)

    @Query("""
        SELECT s.* FROM songs s 
        INNER JOIN playlist_songs ps ON s.id = ps.songId 
        WHERE ps.playlistId = :playlistId 
        ORDER BY ps.position ASC
    """)
    fun getSongsInPlaylist(playlistId: Long): Flow<List<SongEntity>>

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId AND songId = :songId")
    suspend fun deleteSongFromPlaylist(playlistId: Long, songId: String)

    @Query("DELETE FROM playlist_songs WHERE songId = :songId")
    suspend fun deleteSongFromAllPlaylists(songId: String)

    @Query("DELETE FROM playlist_songs WHERE songId IN (:songIds)")
    suspend fun deleteSongsFromAllPlaylists(songIds: List<String>)

    @Query("DELETE FROM playlist_songs WHERE songId LIKE 'demo_%'")
    suspend fun deleteDemoSongsFromAllPlaylists()

    @Query("UPDATE playlists SET coverUri = :coverUri WHERE playlistId = :playlistId")
    suspend fun setCover(playlistId: Long, coverUri: String?)

    @Query("UPDATE playlists SET animatedCoverUri = :animatedCoverUri WHERE playlistId = :playlistId")
    suspend fun setAnimatedCover(playlistId: Long, animatedCoverUri: String?)

    @Query("UPDATE playlists SET pinned = :pinned, pinOrder = :pinOrder WHERE playlistId = :playlistId")
    suspend fun setPinned(playlistId: Long, pinned: Boolean, pinOrder: Int)

    @Query("SELECT * FROM playlists WHERE pinned = 1 ORDER BY pinOrder ASC, playlistName ASC")
    fun getPinned(): Flow<List<PlaylistEntity>>

    @Query("UPDATE playlist_songs SET position = :position WHERE playlistId = :playlistId AND songId = :songId")
    suspend fun updatePlaylistSongPosition(playlistId: Long, songId: String, position: Int)

    @Query("SELECT DISTINCT playlistId FROM playlist_songs WHERE songId = :songId")
    fun playlistIdsContaining(songId: String): Flow<List<Long>>

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun clearPlaylistSongs(playlistId: Long)
}

@Dao
interface PlaybackDao {
    @Query("""
        SELECT s.* FROM songs s
        INNER JOIN favorites f ON s.id = f.songId
        ORDER BY f.dateAdded DESC
    """)
    fun getFavorites(): Flow<List<SongEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE songId = :songId)")
    fun isFavorite(songId: String): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE songId = :songId)")
    suspend fun isFavoriteOneShot(songId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFavorite(favorite: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE songId = :songId")
    suspend fun deleteFavorite(songId: String)

    @Query("DELETE FROM favorites WHERE songId IN (:songIds)")
    suspend fun deleteFavoritesByIds(songIds: List<String>)

    @Query("DELETE FROM favorites")
    suspend fun clearFavorites()

    @Query("DELETE FROM recently_played WHERE songId = :songId")
    suspend fun deleteRecentlyPlayed(songId: String)

    @Query("DELETE FROM recently_played WHERE songId IN (:songIds)")
    suspend fun deleteRecentlyPlayedByIds(songIds: List<String>)

    @Query("DELETE FROM favorites WHERE songId LIKE 'demo_%'")
    suspend fun deleteDemoFavorites()

    @Query("DELETE FROM recently_played WHERE songId LIKE 'demo_%'")
    suspend fun deleteDemoRecentlyPlayed()

    @Query("""
        SELECT s.* FROM songs s
        INNER JOIN recently_played r ON s.id = r.songId
        ORDER BY r.playedAt DESC
    """)
    fun getRecentlyPlayedStream(): Flow<List<SongEntity>>

    @Query("""
        SELECT s.* FROM songs s
        INNER JOIN recently_played r ON s.id = r.songId
        ORDER BY r.playedAt DESC LIMIT :limit
    """)
    fun getRecentlyPlayedLimit(limit: Int): Flow<List<SongEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRecentlyPlayed(recently: RecentlyPlayedEntity)

    @Query("DELETE FROM recently_played")
    suspend fun clearRecentlyPlayed()
}

@Dao
interface RecycleBinDao {
    @Query("SELECT * FROM recycle_bin ORDER BY deletedAt DESC")
    fun getRecycleBinSongs(): Flow<List<RecycleBinEntity>>

    @Query("SELECT * FROM recycle_bin")
    suspend fun getAllRecycleBinSongsOnce(): List<RecycleBinEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertToRecycleBin(song: RecycleBinEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllToRecycleBin(songs: List<RecycleBinEntity>)

    @Query("DELETE FROM recycle_bin WHERE id = :id")
    suspend fun deleteFromRecycleBin(id: String)

    @Query("DELETE FROM recycle_bin WHERE id IN (:ids)")
    suspend fun deleteFromRecycleBinByIds(ids: List<String>)

    @Query("DELETE FROM recycle_bin")
    suspend fun clearRecycleBin()

    @Query("DELETE FROM recycle_bin WHERE id LIKE 'demo_%'")
    suspend fun deleteDemoRecycleBin()
}
