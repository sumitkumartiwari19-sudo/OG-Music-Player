package com.skt.music.data.lyrics

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.abs

class KuGouProvider : LyricsProvider {

    override val id: String = "kugou"
    override val name: String = "KuGou"
    override val priority: Int = 3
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
            Log.w("KuGouProvider", "Error fetching KuGou lyrics: ${e.message}")
            null
        }
    }

    private fun tryFetch(query: LyricsQuery): LyricsResult? {
        val keyword = "${query.artist} - ${query.title}".trim()
        val encodedKeyword = URLEncoder.encode(keyword, "UTF-8")
        val durationMs = query.durationMs ?: 0L

        // Step 1: Search candidates
        val searchUrl = "https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=$encodedKeyword&duration=$durationMs&hash="
        val searchReq = Request.Builder()
            .url(searchUrl)
            .header("User-Agent", "SKTMusicPlayer/1.0")
            .build()

        val candidate = LyricsSanitizer.sharedHttpClient.newCall(searchReq).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string() ?: return null
            val json = JSONObject(body)
            val candidates = json.optJSONArray("candidates") ?: return null
            if (candidates.length() == 0) return null

            var bestId: String? = null
            var bestAccessKey: String? = null
            var minDiff = Long.MAX_VALUE

            for (i in 0 until candidates.length()) {
                val c = candidates.getJSONObject(i)
                val cId = c.optString("id", "")
                val cAccessKey = c.optString("accesskey", "")
                // Duration in KuGou is often in seconds or ms
                val rawDuration = c.optLong("duration", 0L)
                val cDurationMs = if (rawDuration < 10000L) rawDuration * 1000L else rawDuration

                if (cId.isNotEmpty() && cAccessKey.isNotEmpty()) {
                    val diff = if (durationMs > 0) abs(cDurationMs - durationMs) else 0L
                    if (bestId == null || diff < minDiff) {
                        minDiff = diff
                        bestId = cId
                        bestAccessKey = cAccessKey
                    }
                }
            }
            if (bestId != null && bestAccessKey != null) Pair(bestId, bestAccessKey) else null
        } ?: return null

        // Step 2: Download lyrics
        val downloadUrl = "https://lyrics.kugou.com/download?ver=1&client=pc&id=${candidate.first}&accesskey=${candidate.second}&fmt=lrc&charset=utf8"
        val downloadReq = Request.Builder()
            .url(downloadUrl)
            .header("User-Agent", "SKTMusicPlayer/1.0")
            .build()

        val lrcContent = LyricsSanitizer.sharedHttpClient.newCall(downloadReq).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string() ?: return null
            val json = JSONObject(body)
            val base64Content = json.optString("content", "")
            if (base64Content.isEmpty()) return null

            val decodedBytes = Base64.decode(base64Content, Base64.DEFAULT)
            String(decodedBytes, Charsets.UTF_8)
        } ?: return null

        val cleanedLrc = stripMetadataHeaders(lrcContent)
        if (cleanedLrc.isBlank()) return null

        return LyricsResult(
            providerId = id,
            providerName = name,
            syncedLrc = cleanedLrc,
            plain = null,
            instrumental = false,
            wordSynced = false,
            externalLink = "https://www.kugou.com"
        )
    }

    private fun stripMetadataHeaders(rawLrc: String): String {
        val lines = rawLrc.lines()
        val cleanLines = mutableListOf<String>()
        val metaPrefixes = listOf("[ti:", "[ar:", "[al:", "[by:", "[offset:", "[hash:", "[sign:", "[total:", "[id:")

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val lower = trimmed.lowercase()
            if (metaPrefixes.any { lower.startsWith(it) }) continue
            cleanLines.add(trimmed)
        }
        return cleanLines.joinToString("\n")
    }
}
