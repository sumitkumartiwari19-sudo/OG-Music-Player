package com.skt.music.data.local.dao

import androidx.room.*
import com.skt.music.data.local.entity.LyricsCacheEntity

@Dao
interface LyricsCacheDao {
    @Query("SELECT * FROM lyrics_cache WHERE songId = :songId LIMIT 1")
    suspend fun getLyricsForSong(songId: String): LyricsCacheEntity?

    @Query("SELECT * FROM lyrics_cache WHERE LOWER(title) = LOWER(:title) AND LOWER(artist) = LOWER(:artist) LIMIT 1")
    suspend fun getLyricsByTitleAndArtist(title: String, artist: String): LyricsCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLyrics(lyrics: LyricsCacheEntity)

    @Query("DELETE FROM lyrics_cache WHERE songId = :songId")
    suspend fun deleteLyrics(songId: String)

    @Query("DELETE FROM lyrics_cache")
    suspend fun clearCache()
}
