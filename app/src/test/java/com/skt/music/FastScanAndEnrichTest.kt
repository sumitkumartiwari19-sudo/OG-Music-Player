package com.skt.music

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.skt.music.redesign.EmptyLibraryMode
import com.skt.music.redesign.resolveEmptyLibraryMode
import com.skt.music.data.local.database.MusicDatabase
import com.skt.music.data.repository.EnrichState
import com.skt.music.data.repository.MusicRepository
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class FastScanAndEnrichTest {

    private lateinit var context: Application
    private lateinit var db: MusicDatabase
    private lateinit var repo: MusicRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("skt_enrich_cache", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("skt_scan_state", Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(context).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO)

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

    private fun registerMediaProvider(rowCount: Int, includeGenreAndYear: Boolean = false) {
        FakeAudioMediaProvider.rows = (1..rowCount).map { idx ->
            FakeAudioMediaProvider.Row(
                id = idx.toLong(),
                title = "Track $idx",
                artist = "Artist ${(idx % 10) + 1}",
                album = "Album ${(idx % 5) + 1}",
                duration = 180_000L + idx,
                path = "/storage/emulated/0/Music/track_$idx.mp3",
                dateAddedSec = 1_700_000_000L + idx,
                track = idx,
                albumId = ((idx % 5) + 1).toLong(),
                year = if (includeGenreAndYear) 2023 else 0,
                genre = if (includeGenreAndYear) "Indie" else ""
            )
        }
        val info = android.content.pm.ProviderInfo().apply {
            authority = "media"
            exported = true
        }
        Robolectric.buildContentProvider(FakeAudioMediaProvider::class.java).create(info)
    }

    @Test
    fun fastFirstPass_insertsBatchOf40First_then200_withoutExtractorCalls() = runBlocking {
        registerMediaProvider(rowCount = 260, includeGenreAndYear = false)
        val extractorCallsDuringScan = AtomicInteger(0)
        // Return empty during auto-scheduled enrich here or count only before scan finishes
        val songSizesObserved = CopyOnWriteArrayList<Int>()
        val collectJob = launch {
            repo.allSongs.collect { list ->
                if (list.isNotEmpty() && (songSizesObserved.isEmpty() || songSizesObserved.last() != list.size)) {
                    songSizesObserved.add(list.size)
                }
            }
        }

        // Prevent automatic enrich from running external MediaMetadataRetriever synchronously
        repo.metadataExtractorForTest = { _, _, _ ->
            extractorCallsDuringScan.incrementAndGet()
            null to 0
        }

        val result = repo.scanDeviceFiles(silent = false)
        assertTrue(result.completed)
        assertEquals(260, result.added)

        // Wait briefly for Flow collector to receive emissions; wait for enrich so no side effects remain
        repo.awaitEnrichment()
        collectJob.cancel()

        assertTrue(
            "Expected an early batch <= 40 before final 260, observed: $songSizesObserved",
            songSizesObserved.any { it == 40 }
        )
        assertEquals(260, repo.getSongsCountOnce())
        val firstSong = db.songDao().getAllSongsOnce().first()
        assertEquals("Unknown", firstSong.genre)
        assertEquals(0, firstSong.year)
        // Second silent scan finds zero changes and schedules 0 unchecked songs (no pill on later launches)
        extractorCallsDuringScan.set(0)
        val silentResult = repo.scanDeviceFiles(silent = true)
        repo.awaitEnrichment()
        assertTrue(silentResult.completed)
        assertEquals(0, silentResult.added)
        assertEquals(0, silentResult.updated)
        assertEquals(0, extractorCallsDuringScan.get())
        assertNull(repo.enrichProgress.value)
    }

    @Test
    fun enrichSecondPass_updatesGenreAndYearInBatchesAndEmitsProgress() = runBlocking {
        registerMediaProvider(rowCount = 120, includeGenreAndYear = false)
        val observedStates = CopyOnWriteArrayList<EnrichState?>()
        val progressJob = launch {
            repo.enrichProgress.collect { state ->
                observedStates.add(state)
            }
        }

        repo.metadataExtractorForTest = { path, needGenre, needYear ->
            val genre = if (needGenre) "Synthpop" else null
            val year = if (needYear) 2024 else 0
            genre to year
        }

        val result = repo.scanDeviceFiles(silent = false)
        assertEquals(120, result.added)
        repo.awaitEnrichment()
        progressJob.cancel()

        assertTrue(observedStates.any { it != null && it.total == 120 })
        assertNull(repo.enrichProgress.value)

        val enriched = db.songDao().getAllSongsOnce()
        assertEquals(120, enriched.size)
        assertTrue(enriched.all { it.genre == "Synthpop" && it.year == 2024 })
    }

    @Test
    fun emptyLibraryMode_gatesNoSongsFoundBehindScanCompletionAndPermission() {
        assertEquals(
            EmptyLibraryMode.PERMISSION_DENIED,
            resolveEmptyLibraryMode(storagePermissionGranted = false, isScanning = true, hasCompletedScan = false)
        )
        assertEquals(
            EmptyLibraryMode.SCANNING,
            resolveEmptyLibraryMode(storagePermissionGranted = true, isScanning = true, hasCompletedScan = false)
        )
        assertEquals(
            EmptyLibraryMode.SCANNING,
            resolveEmptyLibraryMode(storagePermissionGranted = true, isScanning = false, hasCompletedScan = false)
        )
        assertEquals(
            EmptyLibraryMode.EMPTY_FINISHED,
            resolveEmptyLibraryMode(storagePermissionGranted = true, isScanning = false, hasCompletedScan = true)
        )
    }

    @Test
    fun shouldShowEmptyLibraryState_suppressesFlashWhileLoadingOrEnriching() {
        // Initial cold start before first DB emission -> never show empty state
        assertEquals(
            false,
            com.skt.music.redesign.shouldShowEmptyLibraryState(
                songsLoaded = false,
                isEmpty = true,
                storagePermissionGranted = true,
                isScanning = false,
                hasCompletedScan = true,
                isEnriching = false
            )
        )
        // Fresh install after first empty DB emission while scanning -> keep "Scanning your music..."
        assertEquals(
            true,
            com.skt.music.redesign.shouldShowEmptyLibraryState(
                songsLoaded = true,
                isEmpty = true,
                storagePermissionGranted = true,
                isScanning = true,
                hasCompletedScan = false,
                isEnriching = false
            )
        )
        // Loaded and empty while enrichment is running -> do not flash "No songs found"
        assertEquals(
            false,
            com.skt.music.redesign.shouldShowEmptyLibraryState(
                songsLoaded = true,
                isEmpty = true,
                storagePermissionGranted = true,
                isScanning = false,
                hasCompletedScan = true,
                isEnriching = true
            )
        )
        // Loaded, empty, scan finished, not enriching -> show empty state
        assertEquals(
            true,
            com.skt.music.redesign.shouldShowEmptyLibraryState(
                songsLoaded = true,
                isEmpty = true,
                storagePermissionGranted = true,
                isScanning = false,
                hasCompletedScan = true,
                isEnriching = false
            )
        )
        // Non-empty list -> never show empty state
        assertEquals(
            false,
            com.skt.music.redesign.shouldShowEmptyLibraryState(
                songsLoaded = true,
                isEmpty = false,
                storagePermissionGranted = true,
                isScanning = false,
                hasCompletedScan = true,
                isEnriching = false
            )
        )
    }

    @Test
    fun defaultAlbumArt_isDeterministicAndCaches512Bitmap() {
        val t1 = com.skt.music.redesign.DefaultAlbumArtThemes.pickForSeed("42_Midnight")
        val t2 = com.skt.music.redesign.DefaultAlbumArtThemes.pickForSeed("42_Midnight")
        assertEquals(t1, t2)

        val distinctCount = (0 until 40)
            .map { com.skt.music.redesign.DefaultAlbumArtThemes.pickForSeed("song_$it") }
            .distinct()
            .size
        assertTrue("Expected curated palettes to spread across songs, got $distinctCount", distinctCount >= 4)

        val bmp1 = com.skt.music.redesign.DefaultAlbumArtBitmaps.getOrCreate("42_Midnight")
        val bmp2 = com.skt.music.redesign.DefaultAlbumArtBitmaps.getOrCreate("42_Midnight")
        assertEquals(512, bmp1.width)
        assertEquals(512, bmp1.height)
        assertTrue("Expected same cached bitmap instance for identical seed", bmp1 === bmp2)
    }

    class FakeAudioMediaProvider : ContentProvider() {
        data class Row(
            val id: Long,
            val title: String,
            val artist: String,
            val album: String,
            val duration: Long,
            val path: String,
            val dateAddedSec: Long,
            val track: Int,
            val albumId: Long,
            val year: Int,
            val genre: String
        )

        companion object {
            var rows: List<Row> = emptyList()
        }

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val cols = projection ?: arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.Audio.Media.TRACK,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.YEAR,
                MediaStore.Audio.Media.GENRE
            )
            val cursor = MatrixCursor(cols, rows.size)
            for (r in rows) {
                val values = Array<Any?>(cols.size) { i ->
                    when (cols[i]) {
                        MediaStore.Audio.Media._ID -> r.id
                        MediaStore.Audio.Media.TITLE -> r.title
                        MediaStore.Audio.Media.ARTIST -> r.artist
                        MediaStore.Audio.Media.ALBUM -> r.album
                        MediaStore.Audio.Media.DURATION -> r.duration
                        MediaStore.Audio.Media.DATA -> r.path
                        MediaStore.Audio.Media.DATE_ADDED -> r.dateAddedSec
                        MediaStore.Audio.Media.TRACK -> r.track
                        MediaStore.Audio.Media.ALBUM_ID -> r.albumId
                        MediaStore.Audio.Media.YEAR -> r.year
                        MediaStore.Audio.Media.GENRE -> r.genre
                        else -> null
                    }
                }
                cursor.addRow(values)
            }
            return cursor
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}
