package com.skt.music.data.lyrics

import android.util.Log
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request

class AmllTtmlProvider(
    private val netEaseProvider: NetEaseProvider
) : LyricsProvider {

    override val id: String = "amll_ttml"
    override val name: String = "AMLL TTML DB"
    override val priority: Int = 5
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
            Log.w("AmllTtmlProvider", "Error fetching AMLL TTML lyrics: ${e.message}")
            null
        }
    }

    private suspend fun tryFetch(query: LyricsQuery): LyricsResult? {
        val song = netEaseProvider.searchBestSong(query) ?: return null
        val songId = song.id

        val ttmlUrl = "https://raw.githubusercontent.com/Steve-xmh/amll-ttml-db/main/ncm-lyrics/$songId.ttml"
        val request = Request.Builder()
            .url(ttmlUrl)
            .header("User-Agent", "SKTMusicPlayer/1.0")
            .build()

        val ttmlContent = LyricsSanitizer.sharedHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            response.body?.string()
        } ?: return null

        val parsedLrc = parseTtmlToLrc(ttmlContent) ?: return null
        val hasSpans = ttmlContent.contains("<span", ignoreCase = true)

        return LyricsResult(
            providerId = id,
            providerName = name,
            syncedLrc = parsedLrc,
            plain = null,
            instrumental = false,
            wordSynced = hasSpans,
            externalLink = ttmlUrl
        )
    }

    /**
     * Parses TTML <p begin="..." end="..."> ... </p> into standard or Enhanced LRC lines.
     */
    private fun parseTtmlToLrc(ttml: String): String? {
        val pRegex = Regex("(?s)<p\\b([^>]*)>(.*?)</p>")
        val beginAttrRegex = Regex("begin=[\"']([^\"']+)[\"']")
        val spanRegex = Regex("(?s)<span\\b[^>]*begin=[\"']([^\"']+)[\"'][^>]*>(.*?)</span>")

        val matches = pRegex.findAll(ttml).toList()
        if (matches.isEmpty()) return null

        val lrcLines = mutableListOf<String>()

        for (match in matches) {
            val pAttrs = match.groupValues[1]
            val innerContent = match.groupValues[2]

            val spanMatches = spanRegex.findAll(innerContent).toList()
            if (spanMatches.isNotEmpty()) {
                val firstSpanBegin = spanMatches[0].groupValues[1]
                val firstMs = LyricsSanitizer.parseTtmlTimeToMs(firstSpanBegin)
                    ?: beginAttrRegex.find(pAttrs)?.groupValues?.get(1)?.let { LyricsSanitizer.parseTtmlTimeToMs(it) }
                    ?: continue

                val lineTimeTag = LyricsSanitizer.formatLrcTimestamp(firstMs)
                val sb = StringBuilder()
                sb.append(lineTimeTag)

                for (sm in spanMatches) {
                    val sBeginStr = sm.groupValues[1]
                    val sMs = LyricsSanitizer.parseTtmlTimeToMs(sBeginStr) ?: firstMs
                    val sTag = LyricsSanitizer.formatLrcTimestamp(sMs).replace("[", "<").replace("]", ">")
                    val sRawText = sm.groupValues[2]
                        .replace(Regex("<[^>]+>"), "")
                        .replace("&amp;", "&")
                        .replace("&lt;", "<")
                        .replace("&gt;", ">")
                        .replace("&quot;", "\"")
                        .replace("&apos;", "'")
                    sb.append(sTag).append(sRawText)
                }
                lrcLines.add(sb.toString().trimEnd())
            } else {
                val beginStr = beginAttrRegex.find(pAttrs)?.groupValues?.get(1) ?: continue
                val ms = LyricsSanitizer.parseTtmlTimeToMs(beginStr) ?: continue
                val timeTag = LyricsSanitizer.formatLrcTimestamp(ms)
                val text = innerContent
                    .replace(Regex("<[^>]+>"), "")
                    .replace("&amp;", "&")
                    .replace("&lt;", "<")
                    .replace("&gt;", ">")
                    .replace("&quot;", "\"")
                    .replace("&apos;", "'")
                    .trim()
                lrcLines.add("$timeTag$text")
            }
        }

        return if (lrcLines.isNotEmpty()) lrcLines.joinToString("\n") else null
    }
}
