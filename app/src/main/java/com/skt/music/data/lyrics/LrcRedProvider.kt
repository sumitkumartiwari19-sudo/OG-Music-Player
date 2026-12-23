package com.skt.music.data.lyrics

import android.util.Log
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

class LrcRedProvider : LyricsProvider {

    override val id: String = "lrcred"
    override val name: String = "lrc.red"
    override val priority: Int = 8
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
            Log.w("LrcRedProvider", "Error fetching lrc.red lyrics: ${e.message}")
            null
        }
    }

    private fun tryFetch(query: LyricsQuery): LyricsResult? {
        // 1. If ISRC is provided, attempt direct fetch
        if (!query.isrc.isNullOrBlank()) {
            val isrcResult = fetchByIsrc(query.isrc)
            if (isrcResult != null) return isrcResult
        }

        // 2. Fallback to search.json
        val searchParam = "${query.artist} ${query.title}".trim()
        val encodedQuery = URLEncoder.encode(searchParam, "UTF-8")
        val searchUrl = "https://lrc.red/search.json?q=$encodedQuery"

        val request = Request.Builder()
            .url(searchUrl)
            .header("User-Agent", "SKTMusicPlayer/1.0 (contact@sktmusic.example.com)")
            .build()

        return LyricsSanitizer.sharedHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string() ?: return null
            val candidates = try {
                JSONArray(body)
            } catch (_: Exception) {
                JSONObject(body).optJSONArray("results")
            } ?: return null

            if (candidates.length() == 0) return null
            val first = candidates.getJSONObject(0)
            val isrc = first.optString("isrc", "")
            if (isrc.isNotEmpty()) {
                fetchByIsrc(isrc)
            } else {
                val lrcUrl = first.optString("lrc", "")
                if (lrcUrl.isNotEmpty()) {
                    downloadLrcText(lrcUrl)
                } else null
            }
        }
    }

    private fun fetchByIsrc(isrc: String): LyricsResult? {
        val url = "https://lrc.red/s/$isrc.json"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "SKTMusicPlayer/1.0 (contact@sktmusic.example.com)")
            .build()

        return LyricsSanitizer.sharedHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string() ?: return null
            val json = JSONObject(body)

            val lrcUrl = json.optString("lrc", "")
            val isWordSynced = json.optBoolean("wordSynced", false) || json.optString("type", "").contains("word", ignoreCase = true)

            val lrcText = if (lrcUrl.isNotEmpty()) {
                val fullUrl = if (lrcUrl.startsWith("http")) lrcUrl else "https://lrc.red$lrcUrl"
                downloadLrcText(fullUrl)?.syncedLrc
            } else {
                json.optString("lyrics", "").ifBlank { null }
            }

            if (!lrcText.isNullOrBlank()) {
                LyricsResult(
                    providerId = id,
                    providerName = name,
                    syncedLrc = lrcText,
                    plain = null,
                    instrumental = false,
                    wordSynced = isWordSynced,
                    externalLink = "https://lrc.red/s/$isrc"
                )
            } else null
        }
    }

    private fun downloadLrcText(url: String): LyricsResult? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "SKTMusicPlayer/1.0 (contact@sktmusic.example.com)")
            .build()

        return LyricsSanitizer.sharedHttpClient.newCall(req).execute().use { response ->
            if (!response.isSuccessful) return null
            val lrc = response.body?.string() ?: return null
            if (lrc.isBlank()) return null
            val isLrc = lrc.contains("[00:") || lrc.contains("[01:") || lrc.contains("[02:")
            LyricsResult(
                providerId = id,
                providerName = name,
                syncedLrc = if (isLrc) lrc else null,
                plain = if (isLrc) null else lrc,
                instrumental = false,
                wordSynced = false,
                externalLink = url
            )
        }
    }
}
