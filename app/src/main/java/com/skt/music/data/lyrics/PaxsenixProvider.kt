package com.skt.music.data.lyrics

/**
 * Paxsenix lyrics provider.
 * Paxsenix API currently requires specific platform authentication (e.g. Spotify sp_dc,
 * Apple Music developer token, or Telegram bot API key) and does not expose a documented
 * public, unauthenticated lyrics search endpoint.
 */
class PaxsenixProvider : LyricsProvider {

    override val id: String = "paxsenix"
    override val name: String = "Paxsenix"
    override val priority: Int = 7
    override val defaultEnabled: Boolean = false

    // TODO: Implement Paxsenix provider once a documented public unauthenticated endpoint is published.
    override suspend fun fetch(q: LyricsQuery): LyricsResult? {
        return null
    }
}
