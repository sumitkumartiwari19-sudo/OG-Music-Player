package com.skt.music.data.lyrics

import android.util.Log
import com.skt.music.data.remote.LyricsOvhService
import kotlinx.coroutines.withTimeoutOrNull

class LyricsOvhProvider(
    private val lyricsOvhService: LyricsOvhService
) : LyricsProvider {

    override val id: String = "lyricsovh"
    override val name: String = "Lyrics.ovh"
    override val priority: Int = 10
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
            Log.w("LyricsOvhProvider", "Error fetching Lyrics.ovh: ${e.message}")
            null
        }
    }

    private suspend fun tryFetch(query: LyricsQuery): LyricsResult? {
        return try {
            val response = lyricsOvhService.getLyrics(query.artist.trim(), query.title.trim())
            val text = response.lyrics?.trim()
            if (!text.isNullOrBlank()) {
                LyricsResult(
                    providerId = id,
                    providerName = name,
                    syncedLrc = null,
                    plain = text,
                    instrumental = false,
                    wordSynced = false,
                    externalLink = "https://lyrics.ovh"
                )
            } else null
        } catch (_: Throwable) {
            null
        }
    }
}
