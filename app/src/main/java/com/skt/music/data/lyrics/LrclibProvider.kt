package com.skt.music.data.lyrics

import android.util.Log
import com.skt.music.data.remote.LrclibResponse
import com.skt.music.data.remote.LrclibService
import kotlinx.coroutines.withTimeoutOrNull

class LrclibProvider(
    private val lrclibService: LrclibService
) : LyricsProvider {

    override val id: String = "lrclib"
    override val name: String = "LRCLIB"
    override val priority: Int = 1
    override val defaultEnabled: Boolean = true

    override suspend fun fetch(q: LyricsQuery): LyricsResult? {
        return try {
            withTimeoutOrNull(8000L) {
                val cleanQ = LyricsSanitizer.cleanQuery(q)
                var result = tryFetch(cleanQ)
                if (result == null && (cleanQ.title != q.title || cleanQ.artist != q.artist)) {
                    result = tryFetch(q)
                }
                result
            }
        } catch (e: Throwable) {
            Log.w("LrclibProvider", "Error fetching lyrics: ${e.message}")
            null
        }
    }

    private suspend fun tryFetch(query: LyricsQuery): LyricsResult? {
        val durationSec = query.durationMs?.let { (it / 1000).toInt() }
        val response = try {
            lrclibService.getLyrics(
                trackName = query.title,
                artistName = query.artist,
                albumName = query.album?.ifBlank { null },
                duration = durationSec
            )
        } catch (_: Throwable) {
            try {
                val searchQuery = "${query.title} ${query.artist}".trim()
                val list = lrclibService.searchLyrics(searchQuery)
                list.firstOrNull {
                    !it.syncedLyrics.isNullOrBlank() || !it.plainLyrics.isNullOrBlank() || it.instrumental == true
                }
            } catch (_: Throwable) {
                null
            }
        } ?: return null

        val hasSynced = !response.syncedLyrics.isNullOrBlank()
        val hasPlain = !response.plainLyrics.isNullOrBlank()
        val isInstrumental = response.instrumental == true

        if (!hasSynced && !hasPlain && !isInstrumental) return null

        val link = response.id?.let { "https://lrclib.net" } ?: "https://lrclib.net"
        return LyricsResult(
            providerId = id,
            providerName = name,
            syncedLrc = response.syncedLyrics,
            plain = response.plainLyrics,
            instrumental = isInstrumental,
            wordSynced = false,
            externalLink = link
        )
    }
}
