package com.skt.music.data.lyrics

import android.util.Log
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class LyricsPlusProvider : LyricsProvider {

    override val id: String = "lyricsplus"
    override val name: String = "LyricsPlus"
    override val priority: Int = 4
    override val defaultEnabled: Boolean = true

    private val mirrors = listOf(
        "https://lyricsplus.prjktla.my.id",
        "https://lyricsplus.prjktla.workers.dev",
        "https://lyricsplus.atomix.one",
        "https://lyricsplus.binimum.org",
        "https://lyricsplus-seven.vercel.app"
    )

    private val mirrorClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request().newBuilder()
                .header("User-Agent", "SKTMusicPlayer/1.0")
                .build()
            chain.proceed(request)
        }
        .build()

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
            Log.w("LyricsPlusProvider", "Error fetching LyricsPlus lyrics: ${e.message}")
            null
        }
    }

    private fun tryFetch(query: LyricsQuery): LyricsResult? {
        val encodedTitle = URLEncoder.encode(query.title, "UTF-8")
        val encodedArtist = URLEncoder.encode(query.artist, "UTF-8")
        val durationSec = query.durationMs?.let { it / 1000L }

        for (mirror in mirrors) {
            try {
                val durationParam = if (durationSec != null && durationSec > 0) "&duration=$durationSec" else ""
                val url = "$mirror/v2/lyrics/get?title=$encodedTitle&artist=$encodedArtist$durationParam"

                val request = Request.Builder().url(url).build()
                mirrorClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use
                    val body = response.body?.string() ?: return@use
                    val json = JSONObject(body)

                    if (json.optBoolean("error", false)) return@use

                    val type = json.optString("type", "")
                    val isWordSynced = type.equals("WORD", ignoreCase = true)
                    val linesArray = json.optJSONArray("lines") ?: return@use
                    if (linesArray.length() == 0) return@use

                    val lrcLines = mutableListOf<String>()
                    var detectedWordSync = isWordSynced

                    for (i in 0 until linesArray.length()) {
                        val lineObj = linesArray.getJSONObject(i)
                        var lineStartMs = lineObj.optLong("startTime", 0L)
                        val lineText = lineObj.optString("text", "")

                        val wordsArray = lineObj.optJSONArray("words")
                        if (wordsArray != null && wordsArray.length() > 0) {
                            detectedWordSync = true
                            val firstWord = wordsArray.getJSONObject(0)
                            val firstWordStart = firstWord.optLong("startTime", lineStartMs)
                            val lineTimeTag = LyricsSanitizer.formatLrcTimestamp(firstWordStart)
                            val sb = StringBuilder()
                            sb.append(lineTimeTag)
                            for (w in 0 until wordsArray.length()) {
                                val wordObj = wordsArray.getJSONObject(w)
                                val wordStart = wordObj.optLong("startTime", firstWordStart)
                                val wordText = wordObj.optString("text", wordObj.optString("word", ""))
                                val wordTimeTag = LyricsSanitizer.formatLrcTimestamp(wordStart).replace("[", "<").replace("]", ">")
                                sb.append(wordTimeTag).append(wordText)
                            }
                            lrcLines.add(sb.toString().trimEnd())
                        } else {
                            val timeTag = LyricsSanitizer.formatLrcTimestamp(lineStartMs)
                            lrcLines.add("$timeTag$lineText")
                        }
                    }

                    if (lrcLines.isNotEmpty()) {
                        val lrcString = lrcLines.joinToString("\n")
                        return LyricsResult(
                            providerId = id,
                            providerName = name,
                            syncedLrc = lrcString,
                            plain = null,
                            instrumental = false,
                            wordSynced = detectedWordSync,
                            externalLink = mirror
                        )
                    }
                }
            } catch (_: Exception) {
                // Try next mirror
            }
        }
        return null
    }
}
