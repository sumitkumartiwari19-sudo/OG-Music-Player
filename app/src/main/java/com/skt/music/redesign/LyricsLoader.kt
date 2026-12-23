package com.skt.music.redesign

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Build
import com.skt.music.di.ServiceLocator
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Parses plain LRC, enhanced LRC (<mm:ss.xx> and inline [mm:ss.xx] variants),
 * NetEase YRC, Musixmatch richsync, and estimates word timings for line-synced lyrics.
 */
object LyricsParser {
    private val lineTime = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val wordTime = Regex("""<(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?>""")
    private val offsetTag = Regex("""^\s*\[offset\s*:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val yrcHeader = Regex("""^\[(\d+),(\d+)]""")
    private val yrcWord = Regex("""\((\d+),(\d+),\d+\)([^(\n]*)""")
    private val whitespaceSplit = Regex("""\s+""")

    private fun toMs(m: String, s: String, f: String?): Long =
        (m.toLong() * 60L + s.toLong()) * 1000L + (f?.padEnd(3, '0')?.take(3)?.toLong() ?: 0L)

    fun parseLrc(text: String): List<LyricLine> {
        var offsetMs = 0L
        for (row in text.lines()) {
            val m = offsetTag.find(row)
            if (m != null) {
                offsetMs = m.groupValues[1].toLongOrNull() ?: 0L
                break
            }
        }

        data class Raw(val start: Long, val body: String, val inlineTags: List<MatchResult>? = null, val rowRaw: String = "")
        val raws = ArrayList<Raw>()

        for (row in text.lines()) {
            if (offsetTag.containsMatchIn(row)) continue
            val tags = lineTime.findAll(row).toList()
            if (tags.isEmpty()) continue

            // Detect inline word-timed format like "[00:12.30]Hello [00:12.80]world"
            // where tags are separated by non-whitespace lyric text rather than grouped at row start.
            var leadingCount = 1
            for (k in 1 until tags.size) {
                val between = row.substring(tags[k - 1].range.last + 1, tags[k].range.first)
                if (between.isBlank()) leadingCount = k + 1 else break
            }
            val hasInlineWordTags = tags.size > leadingCount

            if (hasInlineWordTags) {
                val firstStart = (toMs(
                    tags[0].groupValues[1],
                    tags[0].groupValues[2],
                    tags[0].groupValues[3].ifEmpty { null }
                ) + offsetMs).coerceAtLeast(0L)
                raws += Raw(firstStart, "", inlineTags = tags, rowRaw = row)
            } else {
                val body = row.substring(tags.last().range.last + 1)
                for (t in tags) {
                    val start = (toMs(
                        t.groupValues[1],
                        t.groupValues[2],
                        t.groupValues[3].ifEmpty { null }
                    ) + offsetMs).coerceAtLeast(0L)
                    raws += Raw(start, body)
                }
            }
        }

        raws.sortBy { it.start }
        return raws.mapIndexedNotNull { i, r ->
            val lineEnd = raws.getOrNull(i + 1)?.start?.takeIf { it > r.start } ?: (r.start + 4000L)

            // Inline [mm:ss.xx] word timing
            val inline = r.inlineTags
            if (inline != null && inline.isNotEmpty()) {
                val words = ArrayList<LyricWord>()
                inline.forEachIndexed { k, m ->
                    val wStart = (toMs(
                        m.groupValues[1],
                        m.groupValues[2],
                        m.groupValues[3].ifEmpty { null }
                    ) + offsetMs).coerceAtLeast(0L)
                    val textEnd = inline.getOrNull(k + 1)?.range?.first ?: r.rowRaw.length
                    val rawWord = r.rowRaw.substring(m.range.last + 1, textEnd)
                    val wEnd = inline.getOrNull(k + 1)?.let { n ->
                        (toMs(
                            n.groupValues[1],
                            n.groupValues[2],
                            n.groupValues[3].ifEmpty { null }
                        ) + offsetMs).coerceAtLeast(wStart)
                    } ?: lineEnd.coerceAtLeast(wStart)
                    if (rawWord.isNotBlank()) {
                        words += LyricWord(wStart, wEnd, rawWord)
                    }
                }
                val plain = words.joinToString("") { it.text }.trim()
                if (plain.isEmpty()) LyricLine(r.start, "") else LyricLine(r.start, plain, words)
            } else {
                val marks = wordTime.findAll(r.body).toList()
                if (marks.isEmpty()) {
                    // Keep empty timed lines as instrumental markers
                    val t = r.body.trim()
                    LyricLine(r.start, t)
                } else {
                    val words = ArrayList<LyricWord>()
                    marks.forEachIndexed { k, m ->
                        val start = (toMs(
                            m.groupValues[1],
                            m.groupValues[2],
                            m.groupValues[3].ifEmpty { null }
                        ) + offsetMs).coerceAtLeast(0L)
                        val textEnd = marks.getOrNull(k + 1)?.range?.first ?: r.body.length
                        val w = r.body.substring(m.range.last + 1, textEnd)
                        val end = marks.getOrNull(k + 1)?.let { n ->
                            (toMs(
                                n.groupValues[1],
                                n.groupValues[2],
                                n.groupValues[3].ifEmpty { null }
                            ) + offsetMs).coerceAtLeast(start)
                        } ?: lineEnd.coerceAtLeast(start)
                        if (w.isNotBlank()) words += LyricWord(start, end, w)
                    }
                    val plain = words.joinToString("") { it.text }.trim()
                    if (plain.isEmpty()) LyricLine(r.start, "") else LyricLine(r.start, plain, words)
                }
            }
        }
    }

    /** Parses NetEase YRC word-synced lyrics. */
    fun parseYrc(text: String): List<LyricLine> {
        val result = ArrayList<LyricLine>()
        for (row in text.lines()) {
            val trimmed = row.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("{")) continue
            val hdr = yrcHeader.find(trimmed) ?: continue
            val lineStart = hdr.groupValues[1].toLongOrNull() ?: continue
            val body = trimmed.substring(hdr.range.last + 1)
            val words = ArrayList<LyricWord>()
            for (m in yrcWord.findAll(body)) {
                val wStart = m.groupValues[1].toLongOrNull() ?: continue
                val wDur = m.groupValues[2].toLongOrNull() ?: 0L
                val wText = m.groupValues[3]
                if (wText.isNotBlank()) {
                    words += LyricWord(wStart, wStart + wDur.coerceAtLeast(0L), wText)
                } else if (wText.isNotEmpty() && words.isNotEmpty()) {
                    val last = words.last()
                    if (!last.text.endsWith(" ")) {
                        words[words.lastIndex] = last.copy(text = last.text + " ")
                    }
                }
            }
            val plain = words.joinToString("") { it.text }.trim()
            if (plain.isEmpty()) {
                result += LyricLine(lineStart, "")
            } else {
                result += LyricLine(lineStart, plain, words)
            }
        }
        result.sortBy { it.startMs }
        return result
    }

    /** Parses Musixmatch richsync JSON array. */
    fun parseRichsync(json: String): List<LyricLine> {
        val result = ArrayList<LyricLine>()
        try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val tsSec = obj.optDouble("ts", Double.NaN)
                if (tsSec.isNaN()) continue
                val teSec = obj.optDouble("te", tsSec + 4.0)
                val tsMs = (tsSec * 1000.0).toLong().coerceAtLeast(0L)
                val teMs = (teSec * 1000.0).toLong().coerceAtLeast(tsMs)
                val lArr = obj.optJSONArray("l")
                if (lArr == null || lArr.length() == 0) {
                    val x = obj.optString("x", "").trim()
                    result += LyricLine(tsMs, x)
                    continue
                }
                data class Tok(val startMs: Long, val text: String)
                val toks = ArrayList<Tok>()
                for (j in 0 until lArr.length()) {
                    val item = lArr.optJSONObject(j) ?: continue
                    val c = item.optString("c", "")
                    if (c.isBlank()) continue
                    val oSec = item.optDouble("o", 0.0)
                    val wStart = ((tsSec + oSec) * 1000.0).toLong().coerceAtLeast(0L)
                    toks += Tok(wStart, c.trim())
                }
                if (toks.isEmpty()) {
                    result += LyricLine(tsMs, "")
                } else {
                    val words = ArrayList<LyricWord>(toks.size)
                    toks.forEachIndexed { idx, tok ->
                        val wEnd = toks.getOrNull(idx + 1)?.startMs?.coerceAtLeast(tok.startMs) ?: teMs
                        val withSpace = if (idx < toks.lastIndex) "${tok.text} " else tok.text
                        words += LyricWord(tok.startMs, wEnd, withSpace)
                    }
                    val plain = words.joinToString("") { it.text }.trim()
                    result += LyricLine(tsMs, plain, words)
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        result.sortBy { it.startMs }
        return result
    }

    /**
     * Validates and normalizes real word timings from any source.
     * Rejects broken or character-by-character word timings (drops all `words` so caller treats as LINE)
     * when >35% of source words are <40ms, >5% of lines have backwards timings, or average trimmed
     * chars per word token is <1.6.
     */
    fun sanitizeWords(lines: List<LyricLine>): List<LyricLine> {
        val wordLines = lines.filter { it.words.isNotEmpty() }
        if (wordLines.isEmpty()) return lines

        var totalSourceWords = 0
        var shortSourceWords = 0
        var backwardsLines = 0
        var totalTrimmedChars = 0L

        for (line in wordLines) {
            var lineBackwards = false
            var prevStart = Long.MIN_VALUE
            for (w in line.words) {
                if (w.startMs < prevStart || w.endMs < w.startMs) {
                    lineBackwards = true
                }
                prevStart = w.startMs
                val trimmed = w.text.trim()
                if (trimmed.isNotEmpty()) {
                    totalSourceWords++
                    if (w.endMs - w.startMs < 40L) shortSourceWords++
                    totalTrimmedChars += trimmed.length
                }
            }
            if (lineBackwards) backwardsLines++
        }

        val badShortRatio = totalSourceWords == 0 || shortSourceWords.toDouble() / totalSourceWords.toDouble() > 0.35
        val badBackwardsRatio = backwardsLines.toDouble() / wordLines.size.toDouble() > 0.05
        val badCharAvg = totalSourceWords == 0 || totalTrimmedChars.toDouble() / totalSourceWords.toDouble() < 1.6

        if (badShortRatio || badBackwardsRatio || badCharAvg) {
            return lines.map { if (it.words.isEmpty()) it else it.copy(words = emptyList()) }
        }

        return lines.mapIndexed { idx, line ->
            if (line.words.isEmpty()) {
                line
            } else {
                val rawWords = line.words.filter { it.text.isNotBlank() }
                if (rawWords.isEmpty()) {
                    line.copy(words = emptyList())
                } else {
                    val sorted = rawWords.sortedBy { it.startMs }
                    val starts = LongArray(sorted.size)
                    for (i in sorted.indices) {
                        val s = sorted[i].startMs.coerceAtLeast(0L)
                        starts[i] = if (i == 0) s else maxOf(s, starts[i - 1])
                    }

                    val nextLineStart = (idx + 1 until lines.size)
                        .asSequence()
                        .map { lines[it].startMs }
                        .firstOrNull { it > line.startMs }

                    val ends = LongArray(sorted.size)
                    for (i in sorted.indices) {
                        val s = starts[i]
                        val rawEnd = sorted[i].endMs
                        val nextStart = starts.getOrNull(i + 1)
                        val baseEnd = if (rawEnd <= s) {
                            if (nextStart != null && nextStart > s) nextStart else s + 300L
                        } else {
                            rawEnd
                        }
                        ends[i] = baseEnd.coerceAtLeast(s + 80L)
                    }

                    for (i in 0 until sorted.lastIndex) {
                        val nextStart = starts[i + 1]
                        if (nextStart > ends[i] && (nextStart - ends[i]) < 250L) {
                            ends[i] = nextStart
                        }
                    }

                    val lastIdx = sorted.lastIndex
                    val maxLastEnd = nextLineStart?.takeIf { it > starts[lastIdx] } ?: (starts[lastIdx] + 4000L)
                    ends[lastIdx] = ends[lastIdx].coerceAtMost(maxLastEnd).coerceAtLeast(starts[lastIdx])

                    val cleanWords = sorted.mapIndexed { i, w ->
                        val token = w.text.trim()
                        val wordText = if (i < lastIdx) "$token " else token
                        LyricWord(starts[i], ends[i], wordText)
                    }
                    val rebuiltText = cleanWords.joinToString("") { it.text }.trim()
                    line.copy(text = rebuiltText.ifEmpty { line.text.trim() }, words = cleanWords)
                }
            }
        }
    }

    /** Estimates word timings ONLY for Latin-script line-synced lyrics (and skips lines with no Latin letters). */
    fun estimateWords(lines: List<LyricLine>): List<LyricLine> {
        if (lines.isEmpty()) return lines
        if (detectScript(lines.map { it.text }) != LyricScript.LATIN) return lines
        return lines.mapIndexed { idx, line ->
            if (
                line.startMs < 0L ||
                line.words.isNotEmpty() ||
                line.text.isBlank() ||
                line.text.length > 200 ||
                !hasLatinLetter(line.text)
            ) {
                line
            } else {
                val nextStart = lines.getOrNull(idx + 1)?.startMs
                val window = if (nextStart != null && nextStart > line.startMs) {
                    (nextStart - line.startMs).coerceIn(1500L, 7000L)
                } else {
                    4000L
                }
                val singMs = (window * 0.90).toLong().coerceAtLeast(300L)
                val parts = line.text.trim().split(whitespaceSplit).filter { it.isNotEmpty() }
                if (parts.isEmpty()) {
                    line
                } else {
                    val weights = parts.map { w ->
                        val pauseBonus = if (w.last() in ",.?!;") 3 else 0
                        (w.length + 2 + pauseBonus).toFloat()
                    }
                    val totalWeight = weights.sum().coerceAtLeast(1f)
                    var cursor = line.startMs
                    val estimated = ArrayList<LyricWord>(parts.size)
                    parts.forEachIndexed { k, w ->
                        val share = (singMs * (weights[k] / totalWeight)).toLong().coerceAtLeast(60L)
                        val wEnd = if (k == parts.lastIndex) (line.startMs + singMs).coerceAtLeast(cursor + 60L) else (cursor + share)
                        val txt = if (k < parts.lastIndex) "$w " else w
                        estimated += LyricWord(cursor, wEnd, txt)
                        cursor = wEnd
                    }
                    line.copy(words = estimated)
                }
            }
        }
    }

    // Plain unsynced lyrics are intentionally unsupported.
}

/**
 * Loads synced lyrics only in priority order:
 * 1. Local .lrc next to file (case-insensitive + "<Artist> - <Title>.lrc")
 * 2. Musixmatch richsync (when token present, Musixmatch enabled, online allowed)
 * 3. NetEase YRC / synced LRC (when lyrics_netease ON, online allowed)
 * 4. Embedded ID3 synced lyrics + existing LyricsRepository (synced only, lyrics.ovh excluded)
 * 5. Estimate word timings for line-synced winner if lyrics_estimate_words is ON
 * Returns null when no synced result exists (plain lyrics are ignored and never cached).
 */
class LyricsLoader(private val appContext: Context? = null) {
    private val cacheLock = Any()
    private val cache = HashMap<String, LyricsUi?>()

    fun clearCache() {
        synchronized(cacheLock) { cache.clear() }
    }

    private fun buildSyncedUi(rawLines: List<LyricLine>, source: String): LyricsUi? {
        val hasWords = rawLines.any { it.words.isNotEmpty() }
        val lines = if (hasWords) LyricsParser.sanitizeWords(rawLines) else rawLines
        if (lines.none { it.startMs >= 0L && it.text.isNotBlank() }) return null
        val sync = if (lines.any { it.words.isNotEmpty() }) LyricSync.WORD else LyricSync.LINE
        return LyricsUi(lines, source, sync)
    }

    suspend fun load(
        song: SongUi,
        canUseNetwork: suspend () -> Boolean = { true }
    ): LyricsUi? {
        val ctx = appContext
        val settingsManager = ctx?.let { ServiceLocator.provideSettingsManager(it) }
        val sktStore = ctx?.let { SktSettingsStore(it) }
        val enabledProviders = settingsManager?.enabledLyricsProviders?.first() ?: emptySet()
        val musixmatchToken = settingsManager?.musixmatchToken?.first()?.trim().orEmpty()
        val sktSettings = sktStore?.flow?.first() ?: SktSettings()
        val estimateEnabled = sktSettings.lyricsEstimateWords && sktSettings.fxWordSync
        val neteaseEnabled = sktSettings.lyricsNetease
        val preferLatin = sktSettings.lyricsPreferLatin
        val showOther = sktSettings.lyricsShowOther

        val cacheKey = "${song.id}|${enabledProviders.sorted().joinToString(",")}|$estimateEnabled|$neteaseEnabled|${musixmatchToken.hashCode()}|latin=$preferLatin|other=$showOther|v31"
        synchronized(cacheLock) {
            if (cache.containsKey(cacheKey)) return cache[cacheKey]
        }

        val allowNet = canUseNetwork()
        val rawWinner = withContext(Dispatchers.IO) {
            // 1. Instant local sources (local .lrc & embedded ID3) always win immediately, any script.
            local(song)?.let { return@withContext it }
            embedded(song)?.let { return@withContext it }

            if (!allowNet) return@withContext null

            // 2. Concurrent online sources ranked by tierOf (Musixmatch -> Repository -> NetEase tie-break).
            data class LoaderCandidate(
                val ui: LyricsUi,
                val tier: Int,
                val bonus: Int,
                val sourceRank: Int
            )

            supervisorScope {
                val sources = ArrayList<Pair<Int, suspend () -> LyricsUi?>>(3)
                if (musixmatchToken.isNotEmpty() && enabledProviders.contains("musixmatch")) {
                    sources += 0 to { fetchMusixmatchRichsync(song, musixmatchToken) }
                }
                if (ctx != null) {
                    sources += 1 to { fromRepository(ctx, song, enabledProviders) }
                }
                if (neteaseEnabled) {
                    sources += 2 to { fetchNetEaseLyrics(song) }
                }
                if (sources.isEmpty()) return@supervisorScope null

                val channel = Channel<LoaderCandidate>(capacity = sources.size)
                val startMs = System.nanoTime() / 1_000_000L

                val jobs: List<Deferred<Unit>> = sources.map { (rank, fetcher) ->
                    async(Dispatchers.IO) {
                        val ui = runCatching { fetcher() }.getOrNull()
                        if (ui != null && ui.lines.any { it.startMs >= 0L && it.text.isNotBlank() }) {
                            if (!showOther && detectScript(ui) == LyricScript.OTHER) {
                                return@async
                            }
                            val tier = tierOf(ui, preferLatin = preferLatin)
                            val bonus = durationBonus(ui.lines, song.durationMs)
                            channel.send(LoaderCandidate(ui, tier, bonus, rank))
                        }
                    }
                }

                launch {
                    jobs.forEach { runCatching { it.await() } }
                    channel.close()
                }

                val collected = ArrayList<LoaderCandidate>(sources.size)
                val overallDeadline = startMs + LYRICS_OVERALL_TIMEOUT_MS
                var deadline = overallDeadline
                var firstResultAt: Long? = null
                var bestTier = 0

                while (true) {
                    val now = System.nanoTime() / 1_000_000L
                    val remaining = deadline - now
                    if (remaining <= 0L) break

                    val next = withTimeoutOrNull(remaining) {
                        channel.receiveCatching().getOrNull()
                    } ?: break

                    collected += next
                    val arrivedAt = System.nanoTime() / 1_000_000L
                    if (firstResultAt == null) {
                        firstResultAt = arrivedAt
                    }
                    if (next.tier > bestTier) {
                        bestTier = next.tier
                    }
                    if (bestTier >= LYRICS_TOP_TIER) {
                        break
                    }
                    deadline = computeLyricsWaitDeadlineMs(firstResultAt, bestTier, overallDeadline)
                }

                jobs.forEach { it.cancel() }

                collected.minWithOrNull(
                    compareByDescending<LoaderCandidate> { it.tier }
                        .thenByDescending { it.bonus }
                        .thenBy { it.sourceRank }
                )?.ui
            }
        }

        // 3. Apply estimateWords ONLY when winner is LATIN + LINE-synced and estimateEnabled is ON.
        val finalResult = if (
            rawWinner != null &&
            rawWinner.sync == LyricSync.LINE &&
            estimateEnabled &&
            detectScript(rawWinner) == LyricScript.LATIN
        ) {
            val estLines = LyricsParser.estimateWords(rawWinner.lines)
            val hasWords = estLines.any { it.words.isNotEmpty() }
            if (hasWords) LyricsUi(estLines, rawWinner.source, LyricSync.ESTIMATED_WORD) else rawWinner
        } else {
            rawWinner
        }

        if (finalResult != null || allowNet) {
            synchronized(cacheLock) { cache[cacheKey] = finalResult }
        }
        return finalResult
    }

    private fun fetchMusixmatchRichsync(song: SongUi, token: String): LyricsUi? {
        return try {
            val qTrack = URLEncoder.encode(song.title, "UTF-8")
            val qArtist = URLEncoder.encode(song.artist, "UTF-8")
            val qToken = URLEncoder.encode(token, "UTF-8")
            val matchUrl = "https://apic-desktop.musixmatch.com/ws/1.1/matcher.track.get" +
                "?q_track=$qTrack&q_artist=$qArtist&app_id=web-desktop-app-v1.0&usertoken=$qToken&format=json"
            val matchBody = httpGet(matchUrl) ?: return null
            val trackObj = JSONObject(matchBody)
                .optJSONObject("message")
                ?.optJSONObject("body")
                ?.optJSONObject("track") ?: return null
            val hasRich = trackObj.optInt("has_richsync", 0) == 1 || trackObj.optBoolean("has_richsync", false)
            val trackId = trackObj.optLong("track_id", -1L)
            if (!hasRich || trackId <= 0L) return null

            val richUrl = "https://apic-desktop.musixmatch.com/ws/1.1/track.richsync.get" +
                "?track_id=$trackId&app_id=web-desktop-app-v1.0&usertoken=$qToken&format=json"
            val richBody = httpGet(richUrl) ?: return null
            val richJsonStr = JSONObject(richBody)
                .optJSONObject("message")
                ?.optJSONObject("body")
                ?.optJSONObject("richsync")
                ?.optString("richsync_body", "")
                ?.takeIf { it.isNotBlank() } ?: return null

            buildSyncedUi(LyricsParser.parseRichsync(richJsonStr), "Musixmatch")
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchNetEaseLyrics(song: SongUi): LyricsUi? {
        return try {
            val query = listOf(song.artist, song.title).filter { it.isNotBlank() }.joinToString(" ").trim()
            if (query.isEmpty()) return null
            val encoded = URLEncoder.encode(query, "UTF-8")
            val headers = mapOf(
                "User-Agent" to "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36",
                "Referer" to "https://music.163.com"
            )
            val searchUrl = "https://music.163.com/api/search/get/web?s=$encoded&type=1&offset=0&limit=5"
            val searchBody = httpGet(searchUrl, headers) ?: return null
            val songs = JSONObject(searchBody)
                .optJSONObject("result")
                ?.optJSONArray("songs") ?: return null
            if (songs.length() == 0) return null

            val firstArtist = song.artist.split(',', '&', '/', ';')
                .firstOrNull()
                ?.substringBefore("feat.")
                ?.substringBefore("ft.")
                ?.trim()
                ?.lowercase()
                .orEmpty()

            var pickedId = -1L
            for (i in 0 until songs.length()) {
                val item = songs.optJSONObject(i) ?: continue
                val id = item.optLong("id", -1L)
                if (id <= 0L) continue
                val durMs = item.optLong("duration", 0L)
                val durMatch = song.durationMs > 0L && durMs > 0L && kotlin.math.abs(durMs - song.durationMs) <= 6_000L
                val artistsArr = item.optJSONArray("artists")
                var artistMatch = false
                if (firstArtist.isNotEmpty() && artistsArr != null) {
                    for (j in 0 until artistsArr.length()) {
                        val nm = artistsArr.optJSONObject(j)?.optString("name", "").orEmpty().lowercase()
                        if (nm.contains(firstArtist) || firstArtist.contains(nm)) {
                            artistMatch = nm.isNotEmpty()
                            break
                        }
                    }
                }
                if (durMatch || artistMatch) {
                    pickedId = id
                    break
                }
            }
            if (pickedId <= 0L) return null

            val lyricUrl = "https://music.163.com/api/song/lyric?id=$pickedId&lv=1&kv=1&tv=-1&yv=1"
            val lyricBody = httpGet(lyricUrl, headers) ?: return null
            val root = JSONObject(lyricBody)

            val yrcText = root.optJSONObject("yrc")?.optString("lyric", "").orEmpty()
            val yrcFallback = if (yrcText.isNotBlank()) {
                val ui = buildSyncedUi(LyricsParser.parseYrc(yrcText), "NetEase")
                if (ui?.sync == LyricSync.WORD) return ui
                ui
            } else null

            val lrcText = root.optJSONObject("lrc")?.optString("lyric", "").orEmpty()
            if (lrcText.isNotBlank()) {
                buildSyncedUi(LyricsParser.parseLrc(lrcText), "NetEase")?.let { return it }
            }
            yrcFallback
        } catch (_: Exception) {
            null
        }
    }

    private fun httpGet(urlStr: String, headers: Map<String, String> = emptyMap()): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 8_000
                useCaches = false
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            } else null
        } catch (_: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private suspend fun fromRepository(
        ctx: Context,
        song: SongUi,
        enabledProviders: Set<String>
    ): LyricsUi? = try {
        val repo = ServiceLocator.provideLyricsRepository(ctx)
        val filteredProviders = (
            if (enabledProviders.isEmpty()) com.skt.music.data.lyrics.DEFAULT_ENABLED_LYRICS_PROVIDER_IDS
            else enabledProviders
        ) - "lyricsovh"
        val res = repo.getLyricsResolution(
            songId = song.id.toString(),
            title = song.title,
            artist = song.artist,
            album = song.album,
            durationMs = song.durationMs.takeIf { it > 0L },
            filePath = song.path.takeIf { it.isNotBlank() },
            enabledIds = filteredProviders
        )
        val synced = res.syncedLyrics
        if (synced.isNullOrBlank()) null
        else {
            val source = res.source ?: "Online"
            buildSyncedUi(LyricsParser.parseLrc(synced), source)
        }
    } catch (_: Exception) {
        null
    }

    private fun local(song: SongUi): LyricsUi? = try {
        if (song.path.isBlank()) null else {
            val audioFile = File(song.path)
            val parent = audioFile.parentFile
            val baseTarget = audioFile.nameWithoutExtension + ".lrc"
            val altTarget = if (song.artist.isNotBlank() && song.title.isNotBlank()) {
                "${song.artist} - ${song.title}.lrc"
            } else null

            val found = File(song.path.substringBeforeLast('.') + ".lrc").takeIf { it.exists() }
                ?: parent?.listFiles()?.firstOrNull { it.isFile && it.name.equals(baseTarget, ignoreCase = true) }
                ?: altTarget?.let { alt ->
                    parent?.listFiles()?.firstOrNull { it.isFile && it.name.equals(alt, ignoreCase = true) }
                }

            if (found == null || !found.exists()) null else {
                buildSyncedUi(LyricsParser.parseLrc(found.readText(StandardCharsets.UTF_8)), "Local .lrc")
            }
        }
    } catch (_: Exception) { null }

    private fun embedded(song: SongUi): LyricsUi? {
        return try {
            val path = song.path
            if (path.isBlank() || path.startsWith("http")) return null
            val text = extractViaRetriever(path) ?: extractId3Uslt(path) ?: return null
            buildSyncedUi(LyricsParser.parseLrc(text), "ID3")
        } catch (_: Exception) { null }
    }

    private fun extractViaRetriever(path: String): String? = try {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) null
        else {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(path)
                retriever.extractMetadata(35)?.takeIf { it.isNotBlank() }
            } finally {
                retriever.release()
            }
        }
    } catch (_: Exception) { null }

    private fun extractId3Uslt(path: String): String? {
        return try {
            val file = File(path)
            if (!file.exists() || file.length() <= 10) return null
            val bytes = file.inputStream().use { input ->
                val buf = ByteArray(128 * 1024)
                val read = input.read(buf)
                if (read > 0) buf.copyOf(read) else null
            } ?: return null
            if (bytes.size <= 10 || bytes[0] != 'I'.code.toByte() || bytes[1] != 'D'.code.toByte() || bytes[2] != '3'.code.toByte()) {
                return null
            }
            var idx = 10
            val limit = bytes.size - 10
            while (idx < limit) {
                if (bytes[idx] == 'U'.code.toByte() && bytes[idx + 1] == 'S'.code.toByte() &&
                    bytes[idx + 2] == 'L'.code.toByte() && bytes[idx + 3] == 'T'.code.toByte()
                ) {
                    val fSize = ((bytes[idx + 4].toInt() and 0xFF) shl 24) or
                        ((bytes[idx + 5].toInt() and 0xFF) shl 16) or
                        ((bytes[idx + 6].toInt() and 0xFF) shl 8) or
                        (bytes[idx + 7].toInt() and 0xFF)
                    if (fSize > 0 && fSize < 100_000 && idx + 10 + fSize <= bytes.size) {
                        val start = idx + 10
                        val enc = bytes[start].toInt() and 0xFF
                        var cIdx = start + 4
                        val end = start + fSize
                        val charset = when (enc) {
                            1 -> StandardCharsets.UTF_16
                            2 -> StandardCharsets.UTF_16BE
                            3 -> StandardCharsets.UTF_8
                            else -> StandardCharsets.ISO_8859_1
                        }
                        if (enc == 1 || enc == 2) {
                            while (cIdx < end - 1) {
                                if (bytes[cIdx] == 0.toByte() && bytes[cIdx + 1] == 0.toByte()) { cIdx += 2; break }
                                cIdx += 2
                            }
                        } else {
                            while (cIdx < end) {
                                if (bytes[cIdx] == 0.toByte()) { cIdx += 1; break }
                                cIdx += 1
                            }
                        }
                        if (cIdx < end) {
                            return String(bytes.sliceArray(cIdx until end), charset).trim().takeIf { it.isNotBlank() }
                        }
                    }
                }
                idx++
            }
            null
        } catch (_: Exception) { null }
    }
}

/** Honors the Settings > Network switches (Fetch lyrics online, Wi-Fi only). Needs ACCESS_NETWORK_STATE. */
fun networkAllowed(ctx: Context, store: SktSettingsStore): suspend () -> Boolean = {
    val online = store.boolFlow("online_lyrics", true).first()
    val wifiOnly = store.boolFlow("wifi_only", false).first()
    if (!online) false else if (!wifiOnly) true else {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
    }
}
