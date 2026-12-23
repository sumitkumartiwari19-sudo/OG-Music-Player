package com.skt.music.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.compose.runtime.Immutable

@Immutable
@Entity(tableName = "lyrics_cache")
data class LyricsCacheEntity(
    @PrimaryKey val songId: String,
    val title: String,
    val artist: String,
    val plainLyrics: String?,
    val syncedLyrics: String?,
    val isInstrumental: Boolean = false,
    val source: String? = null,
    val externalLink: String? = null,
    val cachedAt: Long = System.currentTimeMillis()
)

data class LyricLine(val timestampMs: Long, val text: String)

fun parseLrcLyrics(lrcText: String): List<LyricLine> {
    if (lrcText.isBlank()) return emptyList()
    val list = mutableListOf<LyricLine>()
    val lines = lrcText.split("\n")
    // Match [mm:ss.xx] or [m:ss.xx] or [mm:ss] format
    val regex = "\\[(\\d+):(\\d+)(?:\\.(\\d+))?\\s*\\](.*)".toRegex()
    val wordTagRegex = "<\\d+:\\d+(?:\\.\\d+)?>".toRegex()

    for (line in lines) {
        val trimmed = line.trim()
        val match = regex.find(trimmed)
        if (match != null) {
            val min = match.groupValues[1].toLongOrNull() ?: 0L
            val sec = match.groupValues[2].toLongOrNull() ?: 0L
            val msStr = match.groupValues[3]
            val ms = if (msStr.isNotEmpty()) {
                val parsed = msStr.toLongOrNull() ?: 0L
                if (msStr.length == 2) parsed * 10 else parsed
            } else 0L
            val rawText = match.groupValues[4]
            val cleanText = rawText.replace(wordTagRegex, "").trim()

            val totalMs = (min * 60 * 1000) + (sec * 1000) + ms
            list.add(LyricLine(totalMs, cleanText))
        } else if (trimmed.isNotBlank()) {
            val cleanText = trimmed.replace(wordTagRegex, "").trim()
            list.add(LyricLine(0L, cleanText))
        }
    }
    return list.sortedWith(compareBy({ it.timestampMs }, { if (it.text.isBlank()) 1 else 0 }))
}

