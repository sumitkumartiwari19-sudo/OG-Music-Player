package com.skt.music.data.lyrics

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

object IsrcResolver {

    private val cache = ConcurrentHashMap<String, String>()
    private val rateLimitMutex = Mutex()
    private var lastRequestTime = 0L

    suspend fun resolveIsrc(artist: String, title: String): String? {
        val cacheKey = "${artist.trim().lowercase()}:${title.trim().lowercase()}"
        cache[cacheKey]?.let { return it.ifEmpty { null } }

        return try {
            val isrc = rateLimitMutex.withLock {
                val now = SystemClock.uptimeMillis()
                val elapsed = now - lastRequestTime
                if (elapsed < 1000L) {
                    delay(1000L - elapsed)
                }
                lastRequestTime = SystemClock.uptimeMillis()

                fetchMusicBrainzIsrc(artist, title)
            }
            cache[cacheKey] = isrc ?: ""
            isrc
        } catch (e: Exception) {
            Log.w("IsrcResolver", "Failed to resolve ISRC for $artist - $title: ${e.message}")
            null
        }
    }

    private fun fetchMusicBrainzIsrc(artist: String, title: String): String? {
        val query = "artist:\"${artist.trim()}\" AND recording:\"${title.trim()}\""
        val encodedQuery = URLEncoder.encode(query, "UTF-8")
        val url = "https://musicbrainz.org/ws/2/recording?query=$encodedQuery&fmt=json"

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "SKTMusicPlayer/1.0 (contact@sktmusic.example.com)")
            .build()

        LyricsSanitizer.sharedHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string() ?: return null
            val json = JSONObject(body)
            val recordings = json.optJSONArray("recordings") ?: return null
            for (i in 0 until recordings.length()) {
                val rec = recordings.getJSONObject(i)
                val isrcs = rec.optJSONArray("isrcs")
                if (isrcs != null && isrcs.length() > 0) {
                    val isrc = isrcs.getString(0)
                    if (isrc.isNotBlank()) return isrc
                }
            }
        }
        return null
    }
}
