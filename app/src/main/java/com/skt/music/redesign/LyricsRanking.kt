package com.skt.music.redesign

import kotlin.math.abs

enum class LyricScript { LATIN, DEVANAGARI, OTHER }

const val LYRICS_OVERALL_TIMEOUT_MS = 10_000L
const val LYRICS_WAIT_FOR_BETTER_MS = 3_000L
const val LYRICS_WAIT_FOR_LATIN_MS = 6_000L
const val LYRICS_TOP_TIER = 600

private val lrcSquareTagRegex = Regex("""\[[^\]]*]""")
private val angleTagRegex = Regex("""<[^>]*>""")

/**
 * Counts letters across non-blank lines (ignoring LRC/XML tags, brackets, digits, punctuation).
 * - [LyricScript.LATIN] if latin letters (code points <= 0x024F) >= 60% of letters
 * - else [LyricScript.DEVANAGARI] if Devanagari letters (U+0900..U+097F) >= 50% of letters
 * - else [LyricScript.OTHER] (Gurmukhi/Punjabi, Arabic/Urdu, Tamil, etc.)
 */
fun detectScript(lines: List<String>): LyricScript {
    var totalLetters = 0
    var latinLetters = 0
    var devanagariLetters = 0

    for (raw in lines) {
        if (raw.isBlank()) continue
        val cleaned = raw
            .replace(lrcSquareTagRegex, " ")
            .replace(angleTagRegex, " ")
        var i = 0
        while (i < cleaned.length) {
            val cp = cleaned.codePointAt(i)
            if (Character.isLetter(cp)) {
                totalLetters++
                when {
                    cp <= 0x024F -> latinLetters++
                    cp in 0x0900..0x097F -> devanagariLetters++
                }
            }
            i += Character.charCount(cp)
        }
    }

    if (totalLetters == 0) return LyricScript.OTHER
    return when {
        latinLetters >= 0.6 * totalLetters -> LyricScript.LATIN
        devanagariLetters >= 0.5 * totalLetters -> LyricScript.DEVANAGARI
        else -> LyricScript.OTHER
    }
}

fun hasLatinLetter(text: String): Boolean {
    val cleaned = text
        .replace(lrcSquareTagRegex, " ")
        .replace(angleTagRegex, " ")
    var i = 0
    while (i < cleaned.length) {
        val cp = cleaned.codePointAt(i)
        if (Character.isLetter(cp) && cp <= 0x024F) return true
        i += Character.charCount(cp)
    }
    return false
}

fun detectScript(ui: LyricsUi): LyricScript =
    detectScript(ui.lines.mapNotNull { it.takeIf { line -> line.startMs >= 0L && line.text.isNotBlank() }?.text })

/**
 * Tier of a synced lyrics candidate (higher = better), real sync only:
 * - 600 = LATIN + real WORD sync
 * - 500 = LATIN + LINE sync
 * - 400 = DEVANAGARI + real WORD sync
 * - 300 = DEVANAGARI + LINE sync
 * - 200 = OTHER + real WORD sync
 * - 100 = OTHER + LINE sync
 * When [preferLatin] is false, script is ignored (WORD = 600, LINE = 500).
 * Estimated words never count as real word sync.
 */
fun tierOf(ui: LyricsUi, preferLatin: Boolean = true): Int {
    val syncedTexts = ui.lines.mapNotNull { it.takeIf { line -> line.startMs >= 0L }?.text }
    if (syncedTexts.isEmpty()) return 0

    val hasRealWordSync = ui.sync == LyricSync.WORD && ui.lines.any { it.words.isNotEmpty() }
    if (!preferLatin) {
        return if (hasRealWordSync) 600 else 500
    }

    val script = detectScript(syncedTexts.filter { it.isNotBlank() })
    return when (script) {
        LyricScript.LATIN -> if (hasRealWordSync) 600 else 500
        LyricScript.DEVANAGARI -> if (hasRealWordSync) 400 else 300
        LyricScript.OTHER -> if (hasRealWordSync) 200 else 100
    }
}

fun tierForSyncedLines(
    lines: List<LyricLine>,
    hasValidatedWords: Boolean,
    preferLatin: Boolean = true
): Int {
    val sync = if (hasValidatedWords) LyricSync.WORD else LyricSync.LINE
    return tierOf(LyricsUi(lines = lines, source = "", sync = sync), preferLatin = preferLatin)
}

/**
 * Computes the wait deadline after a valid synced candidate arrives.
 * - Tier 600+: caller stops immediately.
 * - Best tier 400 or 500: wait up to 3000 ms after [firstResultMs] for a better tier.
 * - Best tier < 400: wait up to 6000 ms after [firstResultMs] for an English (Latin) result.
 * Always capped at [overallDeadlineMs].
 */
fun computeLyricsWaitDeadlineMs(
    firstResultMs: Long,
    bestTier: Int,
    overallDeadlineMs: Long
): Long {
    val waitMs = if (bestTier >= 400) LYRICS_WAIT_FOR_BETTER_MS else LYRICS_WAIT_FOR_LATIN_MS
    return minOf(overallDeadlineMs, firstResultMs + waitMs)
}

fun durationBonus(lines: List<LyricLine>, songDurationMs: Long?): Int {
    if (songDurationMs == null || songDurationMs <= 0L) return 0
    val lastTs = lines.lastOrNull { it.startMs >= 0L }?.startMs ?: return 0
    return if (abs(lastTs - songDurationMs) <= 3000L) 10 else 0
}
