package com.skt.music

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.skt.music.redesign.LyricLine
import com.skt.music.redesign.LyricScript
import com.skt.music.redesign.LyricSync
import com.skt.music.redesign.LyricWord
import com.skt.music.redesign.LyricsParser
import com.skt.music.redesign.LyricsUi
import com.skt.music.redesign.SK
import com.skt.music.redesign.SktSettingsStore
import com.skt.music.redesign.computeLyricsWaitDeadlineMs
import com.skt.music.redesign.detectScript
import com.skt.music.redesign.tierOf
import com.skt.music.data.local.dao.LyricsCacheDao
import com.skt.music.data.local.entity.LyricsCacheEntity
import com.skt.music.data.lyrics.LyricsProvider
import com.skt.music.data.lyrics.LyricsQuery
import com.skt.music.data.lyrics.LyricsResult
import com.skt.music.data.lyrics.LyricsSanitizer
import com.skt.music.data.remote.LrclibResponse
import com.skt.music.data.remote.LrclibService
import com.skt.music.data.remote.LyricsOvhResponse
import com.skt.music.data.remote.LyricsOvhService
import com.skt.music.data.remote.NetEaseLyricResponse
import com.skt.music.data.remote.NetEaseSearchResponse
import com.skt.music.data.remote.NetEaseSearchResult
import com.skt.music.data.remote.NetEaseService
import com.skt.music.data.repository.LyricsRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LyricsProvidersTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private class FakeLyricsCacheDao(
        private val initialCache: Map<String, LyricsCacheEntity> = emptyMap()
    ) : LyricsCacheDao {
        val memory = initialCache.toMutableMap()
        override suspend fun getLyricsForSong(songId: String): LyricsCacheEntity? = memory[songId]
        override suspend fun getLyricsByTitleAndArtist(title: String, artist: String): LyricsCacheEntity? {
            return memory.values.firstOrNull {
                it.title.equals(title, ignoreCase = true) && it.artist.equals(artist, ignoreCase = true)
            }
        }
        override suspend fun insertLyrics(lyrics: LyricsCacheEntity) {
            memory[lyrics.songId] = lyrics
        }
        override suspend fun deleteLyrics(songId: String) {
            memory.remove(songId)
        }
        override suspend fun clearCache() {
            memory.clear()
        }
    }

    private class FakeLrclibService : LrclibService {
        override suspend fun getLyrics(trackName: String, artistName: String, albumName: String?, duration: Int?): LrclibResponse {
            throw UnsupportedOperationException("Fake")
        }
        override suspend fun searchLyrics(query: String): List<LrclibResponse> = emptyList()
    }

    private class FakeLyricsOvhService : LyricsOvhService {
        override suspend fun getLyrics(artist: String, title: String): LyricsOvhResponse {
            return LyricsOvhResponse(null)
        }
    }

    private class FakeNetEaseService : NetEaseService {
        override suspend fun searchSongs(query: String, type: Int): NetEaseSearchResponse {
            return NetEaseSearchResponse(null)
        }
        override suspend fun getLyrics(id: Long, lv: Int, kv: Int, tv: Int, yv: Int): NetEaseLyricResponse {
            return NetEaseLyricResponse(null, null, null, null)
        }
    }

    @Test
    fun testQuerySanitization() {
        val rawQuery = LyricsQuery(
            songId = "1",
            title = "Bohemian Rhapsody (feat. Live Orchestra) [Remastered 2011] - Remastered 2011",
            artist = "Queen, David Bowie & Elton John",
            album = "A Night at the Opera",
            durationMs = 354000L
        )

        val clean = LyricsSanitizer.cleanQuery(rawQuery)
        assertEquals("Bohemian Rhapsody", clean.title)
        assertEquals("Queen", clean.artist)
    }

    @Test
    fun testTimestampFormattingAndParsing() {
        assertEquals("[00:00.00]", LyricsSanitizer.formatLrcTimestamp(0L))
        assertEquals("[01:23.45]", LyricsSanitizer.formatLrcTimestamp(83456L))
        assertEquals(83456L, LyricsSanitizer.parseTtmlTimeToMs("01:23.456"))
        assertEquals(83456L, LyricsSanitizer.parseTtmlTimeToMs("00:01:23.456"))
        assertEquals(12340L, LyricsSanitizer.parseTtmlTimeToMs("12.34s"))
        assertEquals(5000L, LyricsSanitizer.parseTtmlTimeToMs("5000ms"))
    }

    @Test
    fun testEnhancedLrcWordTagStrippingInParseLrcLyrics() {
        val enhancedLrc = "[00:12.40]<00:12.40>Hello <00:12.90>world\n[00:15.50]<00:15.50>Second <00:16.00>line"
        val parsed = com.skt.music.data.local.entity.parseLrcLyrics(enhancedLrc)

        assertEquals(2, parsed.size)
        assertEquals(12400L, parsed[0].timestampMs)
        assertEquals("Hello world", parsed[0].text)
        assertEquals(15500L, parsed[1].timestampMs)
        assertEquals("Second line", parsed[1].text)
    }

    @Test
    fun testNetEaseWordSyncedEnhancedLrc() = runBlocking {
        val fakeNetEase = object : NetEaseService {
            override suspend fun searchSongs(query: String, type: Int): NetEaseSearchResponse {
                val song = com.skt.music.data.remote.NetEaseSong(
                    id = 123L,
                    name = "Test Song",
                    artists = listOf(com.skt.music.data.remote.NetEaseArtist("Test Artist")),
                    duration = 60000L
                )
                return NetEaseSearchResponse(NetEaseSearchResult(listOf(song)))
            }
            override suspend fun getLyrics(id: Long, lv: Int, kv: Int, tv: Int, yv: Int): NetEaseLyricResponse {
                val yrc = "[00:12.40](12400,500,0)Hello (12900,400,0)world\n[00:15.50](15500,600,0)Second (16100,500,0)line"
                return NetEaseLyricResponse(
                    lrc = null,
                    klyric = null,
                    tlyric = null,
                    yrc = com.skt.music.data.remote.NetEaseLrc(yrc)
                )
            }
        }
        val provider = com.skt.music.data.lyrics.NetEaseProvider(fakeNetEase)
        val result = provider.fetch(LyricsQuery("1", "Test Song", "Test Artist", null, 60000L))

        assertNotNull(result)
        assertTrue(result!!.wordSynced)
        assertEquals(
            "[00:12.40]<00:12.40>Hello <00:12.90>world\n[00:15.50]<00:15.50>Second <00:16.10>line",
            result.syncedLrc
        )
    }

    @Test
    fun testParallelFetchOnlineSyncedWinsOverPlain() = runBlocking {
        val slowPlainProvider = object : LyricsProvider {
            override val id = "slow_plain"
            override val name = "Slow Plain"
            override val priority = 1
            override suspend fun fetch(q: LyricsQuery): LyricsResult? {
                delay(50L)
                return LyricsResult(id, name, null, "Plain lyrics text line 1\nLine 2")
            }
        }

        val fastSyncedProvider = object : LyricsProvider {
            override val id = "fast_synced"
            override val name = "Fast Synced"
            override val priority = 2
            override suspend fun fetch(q: LyricsQuery): LyricsResult? {
                delay(10L)
                val lrc = "[00:01.00]Line 1\n[00:05.00]Line 2\n[00:10.00]Line 3\n[00:15.00]Line 4"
                return LyricsResult(id, name, lrc, null, wordSynced = true)
            }
        }

        val repo = LyricsRepository(
            context = context,
            lyricsCacheDao = FakeLyricsCacheDao(),
            lrclibService = FakeLrclibService(),
            lyricsOvhService = FakeLyricsOvhService(),
            netEaseService = FakeNetEaseService(),
            customProviders = listOf(slowPlainProvider, fastSyncedProvider)
        )

        val query = LyricsQuery("1", "Song", "Artist", null, 60000L)
        val result = repo.fetchOnline(query)

        assertNotNull(result)
        assertEquals("fast_synced", result?.providerId)
        assertTrue(result?.syncedLrc?.isNotEmpty() == true)
        assertTrue(result?.wordSynced == true)
    }

    @Test
    fun testParallelFetchHigherPrioritySyncedOverridesWithinGracePeriod() = runBlocking {
        // Priority 2 responds quickly at 10ms
        val lowPriorityProvider = object : LyricsProvider {
            override val id = "p2_synced"
            override val name = "Priority 2 Synced"
            override val priority = 2
            override suspend fun fetch(q: LyricsQuery): LyricsResult? {
                delay(10L)
                val lrc = "[00:01.00]P2 Line 1\n[00:05.00]Line 2\n[00:10.00]Line 3\n[00:15.00]Line 4"
                return LyricsResult(id, name, lrc, null)
            }
        }

        // Priority 1 responds at 60ms (well within the 1.5s grace period) with equal score
        val highPriorityProvider = object : LyricsProvider {
            override val id = "p1_synced"
            override val name = "Priority 1 Synced"
            override val priority = 1
            override suspend fun fetch(q: LyricsQuery): LyricsResult? {
                delay(60L)
                val lrc = "[00:01.00]P1 Line 1\n[00:05.00]Line 2\n[00:10.00]Line 3\n[00:15.00]Line 4"
                return LyricsResult(id, name, lrc, null)
            }
        }

        val repo = LyricsRepository(
            context = context,
            lyricsCacheDao = FakeLyricsCacheDao(),
            lrclibService = FakeLrclibService(),
            lyricsOvhService = FakeLyricsOvhService(),
            netEaseService = FakeNetEaseService(),
            customProviders = listOf(lowPriorityProvider, highPriorityProvider)
        )

        val query = LyricsQuery("1", "Song", "Artist", null, 60000L)
        val result = repo.fetchOnline(query)

        assertNotNull(result)
        // High priority (p1) should win tie
        assertEquals("p1_synced", result?.providerId)
    }

    @Test
    fun testInvalidSyncedLyricsTreatedAsPlain() = runBlocking {
        // Only 2 timestamps (less than 4)
        val invalidSyncedProvider = object : LyricsProvider {
            override val id = "invalid_synced"
            override val name = "Invalid Synced"
            override val priority = 1
            override suspend fun fetch(q: LyricsQuery): LyricsResult? {
                val badLrc = "[00:01.00]Line 1\n[00:05.00]Line 2"
                return LyricsResult(id, name, syncedLrc = badLrc, plain = null)
            }
        }

        val repo = LyricsRepository(
            context = context,
            lyricsCacheDao = FakeLyricsCacheDao(),
            lrclibService = FakeLrclibService(),
            lyricsOvhService = FakeLyricsOvhService(),
            netEaseService = FakeNetEaseService(),
            customProviders = listOf(invalidSyncedProvider)
        )

        val query = LyricsQuery("1", "Song", "Artist", null, 60000L)
        val result = repo.fetchOnline(query)

        assertNotNull(result)
        // Invalid synced lyrics become plain
        assertNull(result?.syncedLrc)
        assertNotNull(result?.plain)
    }

    @Test
    fun testRoomCacheTakesPrecedenceOverOnline() = runBlocking {
        val cachedEntity = LyricsCacheEntity(
            songId = "song_cache_test",
            title = "Cached Title",
            artist = "Cached Artist",
            plainLyrics = "Cached plain lyrics",
            syncedLyrics = "[00:01.00]Cached synced",
            isInstrumental = false,
            source = "Room Cache",
            externalLink = null,
            cachedAt = System.currentTimeMillis()
        )

        val fakeDao = FakeLyricsCacheDao(mapOf("song_cache_test" to cachedEntity))

        var onlineCalled = false
        val onlineProvider = object : LyricsProvider {
            override val id = "online"
            override val name = "Online Provider"
            override val priority = 1
            override suspend fun fetch(q: LyricsQuery): LyricsResult? {
                onlineCalled = true
                return LyricsResult(id, name, "[00:01.00]Online 1\n[00:02.00]Online 2\n[00:03.00]Online 3\n[00:04.00]Online 4", null)
            }
        }

        val repo = LyricsRepository(
            context = context,
            lyricsCacheDao = fakeDao,
            lrclibService = FakeLrclibService(),
            lyricsOvhService = FakeLyricsOvhService(),
            netEaseService = FakeNetEaseService(),
            customProviders = listOf(onlineProvider)
        )

        val resolved = repo.getLyrics(
            songId = "song_cache_test",
            title = "Cached Title",
            artist = "Cached Artist"
        )

        assertEquals("Room Cache", resolved.source)
        assertEquals("Cached plain lyrics", resolved.plainLyrics)
        assertFalse("Online provider must not be called when cached", onlineCalled)
        assertTrue("Lyrics loaded from Room cache must have isFromCache = true", resolved.isFromCache)
    }

    @Test
    fun testNotFoundCacheExpiresAfter24Hours() = runBlocking {
        val expiredNotFound = LyricsCacheEntity(
            songId = "song_not_found_expired",
            title = "Missing Title",
            artist = "Missing Artist",
            plainLyrics = null,
            syncedLyrics = null,
            isInstrumental = false,
            source = "Google Search Fallback",
            externalLink = "https://google.com",
            cachedAt = System.currentTimeMillis() - 25L * 60 * 60 * 1000L // 25 hours ago
        )

        val fakeDao = FakeLyricsCacheDao(mapOf("song_not_found_expired" to expiredNotFound))

        var onlineCalled = false
        val onlineProvider = object : LyricsProvider {
            override val id = "online_fresh"
            override val name = "Fresh Provider"
            override val priority = 1
            override suspend fun fetch(q: LyricsQuery): LyricsResult {
                onlineCalled = true
                return LyricsResult(
                    id, name,
                    "[00:01.00]Line 1\n[00:02.00]Line 2\n[00:03.00]Line 3\n[00:04.00]Line 4",
                    null
                )
            }
        }

        val repo = LyricsRepository(
            context = context,
            lyricsCacheDao = fakeDao,
            lrclibService = FakeLrclibService(),
            lyricsOvhService = FakeLyricsOvhService(),
            netEaseService = FakeNetEaseService(),
            customProviders = listOf(onlineProvider)
        )

        val resolved = repo.getLyrics(
            songId = "song_not_found_expired",
            title = "Missing Title",
            artist = "Missing Artist",
            durationMs = 60000L
        )

        assertTrue("Online provider must be called when 'not found' cache expired after 24h", onlineCalled)
        assertEquals("Fresh Provider", resolved.source)
        assertNotNull(resolved.syncedLyrics)
        assertFalse("Lyrics fetched from online provider must have isFromCache = false", resolved.isFromCache)
    }

    @Test
    fun testRetryLyricsReplacesOnlyIfHigherScore() = runBlocking {
        // Plain lyrics currently in cache (score = 20)
        val plainEntity = LyricsCacheEntity(
            songId = "song_retry_test",
            title = "Retry Title",
            artist = "Retry Artist",
            plainLyrics = "Plain text only",
            syncedLyrics = null,
            isInstrumental = false,
            source = "Old Plain Provider",
            externalLink = null,
            cachedAt = System.currentTimeMillis()
        )

        val fakeDao = FakeLyricsCacheDao(mapOf("song_retry_test" to plainEntity))

        // 1. Provider returns another plain lyrics (score 20 <= 20) -> retry returns null, keeping old
        val plainProvider = object : LyricsProvider {
            override val id = "plain_p"
            override val name = "Plain Provider"
            override val priority = 1
            override suspend fun fetch(q: LyricsQuery): LyricsResult {
                return LyricsResult(id, name, null, "Another plain text")
            }
        }

        val repo1 = LyricsRepository(
            context = context,
            lyricsCacheDao = fakeDao,
            lrclibService = FakeLrclibService(),
            lyricsOvhService = FakeLyricsOvhService(),
            netEaseService = FakeNetEaseService(),
            customProviders = listOf(plainProvider)
        )

        val retryResult1 = repo1.retryLyrics("song_retry_test", "Retry Title", "Retry Artist", durationMs = 60000L)
        assertNull("Retry must not replace when new score is not strictly higher", retryResult1)
        assertEquals("Old Plain Provider", fakeDao.memory["song_retry_test"]?.source)

        // 2. Provider returns valid synced lyrics (score 100 > 20) -> retry replaces and caches
        val syncedProvider = object : LyricsProvider {
            override val id = "synced_p"
            override val name = "Synced Provider"
            override val priority = 1
            override suspend fun fetch(q: LyricsQuery): LyricsResult {
                return LyricsResult(
                    id, name,
                    "[00:01.00]Line 1\n[00:02.00]Line 2\n[00:03.00]Line 3\n[00:04.00]Line 4",
                    null
                )
            }
        }

        val repo2 = LyricsRepository(
            context = context,
            lyricsCacheDao = fakeDao,
            lrclibService = FakeLrclibService(),
            lyricsOvhService = FakeLyricsOvhService(),
            netEaseService = FakeNetEaseService(),
            customProviders = listOf(syncedProvider)
        )

        val retryResult2 = repo2.retryLyrics("song_retry_test", "Retry Title", "Retry Artist", durationMs = 60000L)
        assertNotNull("Retry must succeed and return new entity when synced lyrics found", retryResult2)
        assertEquals("Synced Provider", retryResult2?.source)
        assertEquals("Synced Provider", fakeDao.memory["song_retry_test"]?.source)
    }

    @Test
    fun testClearLyricsCache() = runBlocking {
        val entity = LyricsCacheEntity(
            songId = "to_clear",
            title = "Title",
            artist = "Artist",
            plainLyrics = "Text",
            syncedLyrics = null,
            isInstrumental = false,
            source = "Provider",
            externalLink = null,
            cachedAt = System.currentTimeMillis()
        )

        val fakeDao = FakeLyricsCacheDao(mapOf("to_clear" to entity))
        val repo = LyricsRepository(
            context = context,
            lyricsCacheDao = fakeDao,
            lrclibService = FakeLrclibService(),
            lyricsOvhService = FakeLyricsOvhService(),
            netEaseService = FakeNetEaseService()
        )

        repo.clearCache()
        assertTrue(fakeDao.memory.isEmpty())
    }

    @Test
    fun testScriptDetectionAndTiers() {
        val hinglish = listOf(
            "[00:01.00]Tu cheez badi hai mast mast",
            "[00:05.00]Nahi tujhko koi hosh"
        )
        val devanagari = listOf(
            "[00:01.00]तू चीज़ बड़ी है मस्त मस्त",
            "[00:05.00]नहीं तुझको कोई होश"
        )
        val punjabi = listOf(
            "[00:01.00]ਤੂੰ ਚੀਜ਼ ਬੜੀ ਹੈ ਮਸਤ ਮਸਤ",
            "[00:05.00]ਨਹੀਂ ਤੁਝਕੋ ਕੋਈ ਹੋਸ਼"
        )
        assertEquals(LyricScript.LATIN, detectScript(hinglish))
        assertEquals(LyricScript.DEVANAGARI, detectScript(devanagari))
        assertEquals(LyricScript.OTHER, detectScript(punjabi))

        val latinWord = LyricsUi(
            listOf(LyricLine(1000L, "Tu cheez", listOf(LyricWord(1000L, 1400L, "Tu "), LyricWord(1400L, 2000L, "cheez")))),
            "NetEase",
            LyricSync.WORD
        )
        val latinLine = LyricsUi(listOf(LyricLine(1000L, "Tu cheez")), "LRCLIB", LyricSync.LINE)
        val latinEst = LyricsUi(
            listOf(LyricLine(1000L, "Tu cheez", listOf(LyricWord(1000L, 1400L, "Tu "), LyricWord(1400L, 2000L, "cheez")))),
            "LRCLIB",
            LyricSync.ESTIMATED_WORD
        )
        val hindiWord = LyricsUi(
            listOf(LyricLine(1000L, "तू चीज़", listOf(LyricWord(1000L, 1400L, "तू "), LyricWord(1400L, 2000L, "चीज़")))),
            "Musixmatch",
            LyricSync.WORD
        )
        val hindiLine = LyricsUi(listOf(LyricLine(1000L, "तू चीज़")), "LRCLIB", LyricSync.LINE)
        val otherWord = LyricsUi(
            listOf(LyricLine(1000L, "ਤੂੰ ਚੀਜ਼", listOf(LyricWord(1000L, 1400L, "ਤੂੰ "), LyricWord(1400L, 2000L, "ਚੀਜ਼")))),
            "NetEase",
            LyricSync.WORD
        )
        val otherLine = LyricsUi(listOf(LyricLine(1000L, "ਤੂੰ ਚੀਜ਼")), "LRCLIB", LyricSync.LINE)

        assertEquals(600, tierOf(latinWord, preferLatin = true))
        assertEquals(500, tierOf(latinLine, preferLatin = true))
        assertEquals(500, tierOf(latinEst, preferLatin = true))
        assertEquals(400, tierOf(hindiWord, preferLatin = true))
        assertEquals(300, tierOf(hindiLine, preferLatin = true))
        assertEquals(200, tierOf(otherWord, preferLatin = true))
        assertEquals(100, tierOf(otherLine, preferLatin = true))

        // When Prefer Latin is OFF, tiers ignore script
        assertEquals(600, tierOf(hindiWord, preferLatin = false))
        assertEquals(500, tierOf(hindiLine, preferLatin = false))
        assertEquals(600, tierOf(otherWord, preferLatin = false))
        assertEquals(500, tierOf(otherLine, preferLatin = false))

        // Waiting deadline rules
        assertEquals(6_200L, computeLyricsWaitDeadlineMs(200L, bestTier = 300, overallDeadlineMs = 10_000L))
        assertEquals(6_200L, computeLyricsWaitDeadlineMs(200L, bestTier = 100, overallDeadlineMs = 10_000L))
        assertEquals(3_200L, computeLyricsWaitDeadlineMs(200L, bestTier = 400, overallDeadlineMs = 10_000L))
        assertEquals(3_200L, computeLyricsWaitDeadlineMs(200L, bestTier = 500, overallDeadlineMs = 10_000L))
        assertEquals(10_000L, computeLyricsWaitDeadlineMs(8_000L, bestTier = 300, overallDeadlineMs = 10_000L))
    }

    @Test
    fun testSanitizeWordsValidationAndSpacing() {
        val good = buildList {
            // 19 clean lines + 1 line with backwards words = 5% <= 5%, so sanitizeWords cleans & sorts it
            add(
                LyricLine(
                    1000L,
                    "Hello world",
                    listOf(
                        LyricWord(1200L, 1500L, "world"),
                        LyricWord(1000L, 1180L, "Hello")
                    )
                )
            )
            for (i in 1..19) {
                val base = (i + 1) * 2000L
                add(
                    LyricLine(
                        base,
                        "Line words",
                        listOf(
                            LyricWord(base, base + 200L, "Line"),
                            LyricWord(base + 300L, base + 600L, "words")
                        )
                    )
                )
            }
        }
        val cleaned = LyricsParser.sanitizeWords(good)
        val w0 = cleaned[0].words
        assertEquals(2, w0.size)
        assertEquals("Hello ", w0[0].text)
        assertEquals("world", w0[1].text)
        assertEquals("Hello world", w0.joinToString("") { it.text })
        assertEquals(1200L, w0[0].endMs) // 20ms gap < 250ms closed

        // > 5% backwards lines should be rejected
        val tooManyBackwards = listOf(
            LyricLine(
                1000L,
                "Hello world",
                listOf(
                    LyricWord(1200L, 1500L, "world"),
                    LyricWord(1000L, 1180L, "Hello")
                )
            )
        )
        assertTrue(LyricsParser.sanitizeWords(tooManyBackwards).all { it.words.isEmpty() })

        // > 35% short words (< 40ms) should be rejected
        val tooShort = listOf(
            LyricLine(
                1000L,
                "Alpha beta gamma",
                listOf(
                    LyricWord(1000L, 1020L, "Alpha"),
                    LyricWord(1100L, 1120L, "beta"),
                    LyricWord(1200L, 1500L, "gamma")
                )
            )
        )
        assertTrue(LyricsParser.sanitizeWords(tooShort).all { it.words.isEmpty() })

        // Char-by-char average < 1.6 should be rejected and stripped to LINE
        val charByChar = listOf(
            LyricLine(
                1000L,
                "abc",
                listOf(
                    LyricWord(1000L, 1200L, "a"),
                    LyricWord(1200L, 1400L, "b"),
                    LyricWord(1400L, 1600L, "c")
                )
            )
        )
        assertTrue(LyricsParser.sanitizeWords(charByChar).all { it.words.isEmpty() })

        // Hindi lines must never get estimated words
        val hindiLines = listOf(
            LyricLine(1000L, "तुम ही हो"),
            LyricLine(4000L, "अब तुम ही हो")
        )
        assertTrue(LyricsParser.estimateWords(hindiLines).all { it.words.isEmpty() })
    }

    @Test
    fun testFetchOnlinePrefersLatinLineOverHindiWordSynced() = runBlocking {
        val hindiWordProvider = object : LyricsProvider {
            override val id = "hindi_word"
            override val name = "Hindi Word"
            override val priority = 1
            override suspend fun fetch(q: LyricsQuery): LyricsResult {
                delay(10L)
                val lrc = "[00:01.00]<00:01.00>तू <00:01.40>चीज़ <00:01.80>बड़ी <00:02.20>है\n" +
                    "[00:04.00]<00:04.00>मस्त <00:04.40>मस्त\n" +
                    "[00:08.00]<00:08.00>नहीं <00:08.40>तुझको <00:08.80>कोई\n" +
                    "[00:12.00]<00:12.00>होश <00:12.40>रहा"
                return LyricsResult(id, name, lrc, null, wordSynced = true)
            }
        }
        val latinLineProvider = object : LyricsProvider {
            override val id = "latin_line"
            override val name = "Latin Line"
            override val priority = 5
            override suspend fun fetch(q: LyricsQuery): LyricsResult {
                delay(120L)
                val lrc = "[00:01.00]Tu cheez badi hai\n[00:04.00]Mast mast\n[00:08.00]Nahi tujhko koi\n[00:12.00]Hosh raha"
                return LyricsResult(id, name, lrc, null, wordSynced = false)
            }
        }
        val repo = LyricsRepository(
            context = context,
            lyricsCacheDao = FakeLyricsCacheDao(),
            lrclibService = FakeLrclibService(),
            lyricsOvhService = FakeLyricsOvhService(),
            netEaseService = FakeNetEaseService(),
            customProviders = listOf(hindiWordProvider, latinLineProvider)
        )
        val result = repo.fetchOnline(LyricsQuery("1", "Tu Cheez", "Artist", null, 60000L))
        assertNotNull(result)
        assertEquals("latin_line", result?.providerId)
    }

    @Test
    fun testShowOtherOffDiscardsOtherAndKeepsDevanagari() = runBlocking {
        val store = SktSettingsStore(context)
        store.set(SK.lyricsShowOther, false)
        try {
            val punjabiProvider = object : LyricsProvider {
                override val id = "punjabi_word"
                override val name = "Punjabi Word"
                override val priority = 1
                override suspend fun fetch(q: LyricsQuery): LyricsResult {
                    val lrc = "[00:01.00]<00:01.00>ਤੂੰ <00:01.40>ਚੀਜ਼ <00:01.80>ਬੜੀ <00:02.20>ਹੈ\n" +
                        "[00:04.00]<00:04.00>ਮਸਤ <00:04.40>ਮਸਤ\n" +
                        "[00:08.00]<00:08.00>ਨਹੀਂ <00:08.40>ਤੁਝਕੋ <00:08.80>ਕੋਈ\n" +
                        "[00:12.00]<00:12.00>ਹੋਸ਼ <00:12.40>ਰਹਾ"
                    return LyricsResult(id, name, lrc, null, wordSynced = true)
                }
            }
            val hindiLineProvider = object : LyricsProvider {
                override val id = "hindi_line"
                override val name = "Hindi Line"
                override val priority = 2
                override suspend fun fetch(q: LyricsQuery): LyricsResult {
                    delay(50L)
                    val lrc = "[00:01.00]तू चीज़ बड़ी है\n[00:04.00]मस्त मस्त\n[00:08.00]नहीं तुझको कोई\n[00:12.00]होश रहा"
                    return LyricsResult(id, name, lrc, null, wordSynced = false)
                }
            }

            // Only OTHER available -> returns null
            val onlyOtherRepo = LyricsRepository(
                context = context,
                lyricsCacheDao = FakeLyricsCacheDao(),
                lrclibService = FakeLrclibService(),
                lyricsOvhService = FakeLyricsOvhService(),
                netEaseService = FakeNetEaseService(),
                customProviders = listOf(punjabiProvider)
            )
            assertEquals(null, onlyOtherRepo.fetchOnline(LyricsQuery("2", "Punjabi Song", "Artist", null, 60000L)))

            // OTHER + DEVANAGARI available -> DEVANAGARI wins
            val mixedRepo = LyricsRepository(
                context = context,
                lyricsCacheDao = FakeLyricsCacheDao(),
                lrclibService = FakeLrclibService(),
                lyricsOvhService = FakeLyricsOvhService(),
                netEaseService = FakeNetEaseService(),
                customProviders = listOf(punjabiProvider, hindiLineProvider)
            )
            val mixedResult = mixedRepo.fetchOnline(LyricsQuery("3", "Hindi Song", "Artist", null, 60000L))
            assertNotNull(mixedResult)
            assertEquals("hindi_line", mixedResult?.providerId)
        } finally {
            store.set(SK.lyricsShowOther, true)
        }
    }
}
