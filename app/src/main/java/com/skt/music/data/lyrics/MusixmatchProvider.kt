package com.skt.music.data.lyrics

import android.util.Log
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder

class MusixmatchProvider(
    private val tokenProvider: () -> String? = { null }
) : LyricsProvider {

    override val id: String = "musixmatch"
    override val name: String = "Musixmatch"
    override val priority: Int = 9
    override val defaultEnabled: Boolean = true

    override suspend fun fetch(q: LyricsQuery): LyricsResult? {
        val token = tokenProvider()
        // No token = return null. Do not scrape or generate tokens.
        if (token.isNullOrBlank()) return null

        return try {
            withTimeoutOrNull(8000L) {
                val cleanQ = LyricsSanitizer.cleanQuery(q)
                var result = tryFetch(cleanQ, token)
                if (result == null && (cleanQ.title != q.title || cleanQ.artist != q.artist)) {
                    result = tryFetch(q, token)
                }
                result
            }
        } catch (e: Throwable) {
            Log.w("MusixmatchProvider", "Error fetching Musixmatch lyrics: ${e.message}")
            null
        }
    }

    private fun tryFetch(query: LyricsQuery, token: String): LyricsResult? {
        val encodedTrack = URLEncoder.encode(query.title, "UTF-8")
        val encodedArtist = URLEncoder.encode(query.artist, "UTF-8")
        val url = "https://api.musixmatch.com/ws/1.1/matcher.lyrics.get?q_track=$encodedTrack&q_artist=$encodedArtist&usertoken=$token&format=json"

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "SKTMusicPlayer/1.0")
            .build()

        return LyricsSanitizer.sharedHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string() ?: return null
            val json = JSONObject(body)
            val message = json.optJSONObject("message") ?: return null
            val header = message.optJSONObject("header")
            if (header?.optInt("status_code", 0) != 200) return null

            val lyricsObj = message.optJSONObject("body")?.optJSONObject("lyrics") ?: return null
            val lyricsBody = lyricsObj.optString("lyrics_body", "")
            if (lyricsBody.isBlank()) return null

            // Musixmatch returns plain lyrics with disclaimer at end
            val cleanedBody = lyricsBody
                .replace("******* This Lyrics is NOT for Commercial use *******", "")
                .trim()

            LyricsResult(
                providerId = id,
                providerName = name,
                syncedLrc = null,
                plain = cleanedBody,
                instrumental = lyricsObj.optInt("instrumental", 0) == 1,
                wordSynced = false,
                externalLink = "https://www.musixmatch.com"
            )
        }
    }
}
