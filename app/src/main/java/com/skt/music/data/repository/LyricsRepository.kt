package com.skt.music.data.repository

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.skt.music.redesign.LYRICS_OVERALL_TIMEOUT_MS
import com.skt.music.redesign.LYRICS_TOP_TIER
import com.skt.music.redesign.LyricScript
import com.skt.music.redesign.LyricsParser
import com.skt.music.redesign.SktSettingsStore
import com.skt.music.redesign.computeLyricsWaitDeadlineMs
import com.skt.music.redesign.detectScript
import com.skt.music.redesign.durationBonus
import com.skt.music.redesign.tierForSyncedLines
import com.skt.music.data.local.SettingsManager
import com.skt.music.data.local.dao.LyricsCacheDao
import com.skt.music.data.local.entity.LyricsCacheEntity
import com.skt.music.data.lyrics.ALL_LYRICS_PROVIDERS_INFO
import com.skt.music.data.lyrics.DEFAULT_ENABLED_LYRICS_PROVIDER_IDS
import com.skt.music.data.lyrics.AmllTtmlProvider
import com.skt.music.data.lyrics.BetterLyricsProvider
import com.skt.music.data.lyrics.KuGouProvider
import com.skt.music.data.lyrics.LrcRedProvider
import com.skt.music.data.lyrics.LrclibProvider
import com.skt.music.data.lyrics.LyricsOvhProvider
import com.skt.music.data.lyrics.LyricsPlusProvider
import com.skt.music.data.lyrics.LyricsProvider
import com.skt.music.data.lyrics.LyricsQuery
import com.skt.music.data.lyrics.LyricsResult
import com.skt.music.data.lyrics.MusixmatchProvider
import com.skt.music.data.lyrics.NetEaseProvider
import com.skt.music.data.lyrics.PaxsenixProvider
import com.skt.music.data.remote.LrclibService
import com.skt.music.data.remote.LyricsOvhService
import com.skt.music.data.remote.NetEaseService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlin.math.abs

data class LyricsResolution(
    val entity: LyricsCacheEntity,
    val isFromCache: Boolean
) {
    val songId: String get() = entity.songId
    val title: String get() = entity.title
    val artist: String get() = entity.artist
    val plainLyrics: String? get() = entity.plainLyrics
    val syncedLyrics: String? get() = entity.syncedLyrics
    val isInstrumental: Boolean get() = entity.isInstrumental
    val source: String? get() = entity.source
    val externalLink: String? get() = entity.externalLink
    val cachedAt: Long get() = entity.cachedAt
}

class LyricsRepository(
    private val context: Context,
    private val lyricsCacheDao: LyricsCacheDao,
    private val lrclibService: LrclibService,
    private val lyricsOvhService: LyricsOvhService,
    private val netEaseService: NetEaseService,
    private val settingsManager: SettingsManager? = null,
    customProviders: List<LyricsProvider>? = null
) {
    private val repositoryScope = kotlinx.coroutines.CoroutineScope(Dispatchers.IO + kotlinx.coroutines.SupervisorJob())

    val netEaseProvider = NetEaseProvider(netEaseService)
    val lrclibProvider = LrclibProvider(lrclibService)
    val kuGouProvider = KuGouProvider()
    val lyricsPlusProvider = LyricsPlusProvider()
    val amllTtmlProvider = AmllTtmlProvider(netEaseProvider)
    val betterLyricsProvider = BetterLyricsProvider()
    val paxsenixProvider = PaxsenixProvider()
    val lrcRedProvider = LrcRedProvider()
    val musixmatchProvider = MusixmatchProvider(tokenProvider = { settingsManager?.currentMusixmatchToken })
    val lyricsOvhProvider = LyricsOvhProvider(lyricsOvhService)

    val allProviders: List<LyricsProvider> = customProviders ?: listOf(
        lrclibProvider,       // 1
        netEaseProvider,      // 2
        kuGouProvider,        // 3
        lyricsPlusProvider,   // 4
        amllTtmlProvider,     // 5
        betterLyricsProvider, // 6
        paxsenixProvider,     // 7
        lrcRedProvider,       // 8
        musixmatchProvider,   // 9
        lyricsOvhProvider     // 10
    ).sortedBy { it.priority }

    fun getEffectiveEnabledIds(explicit: Set<String> = emptySet()): Set<String> {
        if (explicit.isNotEmpty()) return explicit
        return settingsManager?.currentEnabledLyricsProviders
            ?: allProviders.filter { it.defaultEnabled }.map { it.id }.toSet()
    }

    /**
     * Resolves lyrics following strict order:
     * 1. Local Room Cache
     * 2. Local .lrc file next to audio file
     * 3. Embedded metadata tags (ID3 USLT / MediaMetadataRetriever)
     * 4. Online parallel fetch across enabled providers
     * 5. Google Search fallback link
     */
    suspend fun getLyrics(
        songId: String,
        title: String,
        artist: String,
        album: String? = null,
        durationMs: Long? = null,
        filePath: String? = null,
        enabledIds: Set<String> = emptySet(),
        ignoreCache: Boolean = false,
        onBackgroundUpdate: ((LyricsCacheEntity) -> Unit)? = null
    ): LyricsResolution = getLyricsResolution(
        songId = songId,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        filePath = filePath,
        enabledIds = enabledIds,
        ignoreCache = ignoreCache,
        onBackgroundUpdate = onBackgroundUpdate
    )

    suspend fun getLyricsResolution(
        songId: String,
        title: String,
        artist: String,
        album: String? = null,
        durationMs: Long? = null,
        filePath: String? = null,
        enabledIds: Set<String> = emptySet(),
        ignoreCache: Boolean = false,
        onBackgroundUpdate: ((LyricsCacheEntity) -> Unit)? = null
    ): LyricsResolution = withContext(Dispatchers.IO) {
        val effectiveEnabledIds = getEffectiveEnabledIds(enabledIds)
        val showOther = isShowOther()
        var skippedHiddenOtherCache = false

        // 1. Try to read from local Room Cache first (unless ignoreCache is true)
        if (!ignoreCache) {
            val cached = lyricsCacheDao.getLyricsForSong(songId)
                ?: lyricsCacheDao.getLyricsByTitleAndArtist(title, artist)

            if (cached != null) {
                val isNotFoundRecord = cached.source == "Google Search Fallback" ||
                    (cached.plainLyrics.isNullOrBlank() && cached.syncedLyrics.isNullOrBlank() && !cached.isInstrumental)

                if (isNotFoundRecord) {
                    val isExpired = (System.currentTimeMillis() - cached.cachedAt) > 24L * 60 * 60 * 1000L
                    if (!isExpired) {
                        return@withContext LyricsResolution(cached, isFromCache = true)
                    }
                } else {
                    val isLocalSource = cached.source == "Local .lrc File" || cached.source == "Embedded Metadata"
                    val cachedText = cached.syncedLyrics?.takeIf { it.isNotBlank() } ?: cached.plainLyrics
                    val isHiddenOther = !showOther && !isLocalSource && !cached.isInstrumental &&
                        !cachedText.isNullOrBlank() && detectScript(cachedText.lines()) == LyricScript.OTHER
                    if (isHiddenOther) {
                        skippedHiddenOtherCache = true
                    } else {
                        // Valid lyrics record - check 7-day re-check for plain-only
                        val isPlainOnly = cached.syncedLyrics.isNullOrBlank() && !cached.isInstrumental && !cached.plainLyrics.isNullOrBlank()
                        if (isPlainOnly) {
                            val isOlderThan7Days = (System.currentTimeMillis() - cached.cachedAt) > 7L * 24 * 60 * 60 * 1000L
                            if (isOlderThan7Days) {
                                repositoryScope.launch {
                                    try {
                                        val preferLatin = isPreferLatin()
                                        val query = LyricsQuery(songId, title, artist, album, durationMs)
                                        val onlineResult = fetchOnline(query, effectiveEnabledIds)
                                        if (onlineResult != null) {
                                            val isValidSynced = !onlineResult.syncedLrc.isNullOrBlank() && validateSyncedLrc(onlineResult.syncedLrc, durationMs)
                                            val newScore = calculateScore(onlineResult, isValidSynced, durationMs, preferLatin)
                                            // Plain-only score is 20; replace only if higher (e.g. synced lyrics found)
                                            if (newScore > 20) {
                                                val updated = createAndCacheLyrics(
                                                    songId = songId,
                                                    title = title,
                                                    artist = artist,
                                                    plainText = onlineResult.plain,
                                                    syncedText = onlineResult.syncedLrc,
                                                    isInstrumental = onlineResult.instrumental,
                                                    source = onlineResult.providerName,
                                                    externalLink = onlineResult.externalLink
                                                )
                                                onBackgroundUpdate?.invoke(updated)
                                            }
                                        }
                                    } catch (e: Exception) {
                                        Log.w("LyricsRepository", "Background 7-day re-check error: ${e.message}")
                                    }
                                }
                            }
                        }

                        return@withContext LyricsResolution(cached, isFromCache = true)
                    }
                }
            }
        }

        // 2. Local .lrc file check
        if (!filePath.isNullOrBlank()) {
            val localLrc = getLocalLrcFile(filePath)
            if (!localLrc.isNullOrBlank()) {
                val entity = createAndCacheLyrics(
                    songId = songId,
                    title = title,
                    artist = artist,
                    plainText = null,
                    syncedText = localLrc,
                    source = "Local .lrc File",
                    externalLink = null
                )
                return@withContext LyricsResolution(entity, isFromCache = true)
            }
        }

        // 3. Embedded lyrics tag (ID3/USLT)
        if (!filePath.isNullOrBlank()) {
            val embeddedLyrics = extractEmbeddedLyrics(filePath)
            if (!embeddedLyrics.isNullOrBlank()) {
                val isLrc = embeddedLyrics.contains("[00:") || embeddedLyrics.contains("[01:") || embeddedLyrics.contains("[02:")
                val entity = createAndCacheLyrics(
                    songId = songId,
                    title = title,
                    artist = artist,
                    plainText = if (isLrc) null else embeddedLyrics,
                    syncedText = if (isLrc) embeddedLyrics else null,
                    source = "Embedded Metadata",
                    externalLink = null
                )
                return@withContext LyricsResolution(entity, isFromCache = true)
            }
        }

        // 4. Online providers parallel fetch
        val query = LyricsQuery(
            songId = songId,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs
        )
        val onlineResult = fetchOnline(query, effectiveEnabledIds)
        if (onlineResult != null) {
            val entity = createAndCacheLyrics(
                songId = songId,
                title = title,
                artist = artist,
                plainText = onlineResult.plain,
                syncedText = onlineResult.syncedLrc,
                isInstrumental = onlineResult.instrumental,
                source = onlineResult.providerName,
                externalLink = onlineResult.externalLink
            )
            return@withContext LyricsResolution(entity, isFromCache = false)
        }

        // 5. Google Search Fallback link
        val queryEncoded = try {
            URLEncoder.encode("$title $artist lyrics", StandardCharsets.UTF_8.toString())
        } catch (_: Exception) {
            title.replace(" ", "+") + "+" + artist.replace(" ", "+") + "+lyrics"
        }
        val googleSearchUrl = "https://www.google.com/search?q=$queryEncoded"

        val entity = if (skippedHiddenOtherCache) {
            // Preserve the cached OTHER-script row so turning Show other-language lyrics ON restores it
            LyricsCacheEntity(
                songId = songId,
                title = title,
                artist = artist,
                plainLyrics = null,
                syncedLyrics = null,
                isInstrumental = false,
                source = "Google Search Fallback",
                externalLink = googleSearchUrl,
                cachedAt = System.currentTimeMillis()
            )
        } else {
            createAndCacheLyrics(
                songId = songId,
                title = title,
                artist = artist,
                plainText = null,
                syncedText = null,
                isInstrumental = false,
                source = "Google Search Fallback",
                externalLink = googleSearchUrl
            )
        }
        return@withContext LyricsResolution(entity, isFromCache = false)
    }

    /**
     * Fetches again from all online providers on Retry.
     * Replaces and updates cache ONLY if the new result scores higher.
     * Never deletes good cached lyrics if fetch fails or phone is offline.
     */
    suspend fun retryLyrics(
        songId: String,
        title: String,
        artist: String,
        album: String? = null,
        durationMs: Long? = null,
        enabledIds: Set<String> = emptySet()
    ): LyricsCacheEntity? = withContext(Dispatchers.IO) {
        val effectiveEnabledIds = getEffectiveEnabledIds(enabledIds)

        val preferLatin = isPreferLatin()
        val cached = lyricsCacheDao.getLyricsForSong(songId)
            ?: lyricsCacheDao.getLyricsByTitleAndArtist(title, artist)

        val currentScore = if (cached != null) {
            val hasSynced = !cached.syncedLyrics.isNullOrBlank() && validateSyncedLrc(cached.syncedLyrics, durationMs)
            calculateCachedScore(cached, hasSynced, durationMs, preferLatin)
        } else 0

        val query = LyricsQuery(
            songId = songId,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs
        )

        val onlineResult = fetchOnline(query, effectiveEnabledIds)
        if (onlineResult != null) {
            val isValidSynced = !onlineResult.syncedLrc.isNullOrBlank() && validateSyncedLrc(onlineResult.syncedLrc, durationMs)
            val newScore = calculateScore(onlineResult, isValidSynced, durationMs, preferLatin)

            if (newScore > currentScore) {
                return@withContext createAndCacheLyrics(
                    songId = songId,
                    title = title,
                    artist = artist,
                    plainText = onlineResult.plain,
                    syncedText = onlineResult.syncedLrc,
                    isInstrumental = onlineResult.instrumental,
                    source = onlineResult.providerName,
                    externalLink = onlineResult.externalLink
                )
            }
        }
        null
    }

    suspend fun clearCache() = withContext(Dispatchers.IO) {
        lyricsCacheDao.clearCache()
    }

    private suspend fun isPreferLatin(): Boolean =
        runCatching { SktSettingsStore(context).isLyricsPreferLatin() }.getOrDefault(true)

    private suspend fun isShowOther(): Boolean =
        runCatching { SktSettingsStore(context).isLyricsShowOther() }.getOrDefault(true)

    private data class SyncedCandidateEval(
        val tier: Int,
        val bonus: Int,
        val hasValidatedWords: Boolean,
        val rejectedBadWords: Boolean,
        val script: LyricScript
    )

    private fun evaluateSyncedCandidate(
        syncedLrc: String,
        songDurationMs: Long?,
        preferLatin: Boolean
    ): SyncedCandidateEval {
        val parsed = LyricsParser.parseLrc(syncedLrc)
        val hadParsedWords = parsed.any { it.words.isNotEmpty() }
        val sanitized = if (hadParsedWords) LyricsParser.sanitizeWords(parsed) else parsed
        val hasValidatedWords = sanitized.any { it.words.isNotEmpty() }
        val script = detectScript(
            sanitized.mapNotNull { it.takeIf { line -> line.startMs >= 0L && line.text.isNotBlank() }?.text }
        )
        val tier = tierForSyncedLines(sanitized, hasValidatedWords, preferLatin)
        val bonus = durationBonus(sanitized, songDurationMs)
        val rejectedBadWords = hadParsedWords && !hasValidatedWords
        return SyncedCandidateEval(
            tier = tier,
            bonus = bonus,
            hasValidatedWords = hasValidatedWords,
            rejectedBadWords = rejectedBadWords,
            script = script
        )
    }

    private fun calculateCachedScore(
        cached: LyricsCacheEntity,
        isValidSynced: Boolean,
        songDurationMs: Long?,
        preferLatin: Boolean
    ): Int {
        var score = 0
        if (isValidSynced && !cached.syncedLyrics.isNullOrBlank()) {
            val eval = evaluateSyncedCandidate(cached.syncedLyrics, songDurationMs, preferLatin)
            score += eval.tier + eval.bonus
        } else if (!cached.plainLyrics.isNullOrBlank()) {
            score += 20
        } else if (cached.isInstrumental) {
            score += 5
        }
        return score
    }

    /**
     * Parallel fetch across all enabled providers with script/tier ranking.
     */
    suspend fun fetchOnline(
        query: LyricsQuery,
        enabledIds: Set<String> = emptySet()
    ): LyricsResult? = withContext(Dispatchers.IO) {
        val enabledProviders = allProviders.filter { p ->
            if (enabledIds.isNotEmpty()) p.id in enabledIds else p.defaultEnabled
        }
        if (enabledProviders.isEmpty()) return@withContext null

        val preferLatin = isPreferLatin()
        val showOther = isShowOther()

        data class ProviderOutcome(
            val provider: LyricsProvider,
            val result: LyricsResult,
            val isValidSynced: Boolean,
            val tier: Int,
            val score: Int
        )

        supervisorScope {
            val channel = Channel<ProviderOutcome>(capacity = enabledProviders.size)
            val startTime = SystemClock.elapsedRealtime()

            val jobs = enabledProviders.map { provider ->
                launch(Dispatchers.IO) {
                    try {
                        val res = provider.fetch(query)

                        if (res != null) {
                            val isValidSynced = if (!res.syncedLrc.isNullOrBlank()) {
                                validateSyncedLrc(res.syncedLrc, query.durationMs)
                            } else false

                            if (!res.syncedLrc.isNullOrBlank() && isValidSynced) {
                                val eval = evaluateSyncedCandidate(
                                    res.syncedLrc,
                                    query.durationMs,
                                    preferLatin
                                )
                                if (!showOther && eval.script == LyricScript.OTHER) {
                                    return@launch
                                }
                                val finalResult = when {
                                    eval.rejectedBadWords -> res.copy(wordSynced = false)
                                    eval.hasValidatedWords -> if (res.wordSynced) res else res.copy(wordSynced = true)
                                    else -> res
                                }
                                channel.send(
                                    ProviderOutcome(
                                        provider = provider,
                                        result = finalResult,
                                        isValidSynced = true,
                                        tier = eval.tier,
                                        score = eval.tier + eval.bonus
                                    )
                                )
                            } else {
                                val finalResult = if (!res.syncedLrc.isNullOrBlank()) {
                                    // Invalid synced text = treat as plain
                                    res.copy(syncedLrc = null, wordSynced = false, plain = res.plain ?: res.syncedLrc)
                                } else {
                                    res
                                }
                                if (
                                    !showOther &&
                                    !finalResult.instrumental &&
                                    !finalResult.plain.isNullOrBlank() &&
                                    detectScript(finalResult.plain.lines()) == LyricScript.OTHER
                                ) {
                                    return@launch
                                }
                                val score = calculateScore(finalResult, isValidSynced = false, songDurationMs = query.durationMs, preferLatin = preferLatin)
                                channel.send(
                                    ProviderOutcome(
                                        provider = provider,
                                        result = finalResult,
                                        isValidSynced = false,
                                        tier = 0,
                                        score = score
                                    )
                                )
                            }
                        }
                    } catch (e: Throwable) {
                        Log.w("LyricsRepository", "Provider ${provider.name} failed: ${e.message}")
                    }
                }
            }

            // Close channel once all provider jobs finish
            launch {
                jobs.forEach { it.join() }
                channel.close()
            }

            val collectedSynced = mutableListOf<ProviderOutcome>()
            val collectedPlain = mutableListOf<ProviderOutcome>()

            val overallDeadline = startTime + LYRICS_OVERALL_TIMEOUT_MS
            var deadline = overallDeadline
            var firstSyncedAt: Long? = null
            var bestTier = 0

            while (true) {
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0) break

                val outcome = withTimeoutOrNull(remaining) {
                    try {
                        channel.receiveCatching().getOrNull()
                    } catch (_: Throwable) {
                        null
                    }
                } ?: break // timeout reached

                if (outcome.isValidSynced) {
                    collectedSynced.add(outcome)
                    val now = SystemClock.elapsedRealtime()
                    if (firstSyncedAt == null) {
                        firstSyncedAt = now
                    }
                    if (outcome.tier > bestTier) {
                        bestTier = outcome.tier
                    }
                    if (bestTier >= LYRICS_TOP_TIER) {
                        break
                    }
                    deadline = computeLyricsWaitDeadlineMs(firstSyncedAt, bestTier, overallDeadline)
                } else {
                    collectedPlain.add(outcome)
                }
            }

            // Cancel any remaining provider jobs
            jobs.forEach { it.cancel() }

            // Pick best synced result if any
            if (collectedSynced.isNotEmpty()) {
                val best = collectedSynced.minWithOrNull(
                    compareByDescending<ProviderOutcome> { it.score }
                        .thenBy { it.provider.priority }
                )
                return@supervisorScope best?.result
            }

            // Fallback to best plain / instrumental result if any
            if (collectedPlain.isNotEmpty()) {
                val best = collectedPlain.minWithOrNull(
                    compareByDescending<ProviderOutcome> { it.score }
                        .thenBy { it.provider.priority }
                )
                return@supervisorScope best?.result
            }

            null
        }
    }

    /**
     * Validates synced LRC text:
     * - Looks only at the leading [mm:ss.xx] of each line (ignores <...> word tags)
     * - At least 4 timestamps
     * - Non-decreasing order
     * - Last timestamp <= song duration + 5 s
     */
    private fun validateSyncedLrc(syncedLrc: String, songDurationMs: Long?): Boolean {
        val leadingTimestampRegex = Regex("^\\[(\\d{2}):(\\d{2})(?:\\.(\\d{2,3}))?\\]")
        val timestamps = syncedLrc.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val m = leadingTimestampRegex.find(line) ?: return@mapNotNull null
                val mins = m.groupValues[1].toLongOrNull() ?: return@mapNotNull null
                val secs = m.groupValues[2].toLongOrNull() ?: return@mapNotNull null
                val fracStr = m.groupValues[3]
                val ms = when (fracStr.length) {
                    3 -> fracStr.toLongOrNull() ?: 0L
                    2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                    1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                    else -> 0L
                }
                mins * 60_000L + secs * 1000L + ms
            }

        if (timestamps.size < 4) return false

        for (i in 1 until timestamps.size) {
            if (timestamps[i] < timestamps[i - 1]) {
                return false
            }
        }

        if (songDurationMs != null && songDurationMs > 0) {
            val lastTimestamp = timestamps.last()
            if (lastTimestamp > songDurationMs + 5000L) {
                return false
            }
        }

        return true
    }

    /**
     * Scores result based on:
     * - tier (600 Latin+Word / 500 Latin+Line / 400 Devanagari+Word / 300 Devanagari+Line / 200 Other+Word / 100 Other+Line) + duration bonus (+10 within 3s)
     * - plain only +20
     * - instrumental +5
     */
    private fun calculateScore(
        result: LyricsResult,
        isValidSynced: Boolean,
        songDurationMs: Long?,
        preferLatin: Boolean = true
    ): Int {
        var score = 0
        if (isValidSynced && !result.syncedLrc.isNullOrBlank()) {
            val eval = evaluateSyncedCandidate(result.syncedLrc, songDurationMs, preferLatin)
            score += eval.tier + eval.bonus
        } else if (!result.plain.isNullOrBlank()) {
            score += 20
        } else if (result.instrumental) {
            score += 5
        }
        return score
    }

    private fun getLastTimestamp(syncedLrc: String): Long? {
        val leadingTimestampRegex = Regex("^\\[(\\d{2}):(\\d{2})(?:\\.(\\d{2,3}))?\\]")
        val lastMatch = syncedLrc.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { leadingTimestampRegex.find(it) }
            .lastOrNull() ?: return null
        val mins = lastMatch.groupValues[1].toLongOrNull() ?: return null
        val secs = lastMatch.groupValues[2].toLongOrNull() ?: return null
        val fracStr = lastMatch.groupValues[3]
        val ms = when (fracStr.length) {
            3 -> fracStr.toLongOrNull() ?: 0L
            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            else -> 0L
        }
        return mins * 60_000L + secs * 1000L + ms
    }

    private suspend fun createAndCacheLyrics(
        songId: String,
        title: String,
        artist: String,
        plainText: String?,
        syncedText: String?,
        isInstrumental: Boolean = false,
        source: String,
        externalLink: String?
    ): LyricsCacheEntity {
        val entity = LyricsCacheEntity(
            songId = songId,
            title = title,
            artist = artist,
            plainLyrics = plainText,
            syncedLyrics = syncedText,
            isInstrumental = isInstrumental,
            source = source,
            externalLink = externalLink,
            cachedAt = System.currentTimeMillis()
        )
        lyricsCacheDao.insertLyrics(entity)
        return entity
    }

    private fun getLocalLrcFile(filePath: String): String? {
        if (filePath.isBlank() || filePath.startsWith("http")) return null
        try {
            val songFile = File(filePath)
            if (songFile.exists()) {
                val parent = songFile.parentFile
                val baseName = songFile.nameWithoutExtension
                val lrcFile = File(parent, "$baseName.lrc")
                if (lrcFile.exists() && lrcFile.isFile) {
                    return lrcFile.readText(StandardCharsets.UTF_8)
                }
            }
        } catch (e: Exception) {
            Log.e("LyricsRepository", "Error reading local LRC file: $filePath", e)
        }
        return null
    }

    private fun extractEmbeddedLyrics(filePath: String): String? {
        if (filePath.isBlank() || filePath.startsWith("http")) return null

        // 1. Try MediaMetadataRetriever
        try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(filePath)
            val lyrics = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                retriever.extractMetadata(35) // MediaMetadataRetriever.METADATA_KEY_LYRICS
            } else {
                null
            }
            retriever.release()
            if (!lyrics.isNullOrBlank()) {
                return lyrics
            }
        } catch (e: Exception) {
            Log.w("LyricsRepository", "MediaMetadataRetriever lyrics extraction failed", e)
        }

        // 2. Fallback: Pure Kotlin ID3v2 USLT frame parser
        try {
            val file = File(filePath)
            if (file.exists() && file.length() > 10) {
                val bytes = file.inputStream().use { input ->
                    val buffer = ByteArray(128 * 1024)
                    val bytesRead = input.read(buffer)
                    if (bytesRead > 0) buffer.copyOf(bytesRead) else null
                }
                if (bytes != null && bytes.size > 10) {
                    if (bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) {
                        var index = 10
                        val limit = bytes.size - 10
                        while (index < limit) {
                            if (bytes[index] == 'U'.code.toByte() && bytes[index + 1] == 'S'.code.toByte() &&
                                bytes[index + 2] == 'L'.code.toByte() && bytes[index + 3] == 'T'.code.toByte()
                            ) {
                                val fSize = ((bytes[index + 4].toInt() and 0xFF) shl 24) or
                                        ((bytes[index + 5].toInt() and 0xFF) shl 16) or
                                        ((bytes[index + 6].toInt() and 0xFF) shl 8) or
                                        (bytes[index + 7].toInt() and 0xFF)

                                if (fSize > 0 && fSize < 100000 && index + 10 + fSize <= bytes.size) {
                                    val frameDataStart = index + 10
                                    val encodingByte = bytes[frameDataStart].toInt() and 0xFF
                                    var contentIndex = frameDataStart + 4
                                    val frameEnd = frameDataStart + fSize

                                    val charset = when (encodingByte) {
                                        1 -> StandardCharsets.UTF_16
                                        2 -> StandardCharsets.UTF_16BE
                                        3 -> StandardCharsets.UTF_8
                                        else -> StandardCharsets.ISO_8859_1
                                    }

                                    if (encodingByte == 1 || encodingByte == 2) {
                                        while (contentIndex < frameEnd - 1) {
                                            if (bytes[contentIndex] == 0.toByte() && bytes[contentIndex + 1] == 0.toByte()) {
                                                contentIndex += 2
                                                break
                                            }
                                            contentIndex += 2
                                        }
                                    } else {
                                        while (contentIndex < frameEnd) {
                                            if (bytes[contentIndex] == 0.toByte()) {
                                                contentIndex += 1
                                                break
                                            }
                                            contentIndex += 1
                                        }
                                    }

                                    if (contentIndex < frameEnd) {
                                        val lyricBytes = bytes.sliceArray(contentIndex until frameEnd)
                                        val lyrics = String(lyricBytes, charset).trim()
                                        if (lyrics.isNotBlank()) {
                                            return lyrics
                                        }
                                    }
                                }
                            }
                            index++
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("LyricsRepository", "Manual USLT tag parsing failed", e)
        }
        return null
    }
}
