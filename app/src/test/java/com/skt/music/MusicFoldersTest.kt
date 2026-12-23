package com.skt.music

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.skt.music.data.local.SettingsManager
import com.skt.music.data.local.entity.SongEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MusicFoldersTest {

    @Test
    fun testSettingsManagerExclusionPersistence() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settingsManager1 = SettingsManager(context)

        // Clear any previous state
        settingsManager1.includeAll()
        assertEquals(emptySet<String>(), settingsManager1.excludedFolderPaths.first())

        // Exclude one folder
        val whatsappAudio = "/storage/emulated/0/WhatsApp/Media/WhatsApp Audio"
        settingsManager1.excludeFolder(whatsappAudio)
        var excluded = settingsManager1.excludedFolderPaths.first()
        assertTrue(excluded.contains(whatsappAudio))

        // Exclude many folders
        val callRecordings = "/storage/emulated/0/Recordings/Call"
        val telegramAudio = "/storage/emulated/0/Telegram/Audio"
        settingsManager1.excludeMany(listOf(callRecordings, telegramAudio))
        excluded = settingsManager1.excludedFolderPaths.first()
        assertEquals(3, excluded.size)
        assertTrue(excluded.contains(callRecordings))
        assertTrue(excluded.contains(telegramAudio))

        // Include one folder back
        settingsManager1.includeFolder(whatsappAudio)
        excluded = settingsManager1.excludedFolderPaths.first()
        assertFalse(excluded.contains(whatsappAudio))
        assertEquals(2, excluded.size)

        // Test persistence with a new instance (simulating app restart)
        val settingsManager2 = SettingsManager(context)
        val reloadedExcluded = settingsManager2.excludedFolderPaths.first()
        assertEquals(2, reloadedExcluded.size)
        assertTrue(reloadedExcluded.contains(callRecordings))
        assertTrue(reloadedExcluded.contains(telegramAudio))

        // Include all
        settingsManager2.includeAll()
        assertEquals(emptySet<String>(), settingsManager2.excludedFolderPaths.first())
    }

    @Test
    fun testSongFolderExclusionLogic() {
        val song1 = SongEntity(
            id = "1",
            title = "Song 1",
            artist = "Artist 1",
            album = "Album 1",
            filePath = "/storage/emulated/0/Music/Pop/song1.mp3",
            duration = 180000L,
            albumArtUri = null,
            dateAdded = 1000L,
            trackNumber = 1
        )
        val song2 = SongEntity(
            id = "2",
            title = "Call Recording 1",
            artist = "Unknown",
            album = "Calls",
            filePath = "/storage/emulated/0/Recordings/Call/rec1.m4a",
            duration = 60000L,
            albumArtUri = null,
            dateAdded = 2000L,
            trackNumber = 1
        )
        val song3 = SongEntity(
            id = "3",
            title = "Nested Call Recording",
            artist = "Unknown",
            album = "Calls",
            filePath = "/storage/emulated/0/Recordings/Call/2026/rec2.m4a",
            duration = 60000L,
            albumArtUri = null,
            dateAdded = 3000L,
            trackNumber = 2
        )

        val songs = listOf(song1, song2, song3)
        val excluded = setOf("/storage/emulated/0/Recordings/Call")

        fun filterSongs(songList: List<SongEntity>, excludedPaths: Set<String>): List<SongEntity> {
            return songList.filter { song ->
                val folder = song.filePath.substringBeforeLast('/', "")
                val isExcluded = excludedPaths.any { p ->
                    folder == p || folder.startsWith("$p/")
                }
                !isExcluded
            }
        }

        // When recordings folder is excluded, both direct and nested songs are dropped
        val filtered = filterSongs(songs, excluded)
        assertEquals(1, filtered.size)
        assertEquals("Song 1", filtered[0].title)

        // When unexcluded, all 3 return
        val allReturned = filterSongs(songs, emptySet())
        assertEquals(3, allReturned.size)
    }

    @Test
    fun testSkipAndForceIncludeFoldersAtomicMultiAdd() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sm = SettingsManager(context)
        sm.setSkipFolders("")
        sm.setForceIncludeFolders("")

        val folderA = com.skt.music.data.local.entity.SelectedFolder(
            uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic",
            name = "Music",
            path = "/Music"
        )
        val folderB = com.skt.music.data.local.entity.SelectedFolder(
            uri = "content://com.android.externalstorage.documents/tree/primary%3APodcasts",
            name = "Podcasts",
            path = "/Podcasts"
        )
        val folderChildOfA = com.skt.music.data.local.entity.SelectedFolder(
            uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic%2FSub",
            name = "Sub",
            path = "/Music/Sub"
        )
        val folderSiblingPrefix = com.skt.music.data.local.entity.SelectedFolder(
            uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic2",
            name = "Music2",
            path = "/Music2"
        )

        // Add first, then second, then sibling prefix — all must be preserved
        assertTrue(sm.addSkipFolder(folderA))
        assertTrue(sm.addSkipFolder(folderB))
        assertFalse(sm.addSkipFolder(folderA))          // duplicate URI ignored
        assertFalse(sm.addSkipFolder(folderChildOfA))   // nested inside excluded parent /Music
        assertTrue(sm.addSkipFolder(folderSiblingPrefix)) // /Music2 is NOT a child of /Music

        val savedSkip = SettingsManager.deserializeFolders(sm.skipFolders.first())
        assertEquals(3, savedSkip.size)
        assertEquals(listOf(folderA.uri, folderB.uri, folderSiblingPrefix.uri), savedSkip.map { it.uri })

        // Remove only folderB; A and Music2 must remain
        assertTrue(sm.removeSkipFolder(folderB.uri))
        assertFalse(sm.removeSkipFolder(folderB.uri))
        val afterRemove = SettingsManager.deserializeFolders(sm.skipFolders.first())
        assertEquals(listOf(folderA.uri, folderSiblingPrefix.uri), afterRemove.map { it.uri })

        // Force-include: rapid concurrent additions must not overwrite each other
        val rapid = (1..5).map { i ->
            com.skt.music.data.local.entity.SelectedFolder(
                uri = "content://com.android.externalstorage.documents/tree/primary%3AF$i",
                name = "F$i",
                path = "/F$i"
            )
        }
        kotlinx.coroutines.coroutineScope {
            rapid.forEach { folder ->
                launch(kotlinx.coroutines.Dispatchers.Default) {
                    sm.addForceIncludeFolder(folder)
                }
            }
        }
        val savedForce = SettingsManager.deserializeFolders(sm.forceIncludeFolders.first())
        assertEquals(5, savedForce.size)
        assertEquals(rapid.map { it.uri }.toSet(), savedForce.map { it.uri }.toSet())

        assertTrue(sm.removeForceIncludeFolder(rapid[0].uri))
        assertEquals(4, SettingsManager.deserializeFolders(sm.forceIncludeFolders.first()).size)

        // Cleanup
        sm.setSkipFolders("")
        sm.setForceIncludeFolders("")
    }
}

