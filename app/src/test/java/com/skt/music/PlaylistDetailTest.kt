package com.skt.music

import com.skt.music.data.local.entity.PlaylistEntity
import com.skt.music.data.local.entity.PlaylistSongEntity
import com.skt.music.data.local.entity.SongEntity
import org.junit.Assert.*
import org.junit.Test

class PlaylistDetailTest {

    private fun createSong(id: String, title: String): SongEntity {
        return SongEntity(
            id = id,
            title = title,
            artist = "Artist",
            album = "Album",
            filePath = "/storage/$id.mp3",
            duration = 180000L,
            albumArtUri = null,
            dateAdded = System.currentTimeMillis(),
            trackNumber = 1
        )
    }

    @Test
    fun testPlaylistSongMappingAndSorting() {
        val s1 = createSong("s1", "Song One")
        val s2 = createSong("s2", "Song Two")
        val s3 = createSong("s3", "Song Three")
        val allSongs = listOf(s1, s2, s3)
        val songsMap = allSongs.associateBy { it.id }

        val playlistId = 42L
        // Unordered playlist entries
        val playlistSongs = listOf(
            PlaylistSongEntity(playlistId = playlistId, songId = "s3", position = 2),
            PlaylistSongEntity(playlistId = playlistId, songId = "s1", position = 0),
            PlaylistSongEntity(playlistId = playlistId, songId = "s2", position = 1),
            PlaylistSongEntity(playlistId = 99L, songId = "s1", position = 0) // Different playlist
        )

        val result = playlistSongs
            .filter { it.playlistId == playlistId }
            .sortedBy { it.position }
            .mapNotNull { songsMap[it.songId] }

        assertEquals(3, result.size)
        assertEquals("s1", result[0].id)
        assertEquals("s2", result[1].id)
        assertEquals("s3", result[2].id)
    }

    @Test
    fun testPlaylistSongCount() {
        val playlistId = 10L
        val playlistSongs = listOf(
            PlaylistSongEntity(playlistId = playlistId, songId = "s1", position = 0),
            PlaylistSongEntity(playlistId = playlistId, songId = "s2", position = 1),
            PlaylistSongEntity(playlistId = 20L, songId = "s3", position = 0)
        )

        val countFor10 = playlistSongs.count { it.playlistId == playlistId }
        val countFor20 = playlistSongs.count { it.playlistId == 20L }
        val countFor30 = playlistSongs.count { it.playlistId == 30L }

        assertEquals(2, countFor10)
        assertEquals(1, countFor20)
        assertEquals(0, countFor30)
    }

    @Test
    fun testEmptyPlaylist() {
        val playlist = PlaylistEntity(playlistId = 1L, playlistName = "Empty Mix")
        val playlistSongs = emptyList<PlaylistSongEntity>()
        val songsMap = emptyMap<String, SongEntity>()

        val result = playlistSongs
            .filter { it.playlistId == playlist.playlistId }
            .sortedBy { it.position }
            .mapNotNull { songsMap[it.songId] }

        assertTrue(result.isEmpty())
    }

    @Test
    fun testShufflePlaylist() {
        val songs = (1..10).map { createSong("s$it", "Song $it") }
        val shuffled = songs.shuffled()

        assertEquals(songs.size, shuffled.size)
        assertTrue(shuffled.containsAll(songs))
    }

    @Test
    fun testRemoveSongFromPlaylist() {
        var playlistSongs = listOf(
            PlaylistSongEntity(playlistId = 1L, songId = "s1", position = 0),
            PlaylistSongEntity(playlistId = 1L, songId = "s2", position = 1)
        )

        // Remove s1
        playlistSongs = playlistSongs.filterNot { it.playlistId == 1L && it.songId == "s1" }

        assertEquals(1, playlistSongs.size)
        assertEquals("s2", playlistSongs[0].songId)
    }
}
