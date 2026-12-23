package com.skt.music

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.skt.music.data.local.database.MusicDatabase
import com.skt.music.data.local.entity.PlaylistEntity
import com.skt.music.data.local.entity.SongEntity
import com.skt.music.data.repository.MusicRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlaylistUniqueNameTest {

    private lateinit var db: MusicDatabase
    private lateinit var repo: MusicRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, MusicDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = MusicRepository(
            context = context,
            songDao = db.songDao(),
            playlistDao = db.playlistDao(),
            playbackDao = db.playbackDao(),
            recycleBinDao = db.recycleBinDao()
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun normalizePlaylistName_trimsLowercasesAndCollapsesSpaces() {
        assertEquals("chill vibes", MusicRepository.normalizePlaylistName("  Chill   Vibes  "))
        assertEquals("late night mix", MusicRepository.normalizePlaylistName("LATE\t\tNIGHT   Mix"))
        assertEquals("", MusicRepository.normalizePlaylistName("   "))
    }

    @Test
    fun createPlaylist_rejectsNormalizedDuplicatesAndBlankNames() = runBlocking {
        val id1 = repo.createPlaylist("Road Trip")
        assertTrue(id1 > 0L)

        assertEquals(-1L, repo.createPlaylist("road trip"))
        assertEquals(-1L, repo.createPlaylist("  ROAD   TRIP  "))
        assertEquals(-1L, repo.createPlaylist("   "))

        val id2 = repo.createPlaylist("Gym Mix")
        assertTrue(id2 > 0L)
        assertEquals(2, repo.allPlaylists.first().size)
    }

    @Test
    fun renamePlaylist_allowsOwnNameAndRejectsConflicts() = runBlocking {
        val id1 = repo.createPlaylist("Late Night")
        val id2 = repo.createPlaylist("Chill")
        assertTrue(id1 > 0L && id2 > 0L)

        // Conflict with another playlist (case + extra inner whitespace)
        assertFalse(repo.renamePlaylist(id2, "  late night  "))
        assertFalse(repo.renamePlaylist(id2, "LATE   NIGHT"))

        // Allowed: renaming to its own current name (same or different case)
        assertTrue(repo.renamePlaylist(id1, "LATE NIGHT"))
        val updated = repo.allPlaylists.first().first { it.playlistId == id1 }
        assertEquals("LATE NIGHT", updated.playlistName)
    }

    @Test
    fun renamePlaylist_preservesPreexistingDuplicatesAndAllowsOwnName() = runBlocking {
        // Pre-existing duplicates already stored in DB must not be touched
        val p1 = db.playlistDao().insertPlaylist(PlaylistEntity(playlistName = "Favorites Mix"))
        val p2 = db.playlistDao().insertPlaylist(PlaylistEntity(playlistName = "favorites mix"))

        // Still allows renaming p1 to its own name
        assertTrue(repo.renamePlaylist(p1, "Favorites   Mix"))
        // Still rejects renaming p1 to a completely different existing playlist name
        val p3 = db.playlistDao().insertPlaylist(PlaylistEntity(playlistName = "Sleep"))
        assertTrue(p3 > 0L)
        assertFalse(repo.renamePlaylist(p1, "sleep"))
        assertEquals(3, repo.allPlaylists.first().size)
    }

    @Test
    fun addSongToPlaylistIfAbsent_addsOnceAndSkipsWhenAlreadyPresent() = runBlocking {
        val song = SongEntity(
            id = "s1",
            title = "Track",
            artist = "Artist",
            album = "Album",
            filePath = "/tmp/s1.mp3",
            duration = 120_000L,
            albumArtUri = null,
            dateAdded = 1L,
            trackNumber = 1
        )
        db.songDao().insertSongs(listOf(song))
        val playlistId = repo.createPlaylist("Focus")
        assertTrue(playlistId > 0L)

        assertTrue(repo.addSongToPlaylistIfAbsent(playlistId, "s1"))
        assertFalse(repo.addSongToPlaylistIfAbsent(playlistId, "s1"))
        assertEquals(1, db.playlistDao().getSongsInPlaylist(playlistId).first().size)
    }
}
