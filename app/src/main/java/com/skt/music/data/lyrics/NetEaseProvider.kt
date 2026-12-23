package com.skt.music.data.lyrics

import android.util.Log
import com.skt.music.data.remote.NetEaseService
import com.skt.music.data.remote.NetEaseSong
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

class NetEaseProvider(
    private val netEaseService: NetEaseService
) : LyricsProvider {

    override val id: String = "netease"
    override val name: String = "NetEase Music"
    override val priority: Int = 2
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
            Log.w("NetEaseProvider", "Error fetching lyrics: ${e.message}")
            null
        }
    }

    suspend fun searchBestSong(query: LyricsQuery): NetEaseSong? {
        val searchQuery = "${query.title} ${query.artist}".trim()
        val searchResponse = try {
            netEaseService.searchSongs(searchQuery)
        } catch (_: Throwable) {
            return null
        }
        val songs = searchResponse.result?.songs
        if (songs.isNullOrEmpty()) return null

        val qTitleLower = query.title.lowercase().trim()
        val qArtistLower = query.artist.lowercase().trim()

        val matchingSongs = songs.filter { s ->
            val nameMatch = s.name?.lowercase()?.contains(qTitleLower) == true ||
                    qTitleLower.contains(s.name?.lowercase() ?: "")
            val artistMatch = s.artists?.any { a ->
                val aName = a.name?.lowercase() ?: ""
                aName.contains(qArtistLower) || qArtistLower.contains(aName)
            } == true
            nameMatch || artistMatch
        }

        val candidates = if (matchingSongs.isNotEmpty()) matchingSongs else songs
        if (query.durationMs != null) {
            val withDuration = candidates.firstOrNull { s ->
                val songDuration = s.dt ?: s.duration
                songDuration != null && abs(songDuration - query.durationMs) <= 5000L
            }
            if (withDuration != null) return withDuration
        }

        return candidates.firstOrNull()
    }

    private suspend fun tryFetch(query: LyricsQuery): LyricsResult? {
        val song = searchBestSong(query) ?: return null
        val lyricResponse = try {
            netEaseService.getLyrics(song.id)
        } catch (_: Throwable) {
            return null
        }

        val wordLyricStr = lyricResponse.yrc?.lyric ?: lyricResponse.klyric?.lyric
        val lrcStr = lyricResponse.lrc?.lyric ?: lyricResponse.tlyric?.lyric

        // 1. Try word-synced (yrc / klyric) lyric first
        if (!wordLyricStr.isNullOrBlank()) {
            val collapsed = collapseKaraokeLyrics(wordLyricStr)
            if (collapsed.isNotBlank()) {
                return LyricsResult(
                    providerId = id,
                    providerName = name,
                    syncedLrc = collapsed,
                    plain = null,
                    instrumental = false,
                    wordSynced = true,
                    externalLink = "https://music.163.com/#/song?id=${song.id}"
                )
            }
        }

        // 2. Try standard line-synced lyric
        if (!lrcStr.isNullOrBlank()) {
            val isInstrumental = lrcStr.contains("纯音乐，请欣赏") || lrcStr.contains("纯音乐, 请欣赏")
            if (isInstrumental) {
                return LyricsResult(
                    providerId = id,
                    providerName = name,
                    syncedLrc = null,
                    plain = null,
                    instrumental = true,
                    wordSynced = false,
                    externalLink = "https://music.163.com/#/song?id=${song.id}"
                )
            }

            val isLrc = lrcStr.contains("[00:") || lrcStr.contains("[01:") || lrcStr.contains("[02:")
            return LyricsResult(
                providerId = id,
                providerName = name,
                syncedLrc = if (isLrc) lrcStr else null,
                plain = if (isLrc) null else lrcStr,
                instrumental = false,
                wordSynced = false,
                externalLink = "https://music.163.com/#/song?id=${song.id}"
            )
        }

        return null
    }

    /**
     * NetEase karaoke/yrc lyrics contain lines with word tags:
     * e.g. [00:12.40](12400,500,0)Hello (12900,400,0)world
     * Returns Enhanced LRC: [00:12.40]<00:12.40>Hello <00:12.90>world
     */
    private fun collapseKaraokeLyrics(klyric: String): String {
        val lines = klyric.lines()
        val resultLines = mutableListOf<String>()
        val wordRegex = Regex("\\((\\d+),(\\d+)(?:,\\d+)?\\)([^(\n\\[]*)")

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            val wordMatches = wordRegex.findAll(trimmed).toList()
            if (wordMatches.isNotEmpty()) {
                val firstWordTimeMs = wordMatches[0].groupValues[1].toLongOrNull() ?: 0L
                val lineStartTag = LyricsSanitizer.formatLrcTimestamp(firstWordTimeMs)
                val sb = StringBuilder()
                sb.append(lineStartTag)
                for (wm in wordMatches) {
                    val wTimeMs = wm.groupValues[1].toLongOrNull() ?: firstWordTimeMs
                    val wText = wm.groupValues[3]
                    val wTag = LyricsSanitizer.formatLrcTimestamp(wTimeMs).replace("[", "<").replace("]", ">")
                    sb.append(wTag).append(wText)
                }
                resultLines.add(sb.toString().trimEnd())
            } else {
                val timestampMatch = Regex("^\\[(\\d{2}:\\d{2}\\.\\d{2,3})\\]").find(trimmed)
                if (timestampMatch != null) {
                    val rawTime = timestampMatch.groupValues[1]
                    val normalizedTime = if (rawTime.length == 8) rawTime.substring(0, 7) else rawTime
                    val text = trimmed.substring(timestampMatch.range.last + 1).trim()
                    resultLines.add("[$normalizedTime]$text")
                } else if (trimmed.startsWith("[")) {
                    resultLines.add(trimmed)
                }
            }
        }
        return resultLines.joinToString("\n")
    }
}
