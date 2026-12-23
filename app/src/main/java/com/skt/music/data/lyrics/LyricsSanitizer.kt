package com.skt.music.data.lyrics

import okhttp3.OkHttpClient
import java.util.Locale
import java.util.concurrent.TimeUnit

object LyricsSanitizer {

    val sharedHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("User-Agent", "SKTMusicPlayer/1.0")
                    .build()
                chain.proceed(request)
            }
            .build()
    }

    fun cleanQuery(q: LyricsQuery): LyricsQuery {
        val cleanTitle = q.title
            .replace(Regex("(?i)\\s*\\(feat\\..*?\\)"), "")
            .replace(Regex("(?i)\\s*\\(ft\\..*?\\)"), "")
            .replace(Regex("(?i)\\s*\\[.*?\\]"), "")
            .replace(Regex("(?i)\\s*-\\s*Remastered.*"), "")
            .replace(Regex("(?i)\\s*-\\s*From.*"), "")
            .replace(Regex("(?i)\\s*-\\s*Live.*"), "")
            .replace(Regex("(?i)\\s*-\\s*Single Version.*"), "")
            .trim()

        val cleanArtist = q.artist
            .split(Regex("(?i),|&|\\bfeat\\.?\\b|\\bft\\.?\\b|/"))
            .firstOrNull()?.trim() ?: q.artist.trim()

        return q.copy(
            title = if (cleanTitle.isNotBlank()) cleanTitle else q.title,
            artist = if (cleanArtist.isNotBlank()) cleanArtist else q.artist
        )
    }

    fun formatLrcTimestamp(ms: Long): String {
        val safeMs = ms.coerceAtLeast(0L)
        val totalSeconds = safeMs / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        val hundredths = (safeMs % 1000) / 10
        return String.format(Locale.US, "[%02d:%02d.%02d]", minutes, seconds, hundredths)
    }

    /**
     * Parses standard TTML begin/end formats:
     * - "00:01:23.456" (hh:mm:ss.mmm)
     * - "01:23.456" (mm:ss.mmm)
     * - "12.345s" (seconds)
     * - "12345ms" (milliseconds)
     */
    fun parseTtmlTimeToMs(timeStr: String): Long? {
        val raw = timeStr.trim()
        if (raw.endsWith("ms", ignoreCase = true)) {
            return raw.removeSuffix("ms").trim().toDoubleOrNull()?.toLong()
        }
        if (raw.endsWith("s", ignoreCase = true)) {
            return (raw.removeSuffix("s").trim().toDoubleOrNull()?.times(1000))?.toLong()
        }
        val parts = raw.split(":")
        return when (parts.size) {
            3 -> {
                // hh:mm:ss.mmm
                val hours = parts[0].toLongOrNull() ?: return null
                val mins = parts[1].toLongOrNull() ?: return null
                val secs = parts[2].toDoubleOrNull() ?: return null
                (hours * 3600_000L + mins * 60_000L + (secs * 1000).toLong())
            }
            2 -> {
                // mm:ss.mmm
                val mins = parts[0].toLongOrNull() ?: return null
                val secs = parts[1].toDoubleOrNull() ?: return null
                (mins * 60_000L + (secs * 1000).toLong())
            }
            1 -> {
                raw.toDoubleOrNull()?.let { (it * 1000).toLong() }
            }
            else -> null
        }
    }
}
