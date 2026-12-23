package com.skt.music.data.lyrics

data class LyricsQuery(
    val songId: String,
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long?,
    val isrc: String? = null
)

data class LyricsResult(
    val providerId: String,
    val providerName: String,
    val syncedLrc: String?,
    val plain: String?,
    val instrumental: Boolean = false,
    val wordSynced: Boolean = false,
    val externalLink: String? = null
)

interface LyricsProvider {
    val id: String
    val name: String
    val priority: Int
    val defaultEnabled: Boolean get() = true
    val description: String get() = ""
    suspend fun fetch(q: LyricsQuery): LyricsResult?
}

data class LyricsProviderInfo(
    val id: String,
    val name: String,
    val priority: Int,
    val defaultEnabled: Boolean = true,
    val description: String = ""
)

val ALL_LYRICS_PROVIDERS_INFO: List<LyricsProviderInfo> = listOf(
    LyricsProviderInfo("lrclib", "LRCLIB", 1, true, "Crowdsourced synced & plain lyrics database"),
    LyricsProviderInfo("netease", "NetEase Music", 2, true, "Extensive line & word-synced lyrics catalog"),
    LyricsProviderInfo("kugou", "KuGou", 3, true, "Major Asian music platform with timed lyrics"),
    LyricsProviderInfo("lyricsplus", "LyricsPlus", 4, true, "Community mirrors with syllable & line synchronization"),
    LyricsProviderInfo("amll_ttml", "AMLL TTML DB", 5, true, "High precision word-by-word TTML database"),
    LyricsProviderInfo("betterlyrics", "Better Lyrics", 6, true, "Community synchronized lyrics provider"),
    LyricsProviderInfo("paxsenix", "Paxsenix", 7, true, "Unofficial multi-source proxy (requires external credentials)"),
    LyricsProviderInfo("lrcred", "lrc.red", 8, true, "ISRC-indexed synchronized lyrics service"),
    LyricsProviderInfo("musixmatch", "Musixmatch", 9, true, "Official catalog (requires personal user token)"),
    LyricsProviderInfo("lyricsovh", "Lyrics.ovh", 10, true, "Public plain text lyrics repository")
).sortedBy { it.priority }

val DEFAULT_ENABLED_LYRICS_PROVIDER_IDS: Set<String> = ALL_LYRICS_PROVIDERS_INFO
    .filter { it.defaultEnabled }
    .map { it.id }
    .toSet()
