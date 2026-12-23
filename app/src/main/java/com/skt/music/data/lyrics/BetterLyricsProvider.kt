package com.skt.music.data.lyrics

import android.util.Log
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder

class BetterLyricsProvider : LyricsProvider {

    override val id: String = "betterlyrics"
    override val name: String = "Better Lyrics"
    override val priority: Int = 6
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
            Log.w("BetterLyricsProvider", "Error fetching Better Lyrics: ${e.message}")
            null
        }
    }

    private fun tryFetch(query: LyricsQuery): LyricsResult? {
        val encodedArtist = URLEncoder.encode(query.artist, "UTF-8")
        val encodedSong = URLEncoder.encode(query.title, "UTF-8")
        val url = "https://api.betterlyrics.org/getLyrics?a=$encodedArtist&s=$encodedSong"

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "SKTMusicPlayer/1.0")
            .build()

        LyricsSanitizer.sharedHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string() ?: return null
            val json = JSONObject(body)

            val lyrics = json.optString("lyrics", "")
            if (lyrics.isBlank()) return null

            val isLrc = lyrics.contains("[00:") || lyrics.contains("[01:") || lyrics.contains("[02:")
            val hasWordTags = lyrics.contains(Regex("<\\d+:\\d+(?:\\.\\d+)?>")) ||
                json.optString("type").equals("Word", ignoreCase = true)

            return LyricsResult(
                providerId = id,
                providerName = name,
                syncedLrc = if (isLrc) lyrics else null,
                plain = if (isLrc) null else lyrics,
                instrumental = false,
                wordSynced = hasWordTags,
                externalLink = "https://betterlyrics.org"
            )
        }
    }
}
